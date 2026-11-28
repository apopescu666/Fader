package com.fader.mobil.radio

import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException

/**
 * Radio station logos on disk, isolated from every music/NAS artwork path.
 *
 * The fetch uses the radio HTTP client only (no credentials), accepts HTTPS
 * URLs and image content types, refuses oversized bodies and a redirect that
 * would downgrade to cleartext. Files are served to the car/notification by a
 * dedicated provider in a later phase; this cache never exposes NAS content.
 */
class RadioArtworkCache(
    private val directory: File,
    private val http: RadioHttp = OkHttpRadioHttp(),
    private val maxBytes: Int = MAX_BYTES,
    private val maxFiles: Int = MAX_FILES,
    /** Production policy is HTTPS-only; tests inject an identity policy for loopback. */
    private val secureUrl: (String?) -> String? = RadioUrlPolicy::secure,
) {

    /** Downloads and caches the logo; null when the URL is unsafe or unusable. */
    suspend fun artworkFor(rawUrl: String?): File? {
        val url = secureUrl(rawUrl) ?: return null
        val target = File(directory, sha1(url) + ".img")
        if (target.isFile && target.length() > 0) return target

        val response = try {
            http.get(
                url,
                mapOf(
                    "User-Agent" to OkHttpRadioHttp.USER_AGENT,
                    "Accept" to "image/*",
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RadioHttpException) {
            return null
        }
        if (response.code !in 200..299) return null
        if (RadioUrlPolicy.isDowngrade(url, response.finalUrl)) return null
        val type = response.contentType?.lowercase(Locale.US).orEmpty()
        if (!type.startsWith("image/")) return null
        if (response.body.isEmpty() || response.body.size > maxBytes) return null

        val tmp = File(directory, target.name + ".tmp")
        val written = runCatching {
            directory.mkdirs()
            tmp.writeBytes(response.body)
            if (!tmp.renameTo(target)) {
                tmp.delete()
                false
            } else {
                true
            }
        }.getOrDefault(false)
        if (!written) return null
        trim()
        return target
    }

    /** File already on disk for this URL, without touching the network. */
    fun cachedFile(rawUrl: String?): File? {
        val url = secureUrl(rawUrl) ?: return null
        val file = File(directory, sha1(url) + ".img")
        return file.takeIf { it.isFile && it.length() > 0 }
    }

    fun trim() {
        val files = directory.listFiles()?.filter { it.isFile } ?: return
        if (files.size <= maxFiles) return
        files.sortedBy { it.lastModified() }
            .take(files.size - maxFiles)
            .forEach { it.delete() }
    }

    fun clear() {
        directory.listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val MAX_BYTES = 1_500_000
        const val MAX_FILES = 200

        fun defaultDirectory(cacheDir: File): File = File(cacheDir, "radio-art")

        private fun sha1(text: String): String =
            java.security.MessageDigest.getInstance("SHA-1")
                .digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
    }
}
