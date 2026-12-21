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
package com.music.spotui.wear

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.palette.graphics.Palette
import com.bumptech.glide.Glide
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.common.util.concurrent.ListenableFuture
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.CurrentSongState
import com.music.spotui.di.SongPlayer
import com.music.spotui.tvsync.PhoneStreamRelay
import com.music.spotui.ui.notification.PlaybackService
import com.music.spotui.wear.shared.WearProtocol
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone side of Spowotify for Wear OS.
 *
 * While a watch with the Spowotify watch app is reachable, the phone publishes the playing song,
 * the player state, the next songs of the queue and a small cover as one Data Layer item
 * ([WearProtocol.NOW_PATH]); it checks for changes once a second and publishes only when something
 * changed. Commands and requests from the watch are carried out through the app's own playback
 * session, the same way the car screens use it. When the watch is the speaker the phone pauses,
 * keeps track of the row the watch plays and sends each song's audio over a Data Layer channel
 * from its own sources and playback cache (see [PhoneStreamRelay]).
 *
 * The Data Layer only connects apps with the same package name and signing key on devices paired
 * with this phone, so the watch app is the only other party.
 */
@OptIn(UnstableApi::class)
object WearBridge {
    private const val TAG = "SpowotifyWear"
    private const val QUEUE_ROWS = 30
    private const val COVER_PX = 320
    private const val RESYNC_MS = 30_000L
    private const val BROWSER_IDLE_MS = 120_000L
    private const val PICK_REDIRECT_MS = 20_000L

    // The playback session's custom commands for like, shuffle and repeat (the values of
    // PlaybackService.ACTION_LIKE, ACTION_SHUFFLE and ACTION_REPEAT), as the media notification sends them.
    private const val ACTION_LIKE = "com.music.spowotify.LIKE"
    private const val ACTION_SHUFFLE = "com.music.spowotify.SHUFFLE"
    private const val ACTION_REPEAT = "com.music.spowotify.REPEAT"

    private lateinit var app: Application
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val io = Executors.newCachedThreadPool { r -> Thread(r, "Spowotify-wear").apply { isDaemon = true } }

    @Volatile private var started = false
    private var watchNearby = false
    private var polling = false

    // What was published last, to publish only changes.
    private var lastSignature = ""
    private var lastPublishAt = 0L
    private var lastPosition = 0L
    private var lastPlaying = false
    private var lastStamp = 0L

    // The cover of the shown song.
    private var coverUri = ""
    private var coverBytes: ByteArray? = null
    private var coverAccent = 0
    private var coverLoading = ""

    // The watch as the speaker.
    private var speaker = "phone"
    private var watchRow = -1
    private var watchPlaying = false
    private var watchPositionMs = 0L
    private var watchPositionAt = 0L
    private var speakerSince = 0L
    private var phoneWasPlaying = false
    /** Until this time, a song started on the phone came from a pick on the watch and plays there. */
    private var pickRedirectUntil = 0L

    private var browser: MediaBrowser? = null
    private var pendingBrowser: ListenableFuture<MediaBrowser>? = null

    /** Starts looking for a watch. Called once from the application. */
    fun start(application: Application) {
        if (started) return
        started = true
        app = application
        runCatching {
            val capabilities = Wearable.getCapabilityClient(app)
            capabilities.addListener({ info -> main.post { setWatch(info.nodes.isNotEmpty()) } }, WearProtocol.WATCH_CAPABILITY)
            capabilities.getCapability(WearProtocol.WATCH_CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .addOnSuccessListener { info -> main.post { setWatch(info.nodes.isNotEmpty()) } }
        }.onFailure { Log.i(TAG, "Wear OS Data Layer not available: ${it.javaClass.simpleName}") }
    }

    /** Makes sure the bridge runs when the system starts the app for a watch message. */
    internal fun ensure(application: Application) {
        start(application)
        main.post { setWatch(true) }
    }

    private fun setWatch(nearby: Boolean) {
        if (nearby == watchNearby) return
        watchNearby = nearby
        Log.i(TAG, if (nearby) "Watch connected" else "Watch disconnected")
        if (nearby && !polling) {
            polling = true
            lastSignature = ""
            main.post(tick)
        } else if (!nearby) {
            polling = false
            main.removeCallbacks(tick)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!polling) return
            runCatching { check() }.onFailure { Log.w(TAG, "Watch update failed: ${it.javaClass.simpleName}") }
            main.postDelayed(this, if (lastPlaying || speaker == "watch") 1_000L else 2_000L)
        }
    }

