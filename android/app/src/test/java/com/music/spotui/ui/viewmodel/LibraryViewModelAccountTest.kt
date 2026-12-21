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
package com.music.spotui.ui.viewmodel

import android.app.Application
import android.content.Context
import android.os.Looper
import com.metrolist.spotify.Spotify
import com.music.spotui.data.api.Api
import com.music.spotui.data.api.Response
import com.music.spotui.data.api.SpotifySession
import com.music.spotui.data.api.SpotifyTokenProvider
import com.music.spotui.ui.repository.AppRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Backlog G6: the Library screen's view model drops what it holds for the account that was
 * signed in (rows, followed artists, local renames and removals) when another account signs in,
 * and loads again for the new one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LibraryViewModelAccountTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val defaultToken = SpotifyTokenProvider.tokenSource

    @Before
    fun setUp() {
        SpotifySession.replaceSession(context, "")
        Api.HomeCache.clear(context)
        Spotify.accessToken = null
        // No token can be minted, so nothing is asked of the network.
        SpotifyTokenProvider.tokenSource = { _, _ -> Result.failure(IllegalStateException("offline")) }
    }

    @After
    fun tearDown() {
        SpotifyTokenProvider.tokenSource = defaultToken
        SpotifySession.replaceSession(context, "")
        Api.HomeCache.clear(context)
    }

    private fun names(vm: LibraryViewModel): Map<String, String> =
        (vm.entries.value as? Response.Success)?.data.orEmpty().associate { it.spotifyId to it.name }

    /** Runs main-thread work until [condition] holds, failing after five seconds. */
    private fun awaitMain(message: String, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000L
        while (!condition()) {
            assertTrue(message, System.currentTimeMillis() < until)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test
    fun localChangesOfThePreviousAccountAreDroppedWhenAnotherSignsIn() {
        SpotifySession.replaceSession(context, "cookie-library-a")
        val vm = LibraryViewModel(AppRepository(Api(context)))
        vm.renameEntryLocally(Api.HomeCache.LIKED_SONGS_ID, "Renamed by A")
        vm.removeEntryLocally(Api.HomeCache.DOWNLOADS_ID)
        awaitMain("account A's rename is shown") { names(vm)[Api.HomeCache.LIKED_SONGS_ID] == "Renamed by A" }

        SpotifySession.replaceSession(context, "cookie-library-b")
        awaitMain("account B sees its own rows") {
            names(vm)[Api.HomeCache.LIKED_SONGS_ID] == "Liked Songs" && Api.HomeCache.DOWNLOADS_ID in names(vm)
        }
        // Loads that were running for account A do not bring its changes back.
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Liked Songs", names(vm)[Api.HomeCache.LIKED_SONGS_ID])
        assertTrue(vm.followedArtists.value.isEmpty())
    }
}
