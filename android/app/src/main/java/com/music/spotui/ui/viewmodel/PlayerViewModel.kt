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

package com.music.spotui.ui.viewmodel

import android.content.Context
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.CurrentSongState
import com.music.spotui.di.PlaybackTransitionGuard
import com.music.spotui.di.SessionStartup
import com.music.spotui.di.SongPlayer
import com.music.spotui.di.SpotifyPlaybackContext
import com.music.spotui.di.SpotifyWebPlayer
import com.music.spotui.play.ListEnd
import com.music.spotui.stream.PlaybackArtists
import com.music.spotui.stream.PlaybackQueue
import com.music.spotui.ui.navigation.artistRoute
import com.music.spotui.ui.navigation.playlistRoute
import com.music.spotui.ui.repository.AppRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Now Playing state and playback-driving actions for the queue: play/pause
 * through [SongPlayer] and track the current song in [currentSongState]. What happens at the
 * end of the list (Autoplay, Repeat list or a stop) is decided by [ListEnd].
 */
@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val currentSongState: CurrentSongState,
    private val repository: AppRepository,
) : ViewModel() {

    val currentSongTitle: State<String> get() = currentSongState.title
    val currentSongSinger: State<String> get() = currentSongState.singer
    val currentSongCoverUri: State<String> get() = currentSongState.coverUri
    val currentSongPlayingState: State<Boolean> get() = currentSongState.playingState
    val currentSongPreparingState: State<Boolean> get() = currentSongState.preparingState
    val currentSongIndex: State<Int> get() = currentSongState.songIndex
    val currentSongAlbum: State<String> get() = currentSongState.album

    val currentSongId: State<Int> get() = currentSongState.songId

    val queue: State<List<SongsModel>> get() = currentSongState.queue

    val shuffleState = currentSongState.shuffle
    val repeatState = currentSongState.repeat
    val trackRepeat = currentSongState.trackRepeat
    val likeState = currentSongState.likeState

    private val _songs: MutableStateFlow<Response<List<SongsModel>>> = MutableStateFlow(Response.Success(emptyList()))
    val songs: StateFlow<Response<List<SongsModel>>> = _songs

    val playingArtist by mutableStateOf(currentSongSinger.value)

    fun updateQueue(songs: List<SongsModel>) = currentSongState.replaceQueueByUser(songs)

    /** Starts [songs] in order with no playback context and returns the first song, or null when empty. */
    fun startOrdered(songs: List<SongsModel>): SongsModel? = currentSongState.startOrdered(songs)

    /** Starts [songs] shuffled with no playback context and returns the first song, or null when empty. */
    fun startShuffled(songs: List<SongsModel>): SongsModel? = currentSongState.startShuffled(songs)

    /**
     * Changes the current queue (an insertion such as a whole-list Play next) without starting a
     * new list, so it is not counted as a list the listener started.
     */
    fun editQueue(songs: List<SongsModel>) = currentSongState.updateQueue(songs)

    fun restoreQueue(
        songs: List<SongsModel>,
        context: SpotifyPlaybackContext?,
        shuffle: Boolean,
        repeat: com.music.spotui.di.TrackRepeat,
        fromSavedSession: Boolean = false,
    ) {
        currentSongState.restoreQueue(songs, context, shuffle, repeat, fromSavedSession)
    }

    /**
     * Restores the stored playback session when nothing is selected, through the startup restore
     * that the playback service shares (see [SessionStartup]). Runs on the main thread; the
     * whole session is in place when it returns.
     */
    fun restoreStoredSession(context: Context) = SessionStartup.restore(context, currentSongState)

    /**
     * Insert a track right after the one currently playing ("Play next"). Other copies of [song]
     * are removed so it plays next instead of twice. The selected copy of the playing song is the
     * anchor (a queue can hold a song more than once), and the selection follows it when rows
     * before it are removed.
     */
    fun playNext(song: SongsModel) {
        val queue = currentSongState.queue.value
        val stored = currentSongIndex.value
        val selected = if (stored in queue.indices && queue[stored].id == currentSongId.value) {
            stored
        } else {
            queue.indexOfFirst { it.id == currentSongId.value }
        }
        val q = queue.filterIndexed { i, item -> i == selected || item.id != song.id }.toMutableList()
        val anchor = if (selected >= 0) selected - (0 until selected).count { queue[it].id == song.id } else -1
        q.add((anchor + 1).coerceAtMost(q.size), song)
        currentSongState.applyQueueState(q, null, anchor, null)
    }

    /** Append a track to the end of the queue ("Add to queue"). */
    fun addToQueue(song: SongsModel) {
        PlaybackQueue.enqueue(this, song)
    }

    /** Reorder the queue, moving the track at [from] to [to] (both absolute indices). */
    fun moveQueueItem(from: Int, to: Int) {
        if (PlaybackQueue.move(this, from, to)) return
        val q = currentSongState.queue.value.toMutableList()
        if (from !in q.indices || to !in q.indices || from == to) return
        q.add(to, q.removeAt(from))
        currentSongState.updateQueue(q)
    }

    /** Remove a track from the queue entirely. */
    fun removeFromQueue(song: SongsModel) {
        if (PlaybackQueue.remove(this, song)) return
        val q = currentSongState.queue.value.toMutableList()
        q.removeAll { it.id == song.id }
        currentSongState.updateQueue(q)
    }

    // Resolve where we currently are in the queue: the stored index when it still holds the
    // current song (a queue can hold the same song more than once, and the selected copy counts),
    // then the first copy of the current song, then the stored index.
    private fun currentPositionIn(queueSongs: List<SongsModel>): Int {
        val stored = currentSongIndex.value
        if (stored in queueSongs.indices && queueSongs[stored].id == currentSongId.value) return stored
        val byId = queueSongs.indexOfFirst { it.id == currentSongId.value }
        if (byId >= 0) return byId
        return stored.coerceIn(0, queueSongs.size - 1)
    }

    init {
        // Autoplay (recommendations after the end of a list) lives in ListEnd, which the playback
        // service also uses for automatic advance.
        ListEnd.repository = repository
    }

    // Function to play the next song in the album
    fun playNextSongs(queueSongs: List<SongsModel>, context: Context) {
        // Next is the listener's choice whichever path plays the song (a manually queued row, the
        // web transport, the radio that continues an ended list), so it is counted here, once
        // for the request; a path that also marks its start may count it again, which is harmless.
        currentSongState.noteUserSelection()
        if (PlaybackQueue.next(this, context)) return
        if (queueSongs.isEmpty()) return
        // A crossfade is already advancing the queue itself — don't double-skip.
        if (SongPlayer.isCrossfadeActive()) return
        if (SpotifyWebPlayer.nextShuffled()) return
        val skip = PlaybackTransitionGuard.refresh(context)
        val cur = currentPositionIn(queueSongs)
        // Autoplay asks for recommendations as the end of the list comes near.
        ListEnd.topUp(currentSongState, context, queueSongs, cur)
        // On the last playable row, Autoplay continues into recommendations when it can;
        // otherwise Next plays the first row (Repeat list wraps in playGuarded as well).
        val following = PlaybackTransitionGuard.adjacent(
            queueSongs, currentSongId.value, cur, true, skip, emptySet(), wrap = currentSongState.repeatList,
        )
        if (following == null && ListEnd.reachedEnd(currentSongState, context, automatic = false)) return
        playGuarded(queueSongs, cur, forward = true, context = context)
    }

    // Function to play the previous song in the album
    fun playPreviousSong(queueSongs: List<SongsModel>, context: Context) {
        if (queueSongs.isEmpty()) return
        if (SpotifyWebPlayer.previousShuffled()) return
        PlaybackTransitionGuard.refresh(context)
        playGuarded(queueSongs, currentPositionIn(queueSongs), forward = false, context = context)
    }

    /**
     * Starts the playable row before or after [fromIndex] under the "Skip unavailable tracks" rule,
     * the same rule that automatic advance uses. Returns false, and changes nothing, when no row in
     * [queueSongs] can play, so the caller stops.
     */
    private fun playGuarded(queueSongs: List<SongsModel>, fromIndex: Int, forward: Boolean, context: Context): Boolean {
        val selection = PlaybackTransitionGuard.adjacent(queueSongs, currentSongId.value, fromIndex, forward) ?: return false
        val song = selection.song
        updateSongState(song.coverUri, song.title, song.singer, true, song.id, selection.index, song.album)
        SongPlayer.markNextPlayOrigin("user")
        SongPlayer.playSong(song.url, context)
        return true
    }

    /**
     * Play the track at an absolute [index] in [queueSongs]. Used by the now-playing
     * swipe pager, where the artwork follows the finger and settles on a chosen page.
     * No-op if [index] is already the current track (prevents a feedback replay when
     * the pager is merely snapping to reflect an external track change).
     */
    fun playSongAt(queueSongs: List<SongsModel>, index: Int, context: Context) {
        if (index !in queueSongs.indices) return
        if (queueSongs[index].id == currentSongId.value) return
        // A page that is unavailable under the switch plays the next playable row, as a tap does.
        val skip = PlaybackTransitionGuard.refresh(context)
        val target = PlaybackTransitionGuard.tapIndex(queueSongs, index, skip) ?: return
        val song = queueSongs[target]
        if (song.id == currentSongId.value) return
        ListEnd.topUp(currentSongState, context, queueSongs, target)
        updateSongState(song.coverUri, song.title, song.singer, true, song.id, target, song.album)
        SongPlayer.markNextPlayOrigin("user")
        SongPlayer.playSong(song.url, context)
    }

    suspend fun canvasUrl(trackId: String): String? =
        withContext(Dispatchers.IO) { repository.provideCanvasUrl(trackId) }

    fun goToArtist(trackId: String, fallbackName: String, navigate: (route: String) -> Unit) {
        if (PlaybackArtists.show(trackId, fallbackName, navigate)) return
        viewModelScope.launch {
            val route = withContext(Dispatchers.IO) {
                val artist = if (trackId.isNotBlank())
                    com.metrolist.spotify.Spotify.track(trackId).getOrNull()?.artists?.firstOrNull()
                else null
                artistRoute(
                    artist?.name?.ifBlank { null } ?: fallbackName.substringBefore(",").trim(),
                    artist?.id.orEmpty(),
                )
            }
            navigate(route)
        }
    }

    /**
     * Opens the song radio station of [trackId] (Spotify's station playlist seeded by the track)
     * as a playlist page, as Revera's song menu does. [onFailed] runs when no station is given.
     */
    fun goToSongRadio(trackId: String, title: String, navigate: (route: String) -> Unit, onFailed: () -> Unit) {
        if (trackId.isBlank()) {
            onFailed()
            return
        }
        viewModelScope.launch {
            val id = withContext(Dispatchers.IO) {
                com.metrolist.spotify.Spotify.trackRadioPlaylistId(trackId).getOrNull()
            }
            if (id.isNullOrBlank()) onFailed()
            else navigate(playlistRoute(id, if (title.isBlank()) "Song radio" else "$title Radio"))
        }
    }

    fun formatDuration(durationMillis: Long): String {
        val minutes = TimeUnit.MILLISECONDS.toMinutes(durationMillis)
        val seconds = TimeUnit.MILLISECONDS.toSeconds(durationMillis) - TimeUnit.MINUTES.toSeconds(minutes)
        return String.format("%01d:%02d", minutes, seconds)
    }

    fun updateSongState(coverUri: String, title: String, singer: String, playingState: Boolean, songId: Int, songIndex: Int = 0, album: String = "") {
        currentSongState.updateSongState(coverUri, title, singer, playingState, songId, songIndex, album)
    }

    fun updateShuffleState(shuffleState: Boolean) {
        currentSongState.updateShuffleState(shuffleState)
    }

    fun updateRepeatState(repeatState: Boolean) {
        currentSongState.setTrackRepeat(if (repeatState) com.music.spotui.di.TrackRepeat.ON else com.music.spotui.di.TrackRepeat.OFF)
    }

    fun cycleTrackRepeat() = currentSongState.cycleTrackRepeat()

    fun updateLikeState(likeState: Boolean) {
        currentSongState.updateLikeState(likeState)
    }
}
