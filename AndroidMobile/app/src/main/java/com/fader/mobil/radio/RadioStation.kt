package com.fader.mobil.radio

import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * One radio station as the app stores it.
 *
 * [id] is the Radio Browser `stationuuid` for directory stations and a stable
 * hash of the stream URL for stations added manually. It is used as the Media3
 * media id suffix (`radio:st:<id>`) and must never collide with music ids.
 */
data class RadioStation(
    val id: String,
    val name: String,
    val url: String,
    val faviconUrl: String? = null,
    val homepage: String? = null,
    val tags: List<String> = emptyList(),
    val countryCode: String = "",
    val countryName: String = "",
    val languages: List<String> = emptyList(),
    val codec: String = "",
    val bitrateKbps: Int = 0,
    val hls: Boolean = false,
    val lastCheckOk: Boolean = true,
    val clickCount: Int = 0,
    val votes: Int = 0,
    val manual: Boolean = false,
    val description: String = "",
) {

    /** True only when the stream URL is HTTPS, as approved for the first release. */
    val playable: Boolean get() = RadioUrlPolicy.isSecure(url) && name.isNotBlank()

    /** First tags, for a compact list subtitle. */
    val genreLabel: String get() = tags.take(2).joinToString(", ")

    /** "MP3 · 128 kbps · HLS" style label, empty pieces skipped. */
    val qualityLabel: String get() = buildList {
        if (codec.isNotBlank()) add(codec)
        if (bitrateKbps > 0) add("$bitrateKbps kbps")
        if (hls) add("HLS")
    }.joinToString(" · ")

    val subtitle: String
        get() = listOf(countryName, genreLabel)
            .filter { it.isNotBlank() }
            .joinToString(" · ")

    fun toStoreJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("url", url)
        .put("favicon", faviconUrl.orEmpty())
        .put("homepage", homepage.orEmpty())
        .put("tags", JSONArray(tags))
        .put("cc", countryCode)
        .put("country", countryName)
        .put("langs", JSONArray(languages))
        .put("codec", codec)
        .put("bitrate", bitrateKbps)
        .put("hls", hls)
        .put("ok", lastCheckOk)
        .put("clicks", clickCount)
        .put("votes", votes)
        .put("manual", manual)
        .put("desc", description)

    companion object {

        const val MANUAL_PREFIX = "manual:"
        private const val DIRECTORY_PREFIX = "dir:"
        private const val MAX_TAGS = 12

        /** Parses one station from the Radio Browser `/json/stations...` payload. */
        fun fromApiJson(json: JSONObject): RadioStation? {
            val candidates = listOf(
                text(json, "url_resolved"),
                text(json, "url"),
            ).filter { it.isNotEmpty() }
            val url = candidates.firstOrNull { RadioUrlPolicy.isSecure(it) } ?: candidates.firstOrNull()
                ?: return null
            val name = text(json, "name")
                .ifBlank { RadioUrlPolicy.safeHost(url) ?: return null }
            val id = text(json, "stationuuid")
                .ifBlank { DIRECTORY_PREFIX + sha1(url) }
            return RadioStation(
                id = id,
                name = name,
                url = url,
                faviconUrl = RadioUrlPolicy.secure(text(json, "favicon")),
                homepage = RadioUrlPolicy.secure(text(json, "homepage")),
                tags = splitList(text(json, "tags"), MAX_TAGS),
                countryCode = text(json, "countrycode").uppercase(Locale.US),
                countryName = text(json, "country"),
                languages = splitList(text(json, "language"), MAX_TAGS),
                codec = text(json, "codec"),
                bitrateKbps = json.optInt("bitrate", 0),
                hls = json.optInt("hls", 0) == 1,
                lastCheckOk = json.optInt("lastcheckok", 1) == 1,
                clickCount = json.optInt("clickcount", 0),
                votes = json.optInt("votes", 0),
            )
        }

        /** Reads a station back from our own persistence format. */
        fun fromStoreJson(json: JSONObject): RadioStation? {
            val id = json.optString("id").trim()
            val name = json.optString("name").trim()
            val url = json.optString("url").trim()
            if (id.isEmpty() || name.isEmpty() || url.isEmpty()) return null
            return RadioStation(
                id = id,
                name = name,
                url = url,
                faviconUrl = json.optString("favicon").takeIf { it.isNotBlank() },
                homepage = json.optString("homepage").takeIf { it.isNotBlank() },
                tags = readArray(json.optJSONArray("tags")),
                countryCode = json.optString("cc"),
                countryName = json.optString("country"),
                languages = readArray(json.optJSONArray("langs")),
                codec = json.optString("codec"),
                bitrateKbps = json.optInt("bitrate", 0),
                hls = json.optBoolean("hls", false),
                lastCheckOk = json.optBoolean("ok", true),
                clickCount = json.optInt("clicks", 0),
                votes = json.optInt("votes", 0),
                manual = json.optBoolean("manual", false),
                description = json.optString("desc"),
            )
        }

        /** Builds a manual station; null when the URL is not a safe HTTPS URL. */
        fun manual(
            name: String,
            url: String,
            faviconUrl: String? = null,
            countryName: String = "",
            tags: List<String> = emptyList(),
            description: String = "",
        ): RadioStation? {
            val secure = RadioUrlPolicy.secure(url) ?: return null
            val label = name.trim().ifBlank { RadioUrlPolicy.safeHost(secure) ?: return null }
            return RadioStation(
                id = manualId(secure),
                name = label,
                url = secure,
                faviconUrl = RadioUrlPolicy.secure(faviconUrl),
                countryName = countryName.trim().ifBlank { "Custom station" },
                tags = tags.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_TAGS),
                lastCheckOk = true,
                manual = true,
                description = description.trim(),
            )
        }

        /** Stable id for a manually added station: depends only on its URL. */
        fun manualId(url: String): String = MANUAL_PREFIX + sha1(url.trim())

        fun decodeList(raw: String?): List<RadioStation> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                buildList {
                    for (index in 0 until array.length()) {
                        array.optJSONObject(index)?.let(::fromStoreJson)?.let(::add)
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun encodeList(stations: List<RadioStation>): String {
            val array = JSONArray()
            stations.forEach { array.put(it.toStoreJson()) }
            return array.toString()
        }

        internal fun sha1(text: String): String =
            MessageDigest.getInstance("SHA-1")
                .digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        /** A JSON string field, never the literal "null" JSONObject uses. */
        private fun text(json: JSONObject, key: String): String =
            json.optString(key).trim().takeUnless { it.equals("null", ignoreCase = true) }.orEmpty()

        /** Splits Radio Browser comma lists, dropping blanks and duplicates. */
        internal fun splitList(raw: String, limit: Int): List<String> =
            raw.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase(Locale.US) }
                .take(limit)

        private fun readArray(array: JSONArray?): List<String> {
            if (array == null) return emptyList()
            return buildList {
                for (index in 0 until array.length()) {
                    array.optString(index).trim().takeIf { it.isNotEmpty() }?.let(::add)
                }
            }
        }
    }
}
