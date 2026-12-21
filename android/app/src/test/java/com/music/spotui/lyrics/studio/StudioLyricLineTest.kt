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

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests how the lyrics studio reads the lyric file format. */
class StudioLyricLineTest {
    private fun word(from: Int, to: Int, start: Long, end: Long) =
        JSONObject().put("from", from).put("to", to).put("start", start).put("end", end)

    @Test
    fun syllablesWithoutSpacesBecomeOneWord() {
        // "Hello world": "Hel" + "lo" are one word, "world" is the next.
        val line = JSONObject().put("text", "Hello world").put("start", 1000).put("end", 3000)
            .put("words", JSONArray().put(word(0, 3, 1000, 1300)).put(word(3, 6, 1300, 1600)).put(word(6, 11, 1700, 2500)))
        val parsed = parseStudioLines(JSONObject().put("mode", "Syllable").put("lines", JSONArray().put(line)), false)
        assertEquals(1, parsed.size)
        val words = parsed[0].words
        assertEquals(2, words.size)
        assertEquals("Hello ", words[0].text)
        assertEquals(2, words[0].syllables.size)
        assertEquals(1000L, words[0].startMs)
        assertEquals(1600L, words[0].endMs)
        assertEquals("world", words[1].text)
        // Half way through the second syllable, "Hel" and half of "lo" are sung.
        assertEquals(4f, words[0].charsSungAt(1450), 0.6f)
    }

    @Test
    fun lineTimedLyricsKeepTheirEnd() {
        val data = JSONObject().put("mode", "Line").put("lines", JSONArray()
            .put(JSONObject().put("text", "Second").put("start", 5000).put("end", 7000))
            .put(JSONObject().put("text", "First").put("start", 1000).put("end", 4000)))
        val parsed = parseStudioLines(data, false)
        assertEquals(listOf("First", "Second"), parsed.map { it.text })
        assertEquals(4000L, parsed[0].sungUntilMs)
        assertTrue(parsed.none { it.isWordSynced })
    }

    @Test
    fun backgroundVocalsAttachToTheirLine() {
        val line = JSONObject().put("text", "Main line").put("start", 1000).put("end", 3000)
            .put("background", JSONArray()
                .put(JSONObject().put("text", "ooh").put("start", 1500).put("end", 2000))
                .put(JSONObject().put("text", "yeah").put("start", 2100).put("end", 2600)))
        val parsed = parseStudioLines(JSONObject().put("mode", "Line").put("lines", JSONArray().put(line)), false)
        val backing = parsed[0].background
        assertNotNull(backing)
        assertEquals("ooh yeah", backing!!.text)
        assertEquals(1500L, backing.timeMs)
    }

    @Test
    fun staticLyricsStartAtZero() {
        val data = JSONObject().put("mode", "Static").put("lines", JSONArray()
            .put(JSONObject().put("text", "One")).put(JSONObject().put("text", "Two")))
        val parsed = parseStudioLines(data, false)
        assertEquals(2, parsed.size)
        assertTrue(parsed.all { it.timeMs == 0L })
    }

    @Test
    fun pauseDotsUseTheClassicGapLengthAndWaitForOverlappingVocals() {
        val lines = listOf(
            StudioLine(3000, "Held note", sungUntilMs = 11500),
            StudioLine(4000, "Overlapping part", sungUntilMs = 4500),
            StudioLine(9000, "Next vocal", sungUntilMs = 9500),
            StudioLine(14500, "Second voice", alignEnd = true),
        )
        val gaps = lines.withInstrumentalGaps().filter { it.isGap }
        assertEquals(listOf(0L to 3000L, 11500L to 14500L), gaps.map { it.timeMs to it.endMs })
        assertTrue(gaps.last().alignEnd)
    }

    @Test
    fun lineWithoutAnEndDoesNotCreateAnUnverifiedBreak() {
        val lines = listOf(StudioLine(0, "One"), StudioLine(12000, "Two"))
        assertEquals(lines, lines.withInstrumentalGaps())
    }
}
