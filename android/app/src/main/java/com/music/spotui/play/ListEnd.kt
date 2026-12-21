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

package com.music.spotui.play

import android.content.Context
import android.util.Log
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.CurrentSongState
import com.music.spotui.di.PlaybackTransitionGuard
import com.music.spotui.di.SongPlayer
import com.music.spotui.di.SpotifyWebPlayer
import com.music.spotui.ui.repository.AppRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Decides what happens when the list that is playing (a playlist, an album, Liked Songs, search
 * results) reaches its end with Repeat list off.
 *
 * - With Autoplay on (Settings > Playback > Autoplay similar songs, off by default), the Spotify
 *   mode enabled and catalog ids in the list, recommended songs are appended and playback
 *   continues into them. They are requested when the last or second-to-last song starts, so the
 *   list usually continues without a gap.
 * - Otherwise an automatic advance stops: the first playable song of the list is selected,
 *   paused at its beginning, and its stream is resolved only when the listener presses Play
 *   (see [SongPlayer.cueAfterListEnd]). A Next the listener presses on the last song plays the
 *   first song instead.
 *
 * Repeat list (see [com.music.spotui.di.TrackRepeat.LIST]) starts the list again; the callers
 * handle it before they get here. All functions run on the main thread.
 */
object ListEnd {
    private const val TAG = "SpowotifyListEnd"

    /** Preference key of the Autoplay switch in [PlaybackTransitionGuard.PREFERENCES]; off when absent. */
    const val PREFERENCE_AUTOPLAY = "autoplay_similar"

    /** Number of times the radio wait checks for appended songs, [RADIO_POLL_MS] apart. */
    private const val RADIO_POLLS = 40
    private const val RADIO_POLL_MS = 250L

    /** The catalog repository that provides recommendations; set by the playback service and Now Playing. */
    @Volatile
    var repository: AppRepository? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * The running recommendation request and the list choice it was started for (see
     * [CurrentSongState.latestUserChoice]). A request belongs to one list: a new list cancels the
     * request of the previous one and starts its own.
     */
    private var radioFetch: Pair<Long, Job>? = null

    /** The running wait for appended recommendations and the list choice it was started for. */
    private var radioContinue: Pair<Long, Job>? = null

    /** Whether the Autoplay switch is on. */
    @JvmStatic
    fun autoplay(context: Context): Boolean =
        context.getSharedPreferences(PlaybackTransitionGuard.PREFERENCES, Context.MODE_PRIVATE)
            .getBoolean(PREFERENCE_AUTOPLAY, false)

    /** Turns the Autoplay switch on or off. */
    @JvmStatic
    fun setAutoplay(context: Context, on: Boolean) {
        context.getSharedPreferences(PlaybackTransitionGuard.PREFERENCES, Context.MODE_PRIVATE)
            .edit().putBoolean(PREFERENCE_AUTOPLAY, on).apply()
    }

    /**
     * The list choice (see [CurrentSongState.latestUserChoice]) that continues with song radio
     * even while Autoplay is off: a list started from the car (see [continueWithRadio]).
     */
    @Volatile
    private var radioListChoice = -1L

    /**
     * Lets the list that was just started continue with song radio when it ends, whatever the
     * Autoplay switch says. Android Auto calls it for the lists it starts, so music keeps playing
     * while the listener drives. A later list the listener starts follows the switch again.
     */
    @JvmStatic
    fun continueWithRadio(state: CurrentSongState) {
        radioListChoice = state.latestUserChoice()
    }

    /** Whether the current list of [state] was started to continue with song radio. */
    @JvmStatic
    fun continuesWithRadio(state: CurrentSongState): Boolean = radioListChoice == state.latestUserChoice()

    /**
     * Whether recommendations can continue [queue]: Autoplay on (or the list continues with
     * radio, see [continueWithRadio]), the Spotify mode on and catalog ids present.
     */
    private fun radioAvailable(context: Context, state: CurrentSongState, queue: List<SongsModel>): Boolean =
        repository != null &&
            (autoplay(context) || continuesWithRadio(state)) &&
            com.music.spotui.modes.AppModes.spotifyEnabled(context) &&
            queue.any { it.spotifyTrackId.isNotBlank() }

    /**
     * Asks for recommendations when [current] is the last or second-to-last row of [queue] and
     * Autoplay can continue it, so the songs are in the queue before the list ends. Called when
     * a song starts and from Next.
     */
    @JvmStatic
    fun topUp(state: CurrentSongState, context: Context, queue: List<SongsModel>, current: Int) {
        if (state.repeatList || !radioAvailable(context, state, queue)) return
        if (current < queue.size - 2) return
        requestRadio(state, queue)
    }

    /** [topUp] for the song that is selected now. */
    @JvmStatic
    fun topUpCurrent(state: CurrentSongState, context: Context) {
        val queue = state.queue.value
        if (queue.isEmpty()) return
        val stored = state.songIndex.value
        val index = if (stored in queue.indices && queue[stored].id == state.songId.value) {
            stored
        } else {
            queue.indexOfFirst { it.id == state.songId.value }
        }
        if (index >= 0) topUp(state, context, queue, index)
    }

