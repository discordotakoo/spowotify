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

package com.metrolist.spotify

import org.junit.Assert.assertEquals
import org.junit.Test

/** Checks that catalog HTML descriptions keep their line breaks as plain text. */
class SpotifyPlainTextTest {
    @Test
    fun blockTagsAndABoldLeadInStartNewLines() {
        assertEquals(
            "Read by Dan Stevens\nThe most widely read mystery.",
            Spotify.plainText("<b>Read by Dan Stevens</b>The most widely read mystery.").trim(),
        )
        assertEquals(
            "Read by Dan Stevens\nThe most widely read mystery.",
            Spotify.plainText("Read by Dan Stevens<p>The most widely read mystery.</p>").trim(),
        )
        assertEquals("One\nTwo", Spotify.plainText("<p>One</p><p>Two</p>").trim())
        // Bold words later in the text stay in their sentence.
        assertEquals("A test with bold words.", Spotify.plainText("A test with <b>bold</b> words.").trim())
    }
}
