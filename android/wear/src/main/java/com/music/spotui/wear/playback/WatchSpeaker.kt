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
package com.music.spotui.wear.playback

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.music.spotui.wear.NowState
import com.music.spotui.wear.PhoneLink
import com.music.spotui.wear.QueueEntry
import com.music.spotui.wear.shared.WearProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** What the watch's own player is doing while the watch is the speaker. */
data class SpeakerState(
    val active: Boolean = false,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val row: Int = -1,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val message: String = "",
)

/**
 * Plays the phone's queue on the watch's own speaker or Bluetooth headphones.
 *
 * The phone stays in charge of the queue: it pauses when the watch takes over and publishes which
 * row the watch should play. The watch plays that row and the next ones from its copy of the
 * queue (so songs follow each other without a gap), tells the phone when a song ended or could
 * not be played, and follows the phone when the row changes for another reason (a skip, or a pick
 * from the queue). Play, pause and seeking happen on the watch. Choosing the phone again, or
 * starting playback on the phone, ends it.
 */
@OptIn(UnstableApi::class)
object WatchSpeaker {
    private const val TAG = "SpowotifyWear"
    private const val PRELOAD_ROWS = 3
    private const val MAX_FAILURES_IN_A_ROW = 3

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(SpeakerState())
    val state: StateFlow<SpeakerState> = _state

    private var app: Context? = null
    private var player: ExoPlayer? = null
    private var controller: MediaController? = null
    private var watching: Job? = null
    /** Queue rows of the player's items, in order. */
    private val rows = ArrayList<Int>()
    /** A row the watch reported as finished; the phone's state may still name it for a moment. */
    private var reportedRow = -1
    private var failures = 0
    private var started = false

    /** The player, created by [WatchPlaybackService]; null while the service is not running. */
    fun player(): ExoPlayer? = player

    /** Builds the player. Called by [WatchPlaybackService.onCreate]. */
    fun create(context: Context): ExoPlayer {
        player?.let { return it }
        val appContext = context.applicationContext
        app = appContext
        PhoneLink.start(appContext)
        // Runs on the player's loading thread, where waiting for the phone lookup is fine.
        val factory = PhoneChannelDataSource.Factory(appContext) {
            phoneNodeNow ?: runBlocking { PhoneLink.phone(appContext) }.also { phoneNodeNow = it }
        }
        val built = ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(ProgressiveMediaSource.Factory(factory))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        built.addListener(listener)
        player = built
        follow()
        return built
    }

    /** Releases the player. Called by [WatchPlaybackService.onDestroy]. */
    fun destroyed() {
        watching?.cancel()
        watching = null
        player?.removeListener(listener)
        player?.release()
        player = null
        rows.clear()
        started = false
        _state.value = SpeakerState()
    }

    @Volatile private var phoneNodeNow: String? = null

    /**
     * Makes the watch the speaker: asks the phone to hand over and starts the playback service,
     * which then follows the phone's state.
     */
    fun begin(context: Context) {
        val appContext = context.applicationContext
        app = appContext
        _state.value = _state.value.copy(active = true, buffering = true, message = "")
        scope.launch { phoneNodeNow = PhoneLink.phone(appContext) }
        PhoneLink.command(appContext, WearProtocol.Command.SPEAKER_WATCH)
        connectService(appContext)
    }

    /** Hands the sound back to the phone at the watch's row and position. */
    fun handBack(context: Context) {
        val p = player
        val row = rows.getOrNull(p?.currentMediaItemIndex ?: -1) ?: PhoneLink.now.value.row
        val position = p?.currentPosition ?: 0L
        PhoneLink.command(context, WearProtocol.Command.SPEAKER_PHONE + "$row:$position")
        stop()
    }

    /** Play or pause on the watch. */
    fun toggle() {
        val p = player ?: return
        if (p.isPlaying || p.playWhenReady) p.pause() else {
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            p.play()
        }
    }

    fun seekTo(positionMs: Long) {
        player?.seekTo(positionMs)
    }

    private fun stop() {
        started = false
        player?.stop()
        player?.clearMediaItems()
        rows.clear()
        _state.value = SpeakerState()
        controller?.release()
        controller = null
    }

