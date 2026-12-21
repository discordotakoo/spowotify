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
package com.music.spotui.orpheon

/**
 * Limits the messages that Orpheon extensions show through `notify(...)`. An extension that
 * reports the same state on every request, for example a source that waits for a verification,
 * would otherwise show the same notice every few seconds. Each extension may show one message per
 * [EXTENSION_GAP_MS], and the same message once per [REPEAT_MS].
 */
internal class OrpheonNotices(private val clock: () -> Long) {
    private val lastByExtension = HashMap<String, Long>()
    private val lastByMessage = HashMap<String, Long>()

    /** True when [text] from [extensionId] may be shown now; records it when it may. */
    @Synchronized
    fun allow(extensionId: String, text: String): Boolean {
        val now = clock()
        val messageKey = extensionId + '\u0000' + text.trim().lowercase()
        val sameMessage = lastByMessage[messageKey]
        if (sameMessage != null && now - sameMessage < REPEAT_MS) return false
        val anyMessage = lastByExtension[extensionId]
        if (anyMessage != null && now - anyMessage < EXTENSION_GAP_MS) return false
        lastByExtension[extensionId] = now
        lastByMessage[messageKey] = now
        if (lastByMessage.size > MAX_REMEMBERED) {
            lastByMessage.entries.removeAll { now - it.value >= REPEAT_MS }
        }
        return true
    }

    companion object {
        /** Shortest time between two messages of one extension. */
        const val EXTENSION_GAP_MS = 20_000L

        /** Shortest time before one extension shows the same message again. */
        const val REPEAT_MS = 10 * 60_000L

        private const val MAX_REMEMBERED = 200

        /** The limiter that every extension runtime in the process shares. */
        val shared = OrpheonNotices { android.os.SystemClock.elapsedRealtime() }
    }
}
