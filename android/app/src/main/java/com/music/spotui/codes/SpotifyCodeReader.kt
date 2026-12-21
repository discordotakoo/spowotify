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
package com.music.spotui.codes

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Finds a Spotify Code in a grayscale picture and reads its media reference.
 *
 * The picture is split into light and dark parts (Otsu's threshold), the connected parts are
 * found, and a row of 23 evenly spaced, vertically centred bars of the same width is looked for.
 * The bar heights are scaled between the fixed shortest bars (first and last) and the fixed
 * tallest bar (twelfth) and passed to [SpotifyCodeDecoder]. Both light-on-dark and dark-on-light
 * codes are read, as are codes that are upside down or turned a quarter.
 */
object SpotifyCodeReader {

    /** Pictures are reduced to about this width before they are searched. */
    private const val WORK_WIDTH = 720

    private class Part(val minX: Int, val maxX: Int, val minY: Int, val maxY: Int, val area: Int) {
        val width get() = maxX - minX + 1
        val height get() = maxY - minY + 1
        val centerX get() = (minX + maxX) / 2f
        val centerY get() = (minY + maxY) / 2f
    }

    /**
     * Reads a code from 8-bit luminance values (row-major, [rowStride] bytes per row), such as
     * the Y plane of a camera frame. Returns the media reference, or null when no code is found.
     */
    fun read(luma: ByteArray, width: Int, height: Int, rowStride: Int = width): Long? {
        if (width <= 0 || height <= 0) return null
        val step = max(1, (max(width, height) + WORK_WIDTH - 1) / WORK_WIDTH)
        val w = width / step
        val h = height / step
        if (w < 40 || h < 20) return null
        val gray = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * step * rowStride
            for (x in 0 until w) gray[y * w + x] = luma[row + x * step].toInt() and 0xff
        }
        return readGray(gray, w, h)
    }

    /** Reads a code from ARGB pixels, such as a decoded picture. */
    fun readArgb(pixels: IntArray, width: Int, height: Int): Long? {
        val luma = ByteArray(width * height)
        for (index in pixels.indices) {
            val c = pixels[index]
            val r = (c shr 16) and 0xff
            val g = (c shr 8) and 0xff
            val b = c and 0xff
            luma[index] = ((r * 77 + g * 150 + b * 29) shr 8).toByte()
        }
        return read(luma, width, height, width)
    }

    internal fun readGray(gray: IntArray, w: Int, h: Int): Long? {
        attempt(gray, w, h)?.let { return it }
        val turned = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) turned[x * h + y] = gray[y * w + x]
        return attempt(turned, h, w)
    }

    private fun attempt(gray: IntArray, w: Int, h: Int): Long? {
        val threshold = otsu(gray)
        for (lightBars in booleanArrayOf(true, false)) {
            val parts = parts(gray, w, h, threshold, lightBars)
            find(parts)?.let { return it }
        }
        return null
    }

    /** Otsu's threshold of a grayscale picture. */
    internal fun otsu(gray: IntArray): Int {
        val histogram = IntArray(256)
        for (value in gray) histogram[value]++
        val total = gray.size.toDouble()
        var sum = 0.0
        for (value in 0..255) sum += value * histogram[value].toDouble()
        var sumBack = 0.0
        var weightBack = 0.0
        var best = 0.0
        var threshold = 128
        for (value in 0..255) {
            weightBack += histogram[value]
            if (weightBack == 0.0) continue
            val weightFore = total - weightBack
            if (weightFore == 0.0) break
            sumBack += value * histogram[value].toDouble()
            val meanBack = sumBack / weightBack
            val meanFore = (sum - sumBack) / weightFore
            val between = weightBack * weightFore * (meanBack - meanFore) * (meanBack - meanFore)
            if (between > best) {
                best = between
                threshold = value
            }
        }
        return threshold
    }

    /** The connected parts (4-neighbour) on the bar side of [threshold] that do not touch the edge. */
    private fun parts(gray: IntArray, w: Int, h: Int, threshold: Int, lightBars: Boolean): List<Part> {
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val out = ArrayList<Part>()
        fun isBar(index: Int) = if (lightBars) gray[index] > threshold else gray[index] <= threshold
        for (start in gray.indices) {
            if (seen[start] || !isBar(start)) continue
            var top = 0
            stack[top++] = start
            seen[start] = true
            var minX = w; var maxX = -1; var minY = h; var maxY = -1; var area = 0
            while (top > 0) {
                val index = stack[--top]
                val x = index % w
                val y = index / w
                area++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (x > 0 && !seen[index - 1] && isBar(index - 1)) { seen[index - 1] = true; stack[top++] = index - 1 }
                if (x < w - 1 && !seen[index + 1] && isBar(index + 1)) { seen[index + 1] = true; stack[top++] = index + 1 }
                if (y > 0 && !seen[index - w] && isBar(index - w)) { seen[index - w] = true; stack[top++] = index - w }
                if (y < h - 1 && !seen[index + w] && isBar(index + w)) { seen[index + w] = true; stack[top++] = index + w }
            }
            if (minX == 0 || minY == 0 || maxX == w - 1 || maxY == h - 1) continue
            val part = Part(minX, maxX, minY, maxY, area)
            if (part.width < 2 || part.height < part.width * 0.8f) continue
            if (area < part.width * part.height * 0.5f) continue
            out += part
        }
        out.sortBy { it.centerX }
        return out
    }

    /** Looks for a row of 23 bars among [parts] and decodes it. */
    private fun find(parts: List<Part>): Long? {
        for (first in parts.indices) {
            val row = chain(parts, first) ?: continue
            levels(row)?.let { levels ->
                SpotifyCodeDecoder.decode(levels)?.let { return it }
                SpotifyCodeDecoder.decode(levels.reversedArray())?.let { return it }
            }
        }
        return null
    }

    /** The 23 bars that follow [first] at an even pitch, or null when there are not enough. */
    private fun chain(parts: List<Part>, first: Int): List<Part>? {
        val start = parts[first]
        val widthTolerance = max(2f, start.width * 0.5f)
        val rowTolerance = max(3f, start.width * 2.5f)
        fun fits(part: Part, previous: Part) =
            abs(part.width - start.width) <= widthTolerance && abs(part.centerY - previous.centerY) <= rowTolerance
        val row = ArrayList<Part>(SpotifyCodeDecoder.BARS)
        row += start
        var pitch = -1f
        var index = first + 1
        while (row.size < SpotifyCodeDecoder.BARS && index < parts.size) {
            val previous = row.last()
            val candidate = parts[index]
            val gap = candidate.centerX - previous.centerX
            if (gap <= previous.width * 0.5f || !fits(candidate, previous)) {
                index++
                continue
            }
            if (pitch < 0f) {
                if (gap > start.width * 4f) return null
                pitch = gap
            } else {
                if (gap > pitch * 1.35f) return null
                if (gap < pitch * 0.65f) {
                    index++
                    continue
                }
                pitch = pitch * 0.8f + gap * 0.2f
            }
            row += candidate
            index++
        }
        return if (row.size == SpotifyCodeDecoder.BARS) row else null
    }

    /** Bar heights scaled between the fixed shortest and tallest bars, or null when they do not fit. */
    private fun levels(row: List<Part>): IntArray? {
        val heights = row.map { it.height.toFloat() }
        val low = (heights[0] + heights[22]) / 2f
        val high = heights[11]
        if (high - low < 3f) return null
        if (heights.max() > high * 1.25f) return null
        return IntArray(row.size) { index ->
            ((heights[index] - low) / (high - low) * 7f).roundToInt().coerceIn(0, 7)
        }
    }
}
