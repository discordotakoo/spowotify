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

package com.music.spotui.lyrics.studio

import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests the reduced blur a lyric line gets when it is drawn into a half size buffer. */
class StudioBlurTest {
    private fun sigma(radius: Float) = if (radius > 0f) 0.57735f * radius + 0.5f else 0f

    @Test
    fun halfSizeLineKeepsTheSoftnessOfTheFullSizeBlur() {
        // The two line blurs drawn at half size, 0.65 dp and 0.85 dp, at the densities of common phones.
        for (step in floatArrayOf(0.65f, 0.85f)) for (density in floatArrayOf(2.625f, 2.75f, 3f, 3.5f)) {
            val full = step * density
            val half = halfSizeBlurRadius(full)
            assertTrue("$step dp at density $density", half > 0f)
            // Full size: text coverage over one pixel, then the blur.
            val target = 1f / 12f + sigma(full) * sigma(full)
            // Half size: coverage over two pixels, the blur at half resolution, then bilinear scaling.
            val halfSigma = 2f * sigma(half)
            val drawn = 4f / 12f + halfSigma * halfSigma + 4f / 6f
            assertEquals("$step dp at density $density", sqrt(target), sqrt(drawn), 0.01f)
        }
    }

    @Test
    fun blurModeFollowsTheClockAndTheBackingVocalItReads() {
        // A sharp, fully opaque line needs its own buffer only once its lit copy starts and it shows
        // a backing vocal. These are the inputs the panel keys its remembered mode by, so a list
        // item reused for another song's line cannot keep the previous song's mode.
        val half = 2f
        assertEquals(NO_BLUR, lineBlurMode(0f, 1f, 400L, 500L, hasBacking = true, halfFromPx = half))
        assertEquals(ISOLATED, lineBlurMode(0f, 1f, 500L, 500L, hasBacking = true, halfFromPx = half))
        assertEquals(NO_BLUR, lineBlurMode(0f, 1f, 500L, 500L, hasBacking = false, halfFromPx = half))
        assertEquals(ISOLATED, lineBlurMode(0f, 0.5f, 500L, 500L, hasBacking = false, halfFromPx = half))
        assertEquals(NO_BLUR, lineBlurMode(0f, 0f, 500L, 500L, hasBacking = true, halfFromPx = half))
        assertEquals(LineBlur(1f, 1f), lineBlurMode(1f, 1f, 0L, Long.MAX_VALUE, hasBacking = false, halfFromPx = half))
        assertEquals(0.5f, lineBlurMode(2.2f, 1f, 0L, Long.MAX_VALUE, hasBacking = false, halfFromPx = half).scale, 0f)
    }

    @Test
    fun smallBlursStayAtFullSize() {
        // At low densities the half size drawing alone is already softer than the blur.
        assertEquals(0f, halfSizeBlurRadius(0.85f * 1.5f), 0f)
        // The 0.45 dp step stays at full size on common phones.
        assertEquals(0f, halfSizeBlurRadius(0.45f * 2.625f), 0f)
        assertEquals(0f, halfSizeBlurRadius(0f), 0f)
    }
}
