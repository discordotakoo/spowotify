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
package com.music.spotui.plugin.host.dispatch

import com.music.spotui.plugin.host.dispatch.OrderAdvice.Measure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Robolectric supplies org.json, which SourceTimings uses to save its samples.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OrderAdviceTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun m(id: String, rate: Double, served: Long, unserved: Long = served) =
        Measure(id, rate, served, unserved, samples = 10)

    @Test
    fun suggestsMovingAFasterSourceAhead() {
        val measures = mapOf(
            "noteburner" to m("noteburner", 0.9, 4_800L),
            "spotiflac" to m("spotiflac", 0.9, 1_200L),
        )
        val advice = OrderAdvice.advise(listOf("noteburner", "direct", "spotiflac"), measures, losslessTier = false) { false }
        assertNotNull(advice)
        advice!!
        // Unmeasured Direct stays right after NoteBurner, the source it follows now.
        assertEquals(listOf("spotiflac", "noteburner", "direct"), advice.suggested)
        assertTrue(advice.savingMs >= OrderAdvice.MIN_SAVING_MS)
    }

    @Test
    fun noSourceIsMovedAheadOfAnUnmeasuredOne() {
        val lossless = setOf("spotiflac")
        val measures = mapOf(
            "spotiflac" to m("spotiflac", 0.0, 20L),
            "jiosaavn" to m("jiosaavn", 0.0, 500L),
            "noteburner" to m("noteburner", 1.0, 40L),
            "youtube" to m("youtube", 0.8, 2_100L),
        )
        val advice = OrderAdvice.advise(
            listOf("spotiflac", "jiosaavn", "noteburner", "direct", "youtube"),
            measures,
            losslessTier = true,
        ) { it in lossless }!!
        // JioSaavn, which never had the song, goes last. YouTube stays after Direct, which has no
        // measurements, and Direct stays after NoteBurner.
        assertEquals(listOf("spotiflac", "noteburner", "direct", "youtube", "jiosaavn"), advice.suggested)
    }

    @Test
    fun unmeasuredSourcesAheadOfEveryMeasuredOneKeepTheirPlaces() {
        val measures = mapOf(
            "a" to m("a", 0.2, 800L, 2_500L),
            "b" to m("b", 0.95, 1_800L),
        )
        val advice = OrderAdvice.advise(listOf("x", "a", "y", "b"), measures, losslessTier = false) { false }!!
        assertEquals(listOf("x", "b", "a", "y"), advice.suggested)
    }

    @Test
    fun keepsLosslessSourcesAheadAtALosslessTier() {
        val lossless = setOf("monochrome", "spotiflac")
        val measures = mapOf(
            "noteburner" to m("noteburner", 1.0, 300L),
            "monochrome" to m("monochrome", 0.8, 6_000L, 2_000L),
            "spotiflac" to m("spotiflac", 0.8, 1_500L, 1_000L),
        )
        val advice = OrderAdvice.advise(
            listOf("monochrome", "spotiflac", "noteburner"),
            measures,
            losslessTier = true,
        ) { it in lossless }!!
        // NoteBurner is fastest but returns compressed audio, so it stays after the lossless sources.
        assertEquals(listOf("spotiflac", "monochrome", "noteburner"), advice.suggested)
    }

    @Test
    fun makesNoSuggestionForASmallDifference() {
        val measures = mapOf(
            "a" to m("a", 1.0, 1_000L),
            "b" to m("b", 1.0, 900L),
        )
        assertNull(OrderAdvice.advise(listOf("a", "b"), measures, losslessTier = false) { false })
    }

    @Test
    fun aSourceThatRarelyHasTheSongMovesBehindOneThatUsuallyDoes() {
        val measures = mapOf(
            // Quick, but usually has no copy: time is spent and the next source is asked anyway.
            "a" to m("a", 0.2, 800L, 2_500L),
            "b" to m("b", 0.95, 1_800L),
        )
        val advice = OrderAdvice.advise(listOf("a", "b"), measures, losslessTier = false) { false }!!
        assertEquals(listOf("b", "a"), advice.suggested)
    }

    @Test
    fun ignoresSourcesWithTooFewSamples() {
        val timings = SourceTimings(null)
        repeat(OrderAdvice.MIN_SAMPLES - 1) { timings.record("x", false, SourceTimings.Outcome.SERVED, 500L) }
        assertNull(OrderAdvice.measureOf(timings.summary("x", false)))
        timings.record("x", false, SourceTimings.Outcome.MISSING, 900L)
        val measure = OrderAdvice.measureOf(timings.summary("x", false))!!
        assertEquals(0.75, measure.servedRate, 1e-9)
        assertEquals(500L, measure.servedMs)
        assertEquals(900L, measure.unservedMs)
    }

    @Test
    fun aSourceThatNeverReturnsAudioMovesBehindOnesThatDo() {
        val timings = SourceTimings(null)
        // Six slow lookups with no audio, as from an extension whose upstream service is down.
        repeat(6) { timings.record("broken", true, SourceTimings.Outcome.FAILED, 7_000L) }
        val broken = OrderAdvice.measureOf(timings.summary("broken", true))!!
        assertEquals(0.0, broken.servedRate, 1e-9)
        assertEquals(7_000L, broken.unservedMs)
        val measures = mapOf(
            "broken" to broken,
            "spotiflac" to m("spotiflac", 0.9, 900L),
        )
        val advice = OrderAdvice.advise(listOf("broken", "spotiflac"), measures, losslessTier = true) { true }!!
        assertEquals(listOf("spotiflac", "broken"), advice.suggested)
        assertTrue(advice.savingMs >= 6_000L)
    }

    @Test
    fun anInstantFailureIsNotWorthAnOrderChange() {
        // A source that fails in a few milliseconds costs almost nothing when asked first.
        val measures = mapOf(
            "quickfail" to Measure("quickfail", 0.0, 20L, 20L, samples = 8),
            "spotiflac" to m("spotiflac", 0.9, 900L),
        )
        assertNull(OrderAdvice.advise(listOf("quickfail", "spotiflac"), measures, losslessTier = true) { true })
    }

    @Test
    fun timingsSurviveARestartAndKeepTiersApart() {
        val file = folder.root.resolve("source-timings.json")
        val first = SourceTimings(file)
        first.record("monochrome", true, SourceTimings.Outcome.SERVED, 4_000L)
        first.record("monochrome", false, SourceTimings.Outcome.FAILED, 100L)
        // Saving runs on a background thread; wait for it.
        val deadline = System.currentTimeMillis() + 5_000L
        while (!file.isFile && System.currentTimeMillis() < deadline) Thread.sleep(20)
        Thread.sleep(100)
        val second = SourceTimings(file)
        val lossless = second.summary("monochrome", true)
        assertEquals(1, lossless.served)
        assertEquals(4_000L, lossless.medianServedMs)
        assertEquals(1, second.summary("monochrome", false).failed)
    }
}
