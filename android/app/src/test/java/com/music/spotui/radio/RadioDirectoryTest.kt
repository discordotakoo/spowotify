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
package com.music.spotui.radio

import com.music.spotui.plugin.api.v1.RadioStation
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks radio queue addresses, station labels and the stored list of played stations. */
class RadioDirectoryTest {
    private val station = RadioStation(
        id = "78012206-1aa1-11e9-a80b-52543be04c81",
        name = "Sample FM",
        streamUrl = "https://stream.example.org/live",
        artworkUrl = "https://example.org/logo.png",
        detail = "jazz, soul, funk, blues",
        countryCode = "DE",
        codec = "mp3",
        bitrateKbps = 128,
    )

    @Test
    fun queryRoundTrips() {
        val query = RadioDirectory.queryOf("com.example.radio", station.id)
        assertEquals("radio:com.example.radio/${station.id}", query)
        assertTrue(RadioDirectory.isRadio(query))
        assertEquals("com.example.radio" to station.id, RadioDirectory.parse(query))
    }

    @Test
    fun otherAddressesAreNotRadio() {
        assertFalse(RadioDirectory.isRadio("episode:abc"))
        assertFalse(RadioDirectory.isRadio(null))
        assertNull(RadioDirectory.parse("radio:"))
        assertNull(RadioDirectory.parse("radio:com.example.radio/"))
        assertNull(RadioDirectory.parse("radio:/station"))
        assertNull(RadioDirectory.parse("spotify:track:4uLU6hMCjMI75M1A2tKUQC"))
    }

    @Test
    fun songUsesTheStationAndAStableId() {
        val song = RadioDirectory.songOf("com.example.radio", station)
        assertEquals("Sample FM", song.title)
        assertEquals("https://example.org/logo.png", song.coverUri)
        assertEquals(RadioDirectory.queryOf("com.example.radio", station.id), song.url)
        assertEquals(song.id, RadioDirectory.songOf("com.example.radio", station.copy(name = "Renamed")).id)
        assertTrue(song.id >= 0)
    }

    @Test
    fun subtitleNamesCountryAndFirstGenres() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            assertEquals("Germany · jazz, soul, funk", RadioDirectory.subtitle(station))
            assertEquals("jazz, soul, funk", RadioDirectory.subtitle(station.copy(countryCode = "")))
            assertEquals("Germany", RadioDirectory.subtitle(station.copy(detail = " , ")))
            assertEquals("Live radio", RadioDirectory.subtitle(station.copy(detail = "", countryCode = "")))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun qualityLabel() {
        assertEquals("128 kbps", RadioDirectory.qualityLabel(station))
        assertEquals("MP3", RadioDirectory.qualityLabel(station.copy(bitrateKbps = 0)))
        assertEquals("", RadioDirectory.qualityLabel(station.copy(codec = "UNKNOWN", bitrateKbps = 0)))
    }

    @Test
    fun onAirTitlesAreCleanedOrDropped() {
        assertEquals("Daft Punk - One More Time", RadioDirectory.onAir("  Daft Punk  -  One More Time ", "Club FM"))
        assertEquals("Song", RadioDirectory.onAir(" - Song - ", "Club FM"))
        assertNull(RadioDirectory.onAir("", "Club FM"))
        assertNull(RadioDirectory.onAir(" - ", "Club FM"))
        assertNull(RadioDirectory.onAir("club fm", "Club FM"))
        assertNull(RadioDirectory.onAir("https://example.org/now", "Club FM"))
        val long = RadioDirectory.onAir("x".repeat(300), "Club FM").orEmpty()
        assertEquals(120, long.length)
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun rememberedStationsRoundTripWithoutStreamAddresses() {
        val items = listOf(RadioDirectory.Remembered("com.example.radio", station.copy(streamUrl = "")))
        val decoded = RadioDirectory.decode(RadioDirectory.encode(items))
        assertEquals(1, decoded.size)
        assertEquals("com.example.radio", decoded[0].pluginId)
        assertEquals(station.copy(streamUrl = "").id, decoded[0].station.id)
        assertEquals("Sample FM", decoded[0].station.name)
        assertEquals(128, decoded[0].station.bitrateKbps)
        assertEquals("", decoded[0].station.streamUrl)
        assertTrue(RadioDirectory.decode("not json").isEmpty())
        assertTrue(RadioDirectory.decode("""[{"plugin":"","id":"x"}]""").isEmpty())
    }
}
