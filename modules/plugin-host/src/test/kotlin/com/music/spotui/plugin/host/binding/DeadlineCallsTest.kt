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
package com.music.spotui.plugin.host.binding

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Checks that a call that has not started when its caller's deadline passes is never sent, even
 * when the caller's own dispatcher cannot run at that moment.
 */
class DeadlineCallsTest {

    @Test
    fun queuedCallIsNotSentAfterItsDeadlineWhileTheCallerIsHeld() = runBlocking {
        val calls = DeadlineCalls(1, "TestCall")
        val busy = CountDownLatch(1)
        val running = CountDownLatch(1)
        // The only thread is held, as by a Binder call that does not return.
        calls.launch { running.countDown(); busy.await() }
        assertTrue(running.await(2, TimeUnit.SECONDS))

        val callerThread = Executors.newSingleThreadExecutor()
        val held = CountDownLatch(1)
        val entered = AtomicInteger(0)
        try {
            val outcome = CoroutineScope(callerThread.asCoroutineDispatcher()).async {
                calls.run(deadlineMs = 200L, withdrawIfLate = true) { entered.incrementAndGet() }
            }
            delay(50L)
            // The caller's dispatcher is held across the deadline, then the thread is freed.
            callerThread.execute { held.await() }
            delay(400L)
            busy.countDown()
            withTimeout(2_000L) { while (calls.activeCount() > 0) delay(10L) }
            held.countDown()
            assertEquals(DeadlineCalls.Outcome.Withdrawn, outcome.await())
            delay(100L)
            assertEquals(0, entered.get())
        } finally {
            busy.countDown()
            held.countDown()
            callerThread.shutdownNow()
        }
    }

    @Test
    fun callWaitingForAdmissionIsWithdrawnAtItsDeadline() = runBlocking {
        val calls = DeadlineCalls(4, "TestCall", perKey = 1)
        val key = Any()
        val release = CountDownLatch(1)
        val entered = AtomicInteger(0)
        val first = async(kotlinx.coroutines.Dispatchers.Default) {
            calls.run(deadlineMs = 100L, withdrawIfLate = true, key = key) { entered.incrementAndGet(); release.await() }
        }
        withTimeout(2_000L) { while (entered.get() < 1) delay(10L) }
        assertTrue(first.await() is DeadlineCalls.Outcome.Late)
        // The instance's only permit is still held by the call that did not return.
        val second = calls.run(deadlineMs = 150L, withdrawIfLate = true, key = key) { entered.incrementAndGet() }
        assertEquals(DeadlineCalls.Outcome.Withdrawn, second)
        release.countDown()
        withTimeout(2_000L) { while (calls.outstandingCount() > 0) delay(10L) }
        val third = calls.run(deadlineMs = 500L, withdrawIfLate = true, key = key) { entered.incrementAndGet() }
        assertTrue(third is DeadlineCalls.Outcome.Returned)
        assertEquals(2, entered.get())
    }

    @Test
    fun resultThatArrivesAsTheDeadlinePassesReachesTheCaller() = runBlocking {
        val calls = DeadlineCalls(2, "TestCall")
        val unclaimed = AtomicInteger(0)
        // The result reaches the waiter inside its deadline, and the waiter is then held until
        // the deadline has passed, so the timeout ends the wait with the result in hand.
        calls.afterDeliveryForTest = { Thread.sleep(400L) }
        // The timeout fires on its own thread while the waiter's thread is held.
        val outcome = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            calls.run<Int>(deadlineMs = 200L, withdrawIfLate = true, onUnclaimed = { unclaimed.incrementAndGet() }) { 7 }
        }
        assertEquals(DeadlineCalls.Outcome.Returned(Result.success(7)), outcome)
        assertEquals(0, unclaimed.get())
    }

    @Test
    fun resultDeliveredToACancelledCallerGoesToOnUnclaimed() = runBlocking {
        val calls = DeadlineCalls(2, "TestCall")
        val delivered = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val unclaimed = java.util.concurrent.CopyOnWriteArrayList<Int>()
        calls.afterDeliveryForTest = {
            delivered.countDown()
            cancelled.await(2, TimeUnit.SECONDS)
        }
        val caller = async(kotlinx.coroutines.Dispatchers.Default) {
            calls.run<Int>(deadlineMs = 2_000L, withdrawIfLate = true, onUnclaimed = { unclaimed += it.getOrThrow() }) { 9 }
        }
        assertTrue(delivered.await(2, TimeUnit.SECONDS))
        caller.cancel()
        cancelled.countDown()
        assertTrue(runCatching { caller.await() }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(listOf(9), unclaimed.toList())
        assertEquals(0, calls.outstandingCount())
    }

    @Test
    fun waitingCallWhosePriorityIsRaisedUsesTheForegroundRoom() = runBlocking {
        val calls = DeadlineCalls(8, "TestCall", perKey = 3, ordinaryPerKey = 2, ordinaryTotal = 2)
        val release = CountDownLatch(1)
        val entered = AtomicInteger(0)
        // Two ordinary calls to another instance use all ordinary room.
        val other = Any()
        val held = (0 until 2).map {
            async(kotlinx.coroutines.Dispatchers.Default) {
                calls.run(deadlineMs = 100L, withdrawIfLate = true, key = other, foreground = false) {
                    entered.incrementAndGet()
                    release.await()
                }
            }
        }
        withTimeout(2_000L) { while (entered.get() < 2) delay(10L) }
        held.forEach { it.await() }
        val raised = java.util.concurrent.atomic.AtomicBoolean(false)
        val waiting = async(kotlinx.coroutines.Dispatchers.Default) {
            calls.run(deadlineMs = 2_000L, withdrawIfLate = true, key = Any(), foreground = { raised.get() }) { 5 }
        }
        delay(200L)
        assertTrue(waiting.isActive)
        val started = System.nanoTime()
        raised.set(true)
        calls.priorityRaised()
        assertEquals(DeadlineCalls.Outcome.Returned(Result.success(5)), waiting.await())
        assertTrue((System.nanoTime() - started) / 1_000_000L < 1_000L)
        release.countDown()
        withTimeout(2_000L) { while (calls.outstandingCount() > 0) delay(10L) }
    }
}
