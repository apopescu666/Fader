package com.fader.mobil.core

import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.fader.mobil.engine.MixerEngine
import com.fader.mobil.testutil.FinalFields
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Focus handover assumptions around exclusive ownership.
 *
 * The engine keeps its existing focus behaviour. When Radio starts, its
 * transport requests focus, which makes the platform deliver AUDIOFOCUS_LOSS
 * to the (already paused) music engine; that clears the engine's
 * "resume after transient loss" flag. These tests pin the engine side of that
 * chain deterministically. Real focus delivery is a device test (P7).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FocusOwnershipTest {

    private lateinit var context: Context
    private lateinit var engine: MixerEngine

    private val engineRefField = EngineBackend::class.java
        .getDeclaredField("engineRef").apply { isAccessible = true }
    private val journalField = EngineBackend::class.java
        .getDeclaredField("journal").apply { isAccessible = true }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        EngineBackend.init(context)
        FinalFields.set(EngineBackend, engineRefField, null)
        EngineBackend.engine()
        EngineBackend.stop()
        EngineBackend.transferPlaybackOwnership(PlaybackOwner.MUSIC)
        engine = EngineBackend.engine()!!
    }

    @After
    fun tearDown() {
        runCatching { EngineBackend.stop() }
        runCatching { EngineBackend.transferPlaybackOwnership(PlaybackOwner.MUSIC) }
        runCatching { FinalFields.set(EngineBackend, engineRefField, null) }
        runCatching { FinalFields.set(EngineBackend, journalField, java.util.ArrayDeque<String>()) }
    }

    @Test
    fun lossAfterTransientPauseClearsTheResumeFlag() {
        engine.play()
        assertTrue(engine.snapshot().playing)

        // Phone call: transient loss, the engine remembers to resume.
        engine.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(engine.snapshot().playing)

        // Radio takes ownership and its transport requests focus: the platform
        // delivers a permanent loss to the paused engine.
        EngineBackend.transferPlaybackOwnership(PlaybackOwner.RADIO)
        engine.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)

        // Call ends; the delayed gain must not resurrect music under radio.
        engine.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse(engine.snapshot().playing)
    }

    @Test
    fun explicitPauseIsNotUndoneByAFocusGain() {
        engine.play()
        engine.pause()
        engine.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)

        engine.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertFalse(engine.snapshot().playing)
    }
}
