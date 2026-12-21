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
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Tests the coarse lyric clock: every state a lyric row derives from the time must be the same
 * for the stand-in time from [boundaryFloor] as for the real time.
 */
class StudioLyricBoundariesTest {
    private val backingLead = 250L
    private val dotsHide = 650L

    private fun word(from: Int, to: Int, start: Long, end: Long) =
        JSONObject().put("from", from).put("to", to).put("start", start).put("end", end)

    /** Word-timed lines with a held word, a backing vocal, a duet line and a long break. */
    private fun song(): List<StudioLine> {
        val data = JSONObject().put("mode", "Syllable").put("lines", JSONArray()
            .put(JSONObject().put("text", "Hello world").put("start", 1000).put("end", 3200)
                .put("words", JSONArray().put(word(0, 6, 1000, 1400)).put(word(6, 11, 1500, 3200))))
            .put(JSONObject().put("text", "Second line here").put("start", 3000).put("end", 5600)
                .put("words", JSONArray().put(word(0, 7, 3000, 3600)).put(word(7, 12, 3700, 4400)).put(word(12, 16, 4500, 5600)))
                .put("background", JSONArray().put(JSONObject().put("text", "(ooh yeah)").put("start", 4000).put("end", 5900)
                    .put("words", JSONArray().put(word(0, 5, 4000, 4800)).put(word(5, 10, 4900, 5900))))))
            .put(JSONObject().put("text", "After the break").put("start", 16000).put("end", 18500).put("opposite", true)
                .put("words", JSONArray().put(word(0, 6, 16000, 16500)).put(word(6, 10, 16500, 17000)).put(word(10, 15, 17000, 18500))))
            .put(JSONObject().put("text", "Last").put("start", 18400).put("end", 21000)
                .put("words", JSONArray().put(word(0, 4, 18400, 21000)))))
        return parseStudioLines(data, false)
    }

    /** Everything the lyric rows work out from the time, as one comparable value. */
    private fun rowStates(lines: List<StudioLine>, now: Long): List<Any?> {
        val out = ArrayList<Any?>()
        out.add(activeLyricRows(lines, now))
        out.add(firstActiveRow(lines, now))
        for (line in lines) {
            val wordsEnd = line.words.lastOrNull()?.endMs ?: line.sungUntilMs
            out.add(wordsEnd == null || now >= wordsEnd)
            out.add(now < line.animatesFromMs)
            out.add(now > line.animatesUntilMs)
            out.add(line.isGrowing(now))
            if (line.isGap) {
                out.add(now in line.timeMs until line.endMs)
                out.add(now >= line.timeMs && now < line.endMs - dotsHide)
            }
            val backing = line.background ?: continue
            out.add(now >= backing.timeMs - backingLead && now < backing.endMs)
            val shown = backing.withoutBrackets()
            out.add(now < shown.animatesFromMs)
            out.add(now > shown.animatesUntilMs)
            out.add(shown.isGrowing(now))
        }
        return out
    }

    @Test
    fun rowStatesAreTheSameForTheStandInTime() {
        val lines = song().withInstrumentalGaps()
        // The song must have what the rows react to, or the comparison below proves nothing.
        assertTrue(lines.any { it.isGap })
        assertTrue(lines.any { it.growingWords.isNotEmpty() })
        assertTrue(lines.any { it.background != null })
        val boundaries = lyricTimeBoundaries(lines, backingLead, dotsHide)
        val random = Random(7)
        val times = (-500L..23_000L step 7L).toMutableList()
        repeat(4_000) { times += random.nextLong(-1_000L, 25_000L) }
        // Every boundary and its neighbours, where an off-by-one would show.
        for (b in boundaries) { times += b - 1; times += b; times += b + 1 }
        for (now in times) {
            val floor = boundaryFloor(boundaries, now)
            assertEquals("at $now (stand-in $floor)", rowStates(lines, now), rowStates(lines, floor))
        }
    }

    @Test
    fun firstActiveRowMatchesTheFullList() {
        val lines = song().withInstrumentalGaps()
        for (now in -500L..23_000L step 13L) {
            assertEquals("at $now", activeLyricRows(lines, now).firstOrNull() ?: -1, firstActiveRow(lines, now))
        }
    }

    @Test
    fun standInTimeOnlyChangesAtBoundaries() {
        val boundaries = longArrayOf(100, 200, 200, 350)
        assertEquals(0L, boundaryFloor(LongArray(0), 500))
        assertEquals(99L, boundaryFloor(boundaries, -40))
        assertEquals(99L, boundaryFloor(boundaries, 99))
        assertEquals(100L, boundaryFloor(boundaries, 100))
        assertEquals(100L, boundaryFloor(boundaries, 199))
        assertEquals(200L, boundaryFloor(boundaries, 200))
        assertEquals(200L, boundaryFloor(boundaries, 349))
        assertEquals(350L, boundaryFloor(boundaries, 10_000))
    }
}
