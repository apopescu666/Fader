package com.fader.mobil.ui.radio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.fader.mobil.radio.RadioDirectory
import com.fader.mobil.ui.theme.Accent
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Radio artwork decoding and memory caching, completely separate from the
 * music artwork pipeline.
 *
 * The bytes always come from [com.fader.mobil.radio.RadioArtworkCache]
 * (HTTPS-only, unauthenticated, bounded); this object only decodes with
 * downsampling, enforces a hard dimension limit and keeps a bounded memory
 * cache. Duplicate concurrent requests for the same key share one mutex.
 */
object RadioImages {

    private const val MAX_MEMORY_BYTES = 12 * 1024 * 1024
    private const val MAX_SOURCE_DIMENSION = 4096
    private const val MAX_DECODE_DIMENSION = 1024

    private val memory = object : LruCache<String, Bitmap>(MAX_MEMORY_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    private val colors = LruCache<String, Color>(256)

    private val locks = ConcurrentHashMap<String, Mutex>()

    fun cached(key: String): Bitmap? = memory.get(key)

    /** Memory lookup for the notification without starting a decode. */
    /** Existing favicon first, then the station homepage fallback. */
    suspend fun load(context: Context, station: com.fader.mobil.radio.RadioStation?, targetPx: Int): Bitmap? {
        load(context, station?.faviconUrl, targetPx)?.let { return it }
        val resolved = com.fader.mobil.radio.RadioDirectory.logoResolver.resolve(station) ?: return null
        return load(context, resolved, targetPx)
    }

    fun cached(url: String?, targetPx: Int): Bitmap? {
        val secure = url?.takeIf { it.isNotBlank() } ?: return null
        val target = targetPx.coerceIn(32, MAX_DECODE_DIMENSION)
        return memory.get("$secure#$target")
    }

    /** Loads and downsamples the image; null on any failure (never throws). */
    suspend fun load(context: Context, url: String?, targetPx: Int): Bitmap? {
        val secure = url?.takeIf { it.isNotBlank() } ?: return null
        val target = targetPx.coerceIn(32, MAX_DECODE_DIMENSION)
        val key = "$secure#$target"
        memory.get(key)?.let { return it }
        val mutex = locks.getOrPut(key) { Mutex() }
        return mutex.withLock {
            memory.get(key)?.let { return@withLock it }
            val bitmap = decode(context.applicationContext, secure, target) ?: return@withLock null
            memory.put(key, bitmap)
            bitmap
        }
    }

    private suspend fun decode(context: Context, url: String, targetPx: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val file = RadioDirectory.artworkCache(context).artworkFor(url) ?: return@runCatching null
                if (!hasKnownImageHeader(file)) return@runCatching null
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

    /** Cheap magic-byte gate before handing bytes to BitmapFactory. */
    private fun hasKnownImageHeader(file: File): Boolean = runCatching {
        val head = ByteArray(12)
        val read = file.inputStream().use { it.read(head) }
        if (read < 4) return@runCatching false
        val png = head[0] == 0x89.toByte() && head[1] == 0x50.toByte() &&
            head[2] == 0x4E.toByte() && head[3] == 0x47.toByte()
        val jpeg = head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() &&
            head[2] == 0xFF.toByte()
        val gif = head[0] == 0x47.toByte() && head[1] == 0x49.toByte() &&
            head[2] == 0x46.toByte()
        val webp = read >= 12 &&
            head[0] == 0x52.toByte() && head[1] == 0x49.toByte() &&
            head[2] == 0x46.toByte() && head[3] == 0x46.toByte() &&
            head[8] == 0x57.toByte() && head[9] == 0x45.toByte() &&
            head[10] == 0x42.toByte() && head[11] == 0x50.toByte()
        png || jpeg || gif || webp
    }.getOrDefault(false)

    /** Average, darkened colour of the artwork, for the player background. */
    suspend fun dominantColor(key: String, bitmap: Bitmap): Color {
        colors.get(key)?.let { return it }
        val color = withContext(Dispatchers.Default) { averageColor(bitmap) }
        colors.put(key, color)
        return color
    }

    private fun averageColor(bitmap: Bitmap): Color {
        var red = 0.0
        var green = 0.0
        var blue = 0.0
        var samples = 0
        val stepX = maxOf(1, bitmap.width / 24)
        val stepY = maxOf(1, bitmap.height / 24)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                val luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0
                if (luminance in 0.05..0.95) {
                    red += r
                    green += g
                    blue += b
                    samples++
                }
                x += stepX
            }
            y += stepY
        }
        if (samples == 0) return Accent
        return Color(
            (red / samples / 255.0).toFloat().coerceIn(0f, 1f),
            (green / samples / 255.0).toFloat().coerceIn(0f, 1f),
            (blue / samples / 255.0).toFloat().coerceIn(0f, 1f),
        )
    }
}

@Composable
fun rememberRadioBitmap(
    station: com.fader.mobil.radio.RadioStation?,
    targetPx: Int = 256,
): Bitmap? {
    val context = LocalContext.current
    var bitmap by remember(station?.id, station?.faviconUrl, station?.homepage, targetPx) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(station?.id, station?.faviconUrl, station?.homepage, targetPx) {
        bitmap = if (station == null) null else RadioImages.load(context, station, targetPx)
    }
    return bitmap
}

@Composable
fun rememberRadioBitmap(url: String?, targetPx: Int = 256): Bitmap? {
    val context = LocalContext.current
    var bitmap by remember(url, targetPx) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url, targetPx) {
        bitmap = if (url.isNullOrBlank()) null else RadioImages.load(context, url, targetPx)
    }
    return bitmap
}

/**
 * Keeps the previous colour while the next logo is still loading, so switching
 * stations never flashes the default accent. The player animates from the old
 * colour to the new one.
 */
@Composable
fun rememberRadioAccent(url: String?, bitmap: Bitmap?): Color {
    var color by remember { mutableStateOf(Accent) }
    LaunchedEffect(url, bitmap) {
        color = when {
            url.isNullOrBlank() -> Accent
            bitmap == null -> color
            else -> RadioImages.dominantColor(url, bitmap)
        }
    }
    return color
}

/**
 * Darkens very bright logos so white text and controls stay readable on the
 * gradient. Pure function so the contrast rule is unit-tested.
 */
fun backgroundAccent(color: Color): Color {
    val luminance = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
    if (luminance <= MAX_ACCENT_LUMINANCE) return color
    val scale = MAX_ACCENT_LUMINANCE / luminance
    return Color(
        red = color.red * scale,
        green = color.green * scale,
        blue = color.blue * scale,
        alpha = 1f,
    )
}

private const val MAX_ACCENT_LUMINANCE = 0.42f
