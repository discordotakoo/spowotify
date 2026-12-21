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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastExtrasTest {

    private val day = 24L * 60 * 60 * 1000
    private val now = 1_765_000_000_000L

    @Test
    fun skipsStayInsideTheEpisode() {
        assertEquals(45_000L, PodcastExtras.skipTarget(30_000L, 600_000L, 15_000L))
        assertEquals(15_000L, PodcastExtras.skipTarget(30_000L, 600_000L, -15_000L))
        assertEquals(0L, PodcastExtras.skipTarget(5_000L, 600_000L, -15_000L))
        // Never past one second before the end, so a skip does not end the episode.
        assertEquals(599_000L, PodcastExtras.skipTarget(595_000L, 600_000L, 15_000L))
        // An unknown length does not limit a forward skip.
        assertEquals(70_000L, PodcastExtras.skipTarget(40_000L, 0L, 30_000L))
    }

    @Test
    fun onlyOfferedSkipLengthsAreKept() {
        assertEquals(10_000L, PodcastExtras.choice(10_000L))
        assertEquals(30_000L, PodcastExtras.choice(30_000L))
        assertEquals(PodcastExtras.DEFAULT_SKIP_MS, PodcastExtras.choice(12_345L))
        assertEquals(PodcastExtras.DEFAULT_SKIP_MS, PodcastExtras.choice(-1L))
    }

    @Test
    fun newEpisodesAreThoseReleasedSinceTheLastVisit() {
        val lastVisit = now - 3 * day
        assertTrue(PodcastExtras.isNew(now - day, lastVisit, now, heard = false))
        assertFalse(PodcastExtras.isNew(now - 4 * day, lastVisit, now, heard = false))
        // A started or played episode is not new.
        assertFalse(PodcastExtras.isNew(now - day, lastVisit, now, heard = true))
        // Without a release date nothing is marked.
        assertFalse(PodcastExtras.isNew(0L, lastVisit, now, heard = false))
    }

    @Test
    fun firstVisitMarksTheLastWeekAndOldEpisodesAreNeverNew() {
        assertTrue(PodcastExtras.isNew(now - 6 * day, 0L, now, heard = false))
        assertFalse(PodcastExtras.isNew(now - 8 * day, 0L, now, heard = false))
        // A visit long ago does not make a two-month-old episode new.
        assertFalse(PodcastExtras.isNew(now - 60 * day, now - 90 * day, now, heard = false))
        // A date far in the future is treated as wrong.
        assertFalse(PodcastExtras.isNew(now + 5 * day, now - day, now, heard = false))
    }

    @Test
    fun visitsAreReadFromTheStoredPair() {
        assertEquals(0L to 0L, PodcastExtras.parseVisit(null))
        assertEquals(0L to 0L, PodcastExtras.parseVisit(""))
        assertEquals(100L to 200L, PodcastExtras.parseVisit("100,200"))
        assertEquals(0L to 300L, PodcastExtras.parseVisit("300"))
        assertEquals(0L to 0L, PodcastExtras.parseVisit("x,y"))
    }

    @Test
    fun releaseDatesAreReadInBothForms() {
        assertEquals(1_733_011_200_000L, PodcastExtras.releaseMs("2024-12-01"))
        assertEquals(1_733_011_200_000L, PodcastExtras.releaseMs("2024-12-01T00:00:00Z"))
        assertEquals(1_733_014_800_000L, PodcastExtras.releaseMs("2024-12-01T00:00:00-01:00"))
        assertEquals(0L, PodcastExtras.releaseMs(""))
        assertEquals(0L, PodcastExtras.releaseMs("soon"))
    }

    @Test
    fun unplayedFirstKeepsTheNewestFirstOrderInsideEachGroup() {
        // 0 in progress, 1 unplayed, 2 played; the list is newest first.
        val states = mapOf("a" to 2, "b" to 1, "c" to 0, "d" to 2, "e" to 1)
        val list = listOf("a", "b", "c", "d", "e")
        assertEquals(listOf("c", "b", "e", "a", "d"), PodcastExtras.order(list, true) { states.getValue(it) })
        assertEquals(list, PodcastExtras.order(list, false) { states.getValue(it) })
    }
}
