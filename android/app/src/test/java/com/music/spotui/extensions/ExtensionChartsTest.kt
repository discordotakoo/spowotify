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

package com.music.spotui.extensions

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks the documents exchanged with the Top charts service. */
class ExtensionChartsTest {

    @Test
    fun chartsAreReadInOrderAndMalformedEntriesAreLeftOut() {
        val text = """
            {"generatedAt":"2026-12-17T10:00:00Z","windowDays":30,"instances":12,
             "extensions":[
               {"id":"com.music.spotui.plugin.arcod","installs":9,"new7d":4},
               {"id":"com.music.spotui.plugin.cyan","installs":5,"new7d":1},
               {"id":"","installs":3},
               {"id":"no.count"},
               {"id":"negative","installs":-2},
               "not an object"
             ]}
        """.trimIndent()
        val counts = ExtensionCharts.parseCharts(text)
        assertEquals(listOf("com.music.spotui.plugin.arcod", "com.music.spotui.plugin.cyan", "negative"), counts.keys.toList())
        assertEquals(9L, counts["com.music.spotui.plugin.arcod"])
        assertEquals(0L, counts["negative"])
        assertFalse(counts.containsKey("no.count"))
    }

    @Test
    fun aDocumentWithoutExtensionsGivesNoCounts() {
        assertTrue(ExtensionCharts.parseCharts("""{"generatedAt":"x"}""").isEmpty())
    }

    @Test
    fun onlyIdsTheServiceAcceptsAreReportedOnceAndSorted() {
        val ids = listOf(" com.b ", "com.a", "com.a", "has space", "slash/id", "x".repeat(129), "")
        assertEquals(listOf("com.a", "com.b"), ExtensionCharts.cleanIds(ids))
        val many = (0 until 300).map { "id%03d".format(it) }
        assertEquals(ExtensionCharts.MAX_IDS, ExtensionCharts.cleanIds(many).size)
    }

    @Test
    fun theReportCarriesOnlyTheInstanceTheAppAndTheIds() {
        val body = JSONObject(ExtensionCharts.inventoryBody("ab".repeat(16), "spowotify-" + "9".repeat(40), listOf("com.a", "com.b")))
        assertEquals(setOf("instance", "app", "installed"), body.keys().asSequence().toSet())
        assertEquals("ab".repeat(16), body.getString("instance"))
        assertEquals(32, body.getString("app").length)
        assertEquals(listOf("com.a", "com.b"), (0 until 2).map { body.getJSONArray("installed").getString(it) })
    }
}
