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

package com.music.spotui.di

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mozilla.geckoview.MediaSession
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Astra review M55: the web player's delayed resume seek belongs to the request that scheduled
 * it. A newer request on the same page media session drops it, and a late position report from
 * the earlier track does not confirm the newer request's target.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WebResumeSeekTest {

    private val trackA = "0000000000000000000000"
    private val trackB = "1111111111111111111111"
    private val seeks = ArrayList<Double>()
    private val session = object : MediaSession(null, 1) {
        override fun seekTo(time: Double, fast: Boolean) {
            seeks += time
        }

        override fun play() = Unit
    }

    @Before
    fun setUp() {
        advance(10_000)
        set("activeGeckoMediaSession", session)
        set("playbackRequestedState", true)
        set("lastRequestedKind", "track")
    }

    @After
    fun tearDown() {
        set("pendingResumeSeekArmed", false)
        set("pendingResumePositionMs", 0L)
        set("resumeStartedAt", 0L)
        set("resumeSeekRunnable", null)
        set("activeGeckoMediaSession", null)
        set("playbackRequestedState", false)
        set("lastRequestedKind", null)
        set("lastRequestedTrack", null)
        set("currentItemIdState", "")
        advance(2_000)
    }

    @Test
    fun seekScheduledForTheEarlierRequestIsDroppedAndTheNewTargetApplies() {
        request(trackA, positionMs = 90_000L)
        set("currentItemIdState", trackA)
        call("dispatchPendingResumeSeek")

        // B replaces A at 30 s on the same media session before the 900 ms delay ends.
        request(trackB, positionMs = 30_000L)
        advance(1_000)

        assertTrue("no seek from A's request", seeks.isEmpty())
        assertTrue(get("pendingResumeSeekArmed") as Boolean)
        assertEquals(30_000L, get("pendingResumePositionMs"))

        // Once the page shows B, B's own seek is scheduled and applies its position.
        set("currentItemIdState", trackB)
        call("dispatchPendingResumeSeek")
        advance(1_000)
        assertEquals(listOf(30.0), seeks)
    }

    @Test
    fun lateClockReportFromTheEarlierTrackDoesNotConfirmTheNewTarget() {
        request(trackB, positionMs = 30_000L)
        set("currentItemIdState", trackA)

        confirm(30_400L)
        assertTrue("A's clock leaves B's target armed", get("pendingResumeSeekArmed") as Boolean)

        set("currentItemIdState", trackB)
        confirm(30_400L)
        assertFalse(get("pendingResumeSeekArmed") as Boolean)
    }

    /** Arms a start position the way a new request does in [SpotifyWebPlayer.playFrom]. */
    private fun request(track: String, positionMs: Long) {
        set("lastRequestedTrack", track)
        set("pendingResumePositionMs", positionMs)
        set("pendingResumeSeekArmed", true)
        set("resumeStartedAt", SystemClock.elapsedRealtime() - 3_000L)
    }

    private fun confirm(positionMs: Long) {
        SpotifyWebPlayer::class.java
            .getDeclaredMethod("confirmResumeSeek", MediaSession::class.java, Long::class.javaPrimitiveType)
            .apply { isAccessible = true }
            .invoke(SpotifyWebPlayer, session, positionMs)
    }

    private fun call(name: String) {
        SpotifyWebPlayer::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(SpotifyWebPlayer)
    }

    private fun field(name: String) =
        SpotifyWebPlayer::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun set(name: String, value: Any?) = field(name).set(null, value)
    private fun get(name: String): Any? = field(name).get(null)
    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
}
