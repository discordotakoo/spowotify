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
package com.music.spotui.replay.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The play history import: reading the play log, joining a pause and resume into one listen,
 * the plays the History screen's log adds, and the rule that keeps anything the live recorder
 * counted from being counted again.
 */
class HistoryImportTest {

    private val zone: ZoneId = ZoneId.of("UTC")

    private fun at(day: Int, hour: Int, minute: Int = 0, second: Int = 0, month: Int = 12): Long =
        ZonedDateTime.of(2026, month, day, hour, minute, second, 0, zone).toInstant().toEpochMilli()

    private fun id(n: Int) = "Track" + n.toString().padStart(17, '0')

    private fun play(ts: Long, n: Int, lengthMs: Long, playedMs: Long, title: String = "Song $n", artist: String = "Artist") =
        HistoryImport.LoggedPlay(ts, id(n), lengthMs, playedMs, title, artist, "Album $n")

    private fun line(ts: Long, n: Int, lengthMs: Long, playedMs: Long, album: String = "Album") =
        listOf(ts, id(n), 7, lengthMs, playedMs, "Song $n", "Artist", album).joinToString("\t")

    private fun plan(
        plays: List<HistoryImport.LoggedPlay>,
        starts: List<HistoryImport.StartedPlay> = emptyList(),
        coverage: HistoryImport.Coverage = HistoryImport.Coverage.NONE,
        today: LocalDate = LocalDate.of(2026, 12, 11),
    ) = HistoryImport.plan(plays, starts, coverage, { null }, zone, today)

    // ── The play rule ─────────────────────────────────────────────────────

    @Test
    fun `a play is half the track, between thirty seconds and four minutes`() {
        assertEquals(90_000L, PlayRule.threshold(180_000L))
        assertEquals(30_000L, PlayRule.threshold(40_000L))
        assertEquals(240_000L, PlayRule.threshold(900_000L))
        assertEquals(30_000L, PlayRule.threshold(0L))
        assertTrue(PlayRule.counts(90_000L, 180_000L))
        assertFalse(PlayRule.counts(89_999L, 180_000L))
        assertFalse(PlayRule.counts(29_000L, 0L))
    }

    // ── Reading the play log ──────────────────────────────────────────────

    @Test
    fun `the play log is read once per line, and broken lines are skipped`() {
        val good = line(at(1, 10), 1, 180_000, 170_000)
        val plays = HistoryImport.parsePlayLog(
            sequenceOf(
                good,
                good,
                line(at(1, 11), 2, 200_000, 100_000, album = ""),
                "1764000000000\tnot-a-spotify-id\t1\t1000\t1000\tA\tB\tC",
                "1764000000000\t${id(3)}\t1\tlength\t1000\tA\tB\tC",
                "${at(1, 12)}\t${id(4)}\t1\t1000",
                "",
            ),
        )
        assertEquals(2, plays.size)
        assertEquals(id(1), plays[0].trackId)
        assertEquals(170_000L, plays[0].playedMs)
        assertEquals("", plays[1].album)
    }

    // ── Joining a pause and resume ────────────────────────────────────────

    @Test
    fun `a pause and resume of one track is one listen`() {
        val listens = HistoryImport.listens(
            listOf(
                play(at(1, 10, 0), 1, 200_000, 60_000),
                play(at(1, 10, 5), 1, 200_000, 150_000),
            ),
        )
        assertEquals(1, listens.size)
        val listen = listens.single()
        assertEquals(150_000L, listen.playedMs)
        assertEquals(listOf(at(1, 10, 0), at(1, 10, 5)), listen.parts.map { it.atMs })
        assertTrue(listen.counts)
    }

    @Test
    fun `a track played to the end and then again is two listens`() {
        val listens = HistoryImport.listens(
            listOf(
                play(at(1, 10, 0), 1, 200_000, 199_000),
                play(at(1, 10, 4), 1, 200_000, 120_000),
            ),
        )
        assertEquals(2, listens.size)
        assertTrue(listens.all { it.counts })
    }

    @Test
    fun `another track in between keeps the listens apart`() {
        val listens = HistoryImport.listens(
            listOf(
                play(at(1, 10, 0), 1, 200_000, 50_000),
                play(at(1, 10, 1), 2, 200_000, 150_000),
                play(at(1, 10, 4), 1, 200_000, 120_000),
            ),
        )
        assertEquals(3, listens.size)
    }

