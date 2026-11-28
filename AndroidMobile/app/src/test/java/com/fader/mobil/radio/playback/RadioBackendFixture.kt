package com.fader.mobil.radio.playback

import com.fader.mobil.radio.RadioStation
import com.fader.mobil.radio.playback.testutil.FakeRadioTransport
import com.fader.mobil.radio.playback.testutil.ManualScheduler

/** Shared deterministic fixture: fake transport + manual scheduler + backend. */
class RadioBackendFixture {

    val transport = FakeRadioTransport()
    val scheduler = ManualScheduler()
    val backend = RadioBackend(
        transport = transport,
        scheduler = scheduler,
        clock = { scheduler.currentTimeMs },
    )

    fun station(
        id: String = "uuid-1",
        name: String = "Station $id",
        url: String = "https://stream.example.com/$id",
        hls: Boolean = false,
        codec: String = "MP3",
        bitrate: Int = 128,
    ) = RadioStation(
        id = id,
        name = name,
        url = url,
        faviconUrl = "https://cdn.example.com/$id.png",
        homepage = "https://example.com/$id",
        tags = listOf("jazz", "smooth"),
        countryCode = "RO",
        countryName = "Romania",
        languages = listOf("romanian"),
        codec = codec,
        bitrateKbps = bitrate,
        hls = hls,
    )
}
