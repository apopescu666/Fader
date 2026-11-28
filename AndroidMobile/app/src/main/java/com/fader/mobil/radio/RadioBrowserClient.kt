package com.fader.mobil.radio

import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** Result ordering supported by the directory and by the search UI. */
enum class RadioSort(val order: String, val reverse: Boolean) {
    POPULARITY("clickcount", true),
    NAME("name", false),
    BITRATE("bitrate", true),
}

/**
 * One directory search. [text] is matched by Radio Browser against the station
 * name, case-insensitively and by substring, so partial names work.
 */
data class RadioQuery(
    val text: String = "",
    val countryCode: String = "",
    val tag: String = "",
    val language: String = "",
    val page: Int = 0,
    val pageSize: Int = 50,
    val sort: RadioSort = RadioSort.POPULARITY,
) {
    val safePage: Int get() = page.coerceAtLeast(0)
    val safePageSize: Int get() = pageSize.coerceIn(1, 200)
}

/** One entry of a facets list (country, language or genre). */
data class RadioFacet(val name: String, val count: Int, val code: String = "")

/** Everything the search controller needs; the real client and test fakes share it. */
interface RadioStationSource {
    suspend fun search(query: RadioQuery): RadioResult<List<RadioStation>>
}

/**
 * Client for the community Radio Browser directory (https://www.radio-browser.info).
 *
 * Design rules:
 *  - HTTPS only; every directory host is a compile-time constant.
 *  - No credentials of any kind; the User-Agent identifies the app, as the API asks.
 *  - Bounded timeouts, host failover and a small TTL cache.
 *  - Nothing is downloaded at application start: every call is on demand.
 */