    @Test
    fun `a resume without a known length continues only while the position grows`() {
        val listens = HistoryImport.listens(
            listOf(
                play(at(1, 10, 0), 1, 0, 40_000),
                play(at(1, 10, 2), 1, 0, 90_000),
                play(at(1, 10, 9), 1, 0, 20_000),
            ),
        )
        assertEquals(listOf(90_000L, 20_000L), listens.map { it.playedMs })
    }

    @Test
    fun `played time never exceeds the length of the track`() {
        val listen = HistoryImport.listens(listOf(play(at(1, 10), 1, 180_000, 600_000))).single()
        assertEquals(180_000L, listen.playedMs)
    }

    // ── The History screen's log ──────────────────────────────────────────

    @Test
    fun `starts the play log has are not counted again, but give their covers`() {
        val plays = listOf(play(at(1, 10), 1, 180_000, 170_000, title = "Known", artist = "Band"))
        val starts = listOf(
            HistoryImport.StartedPlay(at(1, 10) + 2_000, "Known", "Band", "", "https://example.invalid/cover.jpg"),
            HistoryImport.StartedPlay(at(1, 10, 3), "Next", "Band", "", ""),
        )
        val (listens, covers) = HistoryImport.untimedListens(starts, plays)
        assertTrue(listens.isEmpty())
        assertEquals("https://example.invalid/cover.jpg", covers[HistoryImport.nameOf("known", " band ")])
    }

    @Test
    fun `a start the play log never saw is timed by the next start`() {
        val starts = listOf(
            HistoryImport.StartedPlay(at(1, 9, 0), "Local file", "Someone", "", ""),
            HistoryImport.StartedPlay(at(1, 9, 3), "Another file", "Someone", "", ""),
            HistoryImport.StartedPlay(at(1, 9, 30), "Third file", "Someone", "", ""),
        )
        val (listens, _) = HistoryImport.untimedListens(starts, emptyList())
        // The second start is followed by a 27-minute gap and the third by nothing, so only the
        // first one is counted.
        assertEquals(1, listens.size)
        val listen = listens.single()
        assertEquals(180_000L, listen.playedMs)
        assertFalse(listen.timed)
        assertTrue(listen.key.startsWith(HistoryImport.LOCAL_PREFIX))
        assertTrue(listen.counts)
    }

    @Test
    fun `an unmatched start of a logged track while the log was kept is a skip`() {
        val plays = listOf(play(at(1, 8), 1, 180_000, 170_000, title = "Known", artist = "Band"))
        val starts = listOf(
            HistoryImport.StartedPlay(at(1, 9, 0), "Known", "Band", "", ""),
            HistoryImport.StartedPlay(at(1, 9, 1), "Other", "Band", "", ""),
        )
        val (listens, _) = HistoryImport.untimedListens(starts, plays)
        assertTrue(listens.isEmpty())
    }

    // ── Never counted twice ───────────────────────────────────────────────

    @Test
    fun `listening after the recorder started is left to the recorder`() {
        val recorded = StoredBucket(
            month = "2026-12",
            tracks = listOf(
                TrackEntry(id = id(2), title = "Song 2", artist = "Artist", ms = 60_000, days = mutableMapOf("2026-12-10" to DayStats(60_000, 1))),
            ),
            days = mapOf(10 to 60_000L),
        )
        val coverage = HistoryImport.Coverage.of(listOf(recorded))
        assertEquals("2026-12-10", coverage.firstDay)
        val result = plan(
            listOf(
                play(at(9, 20), 1, 180_000, 170_000),
                play(at(10, 8), 1, 180_000, 170_000),
                play(at(10, 9), 2, 180_000, 170_000),
                play(at(11, 9), 3, 180_000, 170_000),
            ),
            coverage = coverage,
        )
        // 9 December is before the recorder, 10 December track 1 is not in its months, track 2
        // on 10 December and anything on 11 December are the recorder's.
        assertEquals(2, result.imported)
        assertEquals(2, result.alreadyCounted)
        val bucket = result.buckets.single()
        assertEquals(setOf(id(1)), bucket.tracks.map { it.id }.toSet())
        assertEquals(2, bucket.tracks.single().plays)
    }

