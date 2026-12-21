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
package com.music.spotui.orpheon

import android.app.Application
import android.os.Looper
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Verifies that the Orpheon track poll runs only while an extension is registered and music
 * plays or is starting, and starts again after [OrpheonRuntime.playbackChanged].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OrpheonPollIdleTest {

    private var playing = true

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @After
    fun tearDown() {
        OrpheonRuntime.enginesPresent = { false }
        advance(6_000)
    }

    @Test
    fun pollStopsWhilePausedAndStartsOnAPlaybackChange() {
        OrpheonRuntime.enginesPresent = { true }
        OrpheonRuntime.playingOrAsked = { playing }
        OrpheonRuntime.startPolling()
        assertTrue(OrpheonRuntime.isPolling)
        advance(12_000)
        assertTrue("the poll continues while playing", OrpheonRuntime.isPolling)

        // Paused: the next poll is the last one.
        playing = false
        advance(6_000)
        assertFalse(OrpheonRuntime.isPolling)
        advance(10 * 60_000L)
        assertFalse("no poll runs while paused", OrpheonRuntime.isPolling)
        // A playback change while still paused does not start it.
        OrpheonRuntime.playbackChanged()
        assertFalse(OrpheonRuntime.isPolling)

        // Resumed: the playing state change starts the poll again.
        playing = true
        OrpheonRuntime.playbackChanged()
        assertTrue(OrpheonRuntime.isPolling)
        advance(12_000)
        assertTrue(OrpheonRuntime.isPolling)
    }
}
