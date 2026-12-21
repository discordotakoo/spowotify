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

package com.music.spotui.cache

import android.app.Application
import com.music.spotui.data.entity.SongsModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Review L4: once the listening history is cleared, the cache evictor's score snapshot no longer
 * ranks the cleared songs, without waiting for the next snapshot refresh. (The interleaving the
 * review describes, a refresh that computed scores before the clear and published them after it,
 * is closed by publishing under the same lock as the calculation; it is not reproduced here.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ListeningSignalsClearTest {

    private val id = "t" + "1".padStart(21, '0')

    @Before
    fun setUp() {
        ListeningSignals.clear()
    }

    @After
    fun tearDown() {
        ListeningSignals.clear()
    }

    @Test
    fun clearedHistoryIsNotRankedByTheSnapshot() {
        val now = System.currentTimeMillis()
        ListeningSignals.remember(listOf(SongsModel(1, "Song", "Album", "Artist", "", "spotify:track:$id", id)))
        ListeningSignals.notePlayStarted(id, now - 200_000L)
        ListeningSignals.notePlayEnded(id, 180_000L, 180_000L, now - 20_000L)
        assertTrue(ListeningSignals.affinity(id) > 0.0)

        ListeningSignals.expireSnapshotForTest()
        val deadline = System.currentTimeMillis() + 10_000L
        while (ListeningSignals.affinityFast(id) <= 0.0 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("the snapshot ranks the played song", ListeningSignals.affinityFast(id) > 0.0)

        ListeningSignals.clear()
        assertEquals(0.0, ListeningSignals.affinityFast(id), 0.0)
    }
}
