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
package com.music.spotui.karaoke

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class MdxStftTest {

    @Test
    fun fftMatchesTheDefinition() {
        val stft = MdxStft()
        val n = MdxStft.N_FFT
        val random = Random(7)
        val re = DoubleArray(n) { random.nextDouble(-1.0, 1.0) }
        val im = DoubleArray(n) { random.nextDouble(-1.0, 1.0) }
        val xr = re.copyOf()
        val xi = im.copyOf()
        stft.fft(xr, xi, inverse = false)
        for (k in listOf(0, 1, 2, 3, 17, 1024, 2047, 2048, 3071, 3072, 4097, 6143)) {
            var sr = 0.0
            var si = 0.0
            for (t in 0 until n) {
                val a = -2.0 * PI * k * t / n
                sr += re[t] * cos(a) - im[t] * sin(a)
                si += re[t] * sin(a) + im[t] * cos(a)
            }
            assertEquals("re[$k]", sr, xr[k], 1e-6)
            assertEquals("im[$k]", si, xi[k], 1e-6)
        }
    }

    @Test
    fun forwardThenInverseGivesBackAudioInsideTheModelBand() {
        val stft = MdxStft()
        val left = FloatArray(MdxStft.CHUNK) { (0.4 * sin(2 * PI * 440.0 * it / 44_100) + 0.2 * sin(2 * PI * 3_000.0 * it / 44_100)).toFloat() }
        val right = FloatArray(MdxStft.CHUNK) { (0.3 * cos(2 * PI * 1_234.0 * it / 44_100)).toFloat() }
        val spec = FloatArray(4 * MdxStft.DIM_F * MdxStft.DIM_T)
        stft.forward(left, right, spec)
        val outLeft = FloatArray(MdxStft.CHUNK)
        val outRight = FloatArray(MdxStft.CHUNK)
        stft.inverse(spec, outLeft, outRight)
        var worst = 0f
        for (i in MdxStft.TRIM until MdxStft.CHUNK - MdxStft.TRIM) {
            worst = maxOf(worst, abs(outLeft[i] - left[i]), abs(outRight[i] - right[i]))
        }
        assertTrue("largest difference $worst", worst < 2e-3f)
    }

    @Test
    fun forwardKeepsLeftAndRightApart() {
        val stft = MdxStft()
        val left = FloatArray(MdxStft.CHUNK) { sin(2 * PI * 1_000.0 * it / 44_100).toFloat() }
        val right = FloatArray(MdxStft.CHUNK)
        val spec = FloatArray(4 * MdxStft.DIM_F * MdxStft.DIM_T)
        stft.forward(left, right, spec)
        val plane = MdxStft.DIM_F * MdxStft.DIM_T
        var leftEnergy = 0.0
        var rightEnergy = 0.0
        for (i in 0 until plane) {
            leftEnergy += spec[i] * spec[i] + spec[plane + i] * spec[plane + i]
            rightEnergy += spec[2 * plane + i] * spec[2 * plane + i] + spec[3 * plane + i] * spec[3 * plane + i]
        }
        assertTrue(leftEnergy > 1e6)
        assertTrue("right energy $rightEnergy", rightEnergy < leftEnergy * 1e-9)
    }

    @Test
    fun correlationFindsTheCaptureInsideTheReference() {
        val random = Random(3)
        val reference = FloatArray(60_000) { random.nextFloat() * 2f - 1f }
        val capture = reference.copyOfRange(23_456, 23_456 + 16_384)
        val match = KaraokeStems.correlate(capture, reference)
        assertNotNull(match)
        assertEquals(23_456, match!!.first)
        assertTrue(match.second > 0.99f)
    }

    @Test
    fun correlationRefusesSilenceAndUnrelatedAudio() {
        val random = Random(5)
        val reference = FloatArray(60_000) { random.nextFloat() * 2f - 1f }
        assertNull(KaraokeStems.correlate(FloatArray(16_384), reference))
        val other = FloatArray(16_384) { random.nextFloat() * 2f - 1f }
        assertNull(KaraokeStems.correlate(other, reference))
    }
}
