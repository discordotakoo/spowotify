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

package com.music.spotui.lossless

import java.io.File
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LosslessCheckTest {

    private fun fixture(name: String): ByteArray =
        requireNotNull(javaClass.classLoader?.getResourceAsStream("lossless/$name")) { "missing fixture $name" }.readBytes()

    /** Decodes [bytes] completely and compares the samples with the MD5 that the encoder stored. */
    private fun assertDecodesExactly(bytes: ByteArray) {
        val info = assertNotNullValue(FlacReader.streamInfo(bytes))
        val md5 = MessageDigest.getInstance("MD5")
        val width = (info.bitsPerSample + 7) / 8
        var total = 0L
        FlacReader.decode(bytes, 4, bytes.size, info) { frame ->
            val out = ByteArray(frame.blockSize * info.channels * width)
            var p = 0
            for (i in 0 until frame.blockSize) {
                for (ch in 0 until info.channels) {
                    val v = frame.samples[ch][i]
                    for (b in 0 until width) out[p++] = (v shr (8 * b)).toByte()
                }
            }
            md5.update(out)
            total += frame.blockSize
            true
        }
        assertEquals(info.totalSamples, total)
        assertTrue("decoded samples differ from the stored MD5", md5.digest().contentEquals(info.md5))
    }

    private fun <T> assertNotNullValue(value: T?): T {
        assertNotNull(value)
        return value!!
    }

    @Test
    fun decodesSixteenBitStereoExactly() = assertDecodesExactly(fixture("tone_16_44_stereo.flac"))

    @Test
    fun decodesTwentyFourBitHighRateExactly() = assertDecodesExactly(fixture("tone_24_96_stereo.flac"))

    @Test
    fun decodesMonoExactly() = assertDecodesExactly(fixture("tone_16_48_mono.flac"))

    @Test
    fun readsStreamInfo() {
        val info = assertNotNullValue(FlacReader.streamInfo(fixture("tone_24_96_stereo.flac")))
        assertEquals(96_000, info.sampleRate)
        assertEquals(2, info.channels)
        assertEquals(24, info.bitsPerSample)
    }

    @Test
    fun findsFramesFromTheMiddleOfAFileAndIgnoresACutOffEnd() {
        val bytes = fixture("tone_16_44_stereo.flac")
        val info = FlacReader.streamInfo(bytes)
        var frames = 0
        var lastEnd = 0
        val until = bytes.size - 1_000
        FlacReader.decode(bytes, bytes.size / 3, until, info) { frame ->
            frames++
            lastEnd = frame.offset + frame.length
            true
        }
        assertTrue(frames > 3)
        assertTrue(lastEnd <= until)
    }

    @Test
    fun skipsAFrameWhoseBytesWereChanged() {
        val bytes = fixture("tone_16_44_stereo.flac")
        val info = FlacReader.streamInfo(bytes)
        val offsets = ArrayList<Int>()
        FlacReader.decode(bytes, 4, bytes.size, info) { offsets += it.offset; true }
        val damaged = bytes.copyOf()
        damaged[offsets[3] + 40] = (damaged[offsets[3] + 40].toInt() xor 0x5A).toByte()
        val after = ArrayList<Int>()
        FlacReader.decode(damaged, 4, damaged.size, info) { after += it.offset; true }
        assertTrue(offsets[3] !in after)
        assertTrue(offsets[4] in after)
    }

    @Test
    fun findsStreamInfoInAnMp4FlacBox() {
        val flac = fixture("tone_16_48_mono.flac")
        // An MP4 sample entry carries the metadata blocks after a full-box header in a dfLa box.
        val box = "....dfLa".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0, 0, 0) + flac.copyOfRange(4, 4 + 4 + 34)
        val mp4 = ByteArray(100) + box + ByteArray(100)
        val info = assertNotNullValue(FlacReader.streamInfo(mp4))
        assertEquals(48_000, info.sampleRate)
        assertEquals(1, info.channels)
    }

    // Synthetic audio: random-phase noise with a falling spectrum plus a few tones, built in one
    // inverse transform so that any cut-off is exact, then quantized with dither like a real file.

    private fun synth(
        rate: Int,
        log2: Int,
        bits: Int,
        cutoffHz: Int? = null,
        rolloffFromHz: Int? = null,
        gainDb: Double = 0.0,
        seed: Int = 1,
    ): Array<IntArray> {
        val n = 1 shl log2
        val random = Random(seed)
        val channels = Array(2) { IntArray(n) }
        for (ch in 0 until 2) {
            val re = DoubleArray(n)
            val im = DoubleArray(n)
            for (k in 1 until n / 2) {
                val f = k.toDouble() * rate / n
                if (cutoffHz != null && f > cutoffHz) continue
                var amplitude = 1.0 / (f / 100.0).coerceAtLeast(1.0).pow(0.8)
                if (rolloffFromHz != null && f > rolloffFromHz) amplitude *= (rolloffFromHz / f).pow(2.0)
                val phase = random.nextDouble() * 2 * PI
                re[k] = amplitude * cos(phase)
                im[k] = amplitude * sin(phase)
                re[n - k] = re[k]
                im[n - k] = -im[k]
            }
            // Inverse transform by conjugating, transforming and conjugating again.
            for (i in 0 until n) im[i] = -im[i]
            SpectrumCheck.Fft(n).transform(re, im)
            var peak = 0.0
            for (i in 0 until n) peak = maxOf(peak, kotlin.math.abs(re[i]))
            val full = (1 shl (bits - 1)) - 1
            val gain = 0.7 * full / peak * 10.0.pow(gainDb / 20)
            for (i in 0 until n) {
                val dither = random.nextDouble() - random.nextDouble()
                channels[ch][i] = (re[i] * gain + dither).roundToInt().coerceIn(-full, full)
            }
        }
        return channels
    }

    private fun check(rate: Int, bits: Int, samples: Array<IntArray>, storedBits: Int = bits): LosslessVerdict {
        val accumulator = SpectrumCheck.Accumulator(rate, 2, storedBits)
        val shift = storedBits - bits
        val shifted = if (shift == 0) samples else Array(2) { ch -> IntArray(samples[ch].size) { samples[ch][it] shl shift } }
        val block = 4_096
        var i = 0
        while (i < shifted[0].size) {
            val count = minOf(block, shifted[0].size - i)
            accumulator.add(Array(2) { ch -> shifted[ch].copyOfRange(i, i + count) }, count)
            i += count
        }
        return LosslessVerdict.of(accumulator.report())
    }

    @Test
    fun fullBandAudioIsVerified() {
        val verdict = check(44_100, 16, synth(44_100, 19, 16))
        assertEquals(verdict.detail, LosslessVerdict.Kind.VERIFIED, verdict.kind)
    }

    @Test
    fun aCutAtSixteenKilohertzIsReportedAsLossy() {
        val verdict = check(44_100, 16, synth(44_100, 19, 16, cutoffHz = 16_000))
        assertEquals(verdict.detail, LosslessVerdict.Kind.LOSSY_SOURCE, verdict.kind)
        val cutoff = verdict.cutoffHz!!
        assertTrue("cut-off $cutoff", cutoff in 15_700..16_300)
    }

    @Test
    fun aCutAtNineteenKilohertzIsReportedAsLossy() {
        val verdict = check(48_000, 16, synth(48_000, 19, 16, cutoffHz = 19_000))
        assertEquals(verdict.detail, LosslessVerdict.Kind.LOSSY_SOURCE, verdict.kind)
    }

    @Test
    fun aCutAtTwentyAndAHalfKilohertzIsNotConfirmedButNotCalledLossy() {
        val verdict = check(44_100, 16, synth(44_100, 19, 16, cutoffHz = 20_500))
        assertEquals(verdict.detail, LosslessVerdict.Kind.UNSURE, verdict.kind)
    }

    @Test
    fun aConversionFilterNearTheTopIsStillVerified() {
        val verdict = check(44_100, 16, synth(44_100, 19, 16, cutoffHz = 21_400))
        assertEquals(verdict.detail, LosslessVerdict.Kind.VERIFIED, verdict.kind)
    }

    @Test
    fun aGentleRollOffIsNeverCalledLossy() {
        val verdict = check(44_100, 16, synth(44_100, 19, 16, rolloffFromHz = 9_000))
        assertTrue(verdict.detail, verdict.kind == LosslessVerdict.Kind.VERIFIED || verdict.kind == LosslessVerdict.Kind.UNSURE)
    }

    @Test
    fun sixteenBitAudioInATwentyFourBitFileIsReported() {
        val verdict = check(44_100, 16, synth(44_100, 19, 16), storedBits = 24)
        assertEquals(verdict.detail, LosslessVerdict.Kind.PADDED, verdict.kind)
        assertEquals(16, verdict.usedBits)
    }

    @Test
    fun genuineTwentyFourBitAudioIsNotReportedAsPadded() {
        val verdict = check(44_100, 24, synth(44_100, 19, 24))
        assertEquals(verdict.detail, LosslessVerdict.Kind.VERIFIED, verdict.kind)
    }

    @Test
    fun aHighRateFileWithNothingAboveTheCdBandIsUpsampled() {
        val verdict = check(96_000, 24, synth(96_000, 20, 24, cutoffHz = 21_800))
        assertEquals(verdict.detail, LosslessVerdict.Kind.UPSAMPLED, verdict.kind)
    }

    @Test
    fun aGenuineHighRateFileIsVerified() {
        val verdict = check(96_000, 24, synth(96_000, 20, 24))
        assertEquals(verdict.detail, LosslessVerdict.Kind.HIRES_VERIFIED, verdict.kind)
    }

    @Test
    fun nearSilenceIsNotJudged() {
        val verdict = check(44_100, 16, synth(44_100, 19, 16, gainDb = -70.0))
        assertEquals(LosslessVerdict.Kind.TOO_QUIET, verdict.kind)
    }

    @Test
    fun noCliffInFlatLevels() {
        assertNull(SpectrumCheck.findCliff(DoubleArray(220) { -60.0 }, 100, 22_050, -40.0))
    }

    /**
     * Calibration against real encoder output: set SPOWOTIFY_LOSSLESS_FIXTURES to a folder of FLAC
     * files (for example ones decoded from MP3 and stored as FLAC) to print each file's result.
     */
    @Test
    fun printsResultsForACalibrationFolder() {
        val folder = System.getenv("SPOWOTIFY_LOSSLESS_FIXTURES")?.let(::File)
        assumeTrue(folder != null && folder.isDirectory)
        for (file in folder!!.listFiles().orEmpty().filter { it.name.endsWith(".flac") }.sortedBy { it.name }) {
            val bytes = file.readBytes()
            val started = System.nanoTime()
            val result = LosslessAnalysis.analyse(bytes, bytes.size, skipSeconds = 5.0, maxSeconds = 45.0)
            val ms = (System.nanoTime() - started) / 1_000_000
            println("${file.name}: ${result.verdict.kind} '${result.verdict.label}' ${result.report} (${ms} ms)\n    ${result.verdict.detail}")
        }
    }
}
