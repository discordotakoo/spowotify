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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plain JVM checks that every widget style gives readable text and a visible play button. */
class WidgetPaletteTest {
    private val darkCover = ColorSources(
        albumTop = 0xff1d2b53.toInt(),
        albumBottom = 0xff0b1020.toInt(),
        albumAccent = 0xffff7b54.toInt(),
        appSurface = 0xff1b2427.toInt(),
        appBackground = 0xff0f1416.toInt(),
        appAccent = 0xffff5364.toInt(),
    )

    private val lightCover = darkCover.copy(albumTop = 0xfff4e3c1.toInt(), albumBottom = 0xffe8c9a0.toInt(), albumAccent = 0xfff6e7c8.toInt())

    private val wallpaper = darkCover.copy(
        systemNeutral = 0xfff1f0f4.toInt(),
        systemAccent = 0xff3d5ba9.toInt(),
        systemDeep = 0xffdde3f8.toInt(),
        night = false,
    )

    private val lightWallpaper = darkCover.copy(wallpaper = 0xffe9eef2.toInt())

    @Test
    fun everyThemeHasReadableText() {
        for (sources in listOf(darkCover, lightCover, wallpaper, lightWallpaper)) {
            for (theme in WidgetConfig.THEME_NAMES.indices) {
                for (opacity in listOf(100, 94, 60, 30, 0)) {
                    val colors = WidgetPalette.resolve(WidgetStyle(theme = theme, opacity = opacity), sources)
                    val background = effectiveBackground(colors, sources)
                    val contrast = WidgetRules.contrast(colors.text, background)
                    assertTrue("theme $theme at $opacity% has contrast $contrast", contrast >= 4.5)
                }
            }
        }
    }

    @Test
    fun playButtonIconIsReadableOnTheAccent() {
        for (sources in listOf(darkCover, lightCover, wallpaper)) {
            for (theme in WidgetConfig.THEME_NAMES.indices) {
                val colors = WidgetPalette.resolve(WidgetStyle(theme = theme), sources)
                assertTrue(WidgetRules.contrast(colors.onAccent, colors.accent) >= 4.5)
            }
        }
    }

    @Test
    fun lightThemeUsesDarkTextAndDarkThemeUsesLightText() {
        val light = WidgetPalette.resolve(WidgetStyle(theme = WidgetConfig.THEME_LIGHT, opacity = 100), darkCover)
        assertTrue(WidgetRules.luminance(light.text) < 0.1)
        assertFalse(light.lightProgress)
        val dark = WidgetPalette.resolve(WidgetStyle(theme = WidgetConfig.THEME_DARK, opacity = 100), darkCover)
        assertTrue(WidgetRules.luminance(dark.text) > 0.8)
        assertTrue(dark.lightProgress)
    }

    @Test
    fun artworkThemeShowsTheCoverAndKeepsItDimmed() {
        val colors = WidgetPalette.resolve(WidgetStyle(theme = WidgetConfig.THEME_ARTWORK, opacity = 0), lightCover)
        assertTrue(colors.artwork)
        assertTrue(colors.fillAlpha >= 60)
        val dark = WidgetPalette.resolve(WidgetStyle(theme = WidgetConfig.THEME_ARTWORK, opacity = 94), darkCover)
        assertTrue(WidgetRules.luminance(dark.text) > 0.8)
    }

    @Test
    fun opacityScalesTheBackground() {
        val solid = WidgetPalette.resolve(WidgetStyle(theme = WidgetConfig.THEME_DARK, opacity = 100), darkCover)
        val half = WidgetPalette.resolve(WidgetStyle(theme = WidgetConfig.THEME_DARK, opacity = 50), darkCover)
        assertEquals(255, solid.fillAlpha)
        assertEquals(127, half.fillAlpha)
        val clear = WidgetPalette.resolve(WidgetStyle(theme = WidgetConfig.THEME_CLEAR, opacity = 100), darkCover)
        assertTrue(clear.fillAlpha <= 110)
    }

    @Test
    fun seeThroughTextFollowsTheWallpaper() {
        val overDark = WidgetPalette.resolve(WidgetStyle(theme = WidgetConfig.THEME_CLEAR, opacity = 0), darkCover)
        assertTrue(WidgetRules.luminance(overDark.text) > 0.8)
        val overLight = WidgetPalette.resolve(WidgetStyle(theme = WidgetConfig.THEME_CLEAR, opacity = 0), lightWallpaper)
        assertTrue(WidgetRules.luminance(overLight.text) < 0.1)
    }

    @Test
    fun wallpaperThemeFallsBackToTheAppThemeWithoutSystemColours() {
        val colors = WidgetPalette.resolve(WidgetStyle(theme = WidgetConfig.THEME_SYSTEM, opacity = 100), darkCover)
        assertEquals(darkCover.appSurface, colors.fill)
    }

    @Test
    fun readableAccentReachesContrastOrGivesUp() {
        val background = 0xff101010.toInt()
        val accent = WidgetPalette.readableAccent(0xff202040.toInt(), background)
        assertNotNull(accent)
        assertTrue(WidgetRules.contrast(accent!!, background) >= 2.4)
        val vivid = 0xffff5364.toInt()
        assertEquals(vivid, WidgetPalette.readableAccent(vivid, background))
    }

    @Test
    fun mixBlendsChannels() {
        assertEquals(0xff7f7f7f.toInt(), WidgetPalette.mix(0xff000000.toInt(), 0xffffffff.toInt()))
        assertEquals(0xff000000.toInt(), WidgetPalette.mix(0xff000000.toInt(), 0xffffffff.toInt(), 0f))
    }

    /** The colour the text sits on, worked out the way the widget draws its layers. */
    private fun effectiveBackground(colors: WidgetColors, sources: ColorSources): Int {
        val under = when {
            colors.artwork -> WidgetPalette.mix(sources.albumTop, sources.albumBottom)
            else -> sources.wallpaper ?: 0xff202020.toInt()
        }
        return WidgetPalette.effective(colors.fill, colors.fillAlpha, colors.gradient, colors.gradientAlpha, under)
    }
}
