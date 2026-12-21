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

package com.music.spotui.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ReverbTest {

    private val rate = 48_000

    /** Feeds one impulse and returns the left and right reverb output for [frames] frames. */
    private fun impulse(reverb: Reverb, frames: Int): Pair<FloatArray, FloatArray> {
        val left = FloatArray(frames)
        val right = FloatArray(frames)
        for (i in 0 until frames) {
            val x = if (i == 0) 1f else 0f
            reverb.run(x, x)
            left[i] = reverb.outL
            right[i] = reverb.outR
        }
        return left to right
    }

    private fun firstSound(samples: FloatArray): Int = samples.indexOfFirst { abs(it) > 1e-9f }

    @Test
    fun preDelayHoldsTheTailBack() {
        val plain = Reverb().apply { configure(rate, 0.5f, 0.5f, 0f, 0f, 0f) }
        val delayed = Reverb().apply { configure(rate, 0.5f, 0.5f, 50f, 0f, 0f) }
        val start = firstSound(impulse(plain, rate).first)
        val later = firstSound(impulse(delayed, rate).first)
        // The shortest comb is 1116 samples at 44.1 kHz; 50 ms is 2400 samples at 48 kHz.
        assertEquals(Math.round(1116 * rate / 44100.0).toInt(), start)
        assertEquals(start + 2400, later)
    }

    @Test
    fun longerDecayLeavesMoreTail() {
        fun tail(decay: Float): Double {
            val reverb = Reverb().apply { configure(rate, 0.5f, decay, 0f, 0f, 0f) }
            val (left, _) = impulse(reverb, rate * 2)
            return left.drop(rate).sumOf { (it * it).toDouble() }
        }
        assertTrue(tail(0.9f) > tail(0.3f) * 10)
    }

    @Test
    fun dampingDarkensTheTail() {
        fun roughness(damping: Float): Double {
            val reverb = Reverb().apply { configure(rate, 0.5f, 0.6f, 0f, damping, 0f) }
            val (left, _) = impulse(reverb, rate / 2)
            var change = 0.0
            var energy = 0.0
            for (i in 1 until left.size) {
                change += ((left[i] - left[i - 1]) * (left[i] - left[i - 1])).toDouble()
                energy += (left[i] * left[i]).toDouble()
            }
            return change / energy
        }
        assertTrue(roughness(0.05f) > roughness(0.9f))
    }

    @Test
    fun narrowWidthBringsTheSidesTogether() {
        fun difference(width: Float): Double {
            val reverb = Reverb().apply { configure(rate, 0.5f, 0.6f, 0f, 0f, width) }
            val (left, right) = impulse(reverb, rate / 2)
            return left.indices.sumOf { abs(left[it] - right[it]).toDouble() }
        }
        assertTrue(difference(1f) > difference(0.02f) * 20)
    }

    @Test
    fun zeroMeansTheEarlierSound() {
        assertEquals(0.3f, Reverb.damping(0.5f, 0f), 1e-6f)
        assertEquals(0.2f, Reverb.damping(1f, 0f), 1e-6f)
        assertEquals(0.45f, Reverb.damping(0.5f, 0.5f), 1e-6f)
        val auto = Reverb().apply { configure(rate, 0.4f, 0.5f, 0f, 0f, 0f) }
        val seventy = Reverb().apply { configure(rate, 0.4f, 0.5f, 0f, 0f, Reverb.AUTO_WIDTH) }
        val (a, _) = impulse(auto, 4000)
        val (b, _) = impulse(seventy, 4000)
        assertTrue(a.contentEquals(b))
    }

    @Test
    fun offWithoutMix() {
        val reverb = Reverb()
        assertFalse(reverb.configure(rate, 0f, 0.5f, 20f, 0.3f, 0.5f))
        assertFalse(reverb.on())
        assertTrue(reverb.configure(rate, 0.1f, 0.5f, 20f, 0.3f, 0.5f))
        assertTrue(reverb.on())
    }

    @Test
    fun decayReadsAsSeconds() {
        assertEquals("0.6 s", Reverb.decayText(0f))
        assertEquals("1.2 s", Reverb.decayText(0.5f))
        assertEquals("11 s", Reverb.decayText(1f))
    }

    @Test
    fun presetsAreFound() {
        for (i in Reverb.VALUES.indices) {
            val v = Reverb.VALUES[i]
            assertEquals(i, Reverb.preset(v[0], v[1], v[2], v[3], v[4]))
        }
        assertEquals(-1, Reverb.preset(0.5f, 0.5f, 0f, 0f, 0f))
    }
}
