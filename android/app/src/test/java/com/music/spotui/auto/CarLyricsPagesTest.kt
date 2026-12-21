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

package com.music.spotui.auto

import com.music.spotui.ui.widget.WidgetLyrics
import org.junit.Assert.assertEquals
import org.junit.Test

class CarLyricsPagesTest {

    private val lines = listOf(
        WidgetLyrics.Line(1_000, 2_000, "one"),
        WidgetLyrics.Line(2_500, 3_500, "two"),
        WidgetLyrics.Line(4_000, 5_000, "three"),
        WidgetLyrics.Line(5_500, 6_500, "four"),
        WidgetLyrics.Line(7_000, 8_000, "five"),
        WidgetLyrics.Line(8_500, 9_500, "six"),
        // A long pause before the last line.
        WidgetLyrics.Line(15_000, 16_000, "seven"),
    )

    @Test
    fun introShowsTheFirstPageWithNoMark() {
        assertEquals(CarLyricsPages.View(page = 0, first = 0, count = 4, current = -1), CarLyricsPages.at(lines, 0, 4))
    }

    @Test
    fun theSungLineIsMarkedOnItsPage() {
        assertEquals(CarLyricsPages.View(0, 0, 4, 0), CarLyricsPages.at(lines, 1_100, 4))
        assertEquals(CarLyricsPages.View(0, 0, 4, 2), CarLyricsPages.at(lines, 4_500, 4))
    }

    @Test
    fun pagesShareOneLineSoTheNextLineIsAlwaysShown() {
        // Line four is the last row of page 0 and the first row of page 1; it is sung on page 1.
        assertEquals(CarLyricsPages.View(1, 3, 4, 0), CarLyricsPages.at(lines, 5_600, 4))
        assertEquals(CarLyricsPages.View(1, 3, 4, 2), CarLyricsPages.at(lines, 8_600, 4))
    }

    @Test
    fun aLongPauseShowsThePageOfTheNextLine() {
        assertEquals(CarLyricsPages.View(2, 6, 1, -1), CarLyricsPages.at(lines, 11_000, 4))
        assertEquals(CarLyricsPages.View(2, 6, 1, 0), CarLyricsPages.at(lines, 15_100, 4))
    }

    @Test
    fun afterTheLastLineNothingIsMarked() {
        assertEquals(CarLyricsPages.View(2, 6, 1, -1), CarLyricsPages.at(lines, 20_000, 4))
    }

    @Test
    fun twoRowPagesMoveOneLineAtATime() {
        assertEquals(CarLyricsPages.View(1, 1, 2, 0), CarLyricsPages.at(lines, 2_600, 2))
        assertEquals(CarLyricsPages.View(2, 2, 2, 0), CarLyricsPages.at(lines, 4_100, 2))
    }

    @Test
    fun noLinesShowNothing() {
        assertEquals(CarLyricsPages.View(0, 0, 0, -1), CarLyricsPages.at(emptyList(), 5_000, 4))
    }
}
