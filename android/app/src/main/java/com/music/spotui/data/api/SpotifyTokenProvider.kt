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

package com.music.spotui.data.api

import android.content.Context
import android.util.Log
import com.metrolist.spotify.Spotify
import com.metrolist.spotify.SpotifyAuth
import com.metrolist.spotify.models.SpotifyInternalToken
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

/**
 * Keeps the [Spotify] client supplied with a valid web access token.
 *
 * A token is minted from the stored `sp_dc` cookie (and the optional `sp_key`
 * cookie) through [SpotifyAuth.fetchAccessToken]. The token is reused until
 * one minute before its reported expiry, after which the next call mints a new
 * one. Calls are serialised so that concurrent callers share one request.
 *
 * Each token is bound to the session it was minted for. [SpotifySession.setSpDc] brackets
 * a change of the stored cookie with [beginSessionChange] and [endSessionChange]; the token
 * of the previous session is dropped at once, and a token whose request started before the
 * change is discarded when it arrives instead of being installed for the new session.
 */
object SpotifyTokenProvider {
    private const val TAG = "SpotifyTokenProvider"

    /** Refresh margin before the reported expiry, in milliseconds. */
    private const val EXPIRY_MARGIN_MS = 60_000L

    /**
     * Minimum time a freshly fetched token is reused before another fetch is attempted.
     * Prevents a tight refresh loop when the token endpoint returns a cached token whose
     * remaining lifetime is already inside [EXPIRY_MARGIN_MS].
     */
    private const val MIN_TOKEN_REUSE_MS = 30_000L

    /** Cooldown after a 401 primary token failure for the same sp_dc cookie. */
    private const val PRIMARY_401_COOLDOWN_MS = 60_000L

    /** How often [ensureToken] waits for a running session change, and for how long each time. */
    private const val SESSION_WAIT_ATTEMPTS = 50
    private const val SESSION_WAIT_MS = 20L

    private val mutex = Mutex()
    private val publicMutex = Mutex()

    /** Guards the token, its binding and the session counter against each other. */
    private val bindLock = Any()

    /** Counts session changes. The value is odd while a change is in progress. */
    private val sessionEpoch = AtomicLong()

    /** The primary token installed for the current session, and the session count it belongs to. */
    @Volatile
    private var boundToken: String? = null

    @Volatile
    private var boundEpoch: Long = -1L

    private enum class Mint { OK, FAILED, SESSION_CHANGED }

    /** The request that mints a token from the session cookies; tests replace it. */
    @Volatile
    internal var tokenSource: suspend (spDc: String, spKey: String) -> Result<SpotifyInternalToken> =
        { spDc, spKey -> SpotifyAuth.fetchAccessToken(spDc, spKey) }

    @Volatile
    private var expiresAtMs: Long = 0L
    private var primary401AtMs: Long = 0L
    private var failedSpDc: String = ""

    @Volatile
    private var publicToken: String? = null

    @Volatile
    private var publicExpiresAtMs: Long = 0L

    internal fun effectiveExpiryMs(reportedExpiryMs: Long, nowMs: Long): Long =
        maxOf(reportedExpiryMs, nowMs + EXPIRY_MARGIN_MS + MIN_TOKEN_REUSE_MS)

    /**
     * Returns true when [Spotify] holds a token that is still valid for the current
     * session or when a new token was minted for it. Returns false when no `sp_dc`
     * cookie is stored or when the token request fails. While the session changes,
     * the call waits for the change to finish and then serves the new session.
     */
    suspend fun ensureToken(context: Context): Boolean {
        repeat(SESSION_WAIT_ATTEMPTS) {
            val epoch = sessionEpoch.get()
            if ((epoch and 1L) == 1L) {
                delay(SESSION_WAIT_MS)
                return@repeat
            }
            when (mintFor(context, epoch)) {
                Mint.OK -> return true
                Mint.FAILED -> return false
                Mint.SESSION_CHANGED -> Unit
            }
        }
        return false
    }

