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
package com.music.spotui.scrobble

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.music.spotui.BuildConfig
import com.music.spotui.accounts.AccountVault
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.replay.PlaybackObserver
import com.music.spotui.stream.Lang
import com.music.spotui.update.AppNotice
import com.music.spotui.update.NetworkNoticeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Sends listens to Last.fm and ListenBrainz.
 *
 * It listens to [PlaybackObserver], lets [ScrobbleSession] decide when a track starts and when it
 * counts, tells each signed-in service what is playing, and adds finished listens to a
 * [ScrobbleQueue] file. The queue is sent in batches whenever a listen is added, when the app
 * starts, when the connection comes back and when a retry wait ends. A failed batch stays in the
 * file and is retried after one minute, doubling up to six hours.
 *
 * Settings live in the shared preferences file `spowotify_scrobble`. The Last.fm session key and
 * the ListenBrainz token are encrypted with a key held in the Android Keystore.
 */
object Scrobbler {

    /** Called on the main thread when sign-in state, status or the queue changes. */
    fun interface Watcher {
        fun changed()
    }

    private const val TAG = "Scrobble"
    private const val PREFS = "spowotify_scrobble"
    private const val KEY_LASTFM_USER = "lastfm_user"
    private const val KEY_LASTFM_SESSION = "lastfm_session"
    private const val KEY_LASTFM_ON = "lastfm_on"
    private const val KEY_LB_USER = "lb_user"
    private const val KEY_LB_TOKEN = "lb_token"
    private const val KEY_LB_ON = "lb_on"
    private const val KEY_NOW_PLAYING = "now_playing"
    private const val KEY_STATUS = "status_"
    private const val KEY_LAST_SENT = "last_sent_"
    private const val VAULT_LASTFM = "scrobble:lastfm:session"
    private const val VAULT_LB = "scrobble:listenbrainz:token"

    /** How long the sign-in waits for the listener to allow access on last.fm. */
    private const val SIGN_IN_WAIT_MS = 5 * 60_000L
    private const val SIGN_IN_POLL_MS = 3_000L

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var queue: ScrobbleQueue

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val serial = Dispatchers.IO.limitedParallelism(1)
    private val sending = Mutex()
    private val session = ScrobbleSession()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val watchers = CopyOnWriteArrayList<Watcher>()
    private var timer: Job? = null
    private var signIn: Job? = null

    @Volatile
    private var started = false

    /** True while the browser sign-in to Last.fm is waiting for the listener. */
    @Volatile
    @JvmStatic
    var lastFmSignInPending = false
        private set

    private val lastFm by lazy {
        LastFmService(BuildConfig.LASTFM_API_KEY, BuildConfig.LASTFM_SECRET, { lastFmSession() })
    }
    private val listenBrainz by lazy { ListenBrainzService({ listenBrainzToken() }) }

    /** Starts listening to playback and sends anything left from earlier. Safe to call twice. */
    @JvmStatic
    fun start(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        queue = ScrobbleQueue(File(app.filesDir, "scrobble/pending.json"))
        PlaybackObserver.addListener(object : PlaybackObserver.Listener {
            override fun onSample(song: SongsModel, positionMs: Long, durationMs: Long) =
                sample(song, positionMs, durationMs)

            override fun onStopped() = session.onStopped()
        })
        scope.launch {
            delay(10_000)
            flush()
        }
        scope.launch {
            NetworkNoticeStore.state.map { it.offline }.distinctUntilChanged().collect { offline ->
                if (!offline) flushSoon(3_000)
            }
        }
    }

    // ── Playback ──────────────────────────────────────────────────────────

    private fun sample(song: SongsModel, positionMs: Long, durationMs: Long) {
        if (!anyEnabled()) return
        // A live radio station is not a track; its listens are not sent.
        if (com.music.spotui.radio.RadioDirectory.isRadio(song.url)) return
        // Audiobook chapters are not tracks either.
        if (com.music.spotui.audiobook.FreeAudiobooks.isChapter(song.url)) return
        val key = song.spotifyTrackId.ifBlank { song.url.ifBlank { "track:${song.id}" } }
        val events = session.onSample(key, { describe(song) }, positionMs, durationMs, System.currentTimeMillis())
        events.forEach { event ->
            when (event) {
                is ScrobbleSession.Event.NowPlaying -> if (nowPlayingEnabled()) {
                    val services = activeServices()
                    scope.launch(serial) { services.forEach { runCatching { it.nowPlaying(event.track) } } }
                }
                is ScrobbleSession.Event.Listen -> {
                    val ids = activeServices().map { it.id }
                    scope.launch(serial) {
                        queue.add(event.track, ids)
                        notifyWatchers()
                        flushSoon(2_000)
                    }
                }
            }
        }
    }

