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

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The short-time Fourier transform the MDX-Net vocal model was trained on, and its inverse.
 *
 * It matches `torch.stft` / `torch.istft` with a periodic Hann window of [N_FFT] points, hop [HOP],
 * `center = true` with reflect padding and one-sided output, so the model sees the numbers it was
 * trained on. A chunk of [CHUNK] frames gives exactly [DIM_T] columns. Only the lowest [DIM_F] bins
 * are passed to the model; the rest are zero when the vocal is turned back into audio.
 *
 * The FFT handles the size 6144 = 3 × 2048 with one radix-3 step over three radix-2 transforms.
 * Left and right are transformed together as the real and imaginary parts of one complex signal.
 * Not thread-safe; use one instance per worker.
 */
class MdxStft {

    private val n = N_FFT
    private val half = N_FFT / 2
    private val sub = N_FFT / 3
    private val window = FloatArray(n) { (0.5 - 0.5 * cos(2.0 * PI * it / n)).toFloat() }
    private val cosN = DoubleArray(n) { cos(-2.0 * PI * it / n) }
    private val sinN = DoubleArray(n) { sin(-2.0 * PI * it / n) }
    private val bitrev = IntArray(sub).also { rev ->
        val bits = Integer.numberOfTrailingZeros(sub)
        for (i in 0 until sub) rev[i] = Integer.reverse(i) ushr (32 - bits)
    }
    private val re = DoubleArray(n)
    private val im = DoubleArray(n)
    private val subRe = Array(3) { DoubleArray(sub) }
    private val subIm = Array(3) { DoubleArray(sub) }
    private val accL = DoubleArray(CHUNK + N_FFT)
    private val accR = DoubleArray(CHUNK + N_FFT)
    private val norm = DoubleArray(CHUNK + N_FFT)

    /**
     * Fills [out], laid out as the model input `[4, DIM_F, DIM_T]` (left real, left imaginary, right
     * real, right imaginary), with the STFT of one chunk of [CHUNK] frames. The three lowest bins are
     * set to zero, as in the reference separator.
     */
    fun forward(left: FloatArray, right: FloatArray, out: FloatArray) {
        require(left.size >= CHUNK && right.size >= CHUNK && out.size >= 4 * DIM_F * DIM_T)
        val plane = DIM_F * DIM_T
        for (t in 0 until DIM_T) {
            val start = t * HOP - half
            for (i in 0 until n) {
                val w = window[i]
                re[i] = (w * left[reflect(start + i)]).toDouble()
                im[i] = (w * right[reflect(start + i)]).toDouble()
            }
            fft(re, im, inverse = false)
            for (f in 0 until DIM_F) {
                val k2 = if (f == 0) 0 else n - f
                // Z = L + iR, so L[f] = (Z[f] + conj Z[-f]) / 2 and R[f] = (Z[f] - conj Z[-f]) / 2i.
                val lr = (re[f] + re[k2]) * 0.5
                val li = (im[f] - im[k2]) * 0.5
                val rr = (im[f] + im[k2]) * 0.5
                val ri = (re[k2] - re[f]) * 0.5
                val at = f * DIM_T + t
                if (f < 3) {
                    out[at] = 0f; out[plane + at] = 0f; out[2 * plane + at] = 0f; out[3 * plane + at] = 0f
                } else {
                    out[at] = lr.toFloat()
                    out[plane + at] = li.toFloat()
                    out[2 * plane + at] = rr.toFloat()
                    out[3 * plane + at] = ri.toFloat()
                }
            }
        }
    }