    private fun connectService(context: Context) {
        if (controller != null) return
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, WatchPlaybackService::class.java))).buildAsync()
        future.addListener({ controller = runCatching { future.get() }.getOrNull() }, { main.post(it) })
    }

    /** Follows the phone's published state while the service runs. */
    private fun follow() {
        watching?.cancel()
        watching = scope.launch {
            PhoneLink.now.collect { now -> apply(now) }
        }
    }

    private fun apply(now: NowState) {
        val p = player ?: return
        if (!now.onWatch) {
            if (started) {
                Log.i(TAG, "The phone plays again; the watch stops")
                stop()
            }
            return
        }
        if (now.row == reportedRow) return
        reportedRow = -1
        val current = rows.getOrNull(p.currentMediaItemIndex)
        if (started && current == now.row) {
            extend(now)
            return
        }
        val index = rows.indexOf(now.row)
        if (started && index >= 0) {
            p.seekTo(index, 0L)
            p.play()
            extend(now)
            return
        }
        load(now, firstLoad = !started)
    }

    /** Loads the queue from the phone's row, at the phone's position when the watch takes over. */
    private fun load(now: NowState, firstLoad: Boolean) {
        val p = player ?: return
        val entries = now.queue.filter { it.row >= now.row }.take(PRELOAD_ROWS + 1)
        if (entries.isEmpty()) {
            _state.value = _state.value.copy(active = true, buffering = false, message = "Nothing to play")
            return
        }
        rows.clear()
        rows += entries.map { it.row }
        val start = if (firstLoad) now.positionNow() else 0L
        p.setMediaItems(entries.map(::item), 0, start)
        p.repeatMode = if (now.repeat == 3 || now.repeat == 2) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        p.prepare()
        p.play()
        started = true
        _state.value = _state.value.copy(active = true, row = now.row, message = "")
    }

    /** Adds the queue rows after the player's last item. */
    private fun extend(now: NowState) {
        val p = player ?: return
        val last = rows.lastOrNull() ?: return
        val more = now.queue.filter { it.row > last }.take(PRELOAD_ROWS)
        for (entry in more) {
            p.addMediaItem(item(entry))
            rows += entry.row
        }
        p.repeatMode = if (now.repeat == 3 || now.repeat == 2) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    private fun item(entry: QueueEntry): MediaItem = MediaItem.Builder()
        .setMediaId("row:${entry.row}")
        .setUri(PhoneChannelDataSource.address(entry.trackId, entry.title, entry.artist, entry.album, entry.durationMs))
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(entry.title).setArtist(entry.artist).setAlbumTitle(entry.album).build(),
        )
        .build()

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val p = player ?: return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                val finished = rows.getOrNull(p.currentMediaItemIndex - 1)
                if (finished != null) {
                    reportedRow = finished
                    failures = 0
                    app?.let { PhoneLink.command(it, WearProtocol.Command.WATCH_ENDED + finished) }
                }
            }
            publish()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val p = player ?: return
            app?.let { PhoneLink.command(it, WearProtocol.Command.WATCH_STATE + "${if (isPlaying) 1 else 0}:${p.currentPosition}") }
            publish()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val p = player ?: return
            if (playbackState == Player.STATE_ENDED && started) {
                rows.getOrNull(p.currentMediaItemIndex)?.let { row ->
                    reportedRow = row
                    app?.let { PhoneLink.command(it, WearProtocol.Command.WATCH_ENDED + row) }
                }
            }
            publish()
        }

        override fun onPlayerError(error: PlaybackException) {
            val p = player ?: return
            val row = rows.getOrNull(p.currentMediaItemIndex)
            Log.w(TAG, "Watch playback failed on row $row: ${error.errorCodeName}")
            failures++
            if (failures >= MAX_FAILURES_IN_A_ROW || row == null) {
                _state.value = _state.value.copy(playing = false, buffering = false, message = "The phone could not send these songs")
                return
            }
            _state.value = _state.value.copy(message = "Skipping a song the phone could not send")
            reportedRow = -1
            rows.clear()
            started = false
            app?.let { PhoneLink.command(it, WearProtocol.Command.WATCH_SKIP + row) }
        }
    }

    /** Updates [state] from the player; the Now Playing screen also polls it for the position. */
    fun publish() {
        val p = player ?: return
        _state.value = _state.value.copy(
            active = started || _state.value.active,
            playing = p.isPlaying,
            buffering = p.playbackState == Player.STATE_BUFFERING,
            row = rows.getOrNull(p.currentMediaItemIndex) ?: -1,
            positionMs = p.currentPosition.coerceAtLeast(0L),
            durationMs = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L,
        )
    }
}
