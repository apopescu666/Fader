package com.fader.mobil.radio

import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Generic fallback for stations whose Radio Browser favicon is missing or
 * unusable. It reads the station's own homepage and looks for the icons that
 * sites already publish (apple-touch-icon, icon, og:image). No cookies, no NAS
 * credentials, HTTPS-only, bounded body, one attempt per station.
 */
class RadioLogoResolver(
    private val http: RadioHttp = OkHttpRadioHttp(),
    private val secureUrl: (String?) -> String? = RadioUrlPolicy::secure,
) {

    private val resolved = ConcurrentHashMap<String, String>()

    // Never let a long station list open dozens of homepage requests at once.
    private val gate = Semaphore(2)

    fun cachedUrl(station: RadioStation?): String? =
        resolved[station?.id]?.takeIf { it.isNotBlank() }

    suspend fun resolve(station: RadioStation?): String? {
        val key = station?.id ?: return null
        if (resolved.containsKey(key)) return cachedUrl(station)
        return gate.withPermit {
            if (resolved.containsKey(key)) return@withPermit cachedUrl(station)
            val page = homepage(station) ?: run {
                resolved[key] = NONE
                return@withPermit null
            }
            val html = fetch(page) ?: run {
                resolved[key] = NONE
                return@withPermit null
            }
            val base = html.second
            val candidate = iconCandidates(html.first, base)
                .firstOrNull { url ->
                    secureUrl(url) != null && !isUnsupported(url)
                }
            resolved[key] = candidate ?: NONE
            candidate
        }
    }

    private fun homepage(station: RadioStation): String? {
        // Directory homepages are frequently still non-TLS even when the site
        // is HTTPS-only; try the secure form of the same address first.
        val raw = station.homepage?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            val prefix = HTTP_SCHEME + "//"
            val upgraded = if (raw.startsWith(prefix, ignoreCase = true)) {
                "https://" + raw.substring(prefix.length)
            } else {
                raw
            }
            secureUrl(upgraded)?.let { return it }
        }
        val stream = secureUrl(station.url) ?: return null
        return runCatching {
            val uri = URI(stream)
            URI(uri.scheme, null, uri.host, -1, "/", null, null).toString()
        }.getOrNull()?.takeIf { secureUrl(it) != null }
    }

    private suspend fun fetch(url: String): Pair<String, String>? {
        val response = runCatching {
            http.get(
                url,
                mapOf(
                    "User-Agent" to OkHttpRadioHttp.USER_AGENT,
                    "Accept" to "text/html,application/xhtml+xml",
                ),
            )
        }.getOrNull() ?: return null
        if (response.code !in 200..299) return null
        if (RadioUrlPolicy.isDowngrade(url, response.finalUrl)) return null
        if (response.body.isEmpty() || response.body.size > MAX_HTML_BYTES) return null
        val type = response.contentType?.lowercase(Locale.US).orEmpty()
        if (!type.startsWith("text/html") && !type.startsWith("application/xhtml")) return null
        val text = runCatching { String(response.body, Charsets.UTF_8) }.getOrNull() ?: return null
        return text to response.finalUrl
    }

    companion object {
        private const val NONE = ""
        private const val HTTP_SCHEME = "http:"
        // Some legitimate station homepages are large (Kiss FM is ~670 KB);
        // keep the body bounded but useful.
        private const val MAX_HTML_BYTES = 1024 * 1024
        private const val MAX_CANDIDATES = 12

        private val LINK = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
        private val META = Regex("<meta\\b[^>]*>", RegexOption.IGNORE_CASE)
        private val ATTR = Regex(
            "([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')",
        )

        /** Absolute HTTPS candidates, best first; `.ico`/`.svg` are skipped. */
        fun iconCandidates(html: String, baseUrl: String): List<String> {
            val apple = mutableListOf<String>()
            val icons = mutableListOf<String>()
            val social = mutableListOf<String>()

            LINK.findAll(html).forEach { match ->
                val attrs = attributes(match.value)
                val rel = attrs["rel"].orEmpty().lowercase(Locale.US)
                val href = attrs["href"].orEmpty().trim()
                if (href.isEmpty()) return@forEach
                val absolute = absolute(baseUrl, href) ?: return@forEach
                when {
                    rel.contains("apple-touch-icon") -> apple += absolute
                    rel.split(' ').any { it == "icon" || it == "shortcut" } -> icons += absolute
                }
            }
            META.findAll(html).forEach { match ->
                val attrs = attributes(match.value)
                val property = (attrs["property"] ?: attrs["name"]).orEmpty().lowercase(Locale.US)
                val content = attrs["content"].orEmpty().trim()
                if (property == "og:image" || property == "twitter:image") {
                    absolute(baseUrl, content)?.let { social += it }
                }
            }
            return (apple + icons + social)
                .mapNotNull(::stripQuery)
                .filter { it.isNotBlank() }
                .distinct()
                .take(MAX_CANDIDATES)
        }

        private fun attributes(tag: String): Map<String, String> =
            ATTR.findAll(tag).associate { match ->
                val name = match.groupValues[1].lowercase(Locale.US)
                val value = match.groupValues[2].ifBlank { match.groupValues[3] }
                name to value
            }

        private fun absolute(baseUrl: String, value: String): String? {
            if (value.isBlank()) return null
            return runCatching { URI(baseUrl).resolve(value).toString() }
                .getOrNull()
                ?.takeIf { it.startsWith("https://", ignoreCase = true) }
                ?.takeIf { !isUnsupported(it) }
        }

        private fun stripQuery(url: String): String = url.substringBefore('?')

        private fun isUnsupported(url: String): Boolean {
            val path = url.substringBefore('?').lowercase(Locale.US)
            return path.endsWith(".ico") || path.endsWith(".svg")
        }
    }
}
