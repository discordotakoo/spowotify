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

package com.music.spotui.qs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks what the Quick Settings tile shows for each playback state. */
class PlaybackTileTest {
    private val same: (String) -> String = { it }

    @Test
    fun noSongOffersToPlay() {
        val look = PlaybackTile.look("", "", playing = false, preparing = false, running = false, t = same)
        assertEquals("Spowotify", look.label)
        assertEquals("Tap to play", look.subtitle)
        assertFalse(look.active)
        assertTrue(look.playIcon)
        assertEquals("Play music", look.description)
    }

    @Test
    fun playingSongShowsTitleArtistAndPause() {
        val look = PlaybackTile.look(" Jolene ", "Dolly Parton", playing = true, preparing = false, running = true, t = same)
        assertEquals("Jolene", look.label)
        assertEquals("Dolly Parton", look.subtitle)
        assertTrue(look.active)
        assertFalse(look.playIcon)
        assertEquals("Pause Jolene", look.description)
    }

    @Test
    fun pausedSongIsInactiveWithPlayIcon() {
        val look = PlaybackTile.look("Jolene", "Dolly Parton", playing = false, preparing = false, running = true, t = same)
        assertFalse(look.active)
        assertTrue(look.playIcon)
        assertEquals("Play Jolene", look.description)
    }

    @Test
    fun stalePlayingFlagIsIgnoredWithoutTheService() {
        val look = PlaybackTile.look("Jolene", "Dolly Parton", playing = true, preparing = true, running = false, t = same)
        assertFalse(look.active)
        assertTrue(look.playIcon)
        assertEquals("Dolly Parton", look.subtitle)
    }

    @Test
    fun preparingShowsLoading() {
        val look = PlaybackTile.look("Jolene", "Dolly Parton", playing = false, preparing = true, running = true, t = same)
        assertEquals("Loading…", look.subtitle)
        assertTrue(look.active)
        assertFalse(look.playIcon)
    }

    @Test
    fun missingArtistFallsBackToState() {
        assertEquals("Paused", PlaybackTile.look("Intro", "", false, false, true, same).subtitle)
        assertEquals("Playing", PlaybackTile.look("Intro", " ", true, false, true, same).subtitle)
    }

    @Test
    fun textIsTranslated() {
        val look = PlaybackTile.look("Intro", "", false, false, true) { "[$it]" }
        assertEquals("[Paused]", look.subtitle)
        assertEquals("[Play Intro]", look.description)
    }
}
