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

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Checks the Orpheon compatibility pieces that hold no Android state: the block reader and its
 * quotas, the playback event tracker, the sign-in callback match, the lyrics conversion and the
 * page's request rules.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OrpheonCompatTest {

    // ---- Blocks ---------------------------------------------------------------------------

    @Test
    fun homeAnswerKeepsSectionsAndGathersLooseBlocks() {
        val answer = listOf(
            mapOf(
                "type" to "section",
                "title" to "New for you",
                "blocks" to listOf(
                    mapOf(
                        "type" to "tracks",
                        "items" to listOf(mapOf("uri" to "spotify:track:0VjIjW4GlUZAMYd2vXMi3b", "title" to "Blinding Lights")),
                    ),
                ),
            ),
            mapOf("type" to "button", "label" to "Refresh", "icon" to "refresh", "action" to "refresh"),
            mapOf("type" to "future-block", "anything" to 1),
        )
        val blocks = OrpheonBlocks.parse(answer, OrpheonSurface.HOME)
        assertEquals(2, blocks.size)
        val first = blocks[0] as OrpheonBlock.Section
        assertEquals("New for you", first.title)
        assertTrue(first.blocks.single() is OrpheonBlock.Items)
        val loose = blocks[1] as OrpheonBlock.Section
        assertEquals("", loose.title)
        assertTrue(loose.blocks.single() is OrpheonBlock.Button)
    }

    @Test(expected = OrpheonBlockException::class)
    fun badActionIdFailsTheAnswer() {
        OrpheonBlocks.parse(
            listOf(mapOf("type" to "button", "label" to "Go", "action" to "has spaces")),
            OrpheonSurface.SEARCH,
        )
    }

    @Test(expected = OrpheonBlockException::class)
    fun menuAcceptsOnlyMenuEntries() {
        OrpheonBlocks.parse(listOf(mapOf("type" to "text", "text" to "Hello")), OrpheonSurface.TRACK_MENU)
    }

    @Test(expected = OrpheonBlockException::class)
    fun itemUriMustMatchTheListKind() {
        OrpheonBlocks.parse(
            listOf(mapOf("type" to "albums", "items" to listOf(mapOf("uri" to "spotify:track:abc", "title" to "x")))),
            OrpheonSurface.SEARCH,
        )
    }

    @Test
    fun listsAcceptCatalogItemsOfTheirOwnKind() {
        val blocks = OrpheonBlocks.parse(
            listOf(mapOf("type" to "tracks", "items" to listOf(mapOf("uri" to "deezer:track:3135556", "title" to "x")))),
            OrpheonSurface.SEARCH,
        )
        val items = blocks.single() as OrpheonBlock.Items
        assertEquals("deezer:track:3135556", items.items.single().uri)
        assertTrue(OrpheonCatalogIds.isCatalogTrack("deezer:track:1"))
        assertFalse(OrpheonCatalogIds.isCatalogTrack("deezer:album:1"))
        assertTrue(OrpheonCatalogIds.isCatalogTrack("deezer:track:abc"))
        assertTrue(OrpheonCatalogIds.isCatalogUri("itunes:album:1440857781", "album"))
        assertTrue(OrpheonCatalogIds.isCatalogUri("musicbrainz:track:b1a9c0e9-d987-4042-ae91-78d6a3267d69"))
        assertFalse(OrpheonCatalogIds.isCatalogUri("spotify:track:abc"))
        assertFalse(OrpheonCatalogIds.isCatalogUri("example:track:1"))
        assertFalse(OrpheonCatalogIds.isCatalogUri("deezer:show:1"))
        val albums = OrpheonBlocks.parse(
            listOf(mapOf("type" to "albums", "items" to listOf(mapOf("uri" to "deezer:album:302127", "title" to "x")))),
            OrpheonSurface.HOME,
        )
        assertEquals(1, albums.size)
        try {
            OrpheonBlocks.parse(
                listOf(mapOf("type" to "albums", "items" to listOf(mapOf("uri" to "deezer:track:1", "title" to "x")))),
                OrpheonSurface.SEARCH,
            )
            fail("a catalog item is accepted only in a list of its own kind")
        } catch (_: OrpheonBlockException) {
        }
    }

    @Test
    fun menuQuotasLimitEachExtensionAndTheTotalAndDropRepeatedLabels() {
        fun entries(vararg labels: String) = labels.map { OrpheonBlock.MenuEntry(it, "add", "a") }
        val answers = listOf(
            OrpheonSurfaces.Contribution("a", "A", entries("One", "Two", "Three")),
            OrpheonSurfaces.Contribution("b", "B", entries("one", "Four", "Five")),
            OrpheonSurfaces.Contribution("c", "C", entries("Six")),
        )
        val kept = OrpheonSurfaces.applyQuotas(OrpheonSurface.TRACK_MENU, answers)
        assertEquals(listOf("One", "Two"), kept[0].blocks.map { (it as OrpheonBlock.MenuEntry).label })
        assertEquals(listOf("Four", "Five"), kept[1].blocks.map { (it as OrpheonBlock.MenuEntry).label })
        assertEquals(2, kept.size)
    }

    // ---- Playback events ------------------------------------------------------------------

    private val song = mapOf("uri" to "spotify:track:a", "title" to "A")
    private val other = mapOf("uri" to "spotify:track:b", "title" to "B")

    private fun sample(track: Map<String, Any?>?, position: Long, elapsed: Long, playing: Boolean = true, index: Int = 0) =
        OrpheonPlaybackTracker.Sample(
            track = track,
            key = track?.get("uri") as String?,
            queueIndex = index,
            positionMs = position,
            durationMs = 60_000L,
            playing = playing,
            origin = OrpheonPlaybackTracker.ORIGIN_SPOTIFY,
            providerId = null,
            upcoming = emptyList(),
            nowMs = elapsed,
            elapsedMs = elapsed,
        )

    private fun types(events: List<OrpheonPlaybackTracker.Event>) =
        events.filter { it.name == "playback" }.map { it.argument["type"] to it.argument["reason"] }

    @Test
    fun trackerReportsStartProgressPauseResumeSeekAndEnd() {
        val tracker = OrpheonPlaybackTracker()
        val start = tracker.sample(sample(song, 0, 0))
        assertEquals("track", start.first().name)
        assertEquals(listOf("start" to "play"), types(start))
        var events = emptyList<OrpheonPlaybackTracker.Event>()
        for (second in 1..10) events = tracker.sample(sample(song, second * 1_000L, second * 1_000L))
        assertEquals(listOf("progress" to null), types(events))
        assertEquals(listOf("pause" to null), types(tracker.sample(sample(song, 10_000, 11_000, playing = false))))
        assertEquals(listOf("resume" to null), types(tracker.sample(sample(song, 10_000, 12_000))))
        assertEquals(listOf("seek" to "forward"), types(tracker.sample(sample(song, 40_000, 13_000))))
        val end = tracker.sample(sample(song, 58_000, 31_000, playing = false))
        assertEquals(listOf("end" to "finished"), types(end))
        // The next song after an end starts with reason "next" and no second end for the first.
        assertEquals(listOf("start" to "next"), types(tracker.sample(sample(other, 0, 32_000, index = 1))))
    }

    @Test
    fun trackerReportsASkipForwardBeforeTheNextStart() {
        val tracker = OrpheonPlaybackTracker()
        tracker.sample(sample(song, 0, 0))
        tracker.sample(sample(song, 5_000, 5_000))
        val events = types(tracker.sample(sample(other, 0, 6_000, index = 1)))
        assertEquals(listOf("skip" to "forward", "start" to "skip"), events)
    }

    @Test
    fun trackerSendsTheQueueOnlyWhenItChanges() {
        val tracker = OrpheonPlaybackTracker()
        val withQueue = sample(song, 0, 0).copy(upcoming = listOf(other))
        assertEquals(1, tracker.sample(withQueue).count { it.name == "queue" })
        assertEquals(0, tracker.sample(withQueue.copy(positionMs = 1_000, elapsedMs = 1_000)).count { it.name == "queue" })
    }

    // ---- Sign-in callback -----------------------------------------------------------------

    @Test
    fun callbackMatchesOnlyAtABoundary() {
        assertTrue(OrpheonAuthHost.reachesCallback("spotiflac://session-grant?code=1", "spotiflac://session-grant"))
        assertTrue(OrpheonAuthHost.reachesCallback("spotiflac://session-grant", "spotiflac://session-grant"))
        assertTrue(OrpheonAuthHost.reachesCallback("https://example.com/done/x", "https://example.com/done/"))
        assertFalse(OrpheonAuthHost.reachesCallback("spotiflac://session-grantx", "spotiflac://session-grant"))
        assertFalse(OrpheonAuthHost.reachesCallback("https://other.example/", "spotiflac://session-grant"))
    }

    // ---- Lyrics ---------------------------------------------------------------------------

    @Test
    fun syncedLyricsWithWordsBecomeSyllableLines() {
        val answer = mapOf(
            "provider" to "Example",
            "lines" to listOf(
                mapOf(
                    "time" to 1_000, "text" to "Hello world",
                    "words" to listOf(mapOf("time" to 1_000, "end" to 1_400, "text" to "Hello "), mapOf("time" to 1_500, "text" to "world")),
                ),
                mapOf("time" to 1_200, "text" to "(ooh)", "background" to true),
                mapOf("time" to 3_000, "text" to "Second", "voice" to "v2", "translation" to "Zweite"),
            ),
        )
        val data = OrpheonLyrics.convert(answer, "Ext")!!
        assertEquals("Syllable", data.getString("mode"))
        assertEquals("Example · Ext", data.getString("source"))
        val lines = data.getJSONArray("lines")
        assertEquals(2, lines.length())
        val first = lines.getJSONObject(0)
        assertEquals("Hello world", first.getString("text"))
        val second = first.getJSONArray("words").getJSONObject(1)
        assertEquals(6, second.getInt("from"))
        assertEquals(11, second.getInt("to"))
        assertEquals(3_000L, second.getLong("end"))
        assertEquals("(ooh)", first.getJSONArray("background").getJSONObject(0).getString("text"))
        val last = lines.getJSONObject(1)
        assertTrue(last.getBoolean("opposite"))
        assertEquals("Zweite", last.getString("translation"))
    }

    @Test
    fun plainLyricsBecomeStaticLines() {
        val data = OrpheonLyrics.convert(mapOf("plain" to "one\n\ntwo"), "Ext")!!
        assertEquals("Static", data.getString("mode"))
        assertEquals(2, data.getJSONArray("lines").length())
        assertNull(OrpheonLyrics.convert(mapOf("lines" to emptyList<Any>()), "Ext"))
    }

    @Test
    fun readingIsWantedOnlyForOtherScripts() {
        assertTrue(OrpheonLyrics.needsReading("夜に駆ける"))
        assertTrue(OrpheonLyrics.needsReading("Привет"))
        assertFalse(OrpheonLyrics.needsReading("Café olé 123"))
    }

    // ---- Page requests --------------------------------------------------------------------

    private fun manifest(vararg hosts: String): OrpheonManifest = OrpheonManifest(
        id = "example.page", name = "Page", version = "1.0", versionCode = 1, author = "", description = "",
        main = "main.js",
        actions = listOf(OrpheonAction("webview.page", ""), OrpheonAction("network", "", hosts.toList())),
        settings = emptyList(), homepage = null, icon = null, minAppVersion = null,
    )

    @Test
    fun pageLoadsOnlyListedHostsOverHttpsWithGet() {
        val m = manifest("api.example.com", "*.cdn.example.net")
        assertTrue(OrpheonPages.allows("https://api.example.com/a.json", "GET", m))
        assertTrue(OrpheonPages.allows("https://img.cdn.example.net/x.png", "GET", m))
        assertFalse(OrpheonPages.allows("http://api.example.com/a.json", "GET", m))
        assertFalse(OrpheonPages.allows("https://api.example.com/a.json", "POST", m))
        assertFalse(OrpheonPages.allows("https://other.example.org/", "GET", m))
        val open = manifest("*")
        assertTrue(OrpheonPages.allows("https://any.example.org/", "GET", open))
        assertFalse(OrpheonPages.allows("https://127.0.0.1/", "GET", open))
        assertFalse(OrpheonPages.allows("https://api.spotify.com/v1/me", "GET", open))
    }

    @Test
    fun pageAnswerNeedsHtml() {
        assertNotNull(OrpheonPages.parse(mapOf("html" to "<p>x</p>", "title" to "Stats"), "Ext"))
        assertEquals("Ext", OrpheonPages.parse(mapOf("html" to "<p>x</p>"), "Ext")!!.title)
        assertNull(OrpheonPages.parse(mapOf("title" to "x"), "Ext"))
        assertTrue(OrpheonPages.wrap("<p>x</p>", OrpheonPages.csp(manifest("api.example.com"))).startsWith("<meta http-equiv"))
    }
}