    /** Publishes the state when it changed since the last publish. */
    private fun check(force: Boolean = false) {
        val state = SongPlayer.currentState() ?: return
        val playing = state.playingState.value
        val now = SystemClock.elapsedRealtime()
        if (speaker == "watch" && playing && !phoneWasPlaying && now - speakerSince > 3_000L) {
            if (now < pickRedirectUntil) {
                // A song picked on the watch started on the phone: it continues on the watch.
                pickRedirectUntil = 0L
                SongPlayer.pause()
                watchRow = state.songIndex.value
                watchPositionMs = 0L
                watchPositionAt = now
                watchPlaying = true
                speakerSince = now
                Log.i(TAG, "A pick from the watch plays on the watch")
            } else {
                // Playback started on the phone itself: the phone is the speaker again.
                speaker = "phone"
                Log.i(TAG, "Playback started on the phone; the watch stops")
            }
        }
        phoneWasPlaying = playing && speaker == "phone"
        val shown = shownSong(state)
        val signature = listOf(
            speaker, watchRow, watchPlaying, state.songId.value, state.title.value, playing,
            state.preparingState.value, state.likeState.value, state.shuffle.value, state.trackRepeat.value.ordinal,
            state.songIndex.value, state.queue.value.size, shown?.id, coverUri, coverAccent,
        ).joinToString("|")
        val position = positionNow(state)
        val expected = lastPosition + if (lastPlaying) now - lastPublishAt else 0L
        val jumped = abs(position - expected) > 2_500L
        if (force || signature != lastSignature || jumped || (playing && now - lastPublishAt > RESYNC_MS)) {
            lastSignature = signature
            publish(state, shown, position, if (speaker == "watch") watchPlaying else playing)
        }
        shown?.coverUri?.let { loadCover(it) }
    }

    private fun shownSong(state: CurrentSongState): SongsModel? {
        val queue = state.queue.value
        return if (speaker == "watch") queue.getOrNull(watchRow) else queue.getOrNull(state.songIndex.value)
    }

    private fun positionNow(state: CurrentSongState): Long {
        if (speaker != "watch") return SongPlayer.getCurrentPosition().coerceAtLeast(0L)
        val moved = if (watchPlaying) SystemClock.elapsedRealtime() - watchPositionAt else 0L
        return watchPositionMs + moved
    }

