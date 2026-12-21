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

package com.music.spotui.di

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * How the player retries a failed request for an extension's stream.
 *
 * The player's default policy retries a failed request up to about seven times, waiting up to
 * five seconds between attempts. For an extension stream whose address is looked up again on each
 * attempt, that meant one lookup per retry and about 20 s of silence before the next source was
 * asked, while the extension's server kept answering with an error status. When the server
 * answers with an error status (an HTTP 4xx or 5xx response), this policy retries once after
 * [RETRY_AFTER_SERVER_ERROR_MS], which also gives an expired address one fresh lookup, and then
 * ends the attempt so the next source in the order takes over. Other failures, such as a dropped
 * connection, keep the default retries.
 */
@OptIn(UnstableApi::class)
class ExtensionStreamRetryPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        retryDelayMs(serverStatus(loadErrorInfo.exception), loadErrorInfo.errorCount)
            ?: super.getRetryDelayMsFor(loadErrorInfo)

    companion object {
        /** The wait before the one retry after an error status. */
        const val RETRY_AFTER_SERVER_ERROR_MS = 500L

        /**
         * The wait before the next attempt after the [errorCount]th failure of a request whose
         * server answered [status], [C.TIME_UNSET] for no further attempt, or null when the
         * failure was not an error status and the default policy decides.
         */
        internal fun retryDelayMs(status: Int?, errorCount: Int): Long? = when {
            status == null || status < 400 -> null
            errorCount <= 1 -> RETRY_AFTER_SERVER_ERROR_MS
            else -> C.TIME_UNSET
        }

        /** The HTTP status of [error] or of one of its causes, or null when there is none. */
        internal fun serverStatus(error: Throwable?): Int? {
            var current = error
            var depth = 0
            while (current != null && depth < 8) {
                if (current is HttpDataSource.InvalidResponseCodeException) return current.responseCode
                current = current.cause
                depth++
            }
            return null
        }
    }
}
