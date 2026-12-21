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
package com.music.spotui.lyrics

import android.app.Application
import android.os.Looper
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.function.BooleanSupplier

/**
 * The rule that decides whether the web player idle check in [SpicyIdle] runs again in 2 s. It
 * stops only when nothing plays, no page is open and nothing asks for one; the playback service
 * starts it again when the play state or the track changes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SpicyIdleCheckTest {

    @Test
    fun checkStopsOnlyWhenNothingPlaysAndNoPageIsOpenOrAskedFor() {
        assertFalse("paused, no page, no demand", SpicyIdle.keepChecking(false, false, false))
        assertTrue("playing", SpicyIdle.keepChecking(true, false, false))
        assertTrue("a page is open, so it can be closed once idle", SpicyIdle.keepChecking(false, true, false))
        assertTrue("a page is asked for, so it can be opened", SpicyIdle.keepChecking(false, false, true))
        assertTrue(SpicyIdle.keepChecking(true, true, true))
    }

    private fun ticking(): Boolean = SpicyIdle::class.java.getDeclaredField("ticking").run { isAccessible = true; getBoolean(null) }

    /** With nothing playing and no page, the check runs once and is not scheduled again until playback changes. */
    @Test
    fun idleCheckStopsAndPlaybackChangeRunsItAgain() {
        val main = shadowOf(Looper.getMainLooper())
        SpicyIdle.attach()
        main.idleFor(Duration.ofMillis(2_600))
        assertFalse("the check stopped after one run", ticking())

        SpicyIdle.playbackChanged()
        assertTrue("a play state change schedules it", ticking())
        main.idleFor(Duration.ofMillis(100))
        assertFalse("and it stops again while nothing plays", ticking())
    }

    /**
     * F2: a start the listener asked for (the play state set, or the stream still being resolved)
     * keeps the check running before the player itself plays, and the check stops once paused.
     */
    @Test
    fun requestedStartKeepsTheCheckRunningUntilPaused() {
        val main = shadowOf(Looper.getMainLooper())
        val original = SpicyIdle.startRequested
        var requested = true
        SpicyIdle.startRequested = BooleanSupplier { requested }
        try {
            SpicyIdle.attach()
            SpicyIdle.foreground(false)
            main.idleFor(Duration.ofMillis(600))
            assertTrue("a requested start counts as playing", ticking())
            main.idleFor(Duration.ofMillis(4_100))
            assertTrue("the check keeps running while the stream is resolved", ticking())

            requested = false
            main.idleFor(Duration.ofMillis(2_100))
            assertFalse("paused, so the check stops", ticking())
        } finally {
            SpicyIdle.startRequested = original
        }
    }
}