    @Test
    fun `a track the recorder counted by name on the first day is left out`() {
        val recorded = StoredBucket(
            month = "2026-12",
            tracks = listOf(
                TrackEntry(id = "content://media/1", title = "Song 1", artist = "artist", ms = 60_000, days = mutableMapOf("2026-12-10" to DayStats(60_000, 0))),
            ),
        )
        val result = plan(listOf(play(at(10, 8), 1, 180_000, 170_000)), coverage = HistoryImport.Coverage.of(listOf(recorded)))
        assertEquals(0, result.imported)
        assertTrue(result.buckets.isEmpty())
    }

    @Test
    fun `with nothing recorded, today is the cutoff`() {
        val result = plan(
            listOf(
                play(at(11, 8), 1, 180_000, 170_000),
                play(at(12, 8), 2, 180_000, 170_000),
            ),
        )
        assertEquals(1, result.imported)
        assertEquals(1, result.alreadyCounted)
    }

    // ── What the months hold ──────────────────────────────────────────────

    @Test
    fun `a listen across an hour boundary is split between the hours and counted once`() {
        val result = plan(listOf(play(at(5, 20, 58), 1, 240_000, 240_000)))
        val bucket = result.buckets.single()
        assertEquals(120_000L, bucket.hours[20])
        assertEquals(120_000L, bucket.hours[21])
        assertEquals(1, bucket.tracks.single().plays)
        assertEquals(240_000L, bucket.tracks.single().ms)
        assertEquals(DayStats(240_000, 1), bucket.trackDays!!["2026-12-05"])
        assertEquals(mapOf(20 to 120_000L, 21 to 120_000L), bucket.dayHours!!["2026-12-05"])
    }

    @Test
    fun `a listen across midnight at the end of a month lands in both months`() {
        val result = plan(listOf(play(at(30, 23, 59, month = 11), 1, 240_000, 240_000)))
        assertEquals(listOf("2026-11", "2026-12"), result.buckets.map { it.month })
        assertEquals(1, result.buckets[0].tracks.single().plays)
        assertEquals(0, result.buckets[1].tracks.single().plays)
        assertEquals(240_000L, result.buckets.sumOf { it.tracks.single().ms })
        assertEquals(java.time.YearMonth.of(2026, 11), result.earliest)
    }

    @Test
    fun `a short play adds minutes but no play`() {
        val result = plan(listOf(play(at(5, 10), 1, 200_000, 40_000)))
        val track = result.buckets.single().tracks.single()
        assertEquals(40_000L, track.ms)
        assertEquals(0, track.plays)
        assertEquals(0, result.plays)
    }

    @Test
    fun `catalog facts fill the artist, album and cover`() {
        val facts = TrackFacts.Facts("artist1", "album1", "Album name", "https://example.invalid/a.jpg", 180_000)
        val result = HistoryImport.plan(
            listOf(play(at(5, 10), 1, 0, 170_000)),
            emptyList(),
            HistoryImport.Coverage.NONE,
            { facts },
            zone,
            LocalDate.of(2026, 12, 11),
        )
        val track = result.buckets.single().tracks.single()
        assertEquals("artist1", track.artistId)
        assertEquals("album1", track.albumId)
        assertEquals("https://example.invalid/a.jpg", track.art)
        // The catalog length makes the 170-second listen of a 3-minute track a play.
        assertEquals(1, track.plays)
    }

    @Test
    fun `tracks without a catalog id fold by title and artist`() {
        val a = TrackEntry(id = HistoryImport.LOCAL_PREFIX + "x", title = "Same", artist = "One")
        val b = TrackEntry(id = "file:///music/same.mp3", title = "Same", artist = "One")
        assertEquals(ListeningStats.mergeKey(a), ListeningStats.mergeKey(b))
        assertEquals(id(1), ListeningStats.mergeKey(TrackEntry(id = id(1))))
    }

    @Test
    fun `nothing to import gives an empty plan`() {
        val result = plan(emptyList())
        assertTrue(result.buckets.isEmpty())
        assertNull(result.earliest)
        assertEquals(0, result.imported)
    }
}