class RadioBrowserClient(
    private val http: RadioHttp = OkHttpRadioHttp(),
    private val hosts: List<String> = DEFAULT_HOSTS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
) : RadioStationSource {

    private data class CacheEntry(val expiresAt: Long, val value: Any)

    private val cache = object : LinkedHashMap<String, CacheEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > MAX_CACHE_ENTRIES
    }

    private val throttleLock = Mutex()

    @Volatile
    private var lastRequestAt = 0L

    @Volatile
    private var preferredHost = 0

    override suspend fun search(query: RadioQuery): RadioResult<List<RadioStation>> =
        load(searchPath(query)) { array -> parseStations(array) }

    /** Most clicked stations of the day (the directory's "popular" feed). */
    suspend fun popular(limit: Int = 50): RadioResult<List<RadioStation>> {
        val safe = limit.coerceIn(1, 200)
        return load("/json/stations/topclick/$safe") { array -> parseStations(array) }
    }

    suspend fun countries(limit: Int = 250): RadioResult<List<RadioFacet>> =
        load("/json/countries?hidebroken=true&limit=${limit.coerceIn(1, 500)}") { array ->
            parseFacets(array, codeKey = "iso_3166_1")
        }

    suspend fun languages(limit: Int = 250): RadioResult<List<RadioFacet>> =
        load("/json/languages?hidebroken=true&limit=${limit.coerceIn(1, 500)}") { array ->
            parseFacets(array, codeKey = "iso_639")
        }

    suspend fun genres(limit: Int = 250): RadioResult<List<RadioFacet>> =
        load(
            "/json/tags?hidebroken=true&order=stationcount&reverse=true" +
                "&limit=${limit.coerceIn(1, 500)}",
        ) { array -> parseFacets(array, codeKey = null) }

    /**
     * Re-resolves saved stations by UUID (favorites, history) when the full
     * payload is not at hand. Ids are batched; the directory caps each call.
     */
    suspend fun byIds(ids: List<String>): RadioResult<List<RadioStation>> {
        val clean = ids.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(50)
        if (clean.isEmpty()) return RadioResult.Success(emptyList())
        val joined = clean.joinToString(",")
        return load("/json/stations/byuuid?uuids=${encode(joined)}") { array -> parseStations(array) }
    }

    // ---- request plumbing ---------------------------------------------

    private fun searchPath(query: RadioQuery): String {
        val pageSize = query.safePageSize
        val params = linkedMapOf(
            "hidebroken" to "true",
            // Approved for the first release: only streams we can play securely.
            "is_https" to "true",
            "order" to query.sort.order,
            "reverse" to query.sort.reverse.toString(),
            "offset" to (query.safePage * pageSize).toString(),
            "limit" to pageSize.toString(),
        )
        query.text.trim().takeIf { it.isNotEmpty() }?.let { params["name"] = it }
        query.countryCode.trim().takeIf { it.isNotEmpty() }?.let { params["countrycode"] = it }
        query.tag.trim().takeIf { it.isNotEmpty() }?.let { params["tag"] = it }
        query.language.trim().takeIf { it.isNotEmpty() }?.let { params["language"] = it }
        return "/json/stations/search?" + params.entries.joinToString("&") { (key, value) ->
            "$key=${encode(value)}"
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun headers(): Map<String, String> = mapOf(
        "User-Agent" to OkHttpRadioHttp.USER_AGENT,
        "Accept" to "application/json",
    )

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> load(
        path: String,
        parse: (JSONArray) -> T,
    ): RadioResult<T> {
        cached(path)?.let { entry ->
            return RadioResult.Success(entry as T)
        }
        throttle()
        var reason: RadioFailure = RadioFailure.UNAVAILABLE
        var detail: String? = null
        val ordered = orderedHosts()
        for ((index, host) in ordered) {
            val response = try {
                http.get(host.trimEnd('/') + path, headers())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: RadioHttpException) {
                reason = error.reason
                detail = error.message
                continue
            }
            if (RadioUrlPolicy.isDowngrade(host, response.finalUrl)) {
                return RadioResult.Failure(RadioFailure.INSECURE, "redirect downgraded")
            }
            when {
                response.code in 200..299 -> {
                    val parsed = try {
                        parse(JSONArray(response.body.toString(Charsets.UTF_8)))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        return RadioResult.Failure(
                            RadioFailure.PARSE,
                            error.javaClass.simpleName,
                        )
                    }
                    preferredHost = index
                    remember(path, parsed)
                    return RadioResult.Success(parsed)
                }

                response.code == 429 || response.code >= 500 -> {
                    reason = RadioFailure.SERVER
                    detail = "HTTP ${response.code}"
                    continue
                }

                else -> return RadioResult.Failure(RadioFailure.CLIENT, "HTTP ${response.code}")
            }
        }
        return RadioResult.Failure(reason, detail)
    }

    /** Hosts in failover order, starting with the last one that worked. */
    private fun orderedHosts(): List<Pair<Int, String>> {
        if (hosts.isEmpty()) return emptyList()
        val start = preferredHost.coerceIn(0, hosts.lastIndex)
        return (0 until hosts.size).map { offset ->
            val index = (start + offset) % hosts.size
            index to hosts[index]
        }
    }

    private suspend fun throttle() {
        if (minIntervalMs <= 0) return
        throttleLock.withLock {
            val now = clock()
            if (lastRequestAt > 0) {
                val elapsed = now - lastRequestAt
                if (elapsed in 0 until minIntervalMs) delay(minIntervalMs - elapsed)
            }
            lastRequestAt = clock()
        }
    }

    private fun cached(path: String): Any? = synchronized(cache) {
        val entry = cache[path] ?: return null
        if (entry.expiresAt <= clock()) {
            cache.remove(path)
            null
        } else {
            entry.value
        }
    }

    private fun remember(path: String, value: Any) {
        synchronized(cache) {
            cache[path] = CacheEntry(clock() + cacheTtlMs, value)
        }
    }

    // ---- parsing -------------------------------------------------------

    private fun parseStations(array: JSONArray): List<RadioStation> = buildList {
        val seen = HashSet<String>()
        for (index in 0 until array.length()) {
            val json: JSONObject = array.optJSONObject(index) ?: continue
            val station = RadioStation.fromApiJson(json) ?: continue
            // Approved first release: only HTTPS streams are offered, even when
            // an endpoint (e.g. topclick) cannot filter server-side.
            if (!station.playable) continue
            if (seen.add(station.id)) add(station)
        }
    }

    private fun parseFacets(array: JSONArray, codeKey: String?): List<RadioFacet> = buildList {
        for (index in 0 until array.length()) {
            val json = array.optJSONObject(index) ?: continue
            val name = json.optString("name").trim()
            if (name.isEmpty()) continue
            val count = json.optString("stationcount").toIntOrNull() ?: json.optInt("stationcount", 0)
            val code = codeKey?.let { json.optString(it).trim() }.orEmpty()
            add(RadioFacet(name = name, count = count, code = code.uppercase(Locale.US)))
        }
    }

    companion object {
        /** Round-robin alias plus two explicit mirrors; all verified reachable. */
        val DEFAULT_HOSTS: List<String> = listOf(
            "https://all.api.radio-browser.info",
            "https://de1.api.radio-browser.info",
            "https://de2.api.radio-browser.info",
        )

        const val DEFAULT_CACHE_TTL_MS = 10 * 60_000L
        const val DEFAULT_MIN_INTERVAL_MS = 250L
        private const val MAX_CACHE_ENTRIES = 48
    }
}
