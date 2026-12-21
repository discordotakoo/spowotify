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

package com.music.spotui.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Checks how a song is matched to a catalogue's preview clip. */
class PreviewMatchTest {

    private fun c(title: String, artist: String, ms: Long, url: String = "https://clip/$title/$artist/$ms") =
        PreviewMatch.Candidate(title, artist, ms, url)

    @Test
    fun picksTheSameTitleAndArtistWithTheClosestLength() {
        val chosen = PreviewMatch.best(
            listOf(c("Blinding Lights", "The Weeknd", 210_000), c("Blinding Lights", "The Weeknd", 201_000), c("Blinding Lights", "Someone Else", 200_000)),
            "Blinding Lights",
            "The Weeknd",
            200_040,
        )
        assertEquals(201_000L, chosen?.durationMs)
        assertEquals("The Weeknd", chosen?.artist)
    }

    @Test
    fun featuredArtistsAndPunctuationAreSetAside() {
        val chosen = PreviewMatch.best(
            listOf(c("Stay (with Justin Bieber)", "The Kid LAROI & Justin Bieber", 141_000)),
            "STAY",
            "The Kid LAROI, Justin Bieber",
            141_806,
        )
        assertEquals("Stay (with Justin Bieber)", chosen?.title)
    }

    @Test
    fun versionWordsMustAgree() {
        val list = listOf(c("Heat Waves", "Glass Animals", 238_000), c("Heat Waves (Sped Up)", "Glass Animals", 190_000))
        assertEquals("Heat Waves (Sped Up)", PreviewMatch.best(list, "Heat Waves - Sped Up", "Glass Animals", 0)?.title)
        assertEquals("Heat Waves", PreviewMatch.best(list, "Heat Waves", "Glass Animals", 0)?.title)
        assertNull(PreviewMatch.best(listOf(c("Heat Waves (Remix)", "Glass Animals", 238_000)), "Heat Waves", "Glass Animals", 238_000))
    }

    @Test
    fun lengthsFarApartAreRefused() {
        assertNull(PreviewMatch.best(listOf(c("Intro", "The xx", 300_000)), "Intro", "The xx", 127_000))
    }

    @Test
    fun accentsAndCaseDoNotMatter() {
        val chosen = PreviewMatch.best(listOf(c("Despacito", "Luis Fonsi & Daddy Yankee", 229_000)), "Despacito", "Luis Fonsi", 228_000)
        assertEquals("Despacito", chosen?.title)
        assertEquals("cafe tacvba", PreviewMatch.words("Café Tacvba"))
    }

    @Test
    fun leadArtistIsTheFirstCredit() {
        assertEquals("tyler", PreviewMatch.leadArtist("Tyler, The Creator"))
        assertEquals("drake", PreviewMatch.leadArtist("Drake feat. Rihanna"))
        val chosen = PreviewMatch.best(listOf(c("See You Again", "Tyler, The Creator & Kali Uchis", 180_000)), "See You Again", "Tyler, The Creator, Kali Uchis", 180_200)
        assertEquals("See You Again", chosen?.title)
    }
}