    private fun describe(song: SongsModel): ScrobbleTrack? {
        if (song.title.isBlank()) return null
        val spotifyId = song.spotifyTrackId.ifBlank {
            SPOTIFY_URL.find(song.url)?.groupValues?.get(1).orEmpty()
        }
        return ScrobbleTrack(
            artist = primaryArtist(song.singer),
            title = song.title.trim(),
            album = song.album.trim(),
            durationMs = song.durationMs.toLong().coerceAtLeast(0),
            spotifyId = spotifyId,
        )
    }

    private val SPOTIFY_URL = Regex("spotify:track:([0-9A-Za-z]{22})")

    /**
     * The first credited artist. The player joins several artists with commas; the services
     * match tracks best on the main artist.
     */
    internal fun primaryArtist(credit: String): String =
        credit.split(", ").firstOrNull()?.trim().orEmpty().ifBlank { credit.trim() }

    // ── Sending ───────────────────────────────────────────────────────────

    /** Sends whatever is due now, then waits for the next retry. */
    private fun flushSoon(delayMs: Long) {
        timer?.cancel()
        timer = scope.launch {
            delay(delayMs)
            flush()
        }
    }

    private suspend fun flush() = sending.withLock {
        if (!started) return@withLock
        if (NetworkNoticeStore.state.value.offline) return@withLock
        for (service in signedInServices()) {
            if (!enabled(service.id)) continue
            sendAll(service)
        }
        scheduleRetry()
        notifyWatchers()
    }

    private fun sendAll(service: ScrobbleService) {
        while (true) {
            val now = System.currentTimeMillis()
            val batch = queue.due(service.id, now, service.batchLimit)
            if (batch.isEmpty()) return
            when (val result = runCatching { service.submit(batch) }.getOrElse { SendResult.Retry(it.message ?: "error") }) {
                is SendResult.Done -> {
                    queue.remove(result.accepted + result.refused)
                    if (result.accepted.isNotEmpty()) {
                        prefs.edit().putLong(KEY_LAST_SENT + service.id, now).putString(KEY_STATUS + service.id, "").apply()
                    }
                    if (result.refused.isNotEmpty()) Log.w(TAG, "${service.name} refused ${result.refused.size} listens")
                    // A batch that was neither accepted nor refused cannot make progress.
                    if (result.accepted.isEmpty() && result.refused.isEmpty()) {
                        queue.postpone(batch.map { it.id }, now)
                        return
                    }
                }
                is SendResult.Retry -> {
                    queue.postpone(batch.map { it.id }, now, result.waitMs)
                    prefs.edit().putString(KEY_STATUS + service.id, result.reason).apply()
                    Log.i(TAG, "${service.name}: ${result.reason}; ${batch.size} listens wait")
                    return
                }
                is SendResult.SignedOut -> {
                    prefs.edit().putString(KEY_STATUS + service.id, STATUS_SIGNED_OUT).apply()
                    Log.w(TAG, "${service.name} needs a new sign-in: ${result.reason}")
                    return
                }
            }
        }
    }

    private fun scheduleRetry() {
        val next = signedInServices().filter { enabled(it.id) && status(it.id) != STATUS_SIGNED_OUT }
            .mapNotNull { queue.nextAttempt(it.id) }.minOrNull() ?: return
        val wait = (next - System.currentTimeMillis()).coerceAtLeast(1_000)
        timer?.cancel()
        timer = scope.launch {
            delay(wait)
            flush()
        }
    }

    // ── State for the settings page ───────────────────────────────────────

    const val STATUS_SIGNED_OUT = "signed_out"

    @JvmStatic
    fun lastFmAvailable(): Boolean = BuildConfig.LASTFM_API_KEY.isNotBlank() && BuildConfig.LASTFM_SECRET.isNotBlank()

