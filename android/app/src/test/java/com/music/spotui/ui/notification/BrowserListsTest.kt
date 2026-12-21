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

package com.music.spotui.ui.notification

import com.music.spotui.data.entity.SongsModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Checks how picks from a media browser (for example Android Auto) are resolved: a pick from a
 * list that was evicted after five lists were browsed, a song shown in several lists or twice in
 * one, media ids from older builds, account changes, loads that finish out of order, pages that
 * stay with the list a browser loaded first, and page bounds.
 */
class BrowserListsTest {

    private var scope = "account-a"
    private val loads = HashMap<String, Int>()
    private var catalog: Map<String, List<SongsModel>> = (1..5).associate { n ->
        "playlist/p$n" to (0 until 6).map { song(n * 100 + it) } + song(SHARED)
    }

    private val lists = BrowserLists(4, scope = { scope }, load = { parentId ->
        loads[parentId] = (loads[parentId] ?: 0) + 1
        catalog[parentId]
    })

    @Test
    fun pickFromTheFirstOfFiveListsLoadsThatListAgain() = runBlocking {
        for (n in 1..5) assertNotNull(lists.reload("playlist/p$n"))
        assertNull("only four lists are held", lists.retained("playlist/p1"))
        val first = catalog.getValue("playlist/p1")
        val mediaId = BrowserLists.mediaId(first[2], "playlist/p1", 2)

        val pick = lists.resolve(mediaId)
        assertNotNull(pick)
        assertEquals(first[2], pick!!.song)
        assertEquals(first, pick.list)
        assertEquals(2, pick.index)
        assertEquals(2, loads["playlist/p1"])
        assertNull("the oldest of the others made room", lists.retained("playlist/p2"))
        assertNotNull(lists.retained("playlist/p5"))
    }

    @Test
    fun songInSeveralListsStartsTheListItWasPickedFrom() = runBlocking {
        lists.reload("playlist/p1")
        lists.reload("playlist/p3")
        val shared = catalog.getValue("playlist/p1").last()
        val pick = lists.resolve(BrowserLists.mediaId(shared, "playlist/p1", 6))!!
        assertEquals(catalog.getValue("playlist/p1"), pick.list)
        val other = lists.resolve(BrowserLists.mediaId(shared, "playlist/p3", 6))!!
        assertEquals(catalog.getValue("playlist/p3"), other.list)
    }

    @Test
    fun songListedTwiceStartsAtThePickedRow() = runBlocking {
        catalog = mapOf("playlist/twice" to listOf(song(1), song(2), song(1), song(3)))
        lists.reload("playlist/twice")
        assertEquals(2, lists.resolve(BrowserLists.mediaId(song(1), "playlist/twice", 2))!!.index)
        assertEquals(0, lists.resolve(BrowserLists.mediaId(song(1), "playlist/twice", 0))!!.index)
        // A row that moved since the browser showed it is found by its song.
        assertEquals(1, lists.resolve(BrowserLists.mediaId(song(2), "playlist/twice", 3))!!.index)
    }

    @Test
    fun mediaIdFromAnOlderBuildIsLookedUpInTheHeldLists() = runBlocking {
        lists.reload("playlist/p2")
        lists.reload("playlist/p4")
        val pick = lists.resolve("song/${404}")!!
        assertEquals(catalog.getValue("playlist/p4"), pick.list)
        assertNull(lists.resolve("song/999999"))
        assertNull(lists.resolve("playlist/p4"))
    }

    @Test
    fun accountChangeDropsTheHeldListsAndLateLoads() = runBlocking {
        lists.reload("playlist/p1")
        scope = "account-b"
        assertNull("lists of the previous account are not paged through", lists.retained("playlist/p1"))
        // A load that finishes after the account changed is discarded.
        val switching = BrowserLists(4, scope = { scope }, load = { parentId ->
            scope = "account-c"
            catalog[parentId]
        })
        assertNull(switching.reload("playlist/p1"))
        assertNull(switching.retained("playlist/p1"))
    }

    @Test
    fun olderLoadFinishingLastDoesNotReplaceTheNewerList() = runBlocking {
        val olderGate = CompletableDeferred<Unit>()
        var calls = 0
        val ordered = BrowserLists(4, scope = { scope }, load = { _ ->
            val call = ++calls
            if (call == 1) {
                olderGate.await()
                listOf(song(1))
            } else {
                listOf(song(2), song(3))
            }
        })
        val older = async { ordered.reload("playlist/x") }
        yield()
        assertEquals(listOf(song(2), song(3)), ordered.reload("playlist/x"))
        olderGate.complete(Unit)
        assertEquals("the older load answers with the newer list", listOf(song(2), song(3)), older.await())
        assertEquals(listOf(song(2), song(3)), ordered.retained("playlist/x"))
    }

    @Test
    fun switchingToAnotherAccountAndBackDropsALoadStartedBefore() = runBlocking {
        var account = "a"
        var generation = 0
        val gate = CompletableDeferred<Unit>()
        val switching = BrowserLists(4, scope = { "$account#$generation" }, load = { _ ->
            gate.await()
            listOf(song(1))
        })
        val pending = async { switching.reload("playlist/x") }
        yield()
        account = "b"
        generation++
        assertNull(switching.retained("playlist/x"))
        account = "a"
        generation++
        gate.complete(Unit)
        assertNull("a load started before the switches is discarded", pending.await())
        assertNull(switching.retained("playlist/x"))
    }

    @Test
    fun laterPagesComeFromTheListTheBrowserLoadedFirst() = runBlocking {
        var version = 1
        val paged = BrowserLists(4, scope = { scope }, load = { _ -> (0 until 10).map { song(version * 100 + it) } })
        val carFirst = paged.reload("playlist/x", "car")!!
        version = 2
        // Another browser loads the first page of the same list in between.
        paged.reload("playlist/x", "phone")
        assertEquals(carFirst, paged.listOf("playlist/x", "car"))
        assertEquals((0 until 10).map { song(200 + it) }, paged.listOf("playlist/x", "phone"))
        // A pick resolves against the newest list held.
        assertEquals((0 until 10).map { song(200 + it) }, paged.retained("playlist/x"))
    }

    @Test
    fun mediaIdsRoundTripParentsWithSeparators() {
        val parent = "album/Name%2F with ?in=odd&at=7/Artist & Co"
        val id = BrowserLists.mediaId(song(42), parent, 9)
        assertEquals(BrowserLists.Ref(42, parent, 9), BrowserLists.parse(id))
        assertEquals(BrowserLists.Ref(42, null, null), BrowserLists.parse("song/42"))
        assertNull(BrowserLists.parse("song/x"))
    }

    @Test
    fun pageBoundsDoNotOverflow() {
        assertEquals(4 until 8, BrowserLists.pageRange(10, 1, 4))
        assertEquals(8 until 10, BrowserLists.pageRange(10, 2, 4))
        assertEquals(10 until 10, BrowserLists.pageRange(10, Int.MAX_VALUE, 1_000))
        assertEquals(0 until 10, BrowserLists.pageRange(10, 0, Int.MAX_VALUE))
        assertEquals(0 until 10, BrowserLists.pageRange(10, -1, 4))
        assertEquals(1_000 until 1_000, BrowserLists.pageRange(1_000, 1, Int.MAX_VALUE - 1))
    }

    private companion object {
        const val SHARED = 7

        fun song(id: Int) = SongsModel(id, "Song $id", "Album", "Artist", "", "spotify:track:$id")
    }
}
