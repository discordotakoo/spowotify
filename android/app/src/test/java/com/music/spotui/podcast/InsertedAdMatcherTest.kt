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

import java.io.ByteArrayOutputStream
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InsertedAdMatcherTest {
    private val random = Random(7)

    /** A run of [n] distinct frame hashes standing for one separately encoded file. */
    private fun part(n: Int): LongArray = LongArray(n) { random.nextLong().takeIf { h -> h != 0L } ?: 1L }

    private fun join(vararg parts: LongArray): LongArray = parts.reduce { a, b -> a + b }

    private fun range(start: Int, length: Int) = start until start + length

    // ---- frame reading -------------------------------------------------------------------

    /** An MPEG-1 Layer III frame header for 128 kbit/s mono at 44.1 kHz. */
    private fun header(padding: Boolean): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xFB.toByte(), (0x90 or if (padding) 0x02 else 0).toByte(), 0xC4.toByte())

    /** A file of [frames] random frames, optionally behind an ID3 tag and an Info frame. */
    private fun mp3(frames: Int, seed: Int, id3: Boolean = true, info: Boolean = false): Pair<ByteArray, List<Long>> {
        val r = Random(seed)
        val out = ByteArrayOutputStream()
        if (id3) {
            out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0, 0, 0, 1, 0))
            out.write(ByteArray(128))
        }
        if (info) {
            val frame = ByteArray(417)
            header(false).copyInto(frame)
            "Info".toByteArray().copyInto(frame, 4 + 17)
            out.write(frame)
        }
        val offsets = ArrayList<Long>()
        for (i in 0 until frames) {
            val padding = i % 3 == 1
            val frame = ByteArray(if (padding) 418 else 417)
            r.nextBytes(frame)
            header(padding).copyInto(frame)
            offsets += out.size().toLong()
            out.write(frame)
        }
        return out.toByteArray() to offsets
    }

    private fun read(bytes: ByteArray, chunk: Int): Mp3FrameHashes {
        val h = Mp3FrameHashes()
        var at = 0
        while (at < bytes.size) {
            val n = minOf(chunk, bytes.size - at)
            h.feed(bytes, at, n)
            at += n
        }
        h.finish()
        return h
    }

    @Test
    fun readsFramesWhateverTheChunkSize() {
        val (bytes, offsets) = mp3(500, seed = 1)
        val whole = read(bytes, bytes.size)
        val small = read(bytes, 7)
        assertEquals(500, whole.count)
        assertEquals(500, small.count)
        assertEquals(44_100, whole.sampleRate)
        assertEquals(1152, whole.samplesPerFrame)
        assertTrue(whole.constantBitrate)
        for (i in 0 until 500) {
            assertEquals(whole.hash(i), small.hash(i))
            assertEquals(offsets[i], small.offset(i))
        }
        // 500 frames of 1152 samples at 44.1 kHz.
        assertEquals(500L * 1152 * 1000 / 44_100, whole.durationMs())
    }

    @Test
    fun infoFrameIsNotCountedAndMp4IsUnsupported() {
        val (bytes, offsets) = mp3(50, seed = 2, info = true)
        val h = read(bytes, 1000)
        assertEquals(50, h.count)
        assertEquals(offsets[0], h.offset(0))
        assertTrue(h.constantBitrate)

        val mp4 = ByteArray(4096).also { byteArrayOf(0, 0, 0, 0x20, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()).copyInto(it) }
        assertTrue(read(mp4, 512).unsupported)
    }

    @Test
    fun sameFramesHashAlikeInDifferentFiles() {
        val (ad, _) = mp3(60, seed = 3, id3 = false)
        val (one, _) = mp3(80, seed = 4)
        val (two, _) = mp3(90, seed = 5)
        val a = read(one + ad, 333)
        val b = read(two + ad, 4096)
        assertEquals(140, a.count)
        assertEquals(150, b.count)
        for (i in 0 until 60) assertEquals(a.hash(80 + i), b.hash(90 + i))
        assertFalse(a.hash(0) == b.hash(0))
    }

    // ---- comparing copies ----------------------------------------------------------------

    @Test
    fun secondCopyRevealsTheAdsOfTheFirst() {
        val c1 = part(900); val c2 = part(1200); val c3 = part(700)
        val x = part(300); val y = part(500); val z = part(260); val w = part(400)
        val a = join(x, c1, y, c2, c3)
        val b = join(z, c1, c2, w, c3)
        val result = InsertedAdMatcher.compareCopies(a, a.size, b, b.size, minFrames = 100)
        assertEquals(listOf(range(0, 300), range(1200, 500)), result.inserted)
    }

    @Test
    fun anAdInAnotherPlaceOfTheSecondCopyStillCounts() {
        val c1 = part(1000); val c2 = part(1000); val m = part(400)
        val a = join(c1, m, c2)
        val b = join(m, c1, c2)
        val result = InsertedAdMatcher.compareCopies(a, a.size, b, b.size, minFrames = 100)
        assertEquals(listOf(range(1000, 400)), result.inserted)
    }

    @Test
    fun anAdBothCopiesShareBetweenOtherAdsIsOffered() {
        val c0 = part(1500); val c1 = part(1500); val s = part(1100)
        val a = join(c0, part(300), s, part(400), c1)
        val b = join(c0, part(350), s, part(250), c1)
        val result = InsertedAdMatcher.compareCopies(a, a.size, b, b.size, minFrames = 100)
        assertEquals(listOf(range(1500, 300), range(2900, 400)), result.inserted)
        val between = InsertedAdMatcher.sandwiched(result, gapFrames = 80, maxFrames = 2900)
        assertEquals(listOf(InsertedAdMatcher.Run(1800, 1850, 1100)), between)
        // The episode's own parts are never offered: they have no added frames on both sides.
        assertTrue(InsertedAdMatcher.sandwiched(result, gapFrames = 80, maxFrames = 1000).isEmpty())
    }

    @Test
    fun copiesThatShareNothingGiveNoResult() {
        val a = part(2000); val b = part(2000)
        assertTrue(InsertedAdMatcher.compareCopies(a, a.size, b, b.size, minFrames = 100).inserted.isEmpty())
    }

    @Test
    fun silenceDoesNotMatch() {
        val silence = LongArray(500) { 0x4L }
        val a = join(part(300), silence, part(300))
        val b = join(part(300), silence, part(300))
        assertTrue(InsertedAdMatcher.runs(a, a.size, b, b.size).isEmpty())
    }

    // ---- other episodes and the library ---------------------------------------------------

    @Test
    fun framesSharedWithAnotherEpisodeAreAds() {
        val ad = part(1200)
        val one = join(part(4000), ad, part(5000))
        val two = join(part(3000), part(800), ad, part(6000))
        val shared = InsertedAdMatcher.sharedWithOtherEpisode(one, one.size, two, two.size, maxRunFrames = 14_000)
        assertEquals(listOf(range(4000, 1200)), shared)
    }

    @Test
    fun theSameRecordingUnderAnotherEpisodeIsNotTakenForAds() {
        val recording = part(20_000)
        val one = join(part(500), recording)
        val two = join(part(700), recording)
        assertTrue(InsertedAdMatcher.sharedWithOtherEpisode(one, one.size, two, two.size, maxRunFrames = 14_000).isEmpty())
        // Shorter pieces that together make most of the episode are the same recording as well.
        val pieces = List(6) { part(2000) }
        val three = join(*pieces.toTypedArray())
        val four = join(pieces[0], part(300), pieces[1], pieces[2], part(300), pieces[3], pieces[4], pieces[5])
        assertTrue(InsertedAdMatcher.sharedWithOtherEpisode(three, three.size, four, four.size, maxRunFrames = 14_000).isEmpty())
    }

    @Test
    fun libraryFindsKnownAdsAnywhere() {
        val adOne = part(900); val adTwo = part(1300)
        val library = InsertedAdMatcher.AdLibrary(listOf(adOne, adTwo))
        val episode = join(part(2000), adTwo, part(3000), adOne.copyOfRange(100, 900), part(1000))
        val found = library.match(episode, episode.size).sortedBy { it.range.first }
        assertEquals(listOf(InsertedAdMatcher.AdLibrary.Match(range(2000, 1300), 1), InsertedAdMatcher.AdLibrary.Match(range(6300, 800), 0)), found)
        assertTrue(library.match(part(5000), 5000).isEmpty())
    }

    @Test
    fun rangeHelpers() {
        assertEquals(listOf(0..30, 50..59), InsertedAdMatcher.merge(listOf(10..20, 0..5, 6..30, 50..59, 90..91), joinGap = 0, minLength = 5))
        assertEquals(listOf(0..59), InsertedAdMatcher.merge(listOf(0..30, 40..59), joinGap = 10, minLength = 1))
        assertEquals(listOf(0..9, 21..30), InsertedAdMatcher.subtract(listOf(0..30), listOf(10..20)))
        assertEquals(6, InsertedAdMatcher.overlap(listOf(0..10), listOf(5..20)))
    }

    // ---- skipping -------------------------------------------------------------------------

    @Test
    fun insertedAdsJoinSponsorSegments() {
        val sponsor = listOf(SponsorSegments.Segment(10_000, 40_000, SponsorSegments.SPONSOR, "s1"))
        val inserted = listOf(
            SponsorSegments.Segment(0, 9_500, InsertedAds.CATEGORY, "ad:0"),
            SponsorSegments.Segment(100_000, 190_000, InsertedAds.CATEGORY, "ad:100000"),
            SponsorSegments.Segment(299_500, 330_000, InsertedAds.CATEGORY, "ad:299500"),
        )
        val all = SponsorSegments.combine(sponsor, inserted, durationMs = 300_000)
        assertEquals(2, all.size)
        assertEquals(SponsorSegments.Segment(0, 40_000, SponsorSegments.SPONSOR, "ad:0+s1"), all[0])
        assertEquals(SponsorSegments.Segment(100_000, 190_000, InsertedAds.CATEGORY, "ad:100000"), all[1])
    }

    @Test
    fun aReplacedTrackerKeepsWhatWasHandled() {
        val first = SponsorSkipTracker(listOf(SponsorSegments.Segment(0, 30_000, InsertedAds.CATEGORY, "ad:0")))
        assertEquals("ad:0", first.due(2_000)?.uuid)
        // More of the same part was found and a new part appeared: the handled part stays handled.
        val second = SponsorSkipTracker(
            listOf(
                SponsorSegments.Segment(0, 45_000, InsertedAds.CATEGORY, "ad:0"),
                SponsorSegments.Segment(60_000, 90_000, InsertedAds.CATEGORY, "ad:60000"),
            ),
            first.handled(),
        )
        assertEquals(null, second.due(5_000))
        assertEquals("ad:60000", second.due(61_000)?.uuid)
    }
}
