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

import com.music.spotui.ui.components.startingBarLevels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadingGlyphTest {

    @Test
    fun ringFillsQuicklyThenSlowsAndNeverCompletesOnItsOwn() {
        assertEquals(0f, loadingFill(0), 0.0001f)
        assertEquals(0f, loadingFill(-50), 0.0001f)
        val oneSecond = loadingFill(1_000)
        val twoSeconds = loadingFill(2_000)
        assertTrue("about half after 1 s, was $oneSecond", oneSecond in 0.4f..0.55f)
        assertTrue("about three quarters after 2 s, was $twoSeconds", twoSeconds in 0.62f..0.75f)
        // Each second adds less than the one before.
        assertTrue(oneSecond - loadingFill(0) > twoSeconds - oneSecond)
        var previous = 0f
        for (ms in 0L..60_000L step 250L) {
            val fill = loadingFill(ms)
            assertTrue(fill >= previous)
            assertTrue(fill <= LOADING_FILL_LIMIT)
            previous = fill
        }
    }

    @Test
    fun pauseBarsStayVisibleAndMoveApart() {
        var differed = false
        for (ms in 0L..2_000L step 40L) {
            val (left, right) = loadingBarLevels(ms)
            assertTrue(left in 0.58f..1f && right in 0.58f..1f)
            if (kotlin.math.abs(left - right) > 0.1f) differed = true
        }
        assertTrue("the two bars should not move together", differed)
    }

    @Test
    fun rowBarsWaveWithinTheirHeight() {
        for (ms in 0L..2_000L step 33L) {
            val levels = startingBarLevels(ms)
            assertEquals(5, levels.size)
            levels.forEach { assertTrue(it in 0.12f..0.62f) }
        }
        // The wave travels: the first and last bar are at different heights at the same moment.
        assertTrue(kotlin.math.abs(startingBarLevels(200)[0] - startingBarLevels(200)[4]) > 0.05f)
    }
}
