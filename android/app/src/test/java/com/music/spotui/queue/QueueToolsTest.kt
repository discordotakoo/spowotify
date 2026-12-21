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
package com.music.spotui.queue

import com.music.spotui.data.entity.SongsModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks the list logic behind Play next, Add to queue, queue search and Save as playlist. */
class QueueToolsTest {

    private fun song(
        id: Int,
        title: String = "Song $id",
        singer: String = "Artist",
        album: String = "Album",
        url: String = "spotify:track:" + id.toString().padStart(22, 'a'),
        trackId: String = "",
        playable: Boolean? = null,
    ) = SongsModel(id, title, album, singer, "", url, trackId, spotifyPlayable = playable)

    private fun ids(list: List<SongsModel>) = list.map { it.id }

    @Test
    fun insertAfterPlacesSongsRightAfterTheCurrentOne() {
        val queue = listOf(song(1), song(2), song(3))
        val result = QueueTools.insertAfter(queue, 0, listOf(song(10), song(11)))
        assertEquals(listOf(1, 10, 11, 2, 3), ids(result))
    }

    @Test
    fun insertAfterMovesSongsThatComeLaterInsteadOfRepeatingThem() {
        val queue = listOf(song(1), song(2), song(3), song(4))
        val result = QueueTools.insertAfter(queue, 1, listOf(song(4), song(9)))
        assertEquals(listOf(1, 2, 4, 9, 3), ids(result))
    }

    @Test
    fun insertAfterKeepsThePlayingSongAndEarlierSongsInPlace() {
        val queue = listOf(song(1), song(2), song(3))
        val result = QueueTools.insertAfter(queue, 1, listOf(song(1), song(2), song(2), song(5)))
        // Song 1 was already played and stays before the current song; song 2 is playing.
        assertEquals(listOf(1, 2, 1, 5, 3), ids(result))
    }

    @Test
    fun insertAfterAtTheEndOfTheQueueAppends() {
        val queue = listOf(song(1), song(2))
        assertEquals(listOf(1, 2, 7), ids(QueueTools.insertAfter(queue, 1, listOf(song(7)))))
    }

    @Test
    fun playableOfDropsBlankAndUnplayableRows() {
        val songs = listOf(
            song(1),
            song(2, title = ""),
            song(3, url = ""),
            song(4, playable = false),
            song(5, playable = true),
        )
        assertEquals(listOf(1, 5), ids(QueueTools.playableOf(songs)))
    }

    @Test
    fun playableOfStopsAtTheLimit() {
        val songs = (1..QueueTools.MAX_SONGS + 50).map { song(it) }
        assertEquals(QueueTools.MAX_SONGS, QueueTools.playableOf(songs).size)
    }

    @Test
    fun searchMatchesEveryWordInTitleArtistOrAlbum() {
        val s = song(1, title = "Heat Waves", singer = "Glass Animals", album = "Dreamland")
        assertTrue(QueueTools.matches(s, "heat"))
        assertTrue(QueueTools.matches(s, "  GLASS   waves "))
        assertTrue(QueueTools.matches(s, "dream anim"))
        assertFalse(QueueTools.matches(s, "heat bloom"))
        assertTrue(QueueTools.matches(s, "   "))
    }

    @Test
    fun trackIdComesFromTheFieldOrTheAddress() {
        val id = "0VjIjW4GlUZAMYd2vXMi3b"
        assertEquals(id, QueueTools.trackIdOf(song(1, url = "x", trackId = id)))
        assertEquals(id, QueueTools.trackIdOf(song(2, url = "spotify:track:$id")))
        assertNull(QueueTools.trackIdOf(song(3, url = "content://media/external/audio/media/12")))
        assertNull(QueueTools.trackIdOf(song(4, url = "file:///sdcard/a.mp3", trackId = "short")))
    }
}
