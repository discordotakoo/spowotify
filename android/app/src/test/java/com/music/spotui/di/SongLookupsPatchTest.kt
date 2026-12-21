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

import com.music.spotui.data.entity.SongsModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Checks that a patched queue (a cover or a length filled in) replaces the indexed copies. */
class SongLookupsPatchTest {

    private fun song(i: Int, cover: String = "", duration: Int = 0) =
        SongsModel(i, "Title $i", "Album", "Artist", cover, "query:$i", "spotify$i".padEnd(22, '0'), false, duration)

    @Test
    fun patchedQueueIsAnsweredAndThePreviousQueueStays() {
        val lookups = SongLookups()
        val previous = (0 until 10).map { song(it) }
        val queue = (100 until 110).map { song(it) }
        lookups.setQueue(previous)
        lookups.setQueue(queue)

        val patched = queue.map { if (it.id == 104) it.copy(coverUri = "cover-104", durationMs = 181_000) else it }
        lookups.replaceQueue(patched)

        assertSame(patched[4], lookups.byUrl("query:104"))
        assertSame(patched[4], lookups.bySpotifyId(patched[4].spotifyTrackId))
        assertSame("the previous queue is still findable", previous[3], lookups.byUrl("query:3"))
    }

    @Test
    fun registryAnswersThePatchedValueAfterItsOwnEntriesWereEvicted() {
        val lookups = SongLookups()
        val durations = SongRegistry(lookups, limit = 2) { l, key -> l.byUrl(key)?.durationMs?.takeIf { it > 0 } }
        val queue = (0 until 5).map { song(it) }
        lookups.setQueue(queue)

        // Older patch handling wrote only into the capped own entries; they are evicted here.
        durations["query:1"] = 200_000
        durations["query:2"] = 210_000
        durations["query:3"] = 220_000
        lookups.replaceQueue(queue.map { if (it.id == 1) it.copy(durationMs = 200_000) else it })

        assertEquals(200_000, durations["query:1"])
    }
}
