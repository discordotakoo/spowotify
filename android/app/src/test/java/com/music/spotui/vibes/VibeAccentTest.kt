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

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests which colours drawings take from the Vibes choices. */
class VibeAccentTest {
    @Test
    fun noEffectKeepsTheDrawingsOwnColours() {
        assertNull(VibeAccent.colours(VibeSettings()))
    }

    @Test
    fun decorationDecidesFirst() {
        val festive = VibeAccent.colours(VibeSettings(decor = Decor.LIGHTS, snow = SnowCap.ON))
        val ice = VibeAccent.colours(VibeSettings(decor = Decor.NONE, snow = SnowCap.ON))
        assertNotNull(festive)
        assertNotNull(ice)
        assertTrue(!festive!!.contentEquals(ice!!))
    }

    @Test
    fun fallingEffectsCountOnlyWhenChosen() {
        assertNull(VibeAccent.colours(VibeSettings(decor = Decor.NONE, snow = SnowCap.OFF, particles = Particles.OFF)))
        assertNotNull(VibeAccent.colours(VibeSettings(decor = Decor.NONE, snow = SnowCap.OFF, particles = Particles.HEARTS)))
    }
}
