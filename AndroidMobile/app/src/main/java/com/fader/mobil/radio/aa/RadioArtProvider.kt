package com.fader.mobil.radio.aa

import android.content.ContentProvider
import android.content.ContentValues
import android.graphics.BitmapFactory
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.fader.mobil.radio.RadioArtworkCache
import com.fader.mobil.radio.RadioUrlPolicy
import java.io.File
import java.io.FileNotFoundException

/**
 * Exposes only cached Radio logos to Android Auto.
 *
 * - HTTPS-only, bounded image fetch on cache miss (no cookies/NAS headers);
 * - only HTTPS URLs pass [RadioUrlPolicy];
 * - the resolved file must live under cacheDir/radio-art (no traversal);
 * - no NAS credentials, no music covers, no arbitrary files.
 */
class RadioArtProvider : ContentProvider() {

    private val artworkLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = context ?: throw FileNotFoundException()
        if (uri.pathSegments.firstOrNull() == FALLBACK_KEY) {
            return openFallback(context)
        }
        val key = uri.lastPathSegment ?: throw FileNotFoundException()
        val artworkUrl = RadioAaIds.decode(key)
        if (!RadioUrlPolicy.isSecure(artworkUrl)) throw FileNotFoundException()

        val directory = RadioArtworkCache.defaultDirectory(context.cacheDir)
        val cache = RadioArtworkCache(directory)
        // Android Auto opens this content URI directly (it does not call our
        // session BitmapLoader for browse/search rows). Like Replaio's
        // ArtworkContentProvider, fetch and cache the logo on demand instead of
        // returning FileNotFound and leaving a blank row.
        val lock = artworkLocks.getOrPut(artworkUrl) { Any() }
        val file = synchronized(lock) {
            cache.cachedFile(artworkUrl) ?: runCatching {
                kotlinx.coroutines.runBlocking { cache.artworkFor(artworkUrl) }
            }.getOrNull()
        } ?: return openFallback(context)
        val root = directory.canonicalFile
        if (!file.canonicalFile.path.startsWith(root.path + File.separator)) {
            return openFallback(context)
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    @Synchronized
    private fun openFallback(context: android.content.Context): ParcelFileDescriptor {
        // ParcelFileDescriptor needs a real file; write the drawable atomically.
        val fallback = File(context.cacheDir, "radio-fallback.png")
        if (!fallback.isFile || fallback.length() == 0L) {
            val bitmap = BitmapFactory.decodeResource(
                context.resources,
                com.fader.mobil.R.drawable.radio_station_fallback,
            ) ?: throw FileNotFoundException()
            val tmp = File(context.cacheDir, "radio-fallback.png.tmp")
            tmp.outputStream().use { output ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output)
            }
            bitmap.recycle()
            if (!tmp.renameTo(fallback)) tmp.delete()
        }
        if (!fallback.isFile || fallback.length() == 0L) {
            throw FileNotFoundException()
        }
        return ParcelFileDescriptor.open(fallback, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String {
        return if (uri.pathSegments.firstOrNull() == FALLBACK_KEY) {
            "image/png"
        } else {
            "image/*"
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        const val AUTHORITY = "com.fader.mobil.radioart"
        const val FALLBACK_KEY = "fallback"

        fun fallbackUri(stationId: String = FALLBACK_KEY): Uri =
            Uri.parse("content://$AUTHORITY/$FALLBACK_KEY/${Uri.encode(stationId)}")

        fun uriFor(artworkUrl: String): Uri =
            Uri.parse("content://$AUTHORITY/${RadioAaIds.encode(artworkUrl)}")

        fun urlOf(uri: Uri?): String? {
            val decoded = RadioAaIds.decode(uri?.lastPathSegment)
            return decoded.takeIf { RadioUrlPolicy.isSecure(it) }
        }
    }
}
