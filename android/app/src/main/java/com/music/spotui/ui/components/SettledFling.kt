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

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.calculateTargetValue
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.abs

/**
 * A fling that ends as soon as less than [settlePx] of travel is left.
 *
 * A standard fling slows down along a long tail in which the list moves less than a pixel per
 * frame. The list still counts as scrolling during that tail, and a scrolling list takes the
 * next tap to stop itself, so a tap on a button that already looks still is lost. Ending the
 * fling once only a sub-pixel remainder is left makes the list stop when it looks stopped; the
 * skipped distance is at most [settlePx], which cannot be seen.
 */
class SettledFlingBehavior(
    private val decay: DecayAnimationSpec<Float>,
    private val settlePx: Float,
) : FlingBehavior {

    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        if (abs(initialVelocity) <= 1f) return initialVelocity
        var velocityLeft = initialVelocity
        var lastValue = 0f
        AnimationState(initialValue = 0f, initialVelocity = initialVelocity).animateDecay(decay) {
            val delta = value - lastValue
            val consumed = scrollBy(delta)
            lastValue = value
            velocityLeft = velocity
            if (abs(delta - consumed) > 0.5f) {
                // The list reached its end; the rest of the speed goes to the edge effect.
                cancelAnimation()
            } else if (FlingSettle.settled(decay, value, velocity, settlePx)) {
                velocityLeft = 0f
                cancelAnimation()
            }
        }
        return velocityLeft
    }
}

/** The rule [SettledFlingBehavior] uses to end a fling. */
object FlingSettle {
    /** Travel left below which a fling counts as finished, in dp. */
    const val SETTLE_DP = 2f

    /** True when a fling at [value] moving at [velocity] has less than [settlePx] left to travel. */
    fun settled(decay: DecayAnimationSpec<Float>, value: Float, velocity: Float, settlePx: Float): Boolean {
        val target = decay.calculateTargetValue(value, velocity)
        return abs(target - value) < settlePx
    }
}

/** A [SettledFlingBehavior] with the platform's fling curve and a [FlingSettle.SETTLE_DP] cut-off. */
@Composable
fun rememberSettledFlingBehavior(): FlingBehavior {
    val decay = rememberSplineBasedDecay<Float>()
    val density = LocalDensity.current
    return remember(decay, density) { SettledFlingBehavior(decay, FlingSettle.SETTLE_DP * density.density) }
}
