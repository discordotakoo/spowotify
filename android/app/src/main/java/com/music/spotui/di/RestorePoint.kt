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

import android.content.SharedPreferences

/**
 * The restored playback point: the request a cold start (or a new playback service in the same
 * process) resumes, and its position. It is kept in memory and in the default preferences under
 * [QUERY_KEY] and [POSITION_KEY].
 *
 * Only explicit resume intents set it: a restored session, a handoff from another output, a
 * recovery after a failure, or the service being destroyed. Progress samples taken while a song
 * plays are stored separately (see [ResumePoint]), so starting a song again (repeat, or the
 * listener picking it again) never resumes at a position sampled earlier.
 *
 * When a route takes the position, it becomes the held start target of that request: every
 * route that starts the same request before one of them plays (a fallback after a failed
 * attempt) receives it, and seeks made meanwhile replace it ([holdStart]). A held target can be
 * 0, which is a request to start at the beginning and differs from having no target. It ends
 * when a route starts playing ([clearStart]), when another request starts, or when it is
 * discarded.
 *
 * [revision] counts the listener's position intents (a new restore point, a held target, a
 * seek or a discard), so a delayed action can tell whether a newer intent arrived after it was
 * scheduled.
 */
internal class RestorePoint {
    /** The request of the restore point held in memory, or null. */
    @Volatile
    var query: String? = null

    /** The position of the restore point held in memory, in milliseconds. */
    @Volatile
    var positionMs: Long = 0L

    @Volatile
    private var startQuery: String? = null

    @Volatile
    private var startPositionMs: Long = 0L

    /** The number of position intents recorded so far (see the class description). */
    @Volatile
    var revision: Long = 0L
        private set

    /**
     * Stores [query] at [positionMs] in memory (when [query] is not blank) and in [prefs]. It is a
     * newer intent than any held start target of [query], which therefore ends.
     */
    fun set(prefs: SharedPreferences?, query: String, positionMs: Long) {
        if (query.isNotBlank()) {
            this.query = query
            this.positionMs = positionMs.coerceAtLeast(0L)
            clearStart(query)
            revision++
        }
        prefs ?: return
        prefs.edit().putString(QUERY_KEY, query).putLong(POSITION_KEY, positionMs).apply()
    }

    /**
     * Returns the start position for [query] when [current] says it is still the request being
     * started: the stored restore point when it names [query] (which then becomes the held start
     * target and is cleared from memory and [prefs]), otherwise the held start target of [query].
     * A held target of [query] is newer than the stored point ([set] ends it), so a seek made
     * before any route took the stored point wins, including a seek to the beginning. Returns 0
     * otherwise. [log] receives one line describing the outcome when a position exists.
     */
    fun take(prefs: SharedPreferences?, query: String, current: Boolean, log: (String) -> Unit = {}): Long {
        val savedQuery = prefs?.getString(QUERY_KEY, "") ?: ""
        val savedPos = prefs?.getLong(POSITION_KEY, 0L) ?: 0L
        val stored = savedQuery == query && savedPos > 0L && current
        if (stored) {
            prefs?.edit()?.putLong(POSITION_KEY, 0L)?.apply()
            if (this.query == query) {
                this.query = null
                positionMs = 0L
            }
        }
        if (current && hasStartTarget(query)) {
            val held = startPositionMs
            if (held > 0L || stored) {
                log("Starting at the held start position of $held ms" + if (stored) " (newer than the restore point)" else "")
            }
            return held
        }
        if (stored) {
            startPositionMs = savedPos
            startQuery = query
            log("Resuming the restored track at $savedPos ms")
            return savedPos
        }
        if (savedPos > 0L) log("Restore point of $savedPos ms not used: it belongs to another request")
        return 0L
    }

    /**
     * Sets the held start target of [query] to [positionMs], for a seek made while the request
     * has not started yet or for a handoff from a route that stopped. A target of 0 or less is
     * kept as a request to start at the beginning.
     */
    fun holdStart(query: String, positionMs: Long) {
        if (query.isBlank()) return
        startPositionMs = positionMs.coerceAtLeast(0L)
        startQuery = query
        revision++
    }

    /** Whether [query] has a held start target, which may be 0. */
    fun hasStartTarget(query: String): Boolean = query.isNotBlank() && startQuery == query

    /** The held start target of [query], or 0 when it has none. */
    fun startTarget(query: String): Long = if (hasStartTarget(query)) startPositionMs else 0L

    /**
     * The restore point of [query] that no route has taken yet, from memory or from [prefs], or 0
     * when the stored point names another request.
     */
    fun storedTarget(prefs: SharedPreferences?, query: String): Long {
        if (query.isBlank()) return 0L
        if (this.query == query) return positionMs
        if ((prefs?.getString(QUERY_KEY, "") ?: "") == query) return prefs?.getLong(POSITION_KEY, 0L) ?: 0L
        return 0L
    }

    /** Records a seek that went straight to a playing route, as a newer position intent. */
    fun noteSeek() {
        revision++
    }

    /** Ends the held start target of [query], or any held target when [query] is null. */
    fun clearStart(query: String? = null) {
        if (query == null || startQuery == query) {
            startQuery = null
            startPositionMs = 0L
        }
    }

    /** Discards a restore point and held start target that name a request other than [newRequest]. */
    fun discardFor(prefs: SharedPreferences?, newRequest: String) {
        val memoryQuery = query
        if (memoryQuery != null && memoryQuery != newRequest) {
            query = null
            positionMs = 0L
        }
        val held = startQuery
        if (held != null && held != newRequest) clearStart()
        prefs ?: return
        val savedQuery = prefs.getString(QUERY_KEY, "") ?: ""
        if (savedQuery.isNotBlank() && savedQuery != newRequest) {
            prefs.edit().putLong(POSITION_KEY, 0L).apply()
        }
    }

    /**
     * Discards everything for [query]: the restore point in memory and in [prefs] and the held
     * start target. Used when the request starts again from the beginning (repeat).
     */
    fun discard(prefs: SharedPreferences?, query: String) {
        if (this.query == query) {
            this.query = null
            positionMs = 0L
        }
        clearStart(query)
        revision++
        prefs ?: return
        if ((prefs.getString(QUERY_KEY, "") ?: "") == query && prefs.getLong(POSITION_KEY, 0L) != 0L) {
            prefs.edit().putLong(POSITION_KEY, 0L).apply()
        }
    }

    /** Clears the stored position in [prefs], for playback that keeps its own position. */
    fun discardStoredPosition(prefs: SharedPreferences?) {
        prefs?.edit()?.putLong(POSITION_KEY, 0L)?.apply()
    }

    companion object {
        const val QUERY_KEY = "spowotify_last_query"
        const val POSITION_KEY = "spowotify_last_pos"
    }
}
