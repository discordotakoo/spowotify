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

package com.music.spotui.data.preferences

import android.app.Application
import android.content.Context
import com.music.spotui.data.entity.SongsModel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Checks that the resume position is stored for the track of the saved session, survives a
 * restart (read back through [loadLastPlaybackSession]), starts at 0 for the next track, and is
 * never taken from a position reported for another track.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ResumePositionStoreTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    @Before
    fun clean() {
        context.getSharedPreferences("PlaybackState", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("PlaybackPosition", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "playback-session").deleteRecursively()
    }

    @Test
    fun positionOfTheStoredTrackIsRestored() {
        val queue = songs(3)
        saveLastPlayback(context, queue[1], queue, 1)

        assertTrue(saveLastPosition(context, queue[1].url, 42_000L))

        val restored = loadLastPlaybackSession(context)!!
        assertEquals(queue[1].id, restored.song.id)
        assertEquals(42_000L, restored.positionMs)
    }

    @Test
    fun laterPositionReplacesTheEarlierOne() {
        val queue = songs(2)
        saveLastPlayback(context, queue[0], queue, 0)
        saveLastPosition(context, queue[0].url, 10_000L)
        saveLastPosition(context, queue[0].url, 20_000L)

        assertEquals(20_000L, loadLastPlaybackSession(context)!!.positionMs)
    }

    @Test
    fun nextTrackStartsAtZeroAndIgnoresTheOutgoingTracksPosition() {
        val queue = songs(2)
        saveLastPlayback(context, queue[0], queue, 0)
        saveLastPosition(context, queue[0].url, 95_000L)

        saveLastPlayback(context, queue[1], queue, 1)
        assertEquals(0L, loadLastPlaybackSession(context)!!.positionMs)

        // A sample of the outgoing track that arrives after the track change is dropped.
        assertFalse(saveLastPosition(context, queue[0].url, 96_000L))
        assertEquals(0L, loadLastPlaybackSession(context)!!.positionMs)

        assertTrue(saveLastPosition(context, queue[1].url, 7_000L))
        assertEquals(7_000L, loadLastPlaybackSession(context)!!.positionMs)
    }

    @Test
    fun nonPositivePositionsAreNotStored() {
        val queue = songs(1)
        saveLastPlayback(context, queue[0], queue, 0)
        saveLastPosition(context, queue[0].url, 30_000L)

        assertFalse(saveLastPosition(context, queue[0].url, 0L))
        assertFalse(saveLastPosition(context, "", 5_000L))
        assertEquals(30_000L, loadLastPlaybackSession(context)!!.positionMs)
    }

    private fun songs(count: Int): List<SongsModel> = List(count) { i ->
        SongsModel(
            id = 500 + i,
            title = "Resume test $i",
            album = "Album",
            singer = "Artist",
            coverUri = "",
            url = "spotify:track:resume$i",
            durationMs = 180_000,
        )
    }
}
