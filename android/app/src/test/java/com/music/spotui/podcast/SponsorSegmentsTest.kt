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
package com.music.spotui.podcast

import com.music.spotui.podcast.SponsorSegments.Segment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SponsorSegmentsTest {
    private val all = SponsorSegments.ALL_CATEGORIES.toSet()

    @Test
    fun hashPrefixIsTheStartOfTheSha256() {
        val id = "0Q86acNRm6V9GYx55SXKwf"
        assertEquals(4, SponsorSegments.hashPrefix(id).length)
        assertEquals(SponsorSegments.sha256Hex(id).take(4), SponsorSegments.hashPrefix(id))
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", SponsorSegments.sha256Hex("hello"))
    }

    @Test
    fun parsesOnlyTheEpisodesSkipSegments() {
        val body = """
            [
              {"videoID": "other", "segments": [{"segment": [1, 2], "category": "sponsor", "actionType": "skip", "UUID": "x"}]},
              {"videoID": "ep1", "segments": [
                {"segment": [10.5, 70.25], "category": "sponsor", "actionType": "skip", "UUID": "a", "videoDuration": 3600.4},
                {"segment": [100, 110], "category": "selfpromo", "actionType": "mute", "UUID": "b"},
                {"segment": [200, 230], "category": "intro", "UUID": "c", "videoDuration": 0},
                {"segment": [300], "category": "sponsor", "actionType": "skip", "UUID": "d"},
                {"segment": [400, 410], "actionType": "skip", "UUID": "e"},
                {"segment": ["500", "520"], "category": "outro", "actionType": "skip", "UUID": "f"}
              ]}
            ]
        """.trimIndent()
        val segments = SponsorSegments.parse(body, "ep1")!!
        assertEquals(
            listOf(
                Segment(10_500, 70_250, "sponsor", "a", 3_600_400),
                Segment(200_000, 230_000, "intro", "c", 0),
                Segment(500_000, 520_000, "outro", "f", 0),
            ),
            segments,
        )
        assertEquals(emptyList<Segment>(), SponsorSegments.parse(body, "missing"))
        assertNull(SponsorSegments.parse("<html>", "ep1"))
    }

    @Test
    fun unknownLengthGivesNothing() {
        val s = listOf(Segment(10_000, 20_000, "sponsor", "a"))
        assertEquals(emptyList<Segment>(), SponsorSegments.usable(s, 0L, all))
    }

    @Test
    fun durationToleranceIsThreeSeconds() {
        val s = listOf(Segment(10_000, 20_000, "sponsor", "a", recordingMs = 1_000_000))
        assertEquals(1, SponsorSegments.usable(s, 1_003_000, all).size)
        assertEquals(1, SponsorSegments.usable(s, 997_000, all).size)
        assertEquals(0, SponsorSegments.usable(s, 1_003_001, all).size)
        assertEquals(0, SponsorSegments.usable(s, 996_999, all).size)
    }

    @Test
    fun feedAudioNeedsAKnownMarkedLength() {
        val s = listOf(
            Segment(10_000, 20_000, "sponsor", "known", recordingMs = 600_000),
            Segment(30_000, 40_000, "sponsor", "unknown", recordingMs = 0),
        )
        assertEquals(listOf("known", "unknown"), SponsorSegments.usable(s, 600_000, all).map { it.uuid })
        assertEquals(listOf("known"), SponsorSegments.usable(s, 600_000, all, requireLength = true).map { it.uuid })
    }

    @Test
    fun filtersCategoriesShortSegmentsAndMerges() {
        val s = listOf(
            Segment(50_000, 60_000, "sponsor", "b"),
            Segment(10_000, 20_000, "sponsor", "a"),
            Segment(20_900, 25_000, "selfpromo", "c"), // within 1 s of a: merged
            Segment(40_000, 40_500, "sponsor", "short"), // under 1 s: dropped
            Segment(70_000, 80_000, "intro", "off"), // category not chosen
            Segment(590_000, 700_000, "sponsor", "end"), // cut at the end
        )
        val used = SponsorSegments.usable(s, 600_000, setOf("sponsor", "selfpromo"))
        assertEquals(
            listOf(
                Segment(10_000, 25_000, "sponsor", "a+c"),
                Segment(50_000, 60_000, "sponsor", "b"),
                Segment(590_000, 600_000, "sponsor", "end"),
            ),
            used,
        )
        // Segments further apart than the gap stay separate.
        val apart = SponsorSegments.usable(
            listOf(Segment(10_000, 20_000, "sponsor", "a"), Segment(21_001, 30_000, "sponsor", "b")), 600_000, all,
        )
        assertEquals(2, apart.size)
    }

    @Test
    fun encodeAndDecodeKeepSegments() {
        val s = listOf(Segment(1, 2, "sponsor", "u;1,2", 3), Segment(4, 5, "intro", "", 0))
        val back = SponsorSegments.decode(SponsorSegments.encode(s))
        assertEquals(listOf(Segment(1, 2, "sponsor", "u12", 3), Segment(4, 5, "intro", "", 0)), back)
        assertEquals(emptyList<Segment>(), SponsorSegments.decode(""))
        assertEquals(emptyList<Segment>(), SponsorSegments.decode("x,y;1,2"))
    }

    @Test
    fun eachSegmentIsSkippedOnce() {
        val t = SponsorSkipTracker(listOf(Segment(10_000, 20_000, "sponsor", "a"), Segment(30_000, 40_000, "sponsor", "b")))
        assertNull(t.due(5_000))
        assertEquals(5_000L, t.untilNext(5_000))
        assertEquals("a", t.due(10_200)?.uuid)
        // Back into the segment after Undo: it plays.
        assertNull(t.due(10_200))
        assertEquals(19_800L, t.untilNext(10_200))
        // Inside the last 1.5 s of a segment it ends by itself.
        assertNull(t.due(39_000))
        assertEquals("b", t.due(31_000)?.uuid)
        assertNull(t.untilNext(31_000))
    }

    @Test
    fun skipTargetStaysBeforeTheEnd() {
        val seg = Segment(590_000, 600_000, "outro", "z")
        assertEquals(599_000L, SponsorSkipTracker.target(seg, 600_000))
        assertEquals(600_000L, SponsorSkipTracker.target(seg, 0))
        assertTrue(SponsorSkipTracker.target(Segment(10_000, 20_000, "sponsor", "a"), 600_000) == 20_000L)
    }
}
