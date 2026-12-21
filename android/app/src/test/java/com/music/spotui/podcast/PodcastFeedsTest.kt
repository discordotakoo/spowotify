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

package com.music.spotui.podcast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodcastFeedsTest {
    private val day = 24L * 60L * 60_000L

    private fun entry(title: String, url: String, published: Long = 0L, duration: Long = 0L) =
        PodcastFeeds.Entry(PodcastFeeds.normalize(title), url, "audio/mpeg", published, duration)

    @Test
    fun titlesAreComparedWithoutPunctuationOrCase() {
        assertEquals(
            PodcastFeeds.normalize("Essentials: How Meditation Works & Science-Based Effective Meditations"),
            PodcastFeeds.normalize("essentials how meditation works and science based effective meditations"),
        )
        assertEquals("cafe deja vu", PodcastFeeds.normalize("Café — Déjà vu!"))
    }

    @Test
    fun durationsAndDatesAreRead() {
        assertEquals(2117L, PodcastFeeds.parseDuration("2117"))
        assertEquals(35L * 60 + 17, PodcastFeeds.parseDuration("35:17"))
        assertEquals(3723L, PodcastFeeds.parseDuration("1:02:03"))
        assertEquals(0L, PodcastFeeds.parseDuration("about an hour"))
        val rss = PodcastFeeds.parseDate("Thu, 10 Dec 2026 09:00:00 -0000")
        val iso = PodcastFeeds.parseIsoDate("2026-12-10T09:00:00Z")
        assertEquals(iso, rss)
        assertEquals(PodcastFeeds.parseDate("Thu, 10 Dec 2026 09:00:00 GMT"), rss)
        assertEquals(PodcastFeeds.parseIsoDate("2026-12-10"), iso - 9L * 60L * 60_000L)
        assertEquals(0L, PodcastFeeds.parseDate(""))
    }

    @Test
    fun theSameTitleWinsOverTheSameDay() {
        val released = PodcastFeeds.parseIsoDate("2026-12-10T09:00:00Z")
        val entries = listOf(
            entry("Bonus: listener questions", "https://a/1.mp3", released, 2100),
            entry("Essentials: How Meditation Works & Science-Based Effective Meditations", "https://a/2.mp3", released, 2117),
        )
        val target = PodcastFeeds.Target(
            PodcastFeeds.normalize("Essentials: How Meditation Works & Science-Based Effective Meditations"),
            released,
            2117,
        )
        assertEquals("https://a/2.mp3", PodcastFeeds.match(target, entries)?.url)
    }

    @Test
    fun aRenamedEpisodeIsFoundByDayAndLength() {
        val released = PodcastFeeds.parseIsoDate("2026-12-07T09:00:00Z")
        val entries = listOf(
            entry("Episode 412 with a guest", "https://a/old.mp3", released - 6 * day, 8000),
            entry("#413 Master Focus", "https://a/new.mp3", released + 3_600_000L, 8071),
        )
        val target = PodcastFeeds.Target(PodcastFeeds.normalize("Master Focus, Learning and Creativity"), released, 8060)
        assertEquals("https://a/new.mp3", PodcastFeeds.match(target, entries)?.url)
    }

    @Test
    fun noMatchWhenNothingAgrees() {
        val released = PodcastFeeds.parseIsoDate("2026-12-07T09:00:00Z")
        val entries = listOf(entry("Something else", "https://a/x.mp3", released - 30 * day, 1200))
        val target = PodcastFeeds.Target(PodcastFeeds.normalize("Master Focus"), released, 8060)
        assertNull(PodcastFeeds.match(target, entries))
    }

    @Test
    fun feedsWithTheShowsNameComeFirst() {
        val listings = listOf(
            PodcastFeeds.Listing("Huberman Lab Recaps", "Minipods", "https://b/recaps"),
            PodcastFeeds.Listing("Huberman Lab", "Scicomm Media", "https://b/main"),
            PodcastFeeds.Listing("A different show", "Someone", "https://b/other"),
        )
        assertEquals(listOf("https://b/main", "https://b/recaps"), PodcastFeeds.pickFeeds("Huberman Lab", listings))
    }
}
