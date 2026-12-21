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

package com.music.spotui.ui.widget

import android.app.Application
import android.content.Context
import com.music.spotui.lyrics.SpicyData
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * L3: when better lyrics are stored, the widget asks again only for the track it still shows,
 * and only while a placed widget shows lyrics. A track it no longer shows is never asked for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WidgetLyricsReloadTest {

    private val asked = mutableListOf<String>()
    private val original = WidgetLyrics.requester
    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun record() {
        WidgetLyrics.requester = { _: Context, track: String, title: String, _: String, _: Long, _: SpicyData.Callback -> asked += "$track|$title" }
    }

    @After fun restore() { WidgetLyrics.requester = original }

    @Test
    fun reloadAsksOnlyForTheTrackStillShown() {
        record()
        WidgetLyrics.want(app, "2222222222222222222222", "Song A", "Artist", 200_000L) {}
        assertEquals(listOf("spotify:track:2222222222222222222222|Song A"), asked)

        // The listener moved on to B: a reload for B is not the loaded track and asks nothing.
        assertFalse(WidgetLyrics.reload(app, "1212121212121212121212", "Song B", "Artist", 200_000L) {})
        assertEquals(1, asked.size)

        assertTrue(WidgetLyrics.reload(app, "2222222222222222222222", "Song A", "Artist", 200_000L) {})
        assertEquals(2, asked.size)
    }

    @Test
    fun noPlacedLyricsWidgetMeansNoRequest() {
        record()
        WidgetLyrics.want(app, "2323232323232323232323", "Song C", "Artist", 200_000L) {}
        asked.clear()
        // No widget is placed in the test, so the stored lyrics are not asked for again.
        assertFalse(SpowotifyWidgets.lyricsStored(app))
        assertTrue(asked.isEmpty())
    }
}
