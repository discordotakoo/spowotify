/*
 * Spowotify - an open music player framework.
 * Copyright (C) 2026 Spowotify contributors. Portions are derived from the
 * upstream projects listed in NOTICE.md, whose authors retain their copyright.
 *
 * This file is part of Spowotify and is distributed under the terms of the
 * GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
 * the project root. Spowotify is not affiliated with, endorsed by, or
 * sponsored by any music streaming service.
 *
 * Switching the playing song to its music video follows BitChord
 * (app/src/main/java/com/music/bitchord/playback/PlaybackService.kt version swap and
 * app/src/main/java/com/music/bitchord/ui/player/MusicVideoPlayer.kt, commit
 * 84e796cd9145d7e4f3ded092b40fcdda0d31b5b2), GPL-3.0, by Kushagra Singh and contributors: the
 * video's sound replaces the song's without a gap, at the measured matching moment, and its
 * picture is held to that sound.
 */

package com.music.spotui.video

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.music.utils.YTPlayerUtils
import com.music.spotui.cache.BackgroundBudget
import com.music.spotui.di.SongPlayer
import com.music.spotui.update.AppNotice
import com.music.spotui.youtube.YouTubeTrackMatch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * The "Switch to video" option of Now Playing: plays the music video of the current song from
 * YouTube, picture and sound, in place of the song's audio.
 *
 * The video is looked up as soon as the Now Playing menu opens ([prefetch]): the upload, its
 * streams and, on unmetered networks, how its timeline lines up with the song's. The alignment
 * is measured by comparing the opening of the video's sound with the opening of the song's own
 * YouTube Music upload, which carries the recording's timeline ([VersionAligner]); a video with
 * a spoken intro then starts at the moment the song had reached, not at the same clock time.
 *
 * The switch keeps the song playing while the video's sound starts in a new player, then blends
 * the two ([SongPlayer.blendRestart]), so there is no gap. The video's sound then plays in the
 * main player, so the seek bar, the notification, the equalizer and the other outputs follow it
 * as they follow any song; the picture plays without sound in [MusicVideoEngine], held to that
 * player. Switching back blends to the song the same way. Video mode belongs to one start of one
 * song: the next song plays as audio again.
 */
object MusicVideoMode {
    private const val TAG = "SpowotifyVideo"

    /** How long the video's streams may take to be found. */
    private const val RESOLVE_TIMEOUT_MS = 25_000L

    /** How long a switch waits for an alignment still being measured before it goes without one. */
    private const val MEASURE_WAIT_MS = 9_000L

    /** Starts of the same request that may play the video, so a retry loop cannot keep failing on it. */
    private const val MAX_TAKEOVERS = 3

    /** Tallest picture asked for on Wi-Fi and other unmetered networks. */
    const val UNMETERED_HEIGHT = 1080

    /** Tallest picture asked for on mobile data. */
    const val METERED_HEIGHT = 480

    /** How long resolved streams are used before they are asked for again. */
    private const val STREAMS_TTL_MS = 60L * 60 * 1000

    /** Lookups kept in memory. */
    private const val MAX_LOOKUPS = 8

    private const val OFFSETS_FILE = "video-offsets.json"
    private const val MAX_OFFSETS = 400
    private const val OFFSET_TTL_MS = 60L * 24 * 3600 * 1000
    private const val UNMEASURED_TTL_MS = 3L * 24 * 3600 * 1000

    /** What video mode is doing: finding the video, blending to it, playing it, or blending back. */
    enum class Phase { FINDING, STARTING, ON, LEAVING }

    /** What the Now Playing menu can say about a song's music video. */
    enum class Availability { FINDING, READY, NONE }

