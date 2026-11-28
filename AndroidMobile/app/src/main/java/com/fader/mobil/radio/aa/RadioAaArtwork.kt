package com.fader.mobil.radio.aa

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.fader.mobil.radio.RadioArtworkCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Decodes an already-cached radio logo for the car session (background thread). */
object RadioAaArtwork {

    private const val MAX_SOURCE_DIMENSION = 4096

    suspend fun decode(context: Context, artworkUrl: String, targetPx: Int = 512): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val directory = RadioArtworkCache.defaultDirectory(context.cacheDir)
                val file = RadioArtworkCache(directory).artworkFor(artworkUrl)
                    ?: return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                val width = bounds.outWidth
                val height = bounds.outHeight
                if (width <= 0 || height <= 0) return@runCatching null
                if (width > MAX_SOURCE_DIMENSION || height > MAX_SOURCE_DIMENSION) return@runCatching null
                var sample = 1
                while (maxOf(width, height) / sample > targetPx) sample *= 2
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    },
                )
            }.getOrNull()
        }
}
