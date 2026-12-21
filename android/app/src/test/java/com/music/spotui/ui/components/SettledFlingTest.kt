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

package com.music.spotui.ui.components

import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.unit.Density
import com.music.spotui.lyrics.studio.InlineButtonArea
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Checks that a settled fling stops early by an unseen distance, and the lyrics card's button area. */
class SettledFlingTest {

    private class FrameClock : MonotonicFrameClock {
        var frames = 0
        private var time = 0L
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            frames++
            time += 16_666_667L
            return onFrame(time)
        }
    }

    private class Run(val distance: Float, val frames: Int, val velocityLeft: Float)

    private fun fling(behavior: FlingBehavior, velocity: Float, limit: Float = Float.MAX_VALUE): Run {
        val clock = FrameClock()
        var travelled = 0f
        val scope = object : ScrollScope {
            override fun scrollBy(pixels: Float): Float {
                val room = limit - abs(travelled)
                val step = if (abs(pixels) > room) Math.copySign(room, pixels) else pixels
                travelled += step
                return step
            }
        }
        val left = runBlocking(clock) { with(behavior) { scope.performFling(velocity) } }
        return Run(travelled, clock.frames, left)
    }

    private val density = Density(2.75f)
    // The platform curve needs the Android view configuration; the exponential curve has the
    // same long, slow tail and runs in a plain unit test.
    private val decay = exponentialDecay<Float>()

    @Test
    fun settledFlingEndsSoonerWithinTheSettleDistance() {
        val settle = FlingSettle.SETTLE_DP * density.density
        for (velocity in listOf(1_500f, 4_000f, -9_000f)) {
            val full = fling(SettledFlingBehavior(decay, 0f), velocity)
            val settled = fling(SettledFlingBehavior(decay, settle), velocity)
            assertTrue("fewer frames at $velocity", settled.frames < full.frames)
            assertTrue("distance within the settle cut-off at $velocity", abs(full.distance - settled.distance) < settle + 0.5f)
            assertEquals(0f, settled.velocityLeft, 0f)
        }
    }

    @Test
    fun theEdgeOfTheListStillGetsTheRemainingSpeed() {
        val run = fling(SettledFlingBehavior(decay, FlingSettle.SETTLE_DP * density.density), 6_000f, limit = 120f)
        assertEquals(120f, run.distance, 0.01f)
        assertTrue(run.velocityLeft > 0f)
    }

    @Test
    fun aVerySlowReleaseIsNotAFling() {
        val run = fling(SettledFlingBehavior(decay, 5f), 0.5f)
        assertEquals(0, run.frames)
        assertEquals(0.5f, run.velocityLeft, 0f)
    }

    @Test
    fun inlineButtonAreaCoversTheBottomRightCornerOnly() {
        val d = 3f
        val w = 1000f
        val h = 990f
        // The circle's centre: 14 dp from the right edge plus half of 36 dp, 12 dp from the bottom plus 18 dp.
        assertTrue(InlineButtonArea.contains(w - 32 * d, h - 30 * d, w, h, d))
        assertTrue(InlineButtonArea.contains(w - 1, h - 1, w, h, d))
        assertFalse(InlineButtonArea.contains(w / 2, h - 10, w, h, d))
        assertFalse(InlineButtonArea.contains(w - 10, h / 2, w, h, d))
        assertFalse(InlineButtonArea.contains(5f, 5f, 0f, 0f, d))
    }
}
