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
package com.music.spotui.extensions

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Checks how a suggested source order is merged into a saved order, and how the lossless prompt
 * switches the waiting quality setting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OrderRecommendationsTest {

    @Test
    fun rankedSourcesTakeTheSlotsTheyHeldAndOthersStayPut() {
        val saved = listOf("a", "x", "b", "y")
        assertEquals(listOf("b", "x", "a", "y"), OrderRecommendations.merge(saved, listOf("b", "a")))
    }

    @Test
    fun aRankedSourceMissingFromTheSavedOrderGoesAfterTheLastRankedOne() {
        val saved = listOf("x", "a", "y")
        assertEquals(listOf("x", "c", "a", "y"), OrderRecommendations.merge(saved, listOf("c", "a")))
    }

    @Test
    fun anEmptySavedOrderTakesTheRankedOrder() {
        assertEquals(listOf("b", "a"), OrderRecommendations.merge(emptyList(), listOf("b", "a")))
    }

    @Test
    fun secondsAreShownWithOneDecimal() {
        assertEquals("1.5 s", OrderRecommendations.seconds(1_520))
        assertEquals("0.4 s", OrderRecommendations.seconds(400))
        assertEquals("0.1 s", OrderRecommendations.seconds(100))
        assertEquals("under 0.1 s", OrderRecommendations.seconds(40))
    }

    @Test
    fun theLosslessPromptSwitchesTheSettingThatAskedForIt() {
        val context = RuntimeEnvironment.getApplication()
        val settings = context.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE)
        settings.edit().putString("stream_quality_wifi", "HIGH").putString("stream_quality_cellular", "HIGH").commit()

        LosslessPrompt.remember(context, "cell_quality")
        assertEquals("cell_quality", LosslessPrompt.pending(context))
        LosslessPrompt.switchToLossless(context)

        assertEquals("LOSSLESS", settings.getString("stream_quality_cellular", null))
        assertEquals("HIGH", settings.getString("stream_quality_wifi", null))
        assertFalse(LosslessPrompt.losslessChosen(context))
        assertNull(LosslessPrompt.pending(context))
    }

    @Test
    fun withNothingWaitingTheWifiQualitySwitches() {
        val context = RuntimeEnvironment.getApplication()
        LosslessPrompt.clear(context)
        LosslessPrompt.switchToLossless(context)
        assertTrue(LosslessPrompt.losslessChosen(context))
    }
}
