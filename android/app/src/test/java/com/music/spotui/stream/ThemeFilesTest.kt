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

package com.music.spotui.stream

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ThemeFilesTest {
    @Test
    fun everyPresetHasACompletePalette() {
        assertEquals(ThemeStore.NAMES.size, ThemeStore.PALETTES.size)
        for (i in ThemeStore.NAMES.indices) ThemeStore.palette(ThemeStore.PALETTES[i])
        for (name in listOf("Catppuccin", "Dracula", "Nord")) assertNotNull(name, ThemeStore.paletteNamed(name))
    }

    @Test
    fun editorSchemesKeepTextReadable() {
        for (name in listOf("Catppuccin", "Dracula", "Nord")) {
            val p = ThemeStore.palette(ThemeStore.paletteNamed(name)!!)
            assertTrue("$name primary text", ThemeStore.contrast(p[4], p[0]) >= 7.0)
            assertTrue("$name secondary text", ThemeStore.contrast(p[5], p[0]) >= 4.5)
            assertTrue("$name accent", ThemeStore.contrast(p[6], p[0]) >= 3.0)
        }
    }

    @Test
    fun aThemeFileRoundTrips() {
        val colors = ThemeStore.palette(ThemeStore.paletteNamed("Nord")!!)
        val text = ThemeStore.file("Nord at night", colors)
        assertTrue(text.contains("\"format\": \"spowotify-theme\""))
        val name = arrayOfNulls<String>(1)
        assertArrayEquals(colors, ThemeStore.fromFile(text, name))
        assertEquals("Nord at night", name[0])
    }

    @Test
    fun aSharedThemeCodeOpensToo() {
        val colors = ThemeStore.palette(ThemeStore.paletteNamed("Dracula")!!)
        val name = arrayOfNulls<String>(1)
        assertArrayEquals(colors, ThemeStore.fromFile(ThemeStore.share("Vampire", colors), name))
        assertEquals("Vampire", name[0])
    }

    @Test
    fun otherFilesAreRefused() {
        for (text in listOf("{\"settings\": {}}", "{\"colors\": [\"#000000\"]}", "hello")) {
            try {
                ThemeStore.fromFile(text, arrayOfNulls(1))
                fail("accepted $text")
            } catch (expected: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun fileNamesAreSafe() {
        assertEquals("nord-at-night.spowotify-theme.json", ThemeFiles.fileName("Nord at night!"))
        assertEquals("theme.spowotify-theme.json", ThemeFiles.fileName("  ✨ "))
    }
}
