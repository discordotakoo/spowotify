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

package com.music.spotui.data.api

import android.app.Application
import android.content.Context
import com.metrolist.spotify.Spotify
import com.metrolist.spotify.models.SpotifyInternalToken
import com.music.spotui.data.entity.AccountModel
import com.music.spotui.data.entity.SongsModel
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Release checks for session changes and list refreshes: replacing the signed-in session while
 * the previous session's token, profile, playlist and Liked Songs requests are still running
 * leaves none of their answers in place; and an older successful list refresh still completes
 * when a newer one fails or is cancelled, but never after a newer one completed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SessionReplacementTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val defaultSource = SpotifyTokenProvider.tokenSource

    @Before
    fun setUp() {
        SpotifySession.replaceSession(context, "")
        Api.HomeCache.clear(context)
    }

    @After
    fun tearDown() {
        SpotifyTokenProvider.tokenSource = defaultSource
        SpotifySession.replaceSession(context, "")
        Api.HomeCache.clear(context)
        Spotify.accessToken = null
    }

    @Test
    fun replacedSessionKeepsNoAnswerOfThePreviousSession() = runBlocking {
        SpotifySession.replaceSession(context, "cookie-a")
        val keyA = Api.HomeCache.accountCacheKey(context)
        val generationA = Api.HomeCache.generation()

        // A token request of session A is running.
        val release = CompletableDeferred<Unit>()
        val asked = Collections.synchronizedList(ArrayList<String>())
        SpotifyTokenProvider.tokenSource = { spDc, _ ->
            asked += spDc
            if (spDc == "cookie-a") release.await()
            Result.success(SpotifyInternalToken("token-for-$spDc", System.currentTimeMillis() + 3_600_000L))
        }
        val ensured = async(Dispatchers.Default) { SpotifyTokenProvider.ensureToken(context) }
        withTimeout(5_000L) { while (asked.isEmpty()) delay(5L) }

        // Playlist and Liked Songs fetches of session A are running, and memory holds its list.
        val playlistTicket = Api.HomeCache.startListFetch("playlist:pl1")
        val likedTicket = Api.HomeCache.startListFetch(Api.HomeCache.LIKED_LIST_KEY)
        assertTrue(Api.HomeCache.publish(context, keyA, generationA) { Api.HomeCache.likedSongs = songs(0, 3) })

        // Another account signs in.
        assertTrue(SpotifySession.replaceSession(context, "cookie-b"))
        assertNull("the previous session's list is dropped from memory", Api.HomeCache.likedSongs)
        assertFalse("the previous session's token is dropped", SpotifyTokenProvider.isTokenValid())

        // The token of session A arrives late: it is discarded and a token of session B is minted.
        release.complete(Unit)
        assertTrue(ensured.await())
        assertEquals("token-for-cookie-b", Spotify.accessToken)
        assertEquals(listOf("cookie-a", "cookie-b"), asked.toList())
        assertTrue(SpotifyTokenProvider.isTokenValid())
        // A token the sign-in screen minted for session A is not installed either.
        assertFalse(SpotifyTokenProvider.installSessionToken(context, "cookie-a", "late-a", System.currentTimeMillis() + 3_600_000L))
        assertEquals("token-for-cookie-b", Spotify.accessToken)

        // The profile of session A arrives: it is neither shown nor saved.
        var shown = false
        assertFalse(Api.HomeCache.saveAccount(context, keyA, generationA, AccountModel("A", "", "", "")) { shown = true })
        assertFalse(shown)
        assertNull(Api.HomeCache.account)
        assertNull(ProfileCache.name)

        // The playlist and the liked songs of session A arrive: nothing is saved or kept.
        var saved = false
        var published = false
        assertFalse(
            Api.HomeCache.completeList(
                context, keyA, generationA, "playlist:pl1", playlistTicket,
                save = { saved = true },
                publishMemory = { published = true },
            ),
        )
        assertFalse(Api.HomeCache.publish(context, keyA, generationA, Api.HomeCache.LIKED_LIST_KEY, likedTicket) { published = true })
        assertFalse(saved)
        assertFalse(published)
        Api.HomeCache.finishListFetch("playlist:pl1", playlistTicket)
        Api.HomeCache.finishListFetch(Api.HomeCache.LIKED_LIST_KEY, likedTicket)

        // Requests of session B are kept.
        val keyB = Api.HomeCache.accountCacheKey(context)
        assertTrue(Api.HomeCache.publish(context, keyB, Api.HomeCache.generation()) { Api.HomeCache.likedSongs = songs(10, 2) })
        assertEquals(2, Api.HomeCache.likedSongs?.size)
    }

    @Test
    fun olderRefreshCompletesWhenTheNewerOneFailsOrIsCancelled() = runBlocking {
        SpotifySession.replaceSession(context, "cookie-a")
        val key = Api.HomeCache.accountCacheKey(context)
        val generation = Api.HomeCache.generation()
        val list = "playlist:pl7"
        var saves = 0

        // The newer refresh fails: the older one, still running, may complete.
        val older = Api.HomeCache.startListFetch(list)
        val newer = Api.HomeCache.startListFetch(list)
        assertFalse("superseded while the newer refresh runs", Api.HomeCache.isLatestFetch(list, older))
        Api.HomeCache.finishListFetch(list, newer)
        assertTrue(
            Api.HomeCache.completeList(
                context, key, generation, list, older,
                save = { saves++ },
                publishMemory = { Api.HomeCache.playlistSongs["pl7"] = songs(0, 4) },
            ),
        )
        assertEquals(1, saves)
        assertEquals(4, Api.HomeCache.playlistSongs["pl7"]?.size)
        Api.HomeCache.finishListFetch(list, older)

        // The newer refresh is cancelled; its ticket is returned when its coroutine ends.
        val older2 = Api.HomeCache.startListFetch(list)
        val started = CompletableDeferred<Unit>()
        val job = launch {
            val ticket = Api.HomeCache.startListFetch(list)
            try {
                started.complete(Unit)
                awaitCancellation()
            } finally {
                Api.HomeCache.finishListFetch(list, ticket)
            }
        }
        started.await()
        assertFalse(Api.HomeCache.isLatestFetch(list, older2))
        job.cancelAndJoin()
        assertTrue(
            Api.HomeCache.completeList(
                context, key, generation, list, older2,
                save = { saves++ },
                publishMemory = { Api.HomeCache.playlistSongs["pl7"] = songs(0, 5) },
            ),
        )
        assertEquals(2, saves)
        assertEquals(5, Api.HomeCache.playlistSongs["pl7"]?.size)
        Api.HomeCache.finishListFetch(list, older2)

        // A newer refresh that completed first is never replaced by an older one.
        val older3 = Api.HomeCache.startListFetch(list)
        val newer3 = Api.HomeCache.startListFetch(list)
        assertTrue(
            Api.HomeCache.completeList(
                context, key, generation, list, newer3,
                save = { saves++ },
                publishMemory = { Api.HomeCache.playlistSongs["pl7"] = songs(0, 9) },
            ),
        )
        Api.HomeCache.finishListFetch(list, newer3)
        assertFalse(
            Api.HomeCache.completeList(
                context, key, generation, list, older3,
                save = { saves++ },
                publishMemory = { Api.HomeCache.playlistSongs["pl7"] = songs(0, 1) },
            ),
        )
        assertEquals(3, saves)
        assertEquals(9, Api.HomeCache.playlistSongs["pl7"]?.size)
        Api.HomeCache.finishListFetch(list, older3)
        yield()

        // A probe that read the ticket before a fetch started does not record its confirmation.
        val seen = Api.HomeCache.listTicket()
        val fetch = Api.HomeCache.startListFetch(list)
        var probes = 0
        assertFalse(Api.HomeCache.saveProbeIfQuiet(context, key, generation, list, seen) { probes++ })
        Api.HomeCache.finishListFetch(list, fetch)
        assertFalse(Api.HomeCache.saveProbeIfQuiet(context, key, generation, list, seen) { probes++ })
        assertTrue(Api.HomeCache.saveProbeIfQuiet(context, key, generation, list, Api.HomeCache.listTicket()) { probes++ })
        assertEquals(1, probes)
    }

    @Test
    fun languageChangeDropsMemoryLoadedForThePreviousKey() {
        SpotifySession.replaceSession(context, "cookie-a")
        val key = Api.HomeCache.accountCacheKey(context)
        val generation = Api.HomeCache.generation()
        assertTrue(Api.HomeCache.publish(context, key, generation) { Api.HomeCache.likedSongs = songs(0, 3) })
        // The key changes without a sign-in, as it does when the language changes.
        Api.HomeCache.checkScope("$key-de", Api.HomeCache.generation())
        assertNull(Api.HomeCache.likedSongs)
        assertFalse("requests of the previous key stop changing memory", Api.HomeCache.isCurrent(context, key, generation))
    }

    @Test
    fun sameSessionStoredAgainKeepsTheAccountDataAndAChangeRetiresOnce() {
        // Review M11: TV sync and other callers store the session again; only a change of the
        // session cookie retires the account data, exactly once.
        SpotifySession.changeSession(context, "cookie-a", "key-a")
        val key = Api.HomeCache.accountCacheKey(context)
        val generation = Api.HomeCache.generation()
        assertTrue(Api.HomeCache.publish(context, key, generation) { Api.HomeCache.likedSongs = songs(0, 3) })
        assertFalse(SpotifySession.changeSession(context, "cookie-a", "key-a"))
        assertEquals(generation, Api.HomeCache.generation())
        assertEquals(3, Api.HomeCache.likedSongs?.size)
        assertTrue(SpotifySession.changeSession(context, "cookie-b", "key-b"))
        // One retirement raises the generation twice: before and after the new session is stored.
        assertEquals("one retirement per session change", generation + 2, Api.HomeCache.generation())
        assertNull(Api.HomeCache.likedSongs)
    }

    @Test
    fun valueReadAcrossASwitchIsNotReturned() {
        // Review H11: account data read from memory or the offline catalog while another account
        // signed in is neither returned to the caller nor kept in memory.
        SpotifySession.changeSession(context, "cookie-a", "key-a")
        val key = Api.HomeCache.accountCacheKey(context)
        val generation = Api.HomeCache.generation()
        var kept = false
        val read = Api.HomeCache.readCurrent(context, key, generation, {
            SpotifySession.changeSession(context, "cookie-b", "key-b")
            songs(0, 3)
        }) { kept = true }
        assertNull(read)
        assertFalse(kept)

        val keyB = Api.HomeCache.accountCacheKey(context)
        val generationB = Api.HomeCache.generation()
        assertEquals(3, Api.HomeCache.readCurrent(context, keyB, generationB, { songs(0, 3) }) { kept = true }?.size)
        assertTrue(kept)
    }

    @Test
    fun keyReadBeforeASwitchDoesNotRetireTheNewAccount() {
        // Review M13: a scope check with account A's key, read before account B signed in, ends
        // after B loaded its data.
        SpotifySession.replaceSession(context, "cookie-a")
        val observedA = Api.HomeCache.generation()
        val keyA = Api.HomeCache.accountCacheKey(context)
        SpotifySession.replaceSession(context, "cookie-b")
        val keyB = Api.HomeCache.accountCacheKey(context)
        val generationB = Api.HomeCache.generation()
        assertTrue(Api.HomeCache.publish(context, keyB, generationB) { Api.HomeCache.likedSongs = songs(0, 3) })

        Api.HomeCache.checkScope(keyA, observedA)
        assertEquals("account B's data is kept", 3, Api.HomeCache.likedSongs?.size)
        assertEquals(generationB, Api.HomeCache.generation())
        assertTrue(Api.HomeCache.isCurrent(context, keyB, generationB))
        // The key read through the production entry point after the switch is B's and changes nothing.
        assertEquals(keyB, Api.HomeCache.scopedAccountKey(context))
        assertEquals(generationB, Api.HomeCache.generation())
    }

    private fun songs(first: Int, count: Int) = (first until first + count).map { i ->
        SongsModel(i, "Song $i", "Album", "Artist", "", "spotify:track:$i")
    }
}