    /** Video mode for the request [query]: the matched video, its [streams] and its [timing]. */
    data class Active(
        val phase: Phase,
        val query: String,
        val trackId: String,
        val videoId: String,
        val trackDurationMs: Long,
        val videoDurationMs: Long,
        val streams: YTPlayerUtils.VideoPlaybackData? = null,
        val timing: VersionTiming = VersionTiming(0L, trackDurationMs, videoDurationMs, measured = false),
        val title: String = "",
        val artist: String = "",
    ) {
        /** Whether a moment of the song is the same moment of the video. */
        val sameTimeline: Boolean
            get() = timing.sameTimeline

        /** Whether the picture is shown: while the video's sound starts, plays or blends away. */
        val showsPicture: Boolean
            get() = streams != null && phase != Phase.FINDING

        /** The picture's width divided by its height, 16:9 when unknown. */
        val aspect: Float
            get() {
                val format = streams?.videoFormat
                val w = format?.width ?: 0
                val h = format?.height ?: 0
                return if (w > 0 && h > 0) w.toFloat() / h else 16f / 9f
            }
    }

    /** The current video mode, or null when songs play as audio. Read by Now Playing; written on the main thread. */
    var active by mutableStateOf<Active?>(null)
        private set

    /** What is known about the music video of each recently looked-up track, for the menu. */
    private val availability = mutableStateMapOf<String, Availability>()

    private var takeovers = 0

    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    /** One track's lookup: the matched video, its streams and its alignment. */
    private class Lookup(
        val candidate: YouTubeTrackMatch.Candidate,
        val streams: YTPlayerUtils.VideoPlaybackData,
        val streamsAt: Long,
        val height: Int,
        @Volatile var timing: VersionTiming?,
        @Volatile var measuring: Deferred<VersionTiming?>? = null,
    )