    /**
     * Turns the model output [spec] (`[4, DIM_F, DIM_T]`) back into [CHUNK] frames of left and right
     * audio by inverse transform and windowed overlap-add, normalised by the summed squared window.
     */
    fun inverse(spec: FloatArray, left: FloatArray, right: FloatArray) {
        val plane = DIM_F * DIM_T
        java.util.Arrays.fill(accL, 0.0)
        java.util.Arrays.fill(accR, 0.0)
        java.util.Arrays.fill(norm, 0.0)
        for (t in 0 until DIM_T) {
            java.util.Arrays.fill(re, 0.0)
            java.util.Arrays.fill(im, 0.0)
            for (f in 0 until DIM_F) {
                val at = f * DIM_T + t
                // A real inverse transform ignores the imaginary part of the zero-frequency bin.
                val lr = spec[at].toDouble(); val li = if (f == 0) 0.0 else spec[plane + at].toDouble()
                val rr = spec[2 * plane + at].toDouble(); val ri = if (f == 0) 0.0 else spec[3 * plane + at].toDouble()
                // Z[f] = L[f] + i R[f]; the conjugate-symmetric half gives Z[-f] = conj L[f] + i conj R[f].
                re[f] += lr - ri
                im[f] += li + rr
                if (f != 0) {
                    val k2 = n - f
                    re[k2] += lr + ri
                    im[k2] += -li + rr
                }
            }
            fft(re, im, inverse = true)
            val base = t * HOP
            for (i in 0 until n) {
                val w = window[i].toDouble()
                accL[base + i] += re[i] / n * w
                accR[base + i] += im[i] / n * w
                norm[base + i] += w * w
            }
        }
        for (i in 0 until CHUNK) {
            val j = i + half
            val d = if (norm[j] > 1e-11) norm[j] else 1.0
            left[i] = (accL[j] / d).toFloat()
            right[i] = (accR[j] / d).toFloat()
        }
    }

    private fun reflect(index: Int): Int {
        var i = index
        if (i < 0) i = -i
        if (i >= CHUNK) i = 2 * (CHUNK - 1) - i
        return i.coerceIn(0, CHUNK - 1)
    }

    /** In-place complex FFT of size [N_FFT]; the inverse is unscaled. */
    internal fun fft(xr: DoubleArray, xi: DoubleArray, inverse: Boolean) {
        val sign = if (inverse) -1.0 else 1.0
        for (r in 0 until 3) {
            val sr = subRe[r]; val si = subIm[r]
            for (m in 0 until sub) {
                val src = 3 * bitrev[m] + r
                sr[m] = xr[src]; si[m] = xi[src]
            }
            radix2(sr, si, sign)
        }
        val third = sub
        for (k in 0 until sub) {
            val a0r = subRe[0][k]; val a0i = subIm[0][k]
            for (q in 0 until 3) {
                val out = k + q * third
                var accR = a0r; var accI = a0i
                for (r in 1..2) {
                    val idx = (r * out) % n
                    val wr = cosN[idx]; val wi = sign * sinN[idx]
                    val br = subRe[r][k]; val bi = subIm[r][k]
                    accR += br * wr - bi * wi
                    accI += br * wi + bi * wr
                }
                xr[out] = accR; xi[out] = accI
            }
        }
    }

    /** Iterative radix-2 FFT of [sub] points over bit-reversed input. */
    private fun radix2(xr: DoubleArray, xi: DoubleArray, sign: Double) {
        var len = 2
        while (len <= sub) {
            val step = n / len
            val halfLen = len / 2
            var i = 0
            while (i < sub) {
                for (j in 0 until halfLen) {
                    val wr = cosN[j * step]; val wi = sign * sinN[j * step]
                    val a = i + j; val b = a + halfLen
                    val tr = xr[b] * wr - xi[b] * wi
                    val ti = xr[b] * wi + xi[b] * wr
                    xr[b] = xr[a] - tr; xi[b] = xi[a] - ti
                    xr[a] += tr; xi[a] += ti
                }
                i += len
            }
            len = len shl 1
        }
    }

    companion object {
        const val SAMPLE_RATE = 44_100
        const val N_FFT = 6_144
        const val HOP = 1_024
        const val DIM_F = 2_048
        const val DIM_T = 256
        /** Frames in one chunk: `HOP × (DIM_T − 1)`, about 5.9 s. */
        const val CHUNK = HOP * (DIM_T - 1)
        /** Context on either side of a chunk that is separated but not kept. */
        const val TRIM = N_FFT / 2
        /** Frames kept from each chunk. */
        const val KEEP = CHUNK - 2 * TRIM
    }
}