    /** Makes sure a token of the session counted as [epoch] is installed; see [ensureToken]. */
    private suspend fun mintFor(context: Context, epoch: Long): Mint = mutex.withLock {
        val now = System.currentTimeMillis()
        if (sessionEpoch.get() != epoch) return@withLock Mint.SESSION_CHANGED
        if (holdsValidToken(now)) return@withLock Mint.OK
        val spDc = SpotifySession.spDc(context)
        if (spDc.isBlank()) {
            Log.w(TAG, "No sp_dc cookie set — Spotify data unavailable")
            synchronized(bindLock) {
                if (sessionEpoch.get() == epoch && Spotify.accessToken != null) {
                    dropTokenLocked()
                }
            }
            return@withLock Mint.FAILED
        }
        if (spDc == failedSpDc && now - primary401AtMs < PRIMARY_401_COOLDOWN_MS) {
            return@withLock Mint.FAILED
        }
        val spKey = SpotifySession.spKey(context)
        val res = tokenSource(spDc, spKey)
        com.music.spotui.stream.PlaybackStart.auditNetworkRequest(
            "token_refresh",
            "api/token",
            if (res.isSuccess) 200 else 0,
        )
        res.fold(
            onSuccess = { token ->
                val fetchDoneMs = System.currentTimeMillis()
                var previousToken: String? = null
                val installed = synchronized(bindLock) {
                    // A token requested before a session change belongs to the previous session.
                    if (sessionEpoch.get() != epoch) return@synchronized false
                    previousToken = Spotify.accessToken
                    failedSpDc = ""
                    primary401AtMs = 0L
                    expiresAtMs = effectiveExpiryMs(token.accessTokenExpirationTimestampMs, fetchDoneMs)
                    Spotify.accessToken = token.accessToken
                    boundToken = token.accessToken
                    boundEpoch = epoch
                    true
                }
                if (!installed) {
                    Log.d(TAG, "Discarded a token minted for a replaced session")
                    return@withLock Mint.SESSION_CHANGED
                }
                Log.d(TAG, "Spotify token refreshed")
                if (token.accessToken != previousToken) {
                    com.music.spotui.connect.ConnectManager.onTokenAvailable()
                }
                Mint.OK
            },
            onFailure = { error ->
                val sameSession = synchronized(bindLock) {
                    val same = sessionEpoch.get() == epoch
                    if (same && (error as? Spotify.SpotifyException)?.statusCode == 401) {
                        failedSpDc = spDc
                        primary401AtMs = System.currentTimeMillis()
                        if (Spotify.accessToken != null) dropTokenLocked()
                    }
                    same
                }
                Log.e(TAG, "Failed to fetch Spotify token", error)
                if (sameSession) Mint.FAILED else Mint.SESSION_CHANGED
            },
        )
    }

    /**
     * True when [Spotify] holds the token installed for the current session and it has not
     * reached the refresh margin. A token placed on [Spotify] by other code is not trusted.
     */
    private fun holdsValidToken(now: Long): Boolean = synchronized(bindLock) { validTokenLocked(now) != null }

    /** The token [holdsValidToken] accepts, or null; called with [bindLock] held. */
    private fun validTokenLocked(now: Long): String? {
        val epoch = sessionEpoch.get()
        val token = Spotify.accessToken
        val valid = (epoch and 1L) == 0L && token != null && token == boundToken && boundEpoch == epoch &&
            now < expiresAtMs - EXPIRY_MARGIN_MS
        return if (valid) token else null
    }

    private fun dropTokenLocked() {
        Spotify.accessToken = null
        boundToken = null
        boundEpoch = -1L
        expiresAtMs = 0L
    }

    /**
     * Starts a change of the stored session cookie. The token of the previous session is
     * dropped, token requests that are running are discarded when they finish, and
     * [ensureToken] waits until [endSessionChange] is called. Calls must not overlap;
     * [SpotifySession.setSpDc] serialises them.
     */
    internal fun beginSessionChange() {
        synchronized(bindLock) {
            sessionEpoch.incrementAndGet()
            dropTokenLocked()
            primary401AtMs = 0L
            failedSpDc = ""
        }
    }

    /** Ends the change started by [beginSessionChange]; the next token belongs to the new session. */
    internal fun endSessionChange() {
        synchronized(bindLock) {
            sessionEpoch.incrementAndGet()
        }
    }

