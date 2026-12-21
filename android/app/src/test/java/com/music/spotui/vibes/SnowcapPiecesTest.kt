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

package com.music.spotui.vibes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Checks the pieces that the snow on the mini player is cut into. Inside its clip, each piece
 * must cover exactly the pixels that the whole outline covers there.
 *
 * The software rasterizer used in tests anti-aliases a clipped path slightly differently from
 * an unclipped one, so the reference is the whole outline drawn through the same clips.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SnowcapPiecesTest {
    private class Cap(val whole: Path, val pieces: Array<Path>, val cuts: FloatArray)

    private fun cap(width: Float, height: Float, radius: Float): Cap {
        val decor = VibeDecor(2.625f)
        decor.snowcap(Canvas(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)), width, height, radius, 3)
        fun field(name: String) = VibeDecor::class.java.getDeclaredField(name).apply { isAccessible = true }.get(decor)
        @Suppress("UNCHECKED_CAST")
        return Cap(field("capPath") as Path, field("capPieces") as Array<Path>, field("capCuts") as FloatArray)
    }

    private fun render(cap: Cap, usePieces: Boolean, dx: Float, dy: Float): IntArray {
        val bitmap = Bitmap.createBitmap(1120, 260, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF20242C.toInt())
        canvas.translate(dx, dy)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF7FFFFFF.toInt() }
        for (i in cap.pieces.indices) {
            canvas.save()
            canvas.clipRect(cap.cuts[i], -1e6f, cap.cuts[i + 1], 1e6f)
            canvas.drawPath(if (usePieces) cap.pieces[i] else cap.whole, paint)
            canvas.restore()
        }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    private fun maxDifference(a: IntArray, b: IntArray): Int {
        var worst = 0
        for (i in a.indices) {
            for (shift in intArrayOf(0, 8, 16, 24)) {
                worst = maxOf(worst, abs((a[i] ushr shift and 0xFF) - (b[i] ushr shift and 0xFF)))
            }
        }
        return worst
    }

    @Test
    fun aPillShapedPlayerIsCutAndEachPieceMatchesTheOutline() {
        val cap = cap(1016f, 168f, 84f)
        assertTrue("pieces: ${cap.pieces.size}", cap.pieces.size >= 2)
        for ((dx, dy) in listOf(30f to 60f, 30.37f to 60.5f, 31.81f to 59.25f)) {
            assertEquals("offset $dx,$dy", 0, maxDifference(render(cap, false, dx, dy), render(cap, true, dx, dy)))
        }
    }

    @Test
    fun aSquareCardIsCutAndEachPieceMatchesTheOutline() {
        val cap = cap(1000f, 170f, 26f)
        assertTrue("pieces: ${cap.pieces.size}", cap.pieces.size >= 2)
        assertEquals(0, maxDifference(render(cap, false, 40.5f, 50.5f), render(cap, true, 40.5f, 50.5f)))
    }

    @Test
    fun everyPieceStaysSmall() {
        for (cap in listOf(cap(1016f, 168f, 84f), cap(1000f, 170f, 26f), cap(2200f, 200f, 100f))) {
            for (piece in cap.pieces) {
                val bounds = RectF()
                piece.computeBounds(bounds, true)
                assertTrue("piece $bounds", bounds.width() * bounds.height() <= 65536f && bounds.width() <= 1024f)
            }
        }
    }

    @Test
    fun aSmallCardKeepsOnePath() {
        assertEquals(0, cap(300f, 110f, 26f).pieces.size)
    }
}
