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
package com.music.spotui.orpheon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks which origins get the sign-in page's callback bridge. */
class OrpheonAuthBridgeTest {
    @Test
    fun bridgeIsOfferedToThePageSiteOnly() {
        assertEquals(
            setOf("https://api.example.org", "https://example.org", "https://*.example.org"),
            orpheonBridgeOrigins("https://api.example.org/v2/challenge?id=1"),
        )
        assertEquals(
            setOf("https://example.org", "https://*.example.org"),
            orpheonBridgeOrigins("https://example.org/challenge"),
        )
    }

    @Test
    fun addressesWithoutASiteGetNoRules() {
        assertTrue(orpheonBridgeOrigins("http://example.org/").isEmpty())
        assertTrue(orpheonBridgeOrigins("not a url").isEmpty())
        assertEquals(setOf("https://10.0.0.2"), orpheonBridgeOrigins("https://10.0.0.2/check"))
    }
}
