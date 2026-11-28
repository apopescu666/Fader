package com.fader.mobil.radio

import java.net.URI
import java.util.Locale

/**
 * HTTPS-only gate for anything that comes from station data or the directory.
 *
 * Kept deliberately small and dependency-free: it is the single place that
 * decides whether a URL is safe to hand to the radio network stack. NAS URLs
 * never pass through here and this class knows nothing about credentials.
 */
object RadioUrlPolicy {

    private const val MAX_URL_LENGTH = 2048

    /** True only for an absolute `https://` URL with a host and no user info. */
    fun isSecure(raw: String?): Boolean {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.length > MAX_URL_LENGTH) return false
        if (text.any { it.isWhitespace() }) return false
        val uri = runCatching { URI(text) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.host.isNullOrBlank()) return false
        if (uri.userInfo != null) return false
        if (uri.port != -1 && uri.port !in 1..65535) return false
        return true
    }

    /** The trimmed URL when it is secure, otherwise null. */
    fun secure(raw: String?): String? {
        val text = raw?.trim() ?: return null
        return if (isSecure(text)) text else null
    }

    /**
     * True when [resolved] turned a secure URL into cleartext. Used after every
     * redirect-capable request (directory, artwork) as a defence in depth: the
     * HTTP client already refuses to follow an SSL downgrade.
     */
    fun isDowngrade(original: String, resolved: String): Boolean {
        val from = runCatching { URI(original.trim()) }.getOrNull() ?: return false
        val to = runCatching { URI(resolved.trim()) }.getOrNull() ?: return false
        return from.scheme.equals("https", ignoreCase = true) &&
            to.scheme.equals("http", ignoreCase = true)
    }

    /** Host only, for logs and fallback labels. Never includes query or path. */
    fun safeHost(raw: String): String? =
        runCatching { URI(raw.trim()).host?.lowercase(Locale.US) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
}
