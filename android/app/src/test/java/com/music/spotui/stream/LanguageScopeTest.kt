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

import android.app.Application
import android.content.Context
import com.music.spotui.data.api.Api
import com.music.spotui.data.api.SpotifySession
import com.music.spotui.data.entity.SongsModel
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Checks that a language change while the process runs (here through TV sync) drops the catalog
 * data loaded in the previous language at once, through the production language path, instead
 * of waiting for the next catalog request (round 3, M5).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LanguageScopeTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val defaultOpener = Lang.openTable
    private val defaultLocale = Locale.getDefault()

    @Before
    fun setUp() {
        // Unit tests run without the app's assets, so the bundled tables are read from the sources.
        val tables = listOf("src/main/assets/lang", "app/src/main/assets/lang").map(::File).first { it.isDirectory }
        Lang.openTable = Lang.TableOpener { _, tag -> FileInputStream(File(tables, "$tag.json")) }
        Api.HomeCache.forgetCatalogForTest()
        SpotifySession.changeSession(context, "cookie-language", "")
        TvSyncStreamBridge.applyLanguageTag(context, Lang.DEFAULT)
    }

    @After
    fun tearDown() {
        TvSyncStreamBridge.applyLanguageTag(context, Lang.DEFAULT)
        Lang.openTable = defaultOpener
        Locale.setDefault(defaultLocale)
        SpotifySession.changeSession(context, "", "")
        Api.HomeCache.clear(context)
    }

    @Test
    fun languageChangeDropsTheDataOfThePreviousLanguageAtOnce() {
        val key = Api.HomeCache.accountCacheKey(context)
        val generation = Api.HomeCache.generation()
        assertTrue(Api.HomeCache.publish(context, key, generation) { Api.HomeCache.likedSongs = songs(3) })
        assertNotNull(Api.HomeCache.likedSongs)

        TvSyncStreamBridge.applyLanguageTag(context, "de")
        assertEquals("de", Lang.tag())
        // No catalog request ran in between; the language change alone dropped the data.
        assertNull(Api.HomeCache.likedSongs)
        assertTrue(Api.HomeCache.generation() > generation)
        assertEquals("$key-de", Api.HomeCache.accountCacheKey(context))
    }

    private fun songs(count: Int) = (0 until count).map { i ->
        SongsModel(i, "Song $i", "Album", "Artist", "", "spotify:track:$i")
    }
}
