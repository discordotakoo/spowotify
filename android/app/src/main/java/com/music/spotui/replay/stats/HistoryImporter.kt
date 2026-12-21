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
package com.music.spotui.replay.stats

import android.content.Context
import android.util.Log
import com.music.spotui.cache.ListeningSignals
import com.music.spotui.data.preferences.getListeningHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * Runs [HistoryImport] once, in the background, and stores what it produces through
 * [ListeningStats.replaceImported].
 *
 * The import runs a short while after the app starts and when Replay is opened, whichever comes
 * first, and only until it has completed for the current [HistoryImport.FORMAT]. It is complete
 * when the catalog facts (artist, album and cover) of at least [ENRICHED_SHARE] of the imported
 * tracks are known, or after [MAX_ATTEMPTS] runs; a run that could not reach the catalog is
 * repeated at the next start and replaces the months the previous run stored.
 *
 * New plays are not read from the play log afterwards. [ListeningRecorder] counts every play as
 * it happens, in the same process and with the same lifetime as the play log, so reading the
 * log again could only count the same listening a second time.
 */
object HistoryImporter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = Mutex()

    @Volatile
    private var app: Context? = null

    private val _importing = MutableStateFlow(false)

    /** True while an import is in progress, for a page that wants to say so. */
    val importing: StateFlow<Boolean> = _importing.asStateFlow()

    /** Starts the import after start-up has settled, if it has not completed yet. */
    fun schedule(context: Context) {
        app = context.applicationContext
        scope.launch {
            delay(START_DELAY_MS)
            runIfNeeded(context.applicationContext)
        }
    }

    /** Starts the import now, if it has not completed yet and is not already running. */
    fun ensure(context: Context) {
        app = context.applicationContext
        if (running.isLocked) return
        scope.launch { runIfNeeded(context.applicationContext) }
    }

    /**
     * Records that the listener cleared Replay, so the play history is not imported again,
     * not even when [HistoryImport.FORMAT] changes.
     */
    fun cleared() {
        val context = app ?: return
        prefs(context).edit().putBoolean(KEY_CLEARED, true).putInt(KEY_FORMAT, HistoryImport.FORMAT).apply()
    }

    /** Runs the import unless it has completed for the current format. */
    suspend fun runIfNeeded(context: Context) {
        running.withLock {
            val prefs = prefs(context)
            if (prefs.getBoolean(KEY_CLEARED, false)) return
            if (prefs.getInt(KEY_FORMAT, 0) >= HistoryImport.FORMAT) return
            val attemptFormat = prefs.getInt(KEY_ATTEMPT_FORMAT, 0)
            val attempts = if (attemptFormat == HistoryImport.FORMAT) prefs.getInt(KEY_ATTEMPTS, 0) else 0
            _importing.value = true
            val complete = try {
                runOnce(context)
            } catch (error: Exception) {
                Log.w(TAG, "History import failed: ${error.javaClass.simpleName}")
                false
            } finally {
                _importing.value = false
            }
            val editor = prefs.edit()
            if (complete || attempts + 1 >= MAX_ATTEMPTS) {
                editor.putInt(KEY_FORMAT, HistoryImport.FORMAT).remove(KEY_ATTEMPTS).remove(KEY_ATTEMPT_FORMAT)
            } else {
                editor.putInt(KEY_ATTEMPT_FORMAT, HistoryImport.FORMAT).putInt(KEY_ATTEMPTS, attempts + 1)
            }
            editor.apply()
        }
    }

    /** One import. Returns whether it is complete; see the class note. */
    private suspend fun runOnce(context: Context): Boolean {
        val plays = readPlayLog(context)
        val starts = runCatching { getListeningHistory(context) }.getOrDefault(emptyList()).map {
            HistoryImport.StartedPlay(ts = it.ts, title = it.title, artist = it.singer, album = it.album, image = it.image)
        }
        if (plays.isEmpty() && starts.isEmpty()) {
            Log.i(TAG, "History import: nothing to import")
            return true
        }
        val zone = ZoneId.systemDefault()
        val ids = plays.map { it.trackId }.distinct()
        val looked = TrackFacts.lookup(context, ids)
        val facts: (String) -> TrackFacts.Facts? = { id -> looked[id] ?: TrackFacts.known(id) ?: remembered(id) }
        val coverage = ListeningStats.coverage()
        val plan = HistoryImport.plan(plays, starts, coverage, facts, zone, LocalDate.now(zone))
        ListeningStats.replaceImported(plan.buckets, keepBefore = plan.earliest)
        val enriched = if (ids.isEmpty()) 1.0 else ids.count { looked.containsKey(it) }.toDouble() / ids.size
        Log.i(
            TAG,
            "History import: ${plan.imported} listens (${plan.plays} plays) in ${plan.buckets.size} months, " +
                "${plan.alreadyCounted} already counted, catalog facts for ${(enriched * 100).toInt()}% of tracks",
        )
        return enriched >= ENRICHED_SHARE
    }

    private fun readPlayLog(context: Context): List<HistoryImport.LoggedPlay> {
        val file = File(File(context.filesDir, "nbplay"), "history.tsv")
        if (!file.isFile) return emptyList()
        return runCatching { file.useLines { HistoryImport.parsePlayLog(it) } }.getOrDefault(emptyList())
    }

    /** What the cache's listening signals remember of [trackId]: its cover and length. */
    private fun remembered(trackId: String): TrackFacts.Facts? {
        val song = runCatching { ListeningSignals.song(trackId) }.getOrNull() ?: return null
        val art = song.coverUri.takeIf { it.isNotBlank() }
        if (art == null && song.durationMs <= 0) return null
        return TrackFacts.Facts(
            artistId = null,
            albumId = null,
            albumName = null,
            art = art,
            durationMs = song.durationMs.toLong().coerceAtLeast(0),
        )
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val TAG = "ReplayImport"
    private const val PREFS = "spowotify_replay"
    private const val KEY_FORMAT = "history_import_format"
    private const val KEY_ATTEMPTS = "history_import_attempts"
    private const val KEY_ATTEMPT_FORMAT = "history_import_attempt_format"
    private const val KEY_CLEARED = "history_import_cleared"
    private const val START_DELAY_MS = 30_000L
    private const val MAX_ATTEMPTS = 3
    private const val ENRICHED_SHARE = 0.9
}
