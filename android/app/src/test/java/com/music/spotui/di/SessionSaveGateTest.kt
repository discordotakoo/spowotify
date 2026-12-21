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

package com.music.spotui.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checks [SessionSaveGate] with a model of the session writer in [CurrentSongState]: requests
 * come from the main thread, the writer takes only the newest one, and the stored session must
 * always end up as the newest state, including when a song is left and returned to while an
 * earlier write is still pending.
 */
class SessionSaveGateTest {

    /** The main-thread request path and the single writer thread, run step by step. */
    private class Writer {
        val gate = SessionSaveGate()
        var pending: Any? = null
        var stored: Any? = null
        var writes = 0

        fun persist(signature: Any): Boolean {
            if (!gate.request(signature)) return false
            pending = signature
            return true
        }

        /** Takes the newest request, as the writer's `getAndSet(null)` does. */
        fun take(): Any? = pending.also { pending = null }

        /** Writes [signature] (the request taken earlier) and reports the outcome. */
        fun write(signature: Any?, succeeds: Boolean = true) {
            signature ?: return
            if (!gate.needsWrite(signature)) return
            if (succeeds) {
                stored = signature
                writes++
            }
            gate.finished(signature, succeeds)
        }

        fun runOnce(succeeds: Boolean = true) = write(take(), succeeds)
    }

    @Test
    fun songLeftAndReturnedToWhileAWriteIsPendingIsStored() {
        val w = Writer()
        w.persist("A")
        w.runOnce()
        assertEquals("A", w.stored)

        // B is requested and its write starts; A is requested again before B commits.
        w.persist("B")
        val inFlight = w.take()
        assertTrue("returning to A must be queued", w.persist("A"))
        w.write(inFlight)
        assertEquals("B", w.stored)

        // The writer then takes A, which differs from what it last wrote.
        w.runOnce()
        assertEquals("A", w.stored)
    }

    @Test
    fun songLeftAndReturnedToBeforeTheWriterRunsNeedsNoWrite() {
        val w = Writer()
        w.persist("A")
        w.runOnce()
        w.persist("B")
        w.persist("A")
        // Only the newest request (A) is taken; it equals the stored session.
        w.runOnce()
        assertEquals("A", w.stored)
        assertEquals(1, w.writes)
    }

    @Test
    fun repeatedRequestIsQueuedOnce() {
        val w = Writer()
        assertTrue(w.persist("A"))
        assertFalse(w.persist("A"))
    }

    @Test
    fun failedWriteIsRequestedAgain() {
        val w = Writer()
        w.persist("A")
        w.runOnce(succeeds = false)
        assertEquals(null, w.stored)
        assertTrue("a failed write must not block the same state", w.persist("A"))
        w.runOnce()
        assertEquals("A", w.stored)
    }
}