    private fun publish(state: CurrentSongState, shown: SongsModel?, position: Long, playing: Boolean) {
        val queue = state.queue.value
        val row = if (speaker == "watch") watchRow else state.songIndex.value
        val onPhoneSong = speaker != "watch" || shown?.id == state.songId.value
        val request = PutDataMapRequest.create(WearProtocol.NOW_PATH)
        val map = request.dataMap
        map.putString(WearProtocol.Now.TITLE, shown?.title ?: state.title.value)
        map.putString(WearProtocol.Now.ARTIST, shown?.singer ?: state.singer.value)
        map.putString(WearProtocol.Now.ALBUM, shown?.album ?: state.album.value)
        map.putString(WearProtocol.Now.TRACK_ID, shown?.spotifyTrackId.orEmpty())
        val duration = if (speaker != "watch") SongPlayer.getDuration().takeIf { it > 0 } ?: shown?.durationMs?.toLong() ?: 0L
        else shown?.durationMs?.toLong() ?: 0L
        map.putLong(WearProtocol.Now.DURATION_MS, duration)
        map.putLong(WearProtocol.Now.POSITION_MS, position)
        map.putLong(WearProtocol.Now.POSITION_AT, System.currentTimeMillis())
        map.putBoolean(WearProtocol.Now.PLAYING, playing)
        map.putBoolean(WearProtocol.Now.LOADING, speaker != "watch" && state.preparingState.value)
        map.putBoolean(WearProtocol.Now.LIKED, onPhoneSong && state.likeState.value)
        map.putBoolean(WearProtocol.Now.SHUFFLE, state.shuffle.value)
        map.putInt(WearProtocol.Now.REPEAT, state.trackRepeat.value.ordinal)
        map.putString(WearProtocol.Now.SPEAKER, speaker)
        map.putInt(WearProtocol.Now.ROW, row)
        val rows = JSONArray()
        for (index in row.coerceAtLeast(0) until minOf(queue.size, row.coerceAtLeast(0) + QUEUE_ROWS)) {
            val song = queue[index]
            rows.put(
                JSONObject()
                    .put(WearProtocol.QueueRow.ROW, index)
                    .put(WearProtocol.QueueRow.TRACK_ID, song.spotifyTrackId)
                    .put(WearProtocol.QueueRow.TITLE, song.title)
                    .put(WearProtocol.QueueRow.ARTIST, song.singer)
                    .put(WearProtocol.QueueRow.ALBUM, song.album)
                    .put(WearProtocol.QueueRow.DURATION_MS, song.durationMs),
            )
        }
        map.putString(WearProtocol.Now.QUEUE, rows.toString())
        val bytes = coverBytes
        if (bytes != null && coverUri == shown?.coverUri) {
            map.putAsset(WearProtocol.Now.COVER, Asset.createFromBytes(bytes))
            map.putString(WearProtocol.Now.COVER_KEY, coverUri)
            map.putInt(WearProtocol.Now.ACCENT, coverAccent)
        }
        map.putBoolean(WearProtocol.Now.CONNECTED, true)
        val stamp = maxOf(System.currentTimeMillis(), lastStamp + 1)
        lastStamp = stamp
        map.putLong(WearProtocol.Now.STAMP, stamp)
        lastPublishAt = SystemClock.elapsedRealtime()
        lastPosition = position
        lastPlaying = playing
        runCatching { Wearable.getDataClient(app).putDataItem(request.asPutDataRequest().setUrgent()) }
    }

