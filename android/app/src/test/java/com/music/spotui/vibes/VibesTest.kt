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

import com.music.spotui.stream.ThemeStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VibesTest {
    private fun day(month: Int, date: Int): Calendar = Calendar.getInstance().apply {
        clear()
        set(2026, month, date, 12, 0)
    }

    @Test
    fun everyThemeHasAPalette() {
        assertEquals(ThemeStore.NAMES.size, ThemeStore.PALETTES.size)
        ThemeStore.PALETTES.forEach { assertEquals(ThemeStore.DEFAULT.size, ThemeStore.palette(it).size) }
    }

    @Test
    fun midnightIrisIsTheDefaultAndOgSpotifyIsOffered() {
        assertEquals(ThemeStore.DEFAULT_PALETTE, ThemeStore.paletteNamed(ThemeStore.DEFAULT_NAME))
        val og = ThemeStore.palette(ThemeStore.paletteNamed(ThemeStore.OG_SPOTIFY)!!)
        assertEquals(0xff121212.toInt(), og[0])
        assertEquals(0xffffffff.toInt(), og[4])
        assertEquals(0xff1db954.toInt(), og[6])
        val context = RuntimeEnvironment.getApplication()
        ThemeStore.prefs(context).edit().clear().commit()
        assertEquals(ThemeStore.DEFAULT_PALETTE, ThemeStore.current(context))
        assertEquals(ThemeStore.DEFAULT_NAME, ThemeStore.currentName(context))
        // The teal palette, once saved under the name Default, keeps working under its new name.
        ThemeStore.apply(context, "Default", ThemeStore.PALETTES[0])
        assertEquals("Teal", ThemeStore.currentName(context))
        assertEquals(ThemeStore.PALETTES[0], ThemeStore.paletteNamed("Default"))
        ThemeStore.prefs(context).edit().clear().commit()
    }

    @Test
    fun holidaysFollowTheCalendar() {
        fun of(month: Int, date: Int) = Vibes.holiday(day(month, date))?.let { Triple(it.particles, it.decor, it.snowcap) }
        assertEquals(Triple(Particles.SNOW, Decor.LIGHTS, true), of(Calendar.DECEMBER, 10))
        assertEquals(Triple(Particles.FIREWORKS, Decor.STARS, false), of(Calendar.DECEMBER, 31))
        assertEquals(Triple(Particles.FIREWORKS, Decor.STARS, false), of(Calendar.JANUARY, 1))
        assertEquals(Triple(Particles.BATS, Decor.PUMPKINS, false), of(Calendar.OCTOBER, 30))
        assertEquals(Triple(Particles.HEARTS, Decor.HEARTS, false), of(Calendar.FEBRUARY, 14))
        assertNull(Vibes.holiday(day(Calendar.OCTOBER, 10)))
        assertNull(Vibes.holiday(day(Calendar.JUNE, 1)))
        assertNull(Vibes.holiday(day(Calendar.JANUARY, 2)))
    }

    @Test
    fun offShowsTheStandardLookAndKeepsOnlyVibrateOnTaps() {
        val loud = VibeSettings(
            particles = Particles.CONFETTI, decor = Decor.BUNTING, snow = SnowCap.ON,
            button = ButtonStyle.CANDY, art = Art.BREATHE, haptics = true,
        )
        val standard = Vibes.standard(loud)
        assertEquals(false, standard.enabled)
        assertEquals(Particles.OFF, standard.particles)
        assertEquals(Decor.NONE, standard.decor)
        assertEquals(SnowCap.OFF, standard.snow)
        assertEquals(ButtonStyle.CLASSIC, standard.button)
        assertEquals(Glyph.FADE, standard.glyph)
        assertEquals(Press.OFF, standard.press)
        assertEquals(Skip.INSTANT, standard.skip)
        assertEquals(Art.STILL, standard.art)
        assertEquals(false, standard.likeBurst)
        assertEquals(false, standard.tabBounce)
        assertEquals(true, standard.haptics)
        // Seasonal choices never add anything to the standard look, whatever the date.
        assertEquals(standard, Vibes.effectiveFor(standard, day(Calendar.DECEMBER, 10)))
    }

    @Test
    fun seasonalChoicesFollowTheCalendar() {
        val seasonal = VibeSettings(particles = Particles.SEASONAL)
        val december = Vibes.effectiveFor(seasonal, day(Calendar.DECEMBER, 10))
        assertEquals(Decor.LIGHTS, december.decor)
        assertEquals(true, december.snowcap)
        assertEquals(Particles.SNOW, december.particles)
        assertEquals(Amount.LIGHT, december.amount)
        val halloween = Vibes.effectiveFor(seasonal, day(Calendar.OCTOBER, 30))
        assertEquals(Decor.PUMPKINS, halloween.decor)
        assertEquals(false, halloween.snowcap)
        assertEquals(Particles.BATS, halloween.particles)
        val june = Vibes.effectiveFor(seasonal, day(Calendar.JUNE, 1))
        assertEquals(Decor.NONE, june.decor)
        assertEquals(false, june.snowcap)
        assertEquals(Particles.OFF, june.particles)
        // A new install hangs the season's decoration and snow but drops nothing on the screen.
        val fresh = Vibes.effectiveFor(VibeSettings(), day(Calendar.DECEMBER, 10))
        assertEquals(Decor.LIGHTS, fresh.decor)
        assertEquals(true, fresh.snowcap)
        assertEquals(Particles.OFF, fresh.particles)
    }

    @Test
    fun choicesMadeByHandAreNeverReplacedByTheSeason() {
        val december = day(Calendar.DECEMBER, 10)
        val plain = VibeSettings(decor = Decor.NONE, snow = SnowCap.OFF)
        assertEquals(plain, Vibes.effectiveFor(plain, december))
        val bunting = VibeSettings(decor = Decor.BUNTING, snow = SnowCap.ON, particles = Particles.RAIN)
        assertEquals(bunting, Vibes.effectiveFor(bunting, december))
        assertEquals(true, Vibes.effectiveFor(bunting, day(Calendar.JUNE, 1)).snowcap)
    }

    @Test
    fun versionTwoChoicesKeepTheLookTheListenerSaw() {
        // Holiday surprises on, nothing picked by hand: the holidays' parts become seasonal.
        val withHolidays = Vibes.upgrade(
            2, VibeSettings(decor = Decor.NONE, snow = SnowCap.OFF),
            Vibes.Legacy(falling = false, holidays = true, picked = emptySet(), snowcap = false),
        )
        assertEquals(true, withHolidays.enabled)
        assertEquals(Decor.SEASONAL, withHolidays.decor)
        assertEquals(SnowCap.SEASONAL, withHolidays.snow)
        assertEquals(Particles.OFF, withHolidays.particles)
        // None chosen by hand, snow switched off by hand, falling effects on without a choice.
        val picked = Vibes.upgrade(
            2, VibeSettings(decor = Decor.NONE, snow = SnowCap.OFF, particles = Particles.OFF),
            Vibes.Legacy(falling = true, holidays = true, picked = setOf("decor", "snowcap"), snowcap = false),
        )
        assertEquals(Decor.NONE, picked.decor)
        assertEquals(SnowCap.OFF, picked.snow)
        assertEquals(Particles.SEASONAL, picked.particles)
        // Holiday surprises off: the parts the holidays filled stay off.
        val noHolidays = Vibes.upgrade(
            2, VibeSettings(decor = Decor.NONE, snow = SnowCap.OFF, particles = Particles.OFF),
            Vibes.Legacy(falling = true, holidays = false, picked = emptySet(), snowcap = false),
        )
        assertEquals(Decor.NONE, noHolidays.decor)
        assertEquals(SnowCap.OFF, noHolidays.snow)
        assertEquals(Particles.OFF, noHolidays.particles)
        // Parts chosen by hand and the snow switch are kept as they were.
        val own = Vibes.upgrade(
            2, VibeSettings(decor = Decor.LIGHTS, button = ButtonStyle.CANDY, particles = Particles.RAIN, snow = SnowCap.OFF),
            Vibes.Legacy(falling = false, holidays = true, picked = emptySet(), snowcap = true),
        )
        assertEquals(Decor.LIGHTS, own.decor)
        assertEquals(ButtonStyle.CANDY, own.button)
        assertEquals(SnowCap.ON, own.snow)
        assertEquals(Particles.OFF, own.particles)
    }

    @Test
    fun savedVibesFromTheFirstBuildAreBroughtUpToDate() {
        // Version 1 stored every part; the stored parts are kept and falling effects stay on.
        val old = VibeSettings(particles = Particles.SNOW, decor = Decor.LIGHTS, button = ButtonStyle.CANDY, haptics = true)
        val now = Vibes.upgrade(1, old, Vibes.Legacy(falling = false, holidays = false, picked = emptySet(), snowcap = false))
        assertEquals(Particles.SNOW, now.particles)
        assertEquals(Decor.LIGHTS, now.decor)
        assertEquals(ButtonStyle.CANDY, now.button)
        assertEquals(true, now.haptics)
        assertEquals(true, now.enabled)
        val custom = Vibes.upgrade(
            1, VibeSettings(particles = Particles.RAIN, decor = Decor.BUNTING, snow = SnowCap.OFF),
            Vibes.Legacy(falling = false, holidays = false, picked = emptySet(), snowcap = false),
        )
        assertEquals(Particles.RAIN, custom.particles)
        assertEquals(Decor.BUNTING, custom.decor)
        assertEquals(SnowCap.SEASONAL, custom.snow)
    }

    @Test
    fun choicesSavedWithEveryElementSwitchedOffBecomeTheStandardLook() {
        val context = RuntimeEnvironment.getApplication()
        Vibes.prefs(context).edit().clear()
            .putInt("version", 3)
            .putBoolean("enabled", false)
            .putString("decor", Decor.BUNTING.name)
            .putString("button", ButtonStyle.CANDY.name)
            .putBoolean("haptics", true)
            .commit()
        Vibes::class.java.getDeclaredField("loaded").apply { isAccessible = true }.setBoolean(null, false)
        Vibes.load(context)
        assertEquals(true, Vibes.saved.enabled)
        assertEquals(Decor.NONE, Vibes.saved.decor)
        assertEquals(ButtonStyle.CLASSIC, Vibes.saved.button)
        assertEquals(true, Vibes.saved.haptics)
        assertEquals(true, Vibes.prefs(context).getBoolean("enabled", false))
        Vibes.prefs(context).edit().clear().commit()
    }
}
