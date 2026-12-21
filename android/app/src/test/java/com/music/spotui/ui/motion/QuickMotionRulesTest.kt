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

package com.music.spotui.ui.motion

import org.junit.Assert.assertEquals
import org.junit.Test

class QuickMotionRulesTest {
    @Test
    fun defaultSettingRunsAtHalfLength() {
        assertEquals(0.5f, QuickMotionRules.scaleFor(1f), 0f)
    }

    @Test
    fun animationsOffStayOff() {
        assertEquals(0f, QuickMotionRules.scaleFor(0f), 0f)
    }

    @Test
    fun shorterSystemChoicesAreKept() {
        assertEquals(0.5f, QuickMotionRules.scaleFor(0.5f), 0f)
        assertEquals(0.25f, QuickMotionRules.scaleFor(0.25f), 0f)
    }

    @Test
    fun choicesBetweenHalfAndDefaultRunAtHalfLength() {
        assertEquals(0.5f, QuickMotionRules.scaleFor(0.75f), 0f)
    }

    @Test
    fun slowMotionIsHalved() {
        assertEquals(1f, QuickMotionRules.scaleFor(2f), 0f)
        assertEquals(5f, QuickMotionRules.scaleFor(10f), 0f)
    }

    @Test
    fun unreadableValuesFallBackToHalfLength() {
        assertEquals(0.5f, QuickMotionRules.scaleFor(Float.NaN), 0f)
        assertEquals(0.5f, QuickMotionRules.scaleFor(-1f), 0f)
    }
}
