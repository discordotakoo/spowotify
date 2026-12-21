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
package com.music.spotui.ui.screens

import com.metrolist.spotify.models.SpotifyHomeChip
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests how the home filter chips are matched to the feed's own chips. */
class HomeFacetsTest {
    @Test
    fun chipsAreMatchedByTheirLabels() {
        HomeFacets.rememberChips(
            listOf(SpotifyHomeChip("chip-music", "Music"), SpotifyHomeChip("chip-pod", "Podcasts & Shows")),
        )
        assertTrue(HomeFacets.hasChip(HomeFacet.MUSIC))
        assertTrue(HomeFacets.hasChip(HomeFacet.PODCASTS))
        assertFalse(HomeFacets.hasChip(HomeFacet.AUDIOBOOKS))
    }

    @Test
    fun translatedLabelsAreMatched() {
        HomeFacets.rememberChips(listOf(SpotifyHomeChip("a", "Hörbücher"), SpotifyHomeChip("b", "Música")))
        assertTrue(HomeFacets.hasChip(HomeFacet.AUDIOBOOKS))
        assertTrue(HomeFacets.hasChip(HomeFacet.MUSIC))
    }

    @Test
    fun anEmptyResponseKeepsTheKnownChips() {
        HomeFacets.rememberChips(listOf(SpotifyHomeChip("p", "Podcasts")))
        HomeFacets.rememberChips(emptyList())
        assertTrue(HomeFacets.hasChip(HomeFacet.PODCASTS))
    }
}