    /**
     * Returns a bearer token suitable for read-only public catalog queries
     * (search, artist metadata, album pages). Uses the signed-in primary token
     * when available and falls back to a cached anonymous web-player token when
     * primary authentication is absent or rejected.
     */
    suspend fun ensureReadToken(context: Context): String? {
        if (ensureToken(context)) {
            val primary = synchronized(bindLock) { validTokenLocked(System.currentTimeMillis()) }
            if (!primary.isNullOrBlank()) return primary
        }
        return publicMutex.withLock {
            val now = System.currentTimeMillis()
            val cached = publicToken
            if (!cached.isNullOrBlank() && now < publicExpiresAtMs - EXPIRY_MARGIN_MS) {
                Spotify.publicAccessToken = cached
                return@withLock cached
            }
            val res = SpotifyAuth.fetchAnonymousToken()
            res.fold(
                onSuccess = { token ->
                    val fetchDoneMs = System.currentTimeMillis()
                    publicToken = token.accessToken
                    publicExpiresAtMs = effectiveExpiryMs(token.accessTokenExpirationTimestampMs, fetchDoneMs)
                    Spotify.publicAccessToken = token.accessToken
                    Log.d(TAG, "Anonymous catalog token refreshed")
                    token.accessToken
                },
                onFailure = { error ->
                    Log.w(TAG, "Failed to fetch anonymous catalog token", error)
                    null
                },
            )
        }
    }

    /**
     * Returns true when either a valid primary token or a valid anonymous
     * catalog token is ready on [Spotify] for read-only catalog requests.
     */
    suspend fun ensurePublicCatalogToken(context: Context): Boolean =
        !ensureReadToken(context).isNullOrBlank()

    /** Returns true when the primary token of the current session is held and has not reached the refresh margin. */
    fun isTokenValid(): Boolean = holdsValidToken(System.currentTimeMillis())

    /**
     * Returns the currently valid token for read-only catalog requests without
     * performing network I/O, or null when a refresh is needed.
     */
    fun currentReadToken(): String? {
        val now = System.currentTimeMillis()
        // The token and its validity are read together, so a session change in between cannot
        // pair one session's check with another session's token.
        val primary = synchronized(bindLock) { validTokenLocked(now) }
        if (!primary.isNullOrBlank()) {
            return primary
        }
        val anon = publicToken
        if (!anon.isNullOrBlank() && now < publicExpiresAtMs - EXPIRY_MARGIN_MS) {
            return anon
        }
        return null
    }

    /**
     * Marks cached tokens as expired so the next read request mints a fresh token.
     */
    fun invalidateReadToken() {
        synchronized(bindLock) {
            expiresAtMs = 0L
            primary401AtMs = 0L
            failedSpDc = ""
        }
        publicToken = null
        publicExpiresAtMs = 0L
        Spotify.publicAccessToken = null
    }

    /** Places [accessToken] as the current session's token; returns the token it replaced. */
    private fun installLocked(accessToken: String, expiresAtMs: Long, epoch: Long): String? {
        val previous = Spotify.accessToken
        failedSpDc = ""
        primary401AtMs = 0L
        this.expiresAtMs = effectiveExpiryMs(expiresAtMs, System.currentTimeMillis())
        Spotify.accessToken = accessToken
        boundToken = accessToken
        boundEpoch = epoch
        return previous
    }

    /**
     * Installs a token that the sign-in screen minted for the session cookie [spDc]. It is
     * installed only while [spDc] is still the stored cookie and no session change is in
     * progress; otherwise it is dropped and the next request mints a token for the stored
     * session. Returns true when the token was installed.
     */
    fun installSessionToken(context: Context, spDc: String, accessToken: String, expiresAtMs: Long): Boolean {
        var previousToken: String? = null
        synchronized(bindLock) {
            val epoch = sessionEpoch.get()
            if ((epoch and 1L) == 1L || accessToken.isBlank() || SpotifySession.spDc(context) != spDc.trim()) return false
            previousToken = installLocked(accessToken, expiresAtMs, epoch)
        }
        if (accessToken != previousToken) {
            com.music.spotui.connect.ConnectManager.onTokenAvailable()
        }
        return true
    }
}