    @JvmStatic
    fun lastFmUser(): String = if (started) prefs.getString(KEY_LASTFM_USER, "").orEmpty() else ""

    @JvmStatic
    fun listenBrainzUser(): String = if (started) prefs.getString(KEY_LB_USER, "").orEmpty() else ""

    @JvmStatic
    fun enabled(service: String): Boolean = started && when (service) {
        LastFmService.LASTFM -> prefs.getBoolean(KEY_LASTFM_ON, true) && lastFmSession().isNotBlank()
        ListenBrainzService.LISTENBRAINZ -> prefs.getBoolean(KEY_LB_ON, true) && listenBrainzToken().isNotBlank()
        else -> false
    }

    @JvmStatic
    fun setEnabled(service: String, on: Boolean) {
        if (!started) return
        prefs.edit().putBoolean(if (service == LastFmService.LASTFM) KEY_LASTFM_ON else KEY_LB_ON, on).apply()
        if (on) flushSoon(500)
        notifyWatchers()
    }

    @JvmStatic
    fun nowPlayingEnabled(): Boolean = started && prefs.getBoolean(KEY_NOW_PLAYING, true)

    @JvmStatic
    fun setNowPlayingEnabled(on: Boolean) {
        if (started) prefs.edit().putBoolean(KEY_NOW_PLAYING, on).apply()
    }

    /** The last problem reported by [service], [STATUS_SIGNED_OUT], or an empty string. */
    @JvmStatic
    fun status(service: String): String = if (started) prefs.getString(KEY_STATUS + service, "").orEmpty() else ""

    /** When [service] last accepted listens, in wall-clock milliseconds, or 0. */
    @JvmStatic
    fun lastSent(service: String): Long = if (started) prefs.getLong(KEY_LAST_SENT + service, 0) else 0

    /** Listens waiting for [service], or for every service when [service] is null. Reads a file. */
    @JvmStatic
    fun pending(service: String?): Int = if (started) queue.count(service) else 0

    /** Sends every waiting listen now, ignoring retry waits. */
    @JvmStatic
    fun sendNow() {
        if (!started) return
        scope.launch(serial) {
            queue.releaseAll()
            flushSoon(0)
        }
    }

    @JvmStatic
    fun watch(watcher: Watcher) {
        watchers += watcher
    }

    @JvmStatic
    fun unwatch(watcher: Watcher) {
        watchers -= watcher
    }

    private fun notifyWatchers() {
        main.post { watchers.forEach { runCatching { it.changed() } } }
    }

    private fun anyEnabled(): Boolean =
        enabled(LastFmService.LASTFM) || enabled(ListenBrainzService.LISTENBRAINZ)

    private fun signedInServices(): List<ScrobbleService> = buildList {
        if (lastFmAvailable() && lastFmSession().isNotBlank()) add(lastFm)
        if (listenBrainzToken().isNotBlank()) add(listenBrainz)
    }

    private fun activeServices(): List<ScrobbleService> =
        signedInServices().filter { enabled(it.id) && status(it.id) != STATUS_SIGNED_OUT }

    // The decrypted values are kept in memory: the sampler asks for them every few seconds and
    // a Keystore operation each time would be wasted work.
    @Volatile
    private var lastFmSessionCache: String? = null

    @Volatile
    private var listenBrainzTokenCache: String? = null

    private fun lastFmSession(): String = lastFmSessionCache
        ?: AccountVault.decrypt(prefs.getString(KEY_LASTFM_SESSION, "").orEmpty(), VAULT_LASTFM)
            .also { lastFmSessionCache = it }

    private fun listenBrainzToken(): String = listenBrainzTokenCache
        ?: AccountVault.decrypt(prefs.getString(KEY_LB_TOKEN, "").orEmpty(), VAULT_LB)
            .also { listenBrainzTokenCache = it }

    // ── Signing in ────────────────────────────────────────────────────────

