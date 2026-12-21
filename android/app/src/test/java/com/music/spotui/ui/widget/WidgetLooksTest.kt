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

package com.music.spotui.ui.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import kotlin.random.Random

class WidgetLooksTest {
    @Test
    fun looksKeepTheChosenButtons() {
        val mine = WidgetStyle(like = false, dj = false, lyrics = false, upNext = false)
        for (look in WidgetConfig.LOOKS) {
            val styled = look.apply(mine)
            assertEquals(look.id, styled.look)
            assertFalse(styled.like)
            assertFalse(styled.dj)
            assertFalse(styled.lyrics)
            assertFalse(styled.upNext)
        }
    }

    @Test
    fun lookIdsMatchTheirPlaceInTheList() {
        WidgetConfig.LOOKS.forEachIndexed { index, look -> assertEquals(index, look.id) }
    }

    @Test
    fun surpriseAlwaysChangesTheLook() {
        val random = Random(7)
        repeat(50) {
            val current = WidgetConfig.LOOKS[it % WidgetConfig.LOOKS.size].apply(WidgetStyle())
            val next = WidgetConfig.surprise(current, random)
            assertNotEquals(current, next)
            assertEquals(WidgetConfig.LOOK_CUSTOM, next.look)
        }
    }
}
