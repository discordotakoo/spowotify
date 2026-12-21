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
package com.music.spotui.youtube

import com.music.spotui.youtube.YouTubeTrackMatch.Candidate
import com.music.spotui.youtube.YouTubeTrackMatch.Kind
import com.music.spotui.youtube.YouTubeTrackMatch.Target
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeTrackMatchTest {
    private val blinding = Target("0VjIjW4GlUZAMYd2vXMi3b", "Blinding Lights", "The Weeknd", 200_040L)

    private fun song(title: String, artist: String = "The Weeknd", ms: Long = 200_000L) =
        Candidate("song", title, listOf(artist), ms, Kind.SONG)

    private fun video(title: String, ms: Long, kind: Kind = Kind.OFFICIAL_VIDEO, artist: String = "The Weeknd") =
        Candidate("video", title, listOf(artist), ms, kind)

    @Test
    fun theSongUploadOfTheSameRecordingMatches() {
        assertNotNull(YouTubeTrackMatch.score(blinding, song("Blinding Lights"), video = false))
    }

    @Test
    fun aSongUploadOfAnotherLengthIsAnotherRecording() {
        assertNull(YouTubeTrackMatch.score(blinding, song("Blinding Lights", ms = 210_000L), video = false))
    }

    @Test
    fun versionWordsMustAgree() {
        assertNull(YouTubeTrackMatch.score(blinding, song("Blinding Lights (Remix)"), video = false))
        val sped = Target("x", "Heat Waves - Sped Up", "Glass Animals", 160_000L)
        assertNull(YouTubeTrackMatch.score(sped, song("Heat Waves", "Glass Animals", 160_000L), video = false))
        assertNotNull(YouTubeTrackMatch.score(sped, song("Heat Waves (Sped Up)", "Glass Animals", 160_000L), video = false))
    }

    @Test
    fun anotherArtistIsNeverAMatch() {
        assertNull(YouTubeTrackMatch.score(blinding, song("Blinding Lights", artist = "Someone Else"), video = false))
    }

    @Test
    fun theOfficialVideoMatchesEvenWhenItRunsLonger() {
        val official = video("The Weeknd - Blinding Lights (Official Video)", 262_000L)
        val lyrics = video("The Weeknd - Blinding Lights (Lyrics)", 201_000L, Kind.OTHER_VIDEO)
        val officialScore = YouTubeTrackMatch.score(blinding, official, video = true)
        val lyricScore = YouTubeTrackMatch.score(blinding, lyrics, video = true)
        assertNotNull(officialScore)
        assertTrue(lyricScore == null || officialScore!! > lyricScore)
    }

    @Test
    fun reactionsAndSongUploadsAreNotVideos() {
        assertNull(YouTubeTrackMatch.score(blinding, video("Reaction to Blinding Lights", 600_000L, Kind.OTHER_VIDEO), video = true))
        assertNull(YouTubeTrackMatch.score(blinding, song("Blinding Lights"), video = true))
        assertNull(YouTubeTrackMatch.score(blinding, video("Blinding Lights", 200_000L), video = false))
    }

    @Test
    fun aVideoFarLongerThanTheSongIsSomethingElse() {
        assertNull(YouTubeTrackMatch.score(blinding, video("Blinding Lights", 200_040L + 400_000L), video = true))
    }

    @Test
    fun featuresAreRemovedButWithInATitleStays() {
        assertEquals("Dancing with Myself", YouTubeTrackMatch.withoutFeatures("Dancing with Myself"))
        assertEquals("Song", YouTubeTrackMatch.withoutFeatures("Song (feat. Other)"))
        assertEquals("Song", YouTubeTrackMatch.withoutFeatures("Song [with Other]"))
        assertEquals("Song", YouTubeTrackMatch.withoutFeatures("Song feat. Other"))
    }

    @Test
    fun uploadDecorationsAreCleaned() {
        assertEquals("Blinding Lights", YouTubeTrackMatch.cleanTitle("Blinding Lights (Official Video) | 4K"))
        assertEquals("Blinding Lights", YouTubeTrackMatch.cleanTitle("Blinding Lights [Official Music Video]"))
    }

    @Test
    fun theLeadArtistIsTheFirstName() {
        assertEquals("Glass Animals", YouTubeTrackMatch.leadArtist("Glass Animals, iann dior"))
        assertEquals("Calvin Harris", YouTubeTrackMatch.leadArtist("Calvin Harris feat. Rihanna"))
        assertEquals("Blinding Lights The Weeknd", YouTubeTrackMatch.searchText(blinding))
    }

    @Test
    fun spedUpWrittenAsOneWordCounts() {
        assertEquals(setOf("sped"), YouTubeTrackMatch.versionWords("Song (spedup)"))
        assertEquals(setOf("slowed", "reverb"), YouTubeTrackMatch.versionWords("Song - Slowed + Reverb"))
    }
}
