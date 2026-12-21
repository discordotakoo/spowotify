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
import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Checks the restored playback point and the held start target of a request: the stored point
 * goes only to the request it names; once a route takes it, every route that starts the same
 * request before one of them plays (a fallback after a failed attempt) gets the same position;
 * a seek made meanwhile replaces it; it ends when a route plays, when another request starts,
 * or on repeat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RestorePointTest {

    private val prefs: SharedPreferences =
        RuntimeEnvironment.getApplication().getSharedPreferences("restore-point-test", Context.MODE_PRIVATE)

    @Before
    fun clean() {
        prefs.edit().clear().commit()
    }

    @Test
    fun takenPositionIsHeldForEveryRouteUntilOneStarts() {
        val point = RestorePoint()
        point.set(prefs, "spotify:track:a", 92_800L)

        assertEquals(92_800L, point.take(prefs, "spotify:track:a", current = true))
        // The stored point is used up, in memory and in the preferences.
        assertNull(point.query)
        assertEquals(0L, point.positionMs)
        assertEquals(0L, prefs.getLong(RestorePoint.POSITION_KEY, -1L))
        // A fallback route for the same start (Direct failed before its player existed) gets it.
        assertEquals(92_800L, point.take(prefs, "spotify:track:a", current = true))
        // Once a route plays, a later start of the same song begins at 0.
        point.clearStart("spotify:track:a")
        assertEquals(0L, point.take(prefs, "spotify:track:a", current = true))
    }

    @Test
    fun rawTargetIsKeptWithoutClamping() {
        // A restore before the duration is known keeps its full value for the route that
        // prepares the player later (it was reduced to 0 when clamped to an unknown length).
        val point = RestorePoint()
        point.set(prefs, "spotify:track:a", 42_000L)
        assertEquals(42_000L, point.take(prefs, "spotify:track:a", current = true))
        assertEquals(42_000L, point.startTarget("spotify:track:a"))
    }

    @Test
    fun seekDuringTheStartReplacesTheTarget() {
        val point = RestorePoint()
        point.set(prefs, "spotify:track:a", 92_800L)
        assertEquals(92_800L, point.take(prefs, "spotify:track:a", current = true))
        point.holdStart("spotify:track:a", 30_000L)
        assertEquals(30_000L, point.take(prefs, "spotify:track:a", current = true))
        // A seek to the beginning ends the target.
        point.holdStart("spotify:track:a", 0L)
        assertEquals(0L, point.take(prefs, "spotify:track:a", current = true))
    }

    @Test
    fun seekBeforeAnyRouteTookTheStoredPointWins() {
        val point = RestorePoint()
        point.set(prefs, "spotify:track:a", 92_800L)
        point.holdStart("spotify:track:a", 15_000L)
        assertEquals(15_000L, point.take(prefs, "spotify:track:a", current = true))
        assertEquals(0L, prefs.getLong(RestorePoint.POSITION_KEY, -1L))
    }

    @Test
    fun newerRestorePointEndsAnOlderTarget() {
        val point = RestorePoint()
        point.holdStart("spotify:track:a", 15_000L)
        // A recovery after a failure stores the position the player had reached.
        point.set(prefs, "spotify:track:a", 61_000L)
        assertEquals(61_000L, point.take(prefs, "spotify:track:a", current = true))
    }

    @Test
    fun repeatDiscardsThePointAndTheTarget() {
        val point = RestorePoint()
        point.set(prefs, "spotify:track:a", 92_800L)
        assertEquals(92_800L, point.take(prefs, "spotify:track:a", current = true))
        point.discard(prefs, "spotify:track:a")
        assertEquals(0L, point.take(prefs, "spotify:track:a", current = true))

        point.set(prefs, "spotify:track:a", 50_000L)
        point.discard(prefs, "spotify:track:a")
        assertNull(point.query)
        assertEquals(0L, point.take(prefs, "spotify:track:a", current = true))
    }

    @Test
    fun anotherRequestDoesNotUseOrConsumeThePosition() {
        val point = RestorePoint()
        point.set(prefs, "spotify:track:a", 92_800L)
        assertEquals(0L, point.take(prefs, "spotify:track:b", current = true))
        // A request that is no longer current does not consume it either.
        assertEquals(0L, point.take(prefs, "spotify:track:a", current = false))
        assertEquals(92_800L, point.take(prefs, "spotify:track:a", current = true))
        // The held target is never handed to a request that is no longer current.
        assertEquals(0L, point.take(prefs, "spotify:track:a", current = false))
    }

    @Test
    fun startingAnotherRequestDiscardsTheStoredPointAndTheTarget() {
        val point = RestorePoint()
        point.set(prefs, "spotify:track:a", 92_800L)
        point.discardFor(prefs, "spotify:track:b")
        assertNull("an older song must not be resumed later", point.query)
        assertEquals(0L, point.take(prefs, "spotify:track:a", current = true))

        point.holdStart("spotify:track:a", 20_000L)
        point.discardFor(prefs, "spotify:track:b")
        assertEquals(0L, point.startTarget("spotify:track:a"))
    }

    @Test
    fun startingTheSameRequestKeepsThePoint() {
        val point = RestorePoint()
        point.set(prefs, "spotify:track:a", 92_800L)
        point.discardFor(prefs, "spotify:track:a")
        assertEquals("spotify:track:a", point.query)
        assertEquals(92_800L, point.take(prefs, "spotify:track:a", current = true))
    }

    @Test
    fun pointIsKeptInMemoryWithoutPreferences() {
        // A cold start can arm the point before any context is available.
        val point = RestorePoint()
        point.set(null, "spotify:track:a", 5_000L)
        assertEquals("spotify:track:a", point.query)
        assertEquals(5_000L, point.positionMs)
        assertEquals(0L, point.take(null, "spotify:track:a", current = true))
    }
}
