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
import com.music.spotui.data.cache.FeedSnapshotCache
import com.music.spotui.data.entity.SongsModel
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Checks the guards that keep catalog responses with the account they were requested for: a
 * response for a previous account, or one that started before the account data was cleared,
 * is not current; and only the newest fetch of a track list may save it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeCacheGuardTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    private fun signIn(cookie: String) {
        context.getSharedPreferences("spotify_session", Context.MODE_PRIVATE)
            .edit().putString("sp_dc", cookie).commit()
    }

    @Before
    fun setUp() {
        Api.HomeCache.clear(context)
    }

    @After
    fun tearDown() {
        signIn("")
        Api.HomeCache.clear(context)
    }

    @Test
    fun responseForAPreviousAccountIsNotCurrent() {
        signIn("cookie-a")
        val keyA = Api.HomeCache.accountCacheKey(context)
        val started = Api.HomeCache.generation()
        assertTrue(Api.HomeCache.isCurrent(context, keyA, started))

        // Another account signs in while a playlist of the first account is still loading.
        signIn("cookie-b")
        Api.HomeCache.clear(context)
        val keyB = Api.HomeCache.accountCacheKey(context)
        assertNotEquals(keyA, keyB)
        assertFalse(Api.HomeCache.isCurrent(context, keyA, started))
        assertFalse("a request that started before the clear", Api.HomeCache.isCurrent(context, keyB, started))
        assertTrue(Api.HomeCache.isCurrent(context, keyB, Api.HomeCache.generation()))

        signIn("")
        assertFalse("nothing is current while signed out", Api.HomeCache.isCurrent(context, "", Api.HomeCache.generation()))
    }

    @Test
    fun lateSaveForAPreviousAccountLeavesTheCurrentCatalog() {
        // The store is built as the app builds it: saves are checked against the live account key.
        val dir = File(context.cacheDir, "guard-test-${System.nanoTime()}")
        val store = FeedSnapshotCache(dir) { Api.HomeCache.accountCacheKey(context) }
        signIn("cookie-a")
        val keyA = Api.HomeCache.accountCacheKey(context)
        assertTrue(store.saveLikedSongs(keyA, songs(0, 3)))

        signIn("cookie-b")
        val keyB = Api.HomeCache.accountCacheKey(context)
        assertTrue(store.saveLikedSongs(keyB, songs(100, 2)))
        // The first account's playlist finishes loading now; the store refuses its key.
        assertFalse(store.savePlaylistSongs(keyA, "pl1", songs(500, 9)))
        store.savePlaylistMeta(keyA, "pl1", 77L, "sig", true)
        val reopened = FeedSnapshotCache(dir) { Api.HomeCache.accountCacheKey(context) }
        assertEquals(2, reopened.likedSongs(keyB)?.size)
        assertNull(reopened.playlistSongs(keyB, "pl1"))
        assertEquals(0L, reopened.playlistUpdatedAtMs(keyB, "pl1"))
        dir.deleteRecursively()
    }

    @Test
    fun onlyTheNewestFetchOfAListSavesIt() {
        val key = "playlist:abc"
        val older = Api.HomeCache.startListFetch(key)
        val newer = Api.HomeCache.startListFetch(key)
        var saves = 0
        assertFalse(Api.HomeCache.isLatestFetch(key, older))
        assertTrue(Api.HomeCache.isLatestFetch(key, newer))
        assertFalse(Api.HomeCache.saveListIfLatest(key, older) { saves++; true })
        assertEquals("the superseded fetch's save did not run", 0, saves)
        assertTrue(Api.HomeCache.saveListIfLatest(key, newer) { saves++; true })
        assertEquals(1, saves)
        // A save that fails reports false.
        assertFalse(Api.HomeCache.saveListIfLatest(key, newer) { false })
        // The older fetch finishing does not end the newer one.
        Api.HomeCache.finishListFetch(key, older)
        assertTrue(Api.HomeCache.saveListIfLatest(key, newer) { true })
        Api.HomeCache.finishListFetch(key, newer)
        assertFalse(Api.HomeCache.saveListIfLatest(key, newer) { true })
        // Other lists are independent, and clearing the account data ends every fetch.
        val liked = Api.HomeCache.startListFetch(Api.HomeCache.LIKED_LIST_KEY)
        Api.HomeCache.startListFetch("playlist:other")
        Api.HomeCache.clear()
        assertFalse(Api.HomeCache.saveListIfLatest(Api.HomeCache.LIKED_LIST_KEY, liked) { true })
    }

    private fun songs(first: Int, count: Int) = (first until first + count).map { i ->
        SongsModel(i, "Song $i", "Album", "Artist", "", "spotify:track:$i")
    }
}