    /** Loads a small cover and its main colour for [uri], then publishes again. */
    private fun loadCover(uri: String) {
        if (uri.isBlank() || uri == coverUri || uri == coverLoading) return
        coverLoading = uri
        io.execute {
            val loaded = runCatching {
                val bitmap = Glide.with(app).asBitmap().load(uri).submit(COVER_PX, COVER_PX).get(15, TimeUnit.SECONDS)
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
                val palette = Palette.from(bitmap).maximumColorCount(12).generate()
                val accent = palette.vibrantSwatch?.rgb ?: palette.dominantSwatch?.rgb ?: 0
                out.toByteArray() to accent
            }.getOrNull()
            main.post {
                if (coverLoading == uri) coverLoading = ""
                if (loaded != null) {
                    coverUri = uri
                    coverBytes = loaded.first
                    coverAccent = loaded.second
                    check(force = true)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Commands

    /** A command from the watch; runs on the main thread. */
    internal fun onCommand(text: String) {
        main.post { runCatching { command(text) }.onFailure { Log.w(TAG, "Watch command failed: ${it.javaClass.simpleName}") } }
    }

    private fun command(text: String) {
        val state = SongPlayer.currentState()
        val now = SystemClock.elapsedRealtime()
        when {
            text == WearProtocol.Command.HELLO -> lastSignature = ""
            text == WearProtocol.Command.TOGGLE -> if (speaker == "phone") {
                if (state?.playingState?.value == true) SongPlayer.pause() else SongPlayer.play()
            }
            text == WearProtocol.Command.PLAY -> if (speaker == "phone") SongPlayer.play()
            text == WearProtocol.Command.PAUSE -> if (speaker == "phone") SongPlayer.pause()
            text == WearProtocol.Command.NEXT -> if (speaker == "watch") moveWatch(+1) else withBrowser { it.seekToNext() }
            text == WearProtocol.Command.PREVIOUS -> if (speaker == "watch") moveWatch(-1) else withBrowser { it.seekToPrevious() }
            text == WearProtocol.Command.LIKE -> custom(ACTION_LIKE)
            text == WearProtocol.Command.SHUFFLE -> custom(ACTION_SHUFFLE)
            text == WearProtocol.Command.REPEAT -> custom(ACTION_REPEAT)
            text.startsWith(WearProtocol.Command.SEEK) -> {
                val ms = text.removePrefix(WearProtocol.Command.SEEK).toLongOrNull() ?: return
                if (speaker == "phone") SongPlayer.seekTo(ms)
            }
            text.startsWith(WearProtocol.Command.ROW) -> {
                val row = text.removePrefix(WearProtocol.Command.ROW).toIntOrNull() ?: return
                if (speaker == "watch") {
                    if (state != null && row in state.queue.value.indices) setWatchRow(row)
                } else {
                    playRow(row)
                }
            }
            text == WearProtocol.Command.SPEAKER_WATCH -> {
                if (state == null) return
                val position = SongPlayer.getCurrentPosition().coerceAtLeast(0L)
                if (state.playingState.value) SongPlayer.pause()
                speaker = "watch"
                speakerSince = now
                watchRow = state.songIndex.value
                watchPositionMs = position
                watchPositionAt = now
                watchPlaying = true
                Log.i(TAG, "The watch is the speaker from row $watchRow")
            }
            text.startsWith(WearProtocol.Command.SPEAKER_PHONE) -> {
                val parts = text.removePrefix(WearProtocol.Command.SPEAKER_PHONE).split(':')
                val row = parts.getOrNull(0)?.toIntOrNull() ?: watchRow
                val ms = parts.getOrNull(1)?.toLongOrNull() ?: 0L
                speaker = "phone"
                speakerSince = now
                watchPlaying = false
                Log.i(TAG, "The phone is the speaker again at row $row")
                if (state != null && row == state.songIndex.value) {
                    SongPlayer.seekTo(ms)
                    SongPlayer.play()
                } else {
                    playRow(row, ms)
                }
                phoneWasPlaying = true
            }
            text.startsWith(WearProtocol.Command.WATCH_ENDED) -> {
                val row = text.removePrefix(WearProtocol.Command.WATCH_ENDED).toIntOrNull() ?: return
                if (speaker == "watch" && row == watchRow) moveWatch(+1)
            }
            text.startsWith(WearProtocol.Command.WATCH_SKIP) -> {
                val row = text.removePrefix(WearProtocol.Command.WATCH_SKIP).toIntOrNull() ?: return
                if (speaker == "watch" && row == watchRow) {
                    Log.i(TAG, "The watch could not play row $row; moving on")
                    moveWatch(+1)
                }
            }
            text.startsWith(WearProtocol.Command.WATCH_STATE) -> {
                val parts = text.removePrefix(WearProtocol.Command.WATCH_STATE).split(':')
                if (speaker != "watch") return
                watchPlaying = parts.getOrNull(0) == "1"
                watchPositionMs = parts.getOrNull(1)?.toLongOrNull() ?: watchPositionMs
                watchPositionAt = now
            }
        }
        check(force = true)
    }

    /** Moves the watch's row by [step]; at the end of the list the watch stops unless the list repeats. */
    private fun moveWatch(step: Int) {
        val state = SongPlayer.currentState() ?: return
        val size = state.queue.value.size
        if (size == 0) return
        var row = watchRow + step
        if (row >= size) {
            if (state.repeatList) {
                row = 0
            } else {
                watchPlaying = false
                watchPositionMs = 0L
                watchPositionAt = SystemClock.elapsedRealtime()
                return
            }
        }
        if (row < 0) row = 0
        setWatchRow(row)
    }

    private fun setWatchRow(row: Int) {
        watchRow = row
        watchPositionMs = 0L
        watchPositionAt = SystemClock.elapsedRealtime()
        watchPlaying = true
    }

    /** Plays row [row] of the queue on the phone, as a tap on that row does, from [startMs]. */
    private fun playRow(row: Int, startMs: Long = 0L) {
        val state = SongPlayer.currentState() ?: return
        val song = state.queue.value.getOrNull(row) ?: return
        state.updateSongState(song.coverUri, song.title, song.singer, true, song.id, row, song.album)
        SongPlayer.markNextPlayOrigin("user")
        SongPlayer.playSong(song.url, app)
        if (startMs > 1_000L) seekWhenStarted(song.id, startMs, SystemClock.elapsedRealtime() + 15_000L)
    }

    /** Seeks to [ms] once the song [songId] has started, for the hand-back from the watch. */
    private fun seekWhenStarted(songId: Int, ms: Long, until: Long) {
        main.postDelayed({
            val state = SongPlayer.currentState() ?: return@postDelayed
            if (state.songId.value != songId || SystemClock.elapsedRealtime() > until) return@postDelayed
            if (!state.preparingState.value && SongPlayer.getDuration() > 0L) {
                SongPlayer.seekTo(ms)
            } else {
                seekWhenStarted(songId, ms, until)
            }
        }, 300L)
    }

    private fun custom(action: String) = withBrowser { it.sendCustomCommand(SessionCommand(action, Bundle.EMPTY), Bundle.EMPTY) }

    // ---------------------------------------------------------------------------------------
    // Requests

    /** A request from the watch; the reply goes back to [node]. */
    internal fun onRequest(node: String, text: String) {
        val request = runCatching { JSONObject(text) }.getOrNull() ?: return
        val id = request.optString("id")
        scope.launch {
            val reply = runCatching { answer(request) }.getOrElse {
                Log.w(TAG, "Watch request failed: ${it.javaClass.simpleName}")
                JSONObject().put("error", "The phone could not do that")
            }
            reply.put("id", id)
            withContext(Dispatchers.IO) {
                runCatching {
                    Tasks.await(
                        Wearable.getMessageClient(app).sendMessage(node, WearProtocol.REPLY_PATH, reply.toString().toByteArray(Charsets.UTF_8)),
                        20,
                        TimeUnit.SECONDS,
                    )
                }
            }
        }
    }

    private suspend fun answer(request: JSONObject): JSONObject = when (request.optString("kind")) {
        WearProtocol.Request.CHILDREN -> items(children(request.optString("parent", WearProtocol.ROOT)))
        WearProtocol.Request.SEARCH -> items(search(request.optString("query")))
        WearProtocol.Request.PLAY -> {
            val id = request.optString("item")
            if (speaker == "watch") pickRedirectUntil = SystemClock.elapsedRealtime() + PICK_REDIRECT_MS
            connected()?.setMediaItems(listOf(MediaItem.Builder().setMediaId(id).build()))
            JSONObject().put("ok", true)
        }
        WearProtocol.Request.RECOGNIZE -> withContext(Dispatchers.IO) {
            SongRecognition.recognize(app, request.optString("uri"), request.optLong("samplems"))
        }
        WearProtocol.Request.PLAY_RECOGNIZED -> {
            if (speaker == "watch") pickRedirectUntil = SystemClock.elapsedRealtime() + PICK_REDIRECT_MS
            playByName(request.optString("title"), request.optString("artist"))
            JSONObject().put("ok", true)
        }
        else -> JSONObject().put("error", "Unknown request")
    }

    private fun items(list: List<MediaItem>): JSONObject {
        val out = JSONArray()
        for (item in list.take(100)) {
            val meta = item.mediaMetadata
            out.put(
                JSONObject()
                    .put("id", item.mediaId)
                    .put("title", meta.title?.toString().orEmpty())
                    .put("subtitle", (meta.subtitle ?: meta.artist)?.toString().orEmpty())
                    .put("browsable", meta.isBrowsable == true)
                    .put("playable", meta.isPlayable == true),
            )
        }
        return JSONObject().put("items", out)
    }

    private suspend fun children(parent: String): List<MediaItem> {
        val browser = connected() ?: return emptyList()
        val result = withTimeoutOrNull(25_000L) { browser.getChildren(parent, 0, 100, null).await() } ?: return emptyList()
        return result.value.orEmpty()
    }

    private suspend fun search(query: String): List<MediaItem> {
        if (query.isBlank()) return emptyList()
        val browser = connected() ?: return emptyList()
        val result = withTimeoutOrNull(25_000L) { browser.getSearchResult(query, 0, 60, null).await() } ?: return emptyList()
        return result.value.orEmpty()
    }

    /** Starts a recognized song the way a spoken "play <song> by <artist>" does. */
    private suspend fun playByName(title: String, artist: String) {
        if (title.isBlank()) return
        val extras = Bundle().apply {
            putString(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Media.ENTRY_CONTENT_TYPE)
            putString(MediaStore.EXTRA_MEDIA_TITLE, title)
            if (artist.isNotBlank()) putString(MediaStore.EXTRA_MEDIA_ARTIST, artist)
        }
        val item = MediaItem.Builder()
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder().setSearchQuery("$title $artist".trim()).setExtras(extras).build(),
            )
            .build()
        connected()?.setMediaItems(listOf(item))
    }

    // ---------------------------------------------------------------------------------------
    // The session

    private fun withBrowser(action: (MediaBrowser) -> Unit) {
        scope.launch { connected()?.let(action) }
    }

    /** The bridge's media browser of the playback session, connected on demand and released when idle. */
    private suspend fun connected(): MediaBrowser? {
        main.removeCallbacks(releaseBrowser)
        main.postDelayed(releaseBrowser, BROWSER_IDLE_MS)
        browser?.takeIf { it.isConnected }?.let { return it }
        val future = pendingBrowser ?: MediaBrowser.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java)))
            .buildAsync()
            .also { pendingBrowser = it }
        val built = withTimeoutOrNull(8_000L) { future.await() }
        pendingBrowser = null
        if (built == null) {
            future.cancel(true)
            Log.w(TAG, "The watch bridge could not reach the playback session")
            return null
        }
        browser = built
        return built
    }

