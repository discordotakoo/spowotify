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

package com.music.spotui.ui.widget

import com.music.spotui.data.entity.SongsModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Astra review M58: an up-next row names its queue row, so a jump to a song queued twice plays
 * the occurrence that was shown, and Next continues after it. Astra review L15: the rows are read
 * from the queue without copying the rest of it.
 */
class WidgetUpNextTest {

    private val a = song(1)
    private val b = song(2)
    private val c = song(3)

    @Test
    fun jumpToARepeatedSongPlaysTheShownOccurrenceAndNextContinuesAfterIt() {
        val queue = listOf(a, b, a, c)
        val rows = WidgetUpNext.rows(queue, 1)
        assertEquals(listOf("2:1", "3:3"), rows.map { it.id })

        val target = WidgetUpNext.resolve(queue, rows[0].id, currentIndex = 1)
        assertEquals(2, target)
        // Next from the chosen row plays C, not B again.
        assertEquals(c, queue[target + 1])

        // A later occurrence shown further down plays that row, not the first one.
        val longer = listOf(a, b, a, c, a)
        val shown = WidgetUpNext.rows(longer, 1)
        assertEquals("4:1", shown[2].id)
        assertEquals(4, WidgetUpNext.resolve(longer, shown[2].id, currentIndex = 1))
    }

    @Test
    fun rowThatMovedFallsBackToTheSongsNextOccurrence() {
        val queue = listOf(a, b, c, b)
        // The row was taken when B was at row 0; after a change B is at rows 1 and 3.
        assertEquals(3, WidgetUpNext.resolve(queue, WidgetUpNext.key(0, b.id), currentIndex = 2))
        // A plain song id from an older widget is looked up after the current row as well.
        assertEquals(3, WidgetUpNext.resolve(queue, b.id.toString(), currentIndex = 2))
        assertEquals(-1, WidgetUpNext.resolve(queue, "9:99", currentIndex = 0))
    }

    @Test
    fun rowsReadOnlyWhatIsShownAtTheStartTheEndAndInAnEmptyQueue() {
        var reads = 0
        val long = object : AbstractList<SongsModel>() {
            override val size = 2_200
            override fun get(index: Int): SongsModel {
                reads++
                return song(index + 10)
            }
        }
        val first = WidgetUpNext.rows(long, 0)
        assertEquals(WidgetUpNext.ROWS, first.size)
        assertEquals("1:11", first.first().id)
        assertTrue("read $reads rows", reads <= WidgetUpNext.ROWS)

        assertEquals(emptyList<WidgetShortcut>(), WidgetUpNext.rows(long, 2_199))
        assertEquals(emptyList<WidgetShortcut>(), WidgetUpNext.rows(emptyList(), 0))
    }

    private fun song(id: Int) = SongsModel(
        id = id,
        title = "Widget song $id",
        album = "Album",
        singer = "Artist",
        coverUri = "",
        url = "spotify:track:widget$id",
        durationMs = 200_000,
    )
}
