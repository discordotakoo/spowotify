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

package com.music.spotui.net

import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.YouTubeLocale
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Prepares the built-in YouTube client when a YouTube lookup first needs it, instead of at every
 * app start. Creating the client builds its HTTP client, and the visitor data it uses to request
 * a playback token costs a network request; most sessions never look anything up on YouTube.
 */
object YouTubeSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var configured = false

    @Volatile
    private var visitorRequest: Deferred<Unit>? = null

    /**
     * Applies the device locale and anonymous mode before the first request, then starts the
     * visitor data request in the background so it runs alongside the search that follows.
     */
    fun prepare() {
        if (!configured) {
            synchronized(this) {
                if (!configured) {
                    val locale = Locale.getDefault()
                    YouTube.locale = YouTubeLocale(
                        gl = locale.country.takeIf { it.isNotBlank() } ?: "US",
                        hl = locale.language.takeIf { it.isNotBlank() } ?: "en",
                    )
                    // YouTube playback runs anonymously; age-gated official audio falls back to
                    // matching normal YouTube uploads instead of requiring sign-in.
                    YouTube.cookie = null
                    configured = true
                }
            }
        }
        startVisitorRequest()
    }

    /**
     * Waits for the visitor data, which the player needs to mint a playback token, for at most
     * [VISITOR_WAIT_MS]. Without it the player skips the client that needs the token and uses the
     * fallback clients. A failed request is tried again on the next lookup; a request that is
     * still running after the wait is cancelled, so the next lookup starts a new one instead of
     * waiting on a stalled connection.
     */
    suspend fun awaitVisitorData() {
        prepare()
        val request = visitorRequest ?: return
        val done = try {
            withTimeoutOrNull(VISITOR_WAIT_MS) { request.await() } != null
        } catch (e: CancellationException) {
            // The request was cancelled by another lookup's timeout; this lookup goes on unless
            // it was cancelled itself.
            currentCoroutineContext().ensureActive()
            false
        }
        if (!done) {
            synchronized(this) {
                if (visitorRequest === request && request.isActive) {
                    request.cancel()
                    visitorRequest = null
                }
            }
        }
    }

    /** How long a playback lookup waits for the visitor data before it continues without it. */
    private const val VISITOR_WAIT_MS = 5_000L

    private fun startVisitorRequest() {
        if (YouTube.visitorData != null) return
        synchronized(this) {
            val running = visitorRequest
            if (running != null && (running.isActive || YouTube.visitorData != null)) return
            visitorRequest = scope.async {
                YouTube.visitorData().getOrNull()?.let { YouTube.visitorData = it }
                Unit
            }
        }
    }
}