    /**
     * Starts the Last.fm sign-in: asks for a token, opens last.fm in the browser where the
     * listener allows Spowotify, and waits up to five minutes for that permission.
     */
    @JvmStatic
    fun signInToLastFm(context: Context) {
        if (!started || !lastFmAvailable()) return
        signIn?.cancel()
        lastFmSignInPending = true
        notifyWatchers()
        signIn = scope.launch {
            val token = lastFm.requestToken()
            if (token == null) {
                finishSignIn(Lang.t("Last.fm could not be reached. Try again in a moment."), error = true)
                return@launch
            }
            main.post {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(lastFm.authorizeUrl(token)))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.onFailure { AppNotice.error(Lang.t("No browser is available to open last.fm.")) }
            }
            val until = System.currentTimeMillis() + SIGN_IN_WAIT_MS
            while (System.currentTimeMillis() < until) {
                delay(SIGN_IN_POLL_MS)
                when (val answer = lastFm.requestSession(token)) {
                    is LastFmService.SessionAnswer.Session -> {
                        prefs.edit()
                            .putString(KEY_LASTFM_USER, answer.user)
                            .putString(KEY_LASTFM_SESSION, AccountVault.encrypt(answer.key, VAULT_LASTFM))
                            .putBoolean(KEY_LASTFM_ON, true)
                            .putString(KEY_STATUS + LastFmService.LASTFM, "")
                            .apply()
                        lastFmSessionCache = answer.key
                        finishSignIn(Lang.t("Signed in to Last.fm as ${answer.user}"), error = false)
                        flushSoon(500)
                        return@launch
                    }
                    is LastFmService.SessionAnswer.Failed -> {
                        finishSignIn(Lang.t("Last.fm sign-in did not finish: ${answer.reason}"), error = true)
                        return@launch
                    }
                    LastFmService.SessionAnswer.NotYet -> Unit
                }
            }
            finishSignIn(Lang.t("Last.fm sign-in timed out. Try again when you are ready."), error = true)
        }
    }

    @JvmStatic
    fun cancelLastFmSignIn() {
        signIn?.cancel()
        lastFmSignInPending = false
        notifyWatchers()
    }

    private fun finishSignIn(message: String, error: Boolean) {
        lastFmSignInPending = false
        if (error) AppNotice.error(message) else AppNotice.success(message)
        notifyWatchers()
    }

    @JvmStatic
    fun signOutOfLastFm() {
        if (!started) return
        prefs.edit().remove(KEY_LASTFM_USER).remove(KEY_LASTFM_SESSION).remove(KEY_STATUS + LastFmService.LASTFM).apply()
        lastFmSessionCache = ""
        scope.launch(serial) {
            queue.clear(LastFmService.LASTFM)
            notifyWatchers()
        }
    }

    /** Checks [token] with ListenBrainz and keeps it when it is valid. */
    @JvmStatic
    fun connectListenBrainz(token: String) {
        if (!started) return
        val value = token.trim()
        if (value.isEmpty()) return
        scope.launch {
            when (val answer = listenBrainz.validate(value)) {
                is ListenBrainzService.TokenAnswer.Valid -> {
                    prefs.edit()
                        .putString(KEY_LB_USER, answer.user)
                        .putString(KEY_LB_TOKEN, AccountVault.encrypt(value, VAULT_LB))
                        .putBoolean(KEY_LB_ON, true)
                        .putString(KEY_STATUS + ListenBrainzService.LISTENBRAINZ, "")
                        .apply()
                    listenBrainzTokenCache = value
                    AppNotice.success(Lang.t("Connected to ListenBrainz as ${answer.user}"))
                    flushSoon(500)
                }
                is ListenBrainzService.TokenAnswer.Invalid -> AppNotice.error(Lang.t("ListenBrainz did not accept this token."))
                is ListenBrainzService.TokenAnswer.Unreachable -> AppNotice.error(Lang.t("ListenBrainz could not be reached. Try again in a moment."))
            }
            notifyWatchers()
        }
    }

    @JvmStatic
    fun disconnectListenBrainz() {
        if (!started) return
        prefs.edit().remove(KEY_LB_USER).remove(KEY_LB_TOKEN).remove(KEY_STATUS + ListenBrainzService.LISTENBRAINZ).apply()
        listenBrainzTokenCache = ""
        scope.launch(serial) {
            queue.clear(ListenBrainzService.LISTENBRAINZ)
            notifyWatchers()
        }
    }
}
