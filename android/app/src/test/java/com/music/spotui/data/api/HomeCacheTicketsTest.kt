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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Checks the list fetch tickets of [Api.HomeCache]: work that follows a completed list runs only
 * for the newest completed fetch of the current account (review M12), and a probe that confirmed
 * a list unchanged is not saved when a fetch of that list started after the probe began, even
 * after the list dropped out of the bounded start record (review M15).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HomeCacheTicketsTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        SpotifySession.replaceSession(context, "")
        Api.HomeCache.clear(context)
        Api.HomeCache.forgetCatalogForTest()
        SpotifySession.replaceSession(context, "cookie-tickets")
    }

    @After
    fun tearDown() {
        SpotifySession.replaceSession(context, "")
        Api.HomeCache.clear(context)
    }

    private fun complete(key: String, generation: Long, listKey: String, ticket: Long): Boolean =
        Api.HomeCache.completeList(context, key, generation, listKey, ticket, save = {}, publishMemory = {})

    @Test
    fun onlyTheNewestCompletedFetchRunsItsFollowUpWork() {
        val key = Api.HomeCache.accountCacheKey(context)
        val generation = Api.HomeCache.generation()
        val list = "playlist:tickets"
        val older = Api.HomeCache.startListFetch(list)
        val newer = Api.HomeCache.startListFetch(list)
        // The newer fetch completes first; the older one can no longer complete.
        assertTrue(complete(key, generation, list, newer))
        assertFalse(complete(key, generation, list, older))
        var ran = ""
        assertFalse(Api.HomeCache.publishIfNewestComplete(context, key, generation, list, older) { ran += "older" })
        assertTrue(Api.HomeCache.publishIfNewestComplete(context, key, generation, list, newer) { ran += "newer" })
        assertEquals("newer", ran)

        // After an account change the follow-up work of the completed fetch does not run.
        SpotifySession.replaceSession(context, "cookie-tickets-b")
        assertFalse(Api.HomeCache.publishIfNewestComplete(context, key, generation, list, newer) { ran += "late" })
        assertEquals("newer", ran)
        Api.HomeCache.finishListFetch(list, older)
        Api.HomeCache.finishListFetch(list, newer)
    }

    @Test
    fun probeIsNotSavedWhenAFetchStartedAfterItEvenWhenTheRecordDroppedIt() {
        val key = Api.HomeCache.accountCacheKey(context)
        val generation = Api.HomeCache.generation()
        val list = "playlist:probed"
        val seen = Api.HomeCache.listTicket()
        // A fetch of the list starts and ends while the probe runs.
        val fetch = Api.HomeCache.startListFetch(list)
        Api.HomeCache.finishListFetch(list, fetch)
        // Many other lists are fetched afterwards, so the record no longer holds this list.
        for (i in 0 until 100) {
            val other = "playlist:other-$i"
            Api.HomeCache.finishListFetch(other, Api.HomeCache.startListFetch(other))
        }
        assertTrue("the record stays bounded", Api.HomeCache.listStartsHeldForTest() <= 64)
        var saved = false
        assertFalse(Api.HomeCache.saveProbeIfQuiet(context, key, generation, list, seen) { saved = true })
        assertFalse(saved)

        // A probe that began after every fetch ended is saved.
        val fresh = Api.HomeCache.listTicket()
        assertTrue(Api.HomeCache.saveProbeIfQuiet(context, key, generation, list, fresh) { saved = true })
        assertTrue(saved)
    }

    @Test
    fun probeIsNotSavedWhileAFetchOfTheListRuns() {
        val key = Api.HomeCache.accountCacheKey(context)
        val generation = Api.HomeCache.generation()
        val list = "playlist:running"
        val running = Api.HomeCache.startListFetch(list)
        val seen = Api.HomeCache.listTicket()
        assertFalse(Api.HomeCache.saveProbeIfQuiet(context, key, generation, list, seen) {})
        Api.HomeCache.finishListFetch(list, running)
        assertTrue(Api.HomeCache.saveProbeIfQuiet(context, key, generation, list, seen) {})
    }
}