    private val releaseBrowser = Runnable {
        browser?.release()
        browser = null
    }

    private suspend fun <T> ListenableFuture<T>.await(): T? = suspendCancellableCoroutine { continuation ->
        addListener({
            val value = runCatching { get() }.getOrNull()
            if (continuation.isActive) continuation.resume(value)
        }, ContextCompat.getMainExecutor(app))
        continuation.invokeOnCancellation { cancel(false) }
    }

    // ---------------------------------------------------------------------------------------
    // Audio for the watch

    /** A channel the watch opened to read a song's audio. */
    internal fun onChannel(channel: ChannelClient.Channel) {
        if (channel.path != WearProtocol.STREAM_PATH) return
        io.execute { serve(channel) }
    }

    private fun serve(channel: ChannelClient.Channel) {
        val client = Wearable.getChannelClient(app)
        try {
            val input = Tasks.await(client.getInputStream(channel), 20, TimeUnit.SECONDS)
            val output = BufferedOutputStream(Tasks.await(client.getOutputStream(channel), 20, TimeUnit.SECONDS), 64 * 1024)
            val request = JSONObject(readLine(input))
            val query = HashMap<String, String>()
            query["spotifyId"] = request.optString("spotifyId")
            for (key in listOf("title", "artist", "album", "durationMs")) request.optString(key).takeIf { it.isNotEmpty() }?.let { query[key] = it }
            val range = request.optString("range").takeIf { it.isNotEmpty() }
            PhoneStreamRelay.serve(app, query, range, headOnly = false, output = output, tvName = "watch")
            output.flush()
        } catch (e: Exception) {
            Log.i(TAG, "Watch stream ended: ${e.javaClass.simpleName}")
        } finally {
            runCatching { client.close(channel) }
        }
    }

    private fun readLine(input: InputStream): String {
        val line = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            line.write(b)
            if (line.size() > 8 * 1024) break
        }
        return line.toString(Charsets.UTF_8.name())
    }
}
