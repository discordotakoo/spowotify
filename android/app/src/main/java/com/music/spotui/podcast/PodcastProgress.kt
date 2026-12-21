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

package com.music.spotui.podcast

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.music.spotui.di.SongPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Remembers where the listener stopped in each podcast episode and which episodes are finished.
 * Free audiobook chapters are kept the same way, under their queue address.
 *
 * Progress is stored on this device (`spowotify_podcast_progress`). While an episode plays, the
 * position is saved every few seconds, so it survives a closed app. An episode counts as played
 * once less than [END_MARGIN_MS] (or 3 %) of it is left. The listening state the catalog reports
 * for the account is used for episodes that have no record here yet.
 */
object PodcastProgress {
    private const val PREFS = "spowotify_podcast_progress"
    private const val TICK_MS = 5_000L
    private const val END_MARGIN_MS = 30_000L
    private const val MIN_RESUME_MS = 10_000L
    private const val REWIND_MS = 3_000L

    /** One episode's stored state. [durationMs] is 0 when the length is not known yet. */
    data class Entry(val positionMs: Long, val durationMs: Long, val played: Boolean, val updatedAt: Long) {
        /** How much of the episode was heard, from 0 to 1. */
        val fraction: Float
            get() = when {
                played -> 1f
                durationMs <= 0 -> 0f
                else -> (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
            }
    }

    private val _revision = MutableStateFlow(0)

    /** Increases whenever any episode's progress changes, so screens can redraw. */
    val revision: StateFlow<Int> = _revision

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var ticking = false
    private var lastQuery = ""
    private var lastPosition = -1L

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The stored state of [episodeId], or null when nothing was recorded. */
    @JvmStatic
    fun entry(context: Context, episodeId: String): Entry? {
        val raw = prefs(context).getString(episodeId, null) ?: return null
        val parts = raw.split(',')
        if (parts.size < 4) return null
        return Entry(
            positionMs = parts[0].toLongOrNull() ?: 0L,
            durationMs = parts[1].toLongOrNull() ?: 0L,
            played = parts[2] == "1",
            updatedAt = parts[3].toLongOrNull() ?: 0L,
        )
    }

    private fun write(context: Context, episodeId: String, entry: Entry) {
        prefs(context).edit()
            .putString(episodeId, "${entry.positionMs},${entry.durationMs},${if (entry.played) 1 else 0},${entry.updatedAt}")
            .apply()
        _revision.value = _revision.value + 1
    }

    /**
     * Uses the account's listening state from the catalog for an episode this device has no
     * record of. A local record always wins, because it is the most recent on this device.
     */
    @JvmStatic
    fun seed(context: Context, episodeId: String, positionMs: Long, durationMs: Long, played: Boolean) {
        if (episodeId.isBlank() || (positionMs <= 0L && !played)) return
        if (entry(context, episodeId) != null) return
        write(context, episodeId, Entry(positionMs, durationMs, played, 0L))
    }

    /** Saves the position of [episodeId] and marks it played when it is near the end. */
    @JvmStatic
    fun save(context: Context, episodeId: String, positionMs: Long, durationMs: Long) {
        if (episodeId.isBlank() || positionMs < 0L) return
        val previous = entry(context, episodeId)
        val length = if (durationMs > 0L) durationMs else previous?.durationMs ?: 0L
        val finished = length > 0L && (length - positionMs <= END_MARGIN_MS || positionMs >= length * 0.97)
        val played = finished || (previous?.played == true && positionMs < MIN_RESUME_MS)
        write(context, episodeId, Entry(positionMs, length, played, System.currentTimeMillis()))
    }

    /** Marks [episodeId] as played or not played. Marking it not played starts it from the top. */
    @JvmStatic
    fun setPlayed(context: Context, episodeId: String, played: Boolean, durationMs: Long = 0L) {
        val previous = entry(context, episodeId)
        val length = if (durationMs > 0L) durationMs else previous?.durationMs ?: 0L
        write(context, episodeId, Entry(if (played) length else 0L, length, played, System.currentTimeMillis()))
    }

    /**
     * Where playback of [episodeId] should start: the saved position minus a few seconds, or 0
     * when it was finished, barely started or the position is past the end.
     */
    @JvmStatic
    fun resumePosition(context: Context, episodeId: String, durationMs: Long): Long {
        val e = entry(context, episodeId) ?: return 0L
        if (e.played || e.positionMs < MIN_RESUME_MS) return 0L
        val length = if (durationMs > 0L) durationMs else e.durationMs
        if (length > 0L && e.positionMs >= length - END_MARGIN_MS) return 0L
        return (e.positionMs - REWIND_MS).coerceAtLeast(0L)
    }

    /**
     * The key under which the position of [query] is stored: the episode id for a podcast
     * episode, the whole address for a free audiobook chapter ([com.music.spotui.audiobook.FreeAudiobooks]),
     * or null for anything else.
     */
    @JvmStatic
    fun progressKey(query: String?): String? = when {
        query == null -> null
        query.startsWith("episode:") -> query.removePrefix("episode:").substringBefore('?').takeIf { it.isNotBlank() }
        com.music.spotui.audiobook.FreeAudiobooks.isChapter(query) -> query.substringBefore('?')
        else -> null
    }

    /**
     * Starts saving the position of the episode that is playing. Runs on the main thread every
     * [TICK_MS] and stops by itself once something other than an episode is playing.
     */
    @JvmStatic
    fun track(context: Context) {
        appContext = context.applicationContext
        if (ticking) return
        ticking = true
        main.postDelayed(tick, TICK_MS)
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            val context = appContext
            val query = SongPlayer.currentRequest
            val id = progressKey(query)
            if (context == null || id == null) {
                ticking = false
                lastQuery = ""
                return
            }
            val position = SongPlayer.getCurrentPosition()
            val duration = SongPlayer.getDuration()
            if (position > 0L && (query != lastQuery || position != lastPosition)) {
                save(context, id, position, duration)
                lastQuery = query
                lastPosition = position
            }
            main.postDelayed(this, TICK_MS)
        }
    }
}
