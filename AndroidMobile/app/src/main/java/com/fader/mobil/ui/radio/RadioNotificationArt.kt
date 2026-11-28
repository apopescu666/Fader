package com.fader.mobil.ui.radio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.fader.mobil.radio.RadioStation

/**
 * Artwork for the phone notification / lock screen. Uses the station logo when
 * it is already in the radio memory cache; otherwise draws the same calm
 * placeholder as the radio player (dark panel + speaker), never a music cover.
 */
object RadioNotificationArt {

    const val TARGET_PX = 512

    private var fallbackKey: String? = null
    private var fallbackBitmap: Bitmap? = null

    fun cached(station: RadioStation?): Bitmap? =
        RadioImages.cached(station?.faviconUrl, TARGET_PX)
            ?: com.fader.mobil.radio.RadioDirectory.logoResolver.cachedUrl(station)
                ?.let { RadioImages.cached(it, TARGET_PX) }

    @Synchronized
    fun fallback(context: Context, station: RadioStation?): Bitmap {
        val key = station?.id ?: "radio"
        fallbackBitmap?.let { if (fallbackKey == key) return it }
        val bitmap = BitmapFactory.decodeResource(
            context.resources,
            com.fader.mobil.R.drawable.radio_station_fallback,
        ) ?: Bitmap.createBitmap(TARGET_PX, TARGET_PX, Bitmap.Config.ARGB_8888)
        fallbackKey = key
        fallbackBitmap = bitmap
        return bitmap
    }
}
