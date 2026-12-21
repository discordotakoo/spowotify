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
package com.music.spotui.connect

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
 * Verifies that the Connect sample loop stops once nothing has played for a few seconds after
 * the last change, instead of checking every 5 s while paused, and that
 * [ConnectManager.wakeSamples] starts it again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConnectSampleStopTest {

    @After
    fun tearDown() {
        ConnectManager.connectReady = { false }
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }

    /** Moves the test clock, which the loop reads through SystemClock, past the change window. */
    private fun passChangeWindow() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))

    @Test
    fun theLoopStopsWhileNothingPlaysAndAWakeStartsItAgain() {
        ConnectManager.connectReady = { true }
        ConnectManager.wakeSamples()
        assertTrue(ConnectManager.isSampling)

        // Nothing plays: after the change window the loop cancels itself at its next sample.
        Thread.sleep(1_500)
        assertTrue("the loop keeps sampling inside the change window", ConnectManager.isSampling)
        passChangeWindow()
        assertTrue("the loop stops", waitUntil(3_000) { !ConnectManager.isSampling })
        // Longer than one sample interval (1 s), so a sample that restarted the loop would show.
        Thread.sleep(1_200)
        assertFalse("it stays stopped", ConnectManager.isSampling)

        // A change of the shared playing state starts it again.
        ConnectManager.wakeSamples()
        assertTrue(ConnectManager.isSampling)
        passChangeWindow()
        assertTrue(waitUntil(3_000) { !ConnectManager.isSampling })
    }
}
