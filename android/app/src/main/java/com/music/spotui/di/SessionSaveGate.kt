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

import java.util.concurrent.atomic.AtomicReference

/**
 * Decides which playback session saves [CurrentSongState] writes.
 *
 * Saves are requested on the main thread and written on the session writer thread, which only
 * writes the newest request. A request is skipped only when it equals the newest request, never
 * because it equals the last written state. Comparing with the written state lost the return to
 * A in A, B, A: B was still waiting to be written, so A was skipped and B was stored. The writer
 * compares with the written state instead, after it took the newest request.
 */
internal class SessionSaveGate {
    private val requested = AtomicReference<Any?>(null)

    // Written state; read and written on the session writer thread only.
    private var written: Any? = null

    /** Main thread: whether a save described by [signature] must be queued. */
    fun request(signature: Any): Boolean {
        if (signature == requested.get()) return false
        requested.set(signature)
        return true
    }

    /** Writer thread: whether the newest request [signature] differs from the written state. */
    fun needsWrite(signature: Any): Boolean = signature != written

    /**
     * Writer thread: records the outcome of writing [signature]. A failed or refused write clears
     * the request, so the next request with the same state is queued again.
     */
    fun finished(signature: Any, saved: Boolean) {
        if (saved) written = signature else requested.compareAndSet(signature, null)
    }
}