    private val lookups = object : LinkedHashMap<String, Lookup>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lookup>?): Boolean = size > MAX_LOOKUPS
    }
    private val running = ConcurrentHashMap<String, Deferred<Lookup?>>()

    /** What the menu can say about [trackId]'s video, or null before it was looked up. */
    fun availability(trackId: String): Availability? = availability[trackId]

    /** Whether the video of [query] is what plays now. */
    fun playing(query: String): Boolean = active?.let { it.phase == Phase.ON && it.query == query } == true

    /**
     * Looks up [target]'s music video ahead of a switch, when the Now Playing menu opens, so the
     * switch can start at once. The alignment is measured too on unmetered networks.
     */
    fun prefetch(context: Context, target: YouTubeTrackMatch.Target) {
        if (target.trackId.isBlank() || target.title.isBlank() || casting()) return
        val app = context.applicationContext
        scope.launch {
            val lookup = lookup(app, target) ?: return@launch
            if (lookup.timing == null && BackgroundBudget.unmetered(app)) measure(app, target, lookup)
        }
    }

    /**
     * The streams to play for a start of [query], or null when it plays as a song. Called by
     * [SongPlayer.playSong] for each start; a start of another request ends video mode.
     */
    @JvmStatic
    fun takeOver(query: String): YTPlayerUtils.VideoPlaybackData? {
        val current = active ?: return null
        if (current.query != query) {
            Log.i(TAG, "video mode ended: another request started")
            end()
            return null
        }
        if (current.phase != Phase.STARTING && current.phase != Phase.ON) return null
        val streams = current.streams ?: return null
        if (takeovers >= MAX_TAKEOVERS) {
            Log.w(TAG, "video for ${current.trackId} did not start after $takeovers tries; playing the song")
            end()
            AppNotice.error("The video couldn't be played")
            return null
        }
        takeovers++
        return streams
    }

    /**
     * Called by [SongPlayer] when the video's sound could not be played at [reachedMs]. Ends video
     * mode and returns where the song continues from.
     */
    @JvmStatic
    fun failed(query: String, reachedMs: Long): Long {
        val current = active
        end()
        AppNotice.error("The video couldn't be played")
        if (current == null || current.query != query) return reachedMs.coerceAtLeast(0L)
        return current.timing.toSong(reachedMs)
    }

    /**
     * Switches the song playing as [query] to its music video, found by [target]. Returns once
     * the video plays or could not be found; the song keeps playing meanwhile.
     */
    suspend fun switchOn(context: Context, query: String, target: YouTubeTrackMatch.Target) {
        if (query.isBlank() || active?.query == query) return
        val app = context.applicationContext
        // While a TV or a speaker plays the music, the video has no picture to show here.
        if (casting()) {
            AppNotice.show("Videos play on this phone only")
            return
        }
        val finding = Active(Phase.FINDING, query, target.trackId, "", target.durationMs, 0L, title = target.title, artist = target.artist)
        active = finding
        val lookup = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { lookup(app, target) }
        if (active !== finding || SongPlayer.currentRequest != query) {
            if (active === finding) active = null
            return
        }
        if (lookup == null) {
            active = null
            AppNotice.show(
                if (availability[target.trackId] == Availability.NONE) "No music video was found for this song"
                else "The video couldn't be loaded",
            )
            return
        }
        val timing = lookup.timing ?: withTimeoutOrNull(MEASURE_WAIT_MS) { measure(app, target, lookup) }
            ?: VersionTiming(0L, target.durationMs, lookup.videoMs(target), measured = false)
        if (active !== finding || SongPlayer.currentRequest != query) {
            if (active === finding) active = null
            return
        }
        val starting = finding.copy(
            phase = Phase.STARTING,
            videoId = lookup.candidate.videoId,
            videoDurationMs = lookup.videoMs(target),
            streams = lookup.streams,
            timing = timing,
        )
        Log.i(TAG, "playing video ${lookup.candidate.videoId} for ${target.trackId} (${lookup.streams.videoFormat.qualityLabel}, " +
            "${lookup.streams.clientName}, offset ${timing.offsetMs} ms, measured=${timing.measured})")
        active = starting
        takeovers = 0
        val ok = SongPlayer.blendRestart(app, query, toVideo = true) { timing.toVideo(it) }
        val now = active
        if (now != null && now.query == query && now.phase == Phase.STARTING) {
            active = if (ok || SongPlayer.currentRequest == query) now.copy(phase = Phase.ON) else null
        }
    }

    /** Starts [switchOn] in the app's own scope, so it continues when the screen that asked closes. */
    fun launchSwitchOn(context: Context, query: String, target: YouTubeTrackMatch.Target) {
        val app = context.applicationContext
        scope.launch { switchOn(app, query, target) }
    }

    /** Ends video mode for [query] and blends back to the song at the same moment of the song. */
    fun switchOff(context: Context, query: String) {
        val current = active?.takeIf { it.query == query } ?: return
        if (current.phase == Phase.LEAVING) return
        if (current.phase == Phase.FINDING || SongPlayer.currentRequest != query) {
            end()
            return
        }
        val app = context.applicationContext
        val leaving = current.copy(phase = Phase.LEAVING)
        active = leaving
        Log.i(TAG, "back to the song ${current.trackId}")
        scope.launch {
            SongPlayer.blendRestart(app, query, toVideo = false) { current.timing.toSong(it) }
            if (active === leaving) end()
        }
    }

    /** Whether a paired TV or a Cast speaker is the output. */
    fun casting(): Boolean = com.music.spotui.tvsync.TvCast.active || com.music.spotui.cast.SpeakerCast.active

    private fun end() {
        active = null
        takeovers = 0
    }

    private fun Lookup.videoMs(target: YouTubeTrackMatch.Target): Long =
        streams.durationMs.takeIf { it > 0L } ?: candidate.durationMs.takeIf { it > 0L } ?: target.durationMs

    // ── Lookup ──────────────────────────────────────────────────────────────

    /** The video of [target] with fresh streams, from memory or looked up once for all callers. */
    private suspend fun lookup(app: Context, target: YouTubeTrackMatch.Target): Lookup? {
        val height = if (BackgroundBudget.unmetered(app)) UNMETERED_HEIGHT else METERED_HEIGHT
        synchronized(lookups) { lookups[target.trackId] }?.let { kept ->
            if (kept.height == height && System.currentTimeMillis() - kept.streamsAt < streamsTtl(kept.streams)) return kept
        }
        val job = running.getOrPut(target.trackId) {
            scope.async(Dispatchers.IO) {
                try {
                    find(app, target, height)
                } finally {
                    running.remove(target.trackId)
                }
            }
        }
        return try {
            job.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun find(app: Context, target: YouTubeTrackMatch.Target, height: Int): Lookup? {
        withContext(Dispatchers.Main) { if (availability[target.trackId] != Availability.READY) availability[target.trackId] = Availability.FINDING }
        val candidate = YouTubeTrackMatch.video(app, target)
        if (candidate == null) {
            val known = YouTubeTrackMatch.knownVideo(target)
            withContext(Dispatchers.Main) {
                // A search that failed says nothing about the song; only an answered one is "none".
                if (known != null) availability[target.trackId] = Availability.NONE else availability.remove(target.trackId)
            }
            return null
        }
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        val result = YTPlayerUtils.videoPlayback(candidate.videoId, height, connectivity)
        val streams = result.getOrNull()
        if (streams == null) {
            Log.w(TAG, "no video streams for ${candidate.videoId}: ${result.exceptionOrNull()?.message}")
            withContext(Dispatchers.Main) { availability.remove(target.trackId) }
            return null
        }
        val videoMs = streams.durationMs.takeIf { it > 0L } ?: candidate.durationMs
        val timing = storedTiming(app, target.trackId, candidate.videoId)?.let {
            VersionTiming(it.offsetMs, target.durationMs, videoMs, it.measured)
        }
        val lookup = Lookup(candidate, streams, System.currentTimeMillis(), height, timing)
        synchronized(lookups) { lookups[target.trackId] = lookup }
        withContext(Dispatchers.Main) { availability[target.trackId] = Availability.READY }
        Log.i(TAG, "video for ${target.trackId}: ${candidate.videoId} (${streams.videoFormat.qualityLabel}, ${streams.pictureOptions.size} heights, " +
            "timing ${timing?.offsetMs ?: "not measured"})")
        return lookup
    }

    private fun streamsTtl(streams: YTPlayerUtils.VideoPlaybackData): Long {
        val expires = streams.expiresInSeconds.toLong() * 1000L - 10L * 60 * 1000
        return if (expires > 0L) minOf(STREAMS_TTL_MS, expires) else STREAMS_TTL_MS
    }

    // ── Alignment ───────────────────────────────────────────────────────────

    /**
     * How [lookup]'s video lines up with the song, measured once for all callers and kept on the
     * phone; null when it cannot be measured.
     */
    private suspend fun measure(app: Context, target: YouTubeTrackMatch.Target, lookup: Lookup): VersionTiming? {
        lookup.timing?.let { return it }
        val job = synchronized(lookup) {
            lookup.measuring ?: scope.async(Dispatchers.IO) { measureNow(app, target, lookup) }.also { lookup.measuring = it }
        }
        return try {
            job.await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun measureNow(app: Context, target: YouTubeTrackMatch.Target, lookup: Lookup): VersionTiming? {
        val videoMs = lookup.videoMs(target)
        val started = System.currentTimeMillis()
        val song = YouTubeTrackMatch.song(app, target)
        var offset: Long? = null
        var answered = false
        if (song != null && song.videoId != lookup.candidate.videoId) {
            val connectivity = app.getSystemService(ConnectivityManager::class.java)
            val songStreams = YTPlayerUtils.videoPlayback(song.videoId, 144, connectivity).getOrNull()
            if (songStreams != null) {
                val (songEnvelope, videoEnvelope) = coroutineScope {
                    val songOpening = async(Dispatchers.IO) {
                        AudioOpening.envelope(songStreams.audioUrl, songStreams.audioHeaders, songStreams.audioFormat.contentLength)
                    }
                    val videoOpening = async(Dispatchers.IO) {
                        AudioOpening.envelope(lookup.streams.audioUrl, lookup.streams.audioHeaders, lookup.streams.audioFormat.contentLength)
                    }
                    songOpening.await() to videoOpening.await()
                }
                if (songEnvelope != null && videoEnvelope != null) {
                    answered = true
                    val correlation = VersionAligner.correlate(songEnvelope, videoEnvelope)
                    offset = VersionAligner.offsetMs(songEnvelope, videoEnvelope)
                    Log.i(TAG, "alignment of ${lookup.candidate.videoId} to ${song.videoId}: lag ${correlation.lagHops * VersionAligner.HOP_MS} ms, " +
                        "confidence ${"%.2f".format(correlation.confidence)}, " +
                        "${if (offset != null) "accepted" else "not trusted"} (${System.currentTimeMillis() - started} ms)")
                }
            }
        } else {
            answered = YouTubeTrackMatch.knownSong(target) != null
            Log.i(TAG, "alignment of ${lookup.candidate.videoId}: " +
                if (song == null) "no song upload to measure against" else "the song upload is the video itself")
        }
        val timing = VersionTiming(offset ?: 0L, target.durationMs, videoMs, measured = offset != null)
        // A measurement that could not read either opening is tried again on the next switch.
        if (offset != null || answered) {
            lookup.timing = timing
            storeTiming(app, target.trackId, lookup.candidate.videoId, timing)
        } else {
            synchronized(lookup) { lookup.measuring = null }
        }
        return timing
    }

    // ── Disk ────────────────────────────────────────────────────────────────

    private class StoredTiming(val offsetMs: Long, val measured: Boolean, val at: Long)

    private val offsetsLock = Mutex()
    private var offsetsFile: File? = null
    private val offsets = ConcurrentHashMap<String, StoredTiming>()

    private suspend fun storedTiming(app: Context, trackId: String, videoId: String): StoredTiming? {
        loadOffsets(app)
        val kept = offsets["$trackId|$videoId"] ?: return null
        val ttl = if (kept.measured) OFFSET_TTL_MS else UNMEASURED_TTL_MS
        return kept.takeIf { System.currentTimeMillis() - it.at <= ttl }
    }

    private suspend fun storeTiming(app: Context, trackId: String, videoId: String, timing: VersionTiming) {
        loadOffsets(app)
        offsets["$trackId|$videoId"] = StoredTiming(timing.offsetMs, timing.measured, System.currentTimeMillis())
        offsetsLock.withLock {
            val target = offsetsFile ?: return@withLock
            withContext(Dispatchers.IO) {
                runCatching {
                    val root = JSONObject()
                    offsets.entries.sortedByDescending { it.value.at }.take(MAX_OFFSETS).forEach { (key, kept) ->
                        root.put(key, JSONObject().put("offset", kept.offsetMs).put("measured", kept.measured).put("at", kept.at))
                    }
                    val temp = File(target.parentFile, "$OFFSETS_FILE.tmp")
                    temp.writeText(root.toString())
                    if (!temp.renameTo(target)) {
                        target.delete()
                        temp.renameTo(target)
                    }
                }.onFailure { Log.w(TAG, "Could not write video offsets", it) }
            }
        }
    }

    private suspend fun loadOffsets(app: Context) = offsetsLock.withLock {
        if (offsetsFile != null) return@withLock
        val target = File(app.filesDir, OFFSETS_FILE)
        offsetsFile = target
        withContext(Dispatchers.IO) {
            if (!target.isFile) return@withContext
            runCatching {
                val root = JSONObject(target.readText())
                for (key in root.keys()) {
                    val entry = root.optJSONObject(key) ?: continue
                    offsets[key] = StoredTiming(entry.optLong("offset"), entry.optBoolean("measured"), entry.optLong("at"))
                }
            }.onFailure {
                Log.w(TAG, "Discarding unreadable video offsets", it)
                target.delete()
            }
        }
    }
}
