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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CancellationException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Runs blocking calls into extension processes on a fixed number of threads and lets the caller
 * wait for each call only up to a deadline.
 *
 * A Binder call cannot be cancelled or interrupted once it has started. The caller therefore
 * waits on the call's completion instead of on the call itself: when the deadline passes, or the
 * caller is cancelled, the caller continues, and the call keeps its thread until it returns. A
 * result that no caller received goes to the `onUnclaimed` callback, which closes what it holds.
 *
 * A call that has not started when its caller stops waiting is withdrawn at that moment, and a
 * queued call checks its deadline again just before it starts, so a withdrawn or expired call is
 * never sent. Releases ask for their call to run in any case.
 *
 * Calls made with a key (the extension instance they go to) are admitted before they are queued:
 * each key may have at most [perKey] calls outstanding, of which at most [ordinaryPerKey] are
 * ordinary calls, and at most [ordinaryTotal] ordinary calls are outstanding over all keys, so
 * foreground calls always find room. A call stays outstanding until its thread is free again,
 * including after its caller has stopped waiting. A call that cannot be admitted waits for room
 * until its deadline and is then withdrawn without being sent. A waiting call whose priority is
 * raised to foreground (see [priorityRaised]) is admitted as a foreground call.
 *
 * Limit of a fixed pool: a thread held by a call that never returns cannot be taken back, so
 * progress cannot be guaranteed when every thread is held that way. With these limits a
 * foreground call always finds a thread while calls that do not return come from at most
 * `(threads - 1) / perKey` extension instances (two with the host's values).
 */
internal class DeadlineCalls(
    private val threads: Int,
    private val threadName: String,
    private val perKey: Int = threads,
    private val ordinaryPerKey: Int = perKey,
    private val ordinaryTotal: Int = threads,
) {

    private val pool = ThreadPoolExecutor(
        threads, threads, KEEP_ALIVE_SECONDS, TimeUnit.SECONDS, LinkedBlockingQueue(),
    ) { task -> Thread(task, threadName).apply { isDaemon = true } }.apply { allowCoreThreadTimeOut(true) }

    /** How a call ended for the caller that waited for it. */
    sealed interface Outcome<out T> {
        /** The call returned, or threw, and the caller received the result. */
        data class Returned<T>(val result: Result<T>) : Outcome<T>

        /** The call was not sent: it was not admitted or not started in time and will not run. */
        data object Withdrawn : Outcome<Nothing>

        /**
         * The call had not returned at the deadline. [started] tells whether it was already
         * running (and keeps its thread until it returns) or was still queued and will run later.
         * Its result goes to the `onUnclaimed` callback.
         */
        data class Late(val started: Boolean) : Outcome<Nothing>
    }

    private val admission = Any()
    private val outstanding = HashMap<Any, Int>()
    private var total = 0
    private var ordinary = 0

    /** Completed and replaced whenever a call gives up its admission. Guarded by [admission]. */
    private var roomChanged = CompletableDeferred<Unit>()

    private inner class Call<T>(
        val work: () -> T,
        val withdrawIfLate: Boolean,
        val deadlineAt: Long,
        val key: Any?,
        val foreground: Boolean,
        val onUnclaimed: (Result<T>) -> Unit,
    ) : Runnable {
        val lock = Any()
        var state = NEW
        var waiterLeft = false
        lateinit var waiter: kotlinx.coroutines.CancellableContinuation<Outcome<T>>
        private val admissionReturned = java.util.concurrent.atomic.AtomicBoolean(false)

        /** Gives the admission back once, whichever path ends the call. */
        fun release() {
            if (admissionReturned.compareAndSet(false, true)) leave(key, foreground)
        }

        override fun run() {
            val expired = synchronized(lock) {
                if (state != NEW) return
                // The deadline is checked again here, because the waiter may not have run since it
                // passed (its dispatcher can be busy), and an expired call must not be sent.
                val expired = withdrawIfLate && System.nanoTime() - deadlineAt >= 0L
                state = if (expired) WITHDRAWN else STARTED
                expired
            }
            if (expired) {
                release()
                if (!waiterLeftNow()) waiter.resume(Outcome.Withdrawn) { _, _, _ -> }
                return
            }
            val result = runCatching(work)
            val left = synchronized(lock) {
                state = DONE
                waiterLeft
            }
            release()
            if (left) {
                runCatching { onUnclaimed(result) }
            } else {
                // A cancellation that wins against this resume hands the result to onUnclaimed,
                // so a result is either received or closed, never lost.
                waiter.resume(Outcome.Returned(result)) { _, _, _ -> runCatching { onUnclaimed(result) } }
            }
        }

        private fun waiterLeftNow(): Boolean = synchronized(lock) { waiterLeft }

        /**
         * Runs when the waiter is cancelled, including by its deadline, on the thread that
         * cancels it. A call that has not started is withdrawn here, so the waiter's own
         * dispatcher does not need to run first. A started call keeps running; its result goes
         * to onUnclaimed on the call's thread, which is the only place a late call ends.
         */
        fun waiterGone() {
            val withdrawn = synchronized(lock) {
                waiterLeft = true
                if (state == NEW && withdrawIfLate) {
                    state = WITHDRAWN
                    true
                } else {
                    false
                }
            }
            if (withdrawn) {
                pool.remove(this)
                release()
            }
        }

        /** The outcome for a waiter whose deadline passed before it received a result. */
        fun timedOut(): Outcome<T> = synchronized(lock) {
            when (state) {
                WITHDRAWN -> Outcome.Withdrawn
                NEW -> Outcome.Late(started = false)
                else -> Outcome.Late(started = true)
            }
        }
    }

    /**
     * Runs [work] on one of the threads and waits for it at most [deadlineMs], counted from now
     * and including the wait for admission.
     *
     * [key] and [foreground] decide admission (see the class description); a call without a key
     * is queued at once. [foreground] is read again each time the call checks for room, so a
     * caller can raise the priority of a waiting call (see [priorityRaised]). When the waiter stops
     * waiting before the call has started, the call is withdrawn if [withdrawIfLate] is set;
     * otherwise it runs later. Every result that the waiter did not receive goes to
     * [onUnclaimed], on the thread that ran the call or on the waiter's thread when the result
     * arrived as the waiter stopped waiting.
     */
    suspend fun <T> run(
        deadlineMs: Long,
        withdrawIfLate: Boolean,
        key: Any? = null,
        foreground: () -> Boolean,
        onUnclaimed: (Result<T>) -> Unit = {},
        work: () -> T,
    ): Outcome<T> {
        val deadlineAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(deadlineMs)
        val admittedForeground = if (key != null) {
            admit(key, foreground, deadlineAt) ?: return Outcome.Withdrawn
        } else {
            true
        }
        val call = Call(work, withdrawIfLate, deadlineAt, key, admittedForeground, onUnclaimed)
        val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineAt - System.nanoTime()).coerceAtLeast(1L)
        // A result that reached this coroutine, kept so that it is closed if the timeout or a
        // cancellation discards it on the way out of withTimeoutOrNull.
        val delivered = java.util.concurrent.atomic.AtomicReference<Outcome.Returned<T>?>(null)
        val received = try {
            withTimeoutOrNull(remainingMs) {
                suspendCancellableCoroutine<Outcome<T>> { cont ->
                    call.waiter = cont
                    cont.invokeOnCancellation { call.waiterGone() }
                    try {
                        pool.execute(call)
                    } catch (rejected: RejectedExecutionException) {
                        synchronized(call.lock) { call.state = WITHDRAWN }
                        call.release()
                        cont.resume(Outcome.Returned(Result.failure(rejected))) { _, _, _ -> }
                    }
                }.also { outcome ->
                    if (outcome is Outcome.Returned) delivered.set(outcome)
                    afterDeliveryForTest?.invoke()
                }
            }
        } catch (cancelled: CancellationException) {
            delivered.getAndSet(null)?.let { runCatching { onUnclaimed(it.result) } }
            throw cancelled
        }
        // A result that arrived as the deadline passed is still handed to the caller.
        return received ?: delivered.get() ?: call.timedOut()
    }

    /** [run] with a fixed priority. */
    suspend fun <T> run(
        deadlineMs: Long,
        withdrawIfLate: Boolean,
        key: Any? = null,
        foreground: Boolean = true,
        onUnclaimed: (Result<T>) -> Unit = {},
        work: () -> T,
    ): Outcome<T> = run(deadlineMs, withdrawIfLate, key, { foreground }, onUnclaimed, work)

    /** Runs right after a result reached the waiter, inside its deadline. For tests. */
    @Volatile
    internal var afterDeliveryForTest: (() -> Unit)? = null

    /**
     * Wakes calls that wait for admission so that they read their priority again. Called when a
     * waiting call's priority was raised to foreground.
     */
    fun priorityRaised() {
        val signal = synchronized(admission) { roomChanged.also { roomChanged = CompletableDeferred() } }
        signal.complete(Unit)
    }

    /**
     * Waits until a call with [key] may be outstanding, or until [deadlineAt]. Returns the class
     * it was admitted as (true for foreground), or null when the deadline passed first; nothing is
     * counted then.
     */
    private suspend fun admit(key: Any, foreground: () -> Boolean, deadlineAt: Long): Boolean? {
        while (true) {
            val signal = synchronized(admission) {
                val asForeground = foreground()
                val forKey = outstanding[key] ?: 0
                val room = total < threads && if (asForeground) {
                    forKey < perKey
                } else {
                    forKey < ordinaryPerKey && ordinary < ordinaryTotal
                }
                if (room) {
                    outstanding[key] = forKey + 1
                    total += 1
                    if (!asForeground) ordinary += 1
                    return asForeground
                }
                roomChanged
            }
            val leftMs = TimeUnit.NANOSECONDS.toMillis(deadlineAt - System.nanoTime())
            if (leftMs <= 0L) return null
            withTimeoutOrNull(leftMs) { signal.await() } ?: return null
        }
    }

    /** Gives up the admission of a call with [key] once its thread is free again. */
    private fun leave(key: Any?, foreground: Boolean) {
        if (key == null) return
        val signal = synchronized(admission) {
            val left = (outstanding[key] ?: 1) - 1
            if (left > 0) outstanding[key] = left else outstanding.remove(key)
            total -= 1
            if (!foreground) ordinary -= 1
            roomChanged.also { roomChanged = CompletableDeferred() }
        }
        signal.complete(Unit)
    }

    /** Runs [work] on one of the threads without waiting for it. Errors of [work] are ignored. */
    fun launch(work: () -> Unit) {
        try {
            pool.execute { runCatching(work) }
        } catch (_: RejectedExecutionException) {
        }
    }

    /** Threads of this pool that are running a call now. Used by tests. */
    internal fun activeCount(): Int = pool.activeCount

    /** Admitted calls that have not given their thread back yet, over all keys. Used by tests. */
    internal fun outstandingCount(): Int = synchronized(admission) { total }

    private companion object {
        const val NEW = 0
        const val STARTED = 1
        const val DONE = 2
        const val WITHDRAWN = 3

        /** Idle threads end after this time, so an unused pool keeps no threads. */
        const val KEEP_ALIVE_SECONDS = 30L
    }
}
