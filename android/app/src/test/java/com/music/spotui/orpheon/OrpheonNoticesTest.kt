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

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrpheonNoticesTest {
    private var now = 1_000_000L
    private val notices = OrpheonNotices { now }

    @Test
    fun sameMessageIsShownOncePerTenMinutes() {
        assertTrue(notices.allow("bridge", "A source needs a new verification"))
        for (step in 1..100) {
            now += 2_000L
            assertFalse(notices.allow("bridge", "A source needs a new verification"))
        }
        now += OrpheonNotices.REPEAT_MS
        assertTrue(notices.allow("bridge", "a source needs a new verification "))
    }

    @Test
    fun oneExtensionWaitsBetweenDifferentMessages() {
        assertTrue(notices.allow("bridge", "first"))
        now += 5_000L
        assertFalse(notices.allow("bridge", "second"))
        now += OrpheonNotices.EXTENSION_GAP_MS
        assertTrue(notices.allow("bridge", "second"))
    }

    @Test
    fun extensionsAreLimitedSeparately() {
        assertTrue(notices.allow("bridge", "Signed in"))
        assertTrue(notices.allow("lyrics", "Signed in"))
    }
}
