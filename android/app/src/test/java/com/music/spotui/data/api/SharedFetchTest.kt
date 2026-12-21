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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checks that concurrent and recent callers share one request, per account, that failures are not
 * reused, that a finished result is released when its reuse time ends, and that a forced refresh
 * does not reuse a finished result.
 */
class SharedFetchTest {
    private var now = 0L
    private val expiries = ArrayList<Pair<Long, () -> Unit>>()
    private val fetch = SharedFetch<String>(reuseMs = 1_000L, clockMs = { now }, expire = { delay, action -> expiries += delay to action })

    @Test
    fun concurrentCallersShareOneRequest() = runBlocking {
        var requests = 0
        val gate = CompletableDeferred<Unit>()
        val first = async { fetch.load("a") { requests++; gate.await(); Result.success("home") } }
        yield()
        val second = async { fetch.load("a") { requests++; Result.success("other") } }
        yield()
        gate.complete(Unit)
        assertEquals("home", first.await().getOrNull())
        assertEquals("home", second.await().getOrNull())
        assertEquals(1, requests)
    }

    @Test
    fun recentResultIsReusedOnlyForTheSameAccountAndWindow() = runBlocking {
        var requests = 0
        fetch.load("a") { requests++; Result.success("one") }
        assertEquals("one", fetch.load("a") { requests++; Result.success("two") }.getOrNull())
        assertEquals("three", fetch.load("b") { requests++; Result.success("three") }.getOrNull())
        now += 5_000L
        assertEquals("four", fetch.load("b") { requests++; Result.success("four") }.getOrNull())
        assertEquals(3, requests)
    }

    @Test
    fun failuresAndClearedDataAreNotReused() = runBlocking {
        var requests = 0
        assertTrue(fetch.load("a") { requests++; Result.failure(IllegalStateException("offline")) }.isFailure)
        assertEquals("ok", fetch.load("a") { requests++; Result.success("ok") }.getOrNull())
        fetch.invalidate()
        assertEquals("fresh", fetch.load("a") { requests++; Result.success("fresh") }.getOrNull())
        assertEquals(3, requests)
    }

    @Test
    fun finishedResultIsReleasedWhenItsReuseTimeEnds() = runBlocking {
        fetch.load("a") { Result.success("home") }
        assertTrue("held while it may be reused", fetch.holdsEntryForTest())
        assertEquals(1, expiries.size)
        assertEquals(1_000L, expiries.single().first)
        expiries.single().second()
        assertFalse("released after the reuse time", fetch.holdsEntryForTest())
        // A failure is released at once and schedules nothing.
        fetch.load("a") { Result.failure(IllegalStateException("offline")) }
        assertFalse(fetch.holdsEntryForTest())
        assertEquals(1, expiries.size)
    }

    @Test
    fun resultOfARequestEndedByInvalidateIsNotKeptForItsReuseTime() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val running = async { fetch.load("a") { gate.await(); Result.success("old account") } }
        yield()
        fetch.invalidate()
        gate.complete(Unit)
        assertEquals("old account", running.await().getOrNull())
        // Nothing holds the answer of the ended request until its reuse time is over.
        assertTrue(expiries.isEmpty())
        assertFalse(fetch.holdsEntryForTest())
    }

    @Test
    fun expiryOfAnEarlierResultDoesNotReleaseANewerOne() = runBlocking {
        // Review L3: the expiry scheduled for a result names that result, so after a clear and a
        // new load it does not release the newer result early.
        fetch.load("a") { Result.success("old") }
        val oldExpiry = expiries.single().second
        fetch.invalidate()
        fetch.load("a") { Result.success("new") }
        oldExpiry()
        assertTrue("the newer result is still held", fetch.holdsEntryForTest())
        var requests = 0
        assertEquals("new", fetch.load("a") { requests++; Result.success("again") }.getOrNull())
        assertEquals(0, requests)
        expiries.last().second()
        assertFalse(fetch.holdsEntryForTest())
    }

    @Test
    fun forcedRefreshDoesNotReuseAFinishedResult() = runBlocking {
        var requests = 0
        fetch.load("a") { requests++; Result.success("one") }
        assertEquals("two", fetch.load("a", force = true) { requests++; Result.success("two") }.getOrNull())
        // A forced caller still joins a request that is running.
        val gate = CompletableDeferred<Unit>()
        val running = async { fetch.load("a", force = true) { requests++; gate.await(); Result.success("three") } }
        yield()
        val joined = async { fetch.load("a", force = true) { requests++; Result.success("four") } }
        yield()
        gate.complete(Unit)
        assertEquals("three", running.await().getOrNull())
        assertEquals("three", joined.await().getOrNull())
        assertEquals(3, requests)
    }
}
