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

package com.music.spotui.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeTranslatorTest {
    @Test
    fun foreignNoticesAreSentForTranslation() {
        assertTrue(NoticeTranslator.worthAsking("Una sorgente richiede una nuova verifica nelle impostazioni di FLAC Bridge Multi.", "en"))
        assertTrue(NoticeTranslator.worthAsking("Esta fuente necesita una nueva verificación.", "en"))
        assertTrue(NoticeTranslator.worthAsking("需要重新验证", "en"))
    }

    @Test
    fun englishNoticesAreShownAsTheyAreForEnglish() {
        assertFalse(NoticeTranslator.worthAsking("JioSaavn doesn't have this track", "en"))
        assertFalse(NoticeTranslator.worthAsking("Lossless FLAC has no stream for this song", "en"))
        assertFalse(NoticeTranslator.worthAsking("Please sign in again", "en"))
    }

    @Test
    fun englishNoticesAreTranslatedForOtherLanguages() {
        assertTrue(NoticeTranslator.worthAsking("JioSaavn doesn't have this track", "es"))
    }

    @Test
    fun textWithoutLettersIsNeverSent() {
        assertFalse(NoticeTranslator.worthAsking("404 · 3/5", "de"))
    }
}
