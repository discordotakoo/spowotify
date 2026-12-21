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
package com.music.spotui.playcount

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PageAdFilterTest {
    private val list = """
        # comment
        ignored.example
        [trackers]
        googletagmanager.com   # inline comment
        spotifycdn.com/cdn/js/retargeting-pixels.
        [ad-servers]
        2mdn.net
        pubads.g.doubleclick.net
        [other]
        not-a-rule.example
    """.trimIndent()

    private fun filter() = PageAdFilter(PageAdFilter.parse(list))

    @Test
    fun parsesSectionsAndIgnoresOthers() {
        val rules = PageAdFilter.parse(list)
        assertEquals(listOf("googletagmanager.com", "spotifycdn.com"), rules.trackers.map { it.host })
        assertEquals("/cdn/js/retargeting-pixels.", rules.trackers[1].path)
        assertEquals(listOf("2mdn.net", "pubads.g.doubleclick.net"), rules.adServers.map { it.host })
    }

    @Test
    fun matchesHostsSubdomainsAndPaths() {
        val f = filter()
        assertEquals(PageAdFilter.Kind.TRACKER, f.classify("https://www.googletagmanager.com/gtm.js?id=1"))
        assertEquals(PageAdFilter.Kind.TRACKER, f.classify("https://open.spotifycdn.com/cdn/js/retargeting-pixels.abc.js"))
        assertEquals(PageAdFilter.Kind.NONE, f.classify("https://open.spotifycdn.com/cdn/js/web-player.abc.js"))
        assertEquals(PageAdFilter.Kind.AD_SERVER, f.classify("https://s0.2mdn.net/ads/x.mp4"))
        assertEquals(PageAdFilter.Kind.AD_SERVER, f.classify("https://user@PUBADS.g.doubleclick.net:443/gampad/ads"))
        // A host that only ends with the same letters is not a subdomain.
        assertEquals(PageAdFilter.Kind.NONE, f.classify("https://not2mdn.net/x"))
        assertEquals(PageAdFilter.Kind.NONE, f.classify("https://googleads.g.doubleclick.net/x"))
        assertEquals(PageAdFilter.Kind.NONE, f.classify("https://not-a-rule.example/"))
        assertEquals(PageAdFilter.Kind.NONE, f.classify("not a url"))
    }

    @Test
    fun trackersAreAlwaysDeclined() {
        val f = filter()
        f.noteQueue(true, 1_000L)
        f.noteItem(true, 1_000L)
        assertTrue(f.declines("https://www.googletagmanager.com/gtm.js", 2_000L))
    }

    @Test
    fun adServersGoThroughAroundAnAdvertisement() {
        val f = filter()
        val url = "https://s0.2mdn.net/ads/x.mp4"
        assertTrue(f.declines(url, 0L))
        f.noteQueue(true, 1_000L)
        assertFalse(f.declines(url, 1_500L))
        f.noteItem(true, 2_000L)
        f.noteQueue(false, 3_000L)
        assertFalse(f.declines(url, 10_000L))
        f.noteItem(false, 30_000L)
        assertFalse(f.declines(url, 30_000L + PageAdFilter.AD_WINDOW_MS - 1))
        assertTrue(f.declines(url, 30_000L + PageAdFilter.AD_WINDOW_MS + 1))
        assertFalse(f.declines("https://open.spotify.com/", 0L))
    }

    @Test
    fun aLongAdvertisementStopsDecliningAdServers() {
        val f = filter()
        assertFalse(f.noteItem(true, 1_000L))
        assertFalse(f.noteItem(true, 1_000L + PageAdFilter.STALL_MS - 1))
        assertTrue(f.noteItem(true, 1_000L + PageAdFilter.STALL_MS))
        assertTrue(f.passThrough)
        f.noteItem(false, 200_000L)
        assertFalse(f.declines("https://s0.2mdn.net/x", 10_000_000L))
        // Trackers stay declined.
        assertTrue(f.declines("https://www.googletagmanager.com/gtm.js", 10_000_000L))
    }

    @Test
    fun bundledListNeverNamesAdvertisementAudioOrSpotifyHosts() {
        val file = listOf("src/main/assets/playcount/page-filter.txt", "app/src/main/assets/playcount/page-filter.txt")
            .map(::File).first { it.isFile }
        val f = PageAdFilter(PageAdFilter.parse(file.readText()))
        assertTrue(f.declines("https://www.google-analytics.com/collect", 0L))
        assertTrue(f.declines("https://securepubads.g.doubleclick.net/tag/js/gpt.js", 0L))
        for (url in listOf(
            "https://open.spotify.com/",
            "https://adstudio-assets.scdn.co/ads/abc.mp3",
            "https://audio-ak-spotify-com.akamaized.net/audio/abc",
            "https://i.scdn.co/image/abc",
            "https://gew1-spclient.spotify.com/track-playback/v1/devices",
            "https://spclient.wg.spotify.com/ad-logic/state",
            "https://open.spotifycdn.com/cdn/build/web-player/web-player.js",
        )) {
            assertEquals(url, PageAdFilter.Kind.NONE, f.classify(url))
        }
    }
}
