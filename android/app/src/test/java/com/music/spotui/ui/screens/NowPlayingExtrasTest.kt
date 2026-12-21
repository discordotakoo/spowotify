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
package com.music.spotui.ui.screens

import com.music.spotui.ui.widget.WidgetLyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The lyrics strip under the cover and the music video clock on Now Playing. */
class NowPlayingExtrasTest {
    private val lines = listOf(
        WidgetLyrics.Line(
            1_000L, 3_000L, "Hello world",
            listOf(WidgetLyrics.Word(0, 5, 1_000L, 1_500L), WidgetLyrics.Word(6, 11, 1_600L, 2_400L)),
        ),
        WidgetLyrics.Line(3_200L, 5_000L, "Second line"),
        WidgetLyrics.Line(12_000L, 14_000L, "After the gap"),
    )

    @Test
    fun theIntroShowsFillingDots() {
        val frame = NowLyricFrames.at(lines, 500L)!!
        assertTrue(frame.slot.pause)
        assertEquals("intro", frame.slot.key)
        assertEquals(0.5f, frame.lit, 0.001f)
    }

    @Test
    fun wordsLightUpCharacterByCharacter() {
        assertEquals(2.5f, NowLyricFrames.at(lines, 1_250L)!!.lit, 0.001f)
        assertEquals(5f, NowLyricFrames.at(lines, 1_550L)!!.lit, 0.001f)
        assertEquals(8.5f, NowLyricFrames.at(lines, 2_000L)!!.lit, 0.001f)
        assertEquals(11f, NowLyricFrames.at(lines, 2_900L)!!.lit, 0.001f)
        assertEquals("Hello world", NowLyricFrames.at(lines, 2_000L)!!.slot.text)
    }

    @Test
    fun aLineIsShownJustBeforeItStartsAndAPlainLineIsLitWhole() {
        val frame = NowLyricFrames.at(lines, 3_100L)!!
        assertEquals("line:1", frame.slot.key)
        assertFalse(frame.slot.wordTimed)
        assertEquals("Second line".length.toFloat(), frame.lit, 0.001f)
    }

    @Test
    fun aLongPauseShowsDotsAndTheEndShowsNoLine() {
        val gap = NowLyricFrames.at(lines, 8_800L)!!
        assertEquals("gap:1", gap.slot.key)
        assertTrue(gap.slot.pause)
        assertEquals(0.5f, gap.lit, 0.001f)
        val end = NowLyricFrames.at(lines, 20_000L)!!
        assertEquals("end", end.slot.key)
        assertEquals("", end.slot.text)
        assertNull(NowLyricFrames.at(emptyList(), 1_000L))
    }

    @Test
    fun theClockCarriesForwardBetweenSteppedReadingsAndFollowsSeeks() {
        val clock = NowLyricClock()
        assertEquals(1_000L, clock.read(1_000L, true, 1f, 10_000L))
        assertEquals(1_100L, clock.read(1_000L, true, 1f, 10_100L))
        assertEquals(1_240L, clock.read(1_240L, true, 1f, 10_240L))
        assertEquals(5_000L, clock.read(5_000L, true, 1f, 10_300L))
        assertEquals(2_000L, clock.read(2_000L, true, 1f, 10_400L))
        assertEquals(2_500L, clock.read(2_000L, true, 2f, 10_650L))
        assertEquals(700L, clock.read(700L, false, 1f, 11_000L))
    }
}
