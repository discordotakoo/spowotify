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
package com.music.spotui.stream

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBackupTest {

    private val day = 24L * 60 * 60 * 1000

    @Test
    fun theFingerprintIgnoresKeyOrder() {
        val first = JSONObject()
            .put("spowotify_sound", JSONObject().put("eq", item("s", "1,2,3")).put("fx_on", item("b", true)))
            .put("spowotify_tune", JSONObject())
        val second = JSONObject()
            .put("spowotify_tune", JSONObject())
            .put("spowotify_sound", JSONObject().put("fx_on", item("b", true)).put("eq", item("s", "1,2,3")))
        assertEquals(AutoBackup.fingerprint(first), AutoBackup.fingerprint(second))
    }

    @Test
    fun theFingerprintIgnoresTheOrderOfStringSets() {
        val first = JSONObject().put("never", JSONObject().put("t", "x").put("v", JSONArray(listOf("b", "a", "c"))))
        val second = JSONObject().put("never", JSONObject().put("t", "x").put("v", JSONArray(listOf("c", "b", "a"))))
        assertEquals(AutoBackup.fingerprint(first), AutoBackup.fingerprint(second))
    }

    @Test
    fun aChangedValueChangesTheFingerprint() {
        val first = JSONObject().put("spowotify_sound", JSONObject().put("fx_on", item("b", true)))
        val second = JSONObject().put("spowotify_sound", JSONObject().put("fx_on", item("b", false)))
        assertNotEquals(AutoBackup.fingerprint(first), AutoBackup.fingerprint(second))
        val text = JSONObject().put("a", item("s", "1"))
        val number = JSONObject().put("a", item("i", 1))
        assertNotEquals(AutoBackup.fingerprint(text), AutoBackup.fingerprint(number))
    }

    @Test
    fun theFirstRunAlwaysWrites() {
        assertTrue(AutoBackup.due(10 * day, 0L, "", "abc"))
        assertTrue(AutoBackup.due(10 * day, 9 * day, "", "abc"))
    }

    @Test
    fun unchangedSettingsWaitAWeek() {
        val last = 100 * day
        assertFalse(AutoBackup.due(last + day, last, "abc", "abc"))
        assertFalse(AutoBackup.due(last + 6 * day, last, "abc", "abc"))
        assertTrue(AutoBackup.due(last + 7 * day, last, "abc", "abc"))
    }

    @Test
    fun changedSettingsAreSavedAtTheNextRun() {
        val last = 100 * day
        assertTrue(AutoBackup.due(last + 60_000, last, "abc", "def"))
    }

    @Test
    fun aClockSetBackStillWrites() {
        val last = 100 * day
        assertTrue(AutoBackup.due(last - day, last, "abc", "abc"))
    }

    private fun item(type: String, value: Any): JSONObject = JSONObject().put("t", type).put("v", value)
}
