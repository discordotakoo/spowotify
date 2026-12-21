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
package com.music.spotui.lyrics.studio

import org.junit.Assert.assertEquals
import org.junit.Test

/** Tests when the lyrics list starts to move to the next line, and how long the move takes. */
class StudioScrollTimingTest {
    private fun sung(start: Long, end: Long, text: String = "word") =
        StudioLine(timeMs = start, text = text, words = listOf(StudioWord(start, end, text)))

    @Test
    fun wordTimedLineIsNotLeftBeforeItsLastWord() {
        // The next line starts 100 ms after this one's last word; the list may only use that gap.
        val lines = listOf(sung(1000, 2900), sung(3000, 4000))
        assertEquals(100L, scrollLead(lines, 2500))
    }

    @Test
    fun backToBackLinesMoveWhenTheNextOneStarts() {
        val lines = listOf(sung(1000, 3000), sung(3000, 4000))
        assertEquals(0L, scrollLead(lines, 2500))
        // An overlapping last word gives no lead either, rather than a negative one.
        val overlapping = listOf(sung(1000, 3200), sung(3000, 4000))
        assertEquals(0L, scrollLead(overlapping, 2500))
    }

    @Test
    fun longSilenceIsCappedAtTheLongestLead() {
        val lines = listOf(sung(1000, 2000), sung(9000, 10000))
        assertEquals(500L, scrollLead(lines, 1500))
    }

    @Test
    fun lineTimedLyricsStillMoveAheadOfTheNextLine() {
        // Without word times the end of a line is unknown, so the shortest lead still applies.
        val close = listOf(
            StudioLine(timeMs = 1000, text = "first", sungUntilMs = null),
            StudioLine(timeMs = 1200, text = "second"),
        )
        assertEquals(350L, scrollLead(close, 1100))
        val apart = listOf(
            StudioLine(timeMs = 1000, text = "first", sungUntilMs = null),
            StudioLine(timeMs = 3000, text = "second"),
        )
        assertEquals(500L, scrollLead(apart, 2000))
    }

    @Test
    fun theMoveTakesAtLeastTheShortestScroll() {
        val lines = listOf(sung(1000, 3000), sung(3000, 4000))
        assertEquals(350, scrollSpan(lines, 1))
        assertEquals(700, scrollSpan(lines, 1, factor = 2f))
    }
}
