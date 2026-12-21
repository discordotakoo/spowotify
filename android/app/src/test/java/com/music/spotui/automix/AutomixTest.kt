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

package com.music.spotui.automix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class AutomixTest {
    private val q = AutomixLevels::quantize

    /** 10 ms levels of a click track: [bpm] beats from [firstMs], over [base] dB. */
    private fun clicks(seconds: Int, bpm: Double, firstMs: Int = 0, base: Double = -40.0): Pair<ByteArray, ByteArray> {
        val hops = seconds * 100
        val level = ByteArray(hops) { q(base) }
        val low = ByteArray(hops) { q(base - 6) }
        val period = 6000.0 / bpm
        var t = firstMs / 10.0
        while (t < hops) {
            val i = t.toInt()
            level[i] = q(-10.0); low[i] = q(-12.0)
            if (i + 1 < hops) { level[i + 1] = q(-20.0); low[i + 1] = q(-22.0) }
            t += period
        }
        return level to low
    }

    @Test
    fun levelsRoundTripInHalfDecibels() {
        assertEquals(-20.0, AutomixLevels.dequantize(q(-20.0)), 0.01)
        assertEquals(-20.5, AutomixLevels.dequantize(q(-20.4)), 0.01)
        assertEquals(AutomixLevels.FLOOR_DB, AutomixLevels.dequantize(q(-200.0)), 0.01)
        val steps = AutomixLevels.downsample(ByteArray(10) { q(-30.0) }, 0, 10, 5)
        assertEquals(2, steps.size)
        assertEquals(-30.0, AutomixLevels.dequantize(steps[0]), 0.01)
    }

    @Test
    fun findsTheTempoOfAClickTrack() {
        for (bpm in listOf(96.0, 120.0, 128.0, 140.0)) {
            val (level, low) = clicks(60, bpm)
            val tempo = AutomixTempo.estimate(level, low, 0, level.size)
            assertNotNull(tempo)
            assertEquals("bpm for $bpm", bpm, tempo!!.bpm, bpm * 0.015)
            assertTrue("confidence for $bpm was ${tempo.confidence}", tempo.confidence >= 0.5)
        }
    }

    @Test
    fun noiseHasNoClearTempo() {
        val random = Random(7)
        val level = ByteArray(6000) { q(-40.0 + random.nextDouble() * 8) }
        val low = ByteArray(6000) { q(-46.0 + random.nextDouble() * 8) }
        val tempo = AutomixTempo.estimate(level, low, 0, level.size)
        assertTrue("noise confidence ${tempo?.confidence}", tempo == null || tempo.confidence < 0.5)
    }

    @Test
    fun placesTheBeatGrid() {
        val (level, low) = clicks(40, 120.0, firstMs = 230)
        val phase = AutomixTempo.phase(level, low, 0, level.size, 120.0)
        assertEquals(23, phase)
        val later = AutomixTempo.phase(level, low, 1000, level.size, 120.0)
        // Beats fall at 230 + 500 k ms; the first one after 10 s is at 10 230 ms.
        assertEquals(23, later)
    }

    @Test
    fun foldsTemposIntoOneOctave() {
        assertEquals(128.0, AutomixTempo.alignTempoOctave(126.0, 64.0), 1e-9)
        assertEquals(70.0, AutomixTempo.alignTempoOctave(70.0, 140.0), 1e-9)
        assertEquals(100.0, AutomixTempo.alignTempoOctave(120.0, 100.0), 1e-9)
    }

    @Test
    fun meterPlacesRunsThatBeginWhereExpected() {
        val meter = AutomixMeter()
        meter.flush(44_100)
        meter.track("song")
        val frame = FloatArray(2)
        repeat(22_050) { i ->
            val v = (0.5 * sin(i * 2 * Math.PI * 440 / 44_100)).toFloat()
            frame[0] = v; frame[1] = v
            meter.add(frame, 2)
        }
        // Half a second reached the processor while the speaker has played 0.3 s.
        assertTrue(meter.observe(300, 200_000, 0))
        assertEquals(0L, meter.runStartMs())
        assertFalse(meter.observe(400, 200_000, 0))
        // A run that began far from the expected start stays unplaced.
        meter.flush(44_100)
        repeat(4410) { meter.add(frame, 2) }
        assertTrue(meter.observe(90_100, 200_000, 0))
        assertEquals(AutomixMeter.UNKNOWN, meter.runStartMs())
        meter.flush(44_100)
        repeat(4410) { meter.add(frame, 2) }
        assertTrue(meter.observe(8_000, 200_000, 8_000))
        assertEquals(8_000L, meter.runStartMs())
    }

    @Test
    fun meterMeasuresLevel() {
        val meter = AutomixMeter()
        meter.flush(48_000)
        val frame = FloatArray(1)
        repeat(48_000 * 25) { i ->
            frame[0] = (0.5 * sin(i * 2 * Math.PI * 1000 / 48_000)).toFloat()
            meter.add(frame, 1)
        }
        // A sine at half scale has a mean square of 0.125, about -9 dB.
        assertEquals(-9.0, meter.recentDb(1000).toDouble(), 0.6)
        assertEquals(-9.0, meter.referenceDb().toDouble(), 0.6)
    }

    /** A 10 ms run for a song of [seconds], with the loudness given per second by [shape]. */
    private fun run(seconds: Int, startMs: Long = 0, durationMs: Long = seconds * 1000L, shape: (Int) -> Double): AutomixMeter.Run {
        val hops = ((seconds * 1000L - startMs) / 10).toInt()
        val level = ByteArray(hops) { q(shape(((startMs + it * 10L) / 1000).toInt())) }
        val low = ByteArray(hops) { q(shape(((startMs + it * 10L) / 1000).toInt()) - 8) }
        return AutomixMeter.Run("song", startMs, durationMs, false, level, low, hops)
    }

    @Test
    fun mergeKeepsHeadTailAndReference() {
        val full = run(200) { s -> if (s < 2) -100.0 else -12.0 }
        val shape = TrackShape.merge(null, full, 1)!!
        assertEquals(1200, shape.head.size)
        assertTrue(shape.tailComplete)
        assertEquals(200_000L, shape.tailEndMs)
        assertEquals(1200, shape.tail.size)
        assertEquals(-12.0, shape.refDb.toDouble(), 0.6)
        val copy = TrackShape.parse(shape.json())!!
        assertEquals(shape.tailEndMs, copy.tailEndMs)
        assertTrue(copy.head.contentEquals(shape.head))
        assertTrue(copy.tailLow.contentEquals(shape.tailLow))
        assertEquals(shape.refDb, copy.refDb, 0.001f)

        // A short run that starts later adds nothing the shape does not already have.
        val partial = run(100, startMs = 30_000, durationMs = 200_000) { -12.0 }
        val merged = TrackShape.merge(shape, partial, 2)!!
        assertTrue(merged.tail.contentEquals(shape.tail))
        assertTrue(merged.head.contentEquals(shape.head))
    }

    @Test
    fun aDifferentRecordingStartsAFreshShape() {
        val first = TrackShape.merge(null, run(200) { -12.0 }, 1)!!
        val other = TrackShape.merge(first, run(150) { -15.0 }, 2)!!
        assertEquals(150_000L, other.durationMs)
        assertEquals(-15.0, other.refDb.toDouble(), 0.6)
    }

    private fun shape(
        durationMs: Long,
        level: (Long) -> Double,
        low: (Long) -> Double = { level(it) - 8 },
        bpm: Float = 0f,
        confidence: Float = 0f,
        headBeat: Long = -1,
        tailBeat: Long = -1,
        tailEnd: Long = durationMs,
    ): TrackShape {
        val step = TrackShape.STEP_MS
        val headSteps = (minOf(60_000L, durationMs) / step).toInt()
        val tailStart = maxOf(0L, tailEnd - 60_000)
        val tailSteps = ((tailEnd - tailStart) / step).toInt()
        return TrackShape(
            "k", durationMs,
            ByteArray(headSteps) { q(level(it.toLong() * step)) }, ByteArray(headSteps) { q(low(it.toLong() * step)) },
            ByteArray(tailSteps) { q(level(tailStart + it.toLong() * step)) }, ByteArray(tailSteps) { q(low(tailStart + it.toLong() * step)) },
            tailEnd, -12f, 20_000, bpm, confidence, headBeat, tailBeat, 1,
        )
    }

    @Test
    fun blendsAcrossAFadeOutAndSkipsASilentIntro() {
        // The outgoing song fades out over its last 10 seconds (from -12 dB to silence).
        val outgoing = shape(200_000, { t -> if (t < 190_000) -12.0 else -12.0 - (t - 190_000) / 10_000.0 * 60 })
        // The incoming song is silent for 3 seconds and then plays a soft 4 second intro.
        val incoming = shape(180_000, { t -> if (t < 3_000) -100.0 else if (t < 7_000) -24.0 else -12.0 })
        val plan = AutomixPlanner.plan(outgoing, incoming, 200_000, 8_000)!!
        assertEquals(AutomixStyle.SMOOTH, plan.style)
        // The fade-out is quiet from about 191 s and silent from about 195 s; the intro is about 4 s.
        assertTrue("fade ${plan.fadeMs}", plan.fadeMs in 3_500..4_800)
        assertEquals(2_800L, plan.incomingStartMs)
        assertTrue("mix out ${plan.mixOutAtMs}", plan.mixOutAtMs in 190_500L..191_800L)
    }

    @Test
    fun hardEdgesGetAQuickBlendBeforeTrailingSilence() {
        // Full volume until 195 s, then 5 seconds of silence.
        val outgoing = shape(200_000, { t -> if (t < 195_000) -12.0 else -100.0 })
        val incoming = shape(180_000, { -12.0 })
        val plan = AutomixPlanner.plan(outgoing, incoming, 200_000, 10_000)!!
        assertEquals(AutomixStyle.QUICK, plan.style)
        assertEquals(AutomixPlanner.QUICK_FADE_MS, plan.fadeMs)
        assertEquals(0L, plan.incomingStartMs)
        assertTrue("mix out ${plan.mixOutAtMs}", abs(plan.mixOutAtMs - 192_000) <= 600)
        assertFalse(plan.bassSwap)
    }

    @Test
    fun matchingTemposBlendOnTheBeat() {
        val outgoing = shape(200_000, { t -> if (t < 195_000) -12.0 else -100.0 }, bpm = 120f, confidence = 0.8f, tailBeat = 150_250)
        val incoming = shape(180_000, { t -> if (t < 1_000) -100.0 else -12.0 }, bpm = 120f, confidence = 0.8f, headBeat = 1_020)
        val plan = AutomixPlanner.plan(outgoing, incoming, 200_000, 8_000)!!
        assertEquals(AutomixStyle.BEAT, plan.style)
        // Whole bars of four 500 ms beats.
        assertEquals(0, plan.fadeMs % 2_000)
        assertTrue(plan.fadeMs in 2_000..8_000)
        assertEquals(0L, (plan.mixOutAtMs - 150_250) % 500)
        assertEquals(1_020L, plan.incomingStartMs)
    }

    @Test
    fun distantTemposDoNotBlendOnTheBeat() {
        val outgoing = shape(200_000, { t -> if (t < 195_000) -12.0 else -100.0 }, bpm = 120f, confidence = 0.8f, tailBeat = 150_000)
        val incoming = shape(180_000, { -12.0 }, bpm = 126f, confidence = 0.8f, headBeat = 0)
        val plan = AutomixPlanner.plan(outgoing, incoming, 200_000, 8_000)!!
        assertEquals(AutomixStyle.QUICK, plan.style)
    }

    @Test
    fun aLongAudibleOutroIsCutByAtMostTwelveSeconds() {
        // The last 40 seconds are quiet (8 dB below the song's level) but still audible.
        val outgoing = shape(200_000, { t -> if (t < 160_000) -12.0 else -20.0 })
        val incoming = shape(180_000, { -12.0 })
        val plan = AutomixPlanner.plan(outgoing, incoming, 200_000, 8_000)!!
        val cut = AutomixPlanner.audibleMs(outgoing, plan.mixOutAtMs + plan.fadeMs, 200_000, -12.0)
        assertTrue("cut $cut ms", cut <= AutomixPlanner.MAX_DISCARDED_MS)
        assertEquals(8_000, plan.fadeMs)
        assertTrue("mix out ${plan.mixOutAtMs}", plan.mixOutAtMs in 179_750L..180_500L)
    }

    @Test
    fun bassHeavyNeighboursSwapTheirLowEnds() {
        val outgoing = shape(200_000, { t -> if (t < 190_000) -12.0 else -20.0 }, low = { t -> if (t < 190_000) -14.0 else -22.0 })
        val incoming = shape(180_000, { t -> if (t < 6_000) -20.0 else -12.0 }, low = { t -> if (t < 6_000) -22.0 else -14.0 })
        val plan = AutomixPlanner.plan(outgoing, incoming, 200_000, 8_000)!!
        assertTrue(plan.fadeMs >= 4_000)
        assertTrue(plan.bassSwap)
        val thin = shape(180_000, { t -> if (t < 6_000) -20.0 else -12.0 }, low = { -50.0 })
        assertFalse(AutomixPlanner.plan(outgoing, thin, 200_000, 8_000)!!.bassSwap)
    }

    @Test
    fun anUnfinishedTailIsOnlyUsedWhenItEndsQuietly() {
        val loud = shape(200_000, { -12.0 }, tailEnd = 185_000)
        assertNull(AutomixPlanner.plan(loud, null, 200_000, 8_000))
        val quiet = shape(200_000, { t -> if (t < 180_000) -12.0 else -30.0 }, tailEnd = 185_000)
        assertNotNull(AutomixPlanner.plan(quiet, null, 200_000, 8_000))
        assertNull(AutomixPlanner.plan(null, null, 200_000, 8_000))
    }

    @Test
    fun liveRuleWaitsForTheEnding() {
        // Far from the end: wait.
        assertEquals(0, AutomixPlanner.liveFade(60_000, -12f, -12f, -12f, 8_000))
        // Loud near the end: wait until the longest blend fits.
        assertEquals(0, AutomixPlanner.liveFade(15_000, -12f, -12f, -12f, 8_000))
        assertEquals(7_900, AutomixPlanner.liveFade(7_900, -12f, -12f, -12f, 8_000))
        // Fading well below the song's level within the last 20 seconds: start now.
        assertEquals(8_000, AutomixPlanner.liveFade(15_000, -25f, -21f, -12f, 8_000))
        // Silence near the end: a quick blend.
        assertEquals(AutomixPlanner.QUICK_FADE_MS, AutomixPlanner.liveFade(15_000, -60f, -40f, -12f, 8_000))
        // Without a reference level the live rule keeps the usual timing.
        assertEquals(0, AutomixPlanner.liveFade(15_000, -60f, -40f, Float.NaN, 8_000))
    }
}