    /**
     * Handles the end of the list when no playable row follows the current one. Returns true when
     * it took over: Autoplay continues into recommendations, or, for an [automatic] advance, the
     * list stops with its first playable song selected and paused. Returns false for a Next the
     * listener pressed while Autoplay cannot continue, so the caller plays the first row.
     */
    @JvmStatic
    fun reachedEnd(state: CurrentSongState, context: Context, automatic: Boolean): Boolean {
        val queue = state.queue.value
        if (radioAvailable(context, state, queue)) {
            requestRadio(state, queue)
            continueIntoRadio(state, context, queue, automatic)
            return true
        }
        if (!automatic) return false
        stop(state, context)
        return true
    }

    /**
     * Stops at the end of the list: the first playable row is selected, paused at its beginning,
     * without resolving its stream. When no row can play, playback is only shown as paused.
     */
    @JvmStatic
    fun stop(state: CurrentSongState, context: Context) {
        val queue = state.queue.value
        val index = PlaybackTransitionGuard.firstPlayableIndex(queue, PlaybackTransitionGuard.refresh(context))
        if (SpotifyWebPlayer.ownsPlayback) SpotifyWebPlayer.abandonPlayback()
        if (index < 0) {
            state.updatePlayingState(false)
            return
        }
        val first = queue[index]
        SongPlayer.cueAfterListEnd(first.url)
        state.updateSongState(first.coverUri, first.title, first.singer, false, first.id, index, first.album)
        Log.i(TAG, "list ended; first row selected, paused (index=$index of ${queue.size})")
    }

    private fun requestRadio(state: CurrentSongState, queue: List<SongsModel>) {
        val repo = repository ?: return
        // A list the listener starts meanwhile can hold the same songs; it is not extended.
        val choice = state.latestUserChoice()
        radioFetch?.let { (owner, job) -> if (owner == choice && job.isActive) return }
        val seeds = queue.takeLast(5).mapNotNull { it.spotifyTrackId.ifBlank { null } }.distinct()
        if (seeds.isEmpty()) return
        radioFetch?.second?.cancel()
        val originIds = state.queue.value.map { it.id }
        radioFetch = choice to scope.launch {
            val recs = runCatching { withContext(Dispatchers.IO) { repo.provideRecommendations(seeds) } }
                .onFailure { Log.w(TAG, "recommendations failed: ${it.javaClass.simpleName}") }
                .getOrNull() ?: return@launch
            // The queue is changed only while it still holds the songs the recommendations were
            // asked for.
            val existing = state.queue.value
            if (state.isLatestUserChoice(choice) && existing.map { it.id } == originIds) {
                val existingIds = existing.mapTo(HashSet()) { it.id }
                val fresh = recs.filter { it.id !in existingIds }
                if (fresh.isNotEmpty()) {
                    state.updateQueue(existing + fresh)
                    Log.i(TAG, "autoplay appended ${fresh.size} recommended songs")
                }
            }
        }
    }

    /**
     * Waits up to about 10 s for recommendations to be appended after [queueSongs] and plays the
     * first appended song that can play. When none arrive, an [automatic] advance stops as in
     * [stop] and a Next the listener pressed plays the first playable row of the list.
     */
    private fun continueIntoRadio(state: CurrentSongState, context: Context, queueSongs: List<SongsModel>, automatic: Boolean) {
        val choice = state.latestUserChoice()
        radioContinue?.let { (owner, job) -> if (owner == choice && job.isActive) return }
        radioContinue?.second?.cancel()
        val expectedIds = queueSongs.map { it.id }
        val expectedCurrentId = state.songId.value
        val expectedCurrentIndex = state.songIndex.value
        // Whether the queue still continues the list that ended and the listener chose nothing
        // else. The row is compared too, because a queue can hold the same song more than once.
        fun stillExpected(): Boolean {
            val q = state.queue.value
            return state.isLatestUserChoice(choice) &&
                q.size >= expectedIds.size &&
                q.take(expectedIds.size).map { it.id } == expectedIds &&
                state.songId.value == expectedCurrentId &&
                state.songIndex.value == expectedCurrentIndex
        }
        if (automatic) state.updatePlayingState(false)
        radioContinue = choice to scope.launch {
            val skip = PlaybackTransitionGuard.refresh(context)
            repeat(RADIO_POLLS) {
                if (!stillExpected()) return@launch
                val q = state.queue.value
                val appended = (queueSongs.size until q.size).firstOrNull { PlaybackTransitionGuard.playable(q[it], skip) }
                if (appended != null) {
                    val next = q[appended]
                    state.updateSongState(next.coverUri, next.title, next.singer, true, next.id, appended, next.album)
                    SongPlayer.playSong(next.url, context)
                    return@launch
                }
                delay(RADIO_POLL_MS)
            }
            if (!stillExpected()) return@launch
            Log.i(TAG, "no recommendations arrived; ${if (automatic) "stopping" else "starting the list again"}")
            if (automatic) {
                stop(state, context)
                return@launch
            }
            val index = PlaybackTransitionGuard.firstPlayableIndex(queueSongs, skip)
            if (index < 0) return@launch
            val first = queueSongs[index]
            state.updateSongState(first.coverUri, first.title, first.singer, true, first.id, index, first.album)
            SongPlayer.playSong(first.url, context)
        }
    }
}
