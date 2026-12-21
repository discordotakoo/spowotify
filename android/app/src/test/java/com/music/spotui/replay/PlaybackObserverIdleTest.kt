/*
 * Spowotify - an open music player framework.
 * Copyright (C) 2026 Spowotify contributors. Portions are derived from the
 * upstream projects listed in NOTICE.md, whose authors retain their copyright.
 *
 * This file is part of Spowotify and is distributed under the terms of the
 * GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
 * the project root. Spowotify is not affiliated with, endorsed by, or
 * sponsored by any music streaming service.
 */
package com.music.spotui.replay

import android.app.Application
import android.os.Looper
import com.music.spotui.data.entity.SongsModel
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Verifies that [PlaybackObserver] plans no ticks while nothing plays and nothing is asked to
 * play, keeps ticking while a start is pending, and starts again on [PlaybackObserver.poke].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlaybackObserverIdleTest {

    private var audible = false
    private var asked = false
    private var stops = 0

    private val listener = object : PlaybackObserver.Listener {
        override fun onSample(song: SongsModel, positionMs: Long, durationMs: Long) {}
        override fun onStopped() { stops++ }
    }

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @After
    fun tearDown() {
        PlaybackObserver.resetForTest()
        PlaybackObserver.audible = { false }
        PlaybackObserver.askedToPlay = { false }
    }

    @Test
    fun theSamplerStopsWhilePausedAndAPokeStartsItAgain() {
        PlaybackObserver.resetForTest()
        PlaybackObserver.audible = { audible }
        PlaybackObserver.askedToPlay = { asked }
        PlaybackObserver.addListener(listener)

        audible = true
        asked = true
        PlaybackObserver.begin()
        advance(100)
        assertTrue(PlaybackObserver.isTicking)

        // Paused: the stop is reported once and no further tick is planned.
        audible = false
        asked = false
        advance(6_000)
        assertEquals(1, stops)
        assertFalse(PlaybackObserver.isTicking)
        advance(10 * 60_000L)
        assertFalse("no tick runs while paused", PlaybackObserver.isTicking)
        assertEquals(1, stops)

        // A change of the playing state pokes the sampler, which starts it again.
        audible = true
        asked = true
        PlaybackObserver.poke()
        advance(100)
        assertTrue(PlaybackObserver.isTicking)

        // A start that is still buffering keeps the sampler running, so the audio that follows
        // is sampled without another poke.
        audible = false
        advance(6_000)
        assertEquals(2, stops)
        assertTrue("a pending start keeps ticking", PlaybackObserver.isTicking)
        advance(11_000)
        assertTrue(PlaybackObserver.isTicking)
        audible = true
        advance(11_000)
        audible = false
        asked = false
        advance(6_000)
        assertEquals("the audio after the buffering was sampled", 3, stops)
        assertFalse(PlaybackObserver.isTicking)
    }
}
