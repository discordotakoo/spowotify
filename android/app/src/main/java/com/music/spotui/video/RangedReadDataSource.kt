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
 * Reading a YouTube stream as a run of bounded ranges, with the total taken from the address's
 * "clen" value, follows BitChord's ChunkedDataSource (GPL-3.0, credited in NOTICE.md).
 */
package com.music.spotui.video

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.InterruptedIOException

/**
 * Reads a stream as consecutive bounded ranges of at most [rangeBytes] each, and presents them to
 * the player as one continuous read. YouTube's media servers send an open-ended request at about
 * playback speed and some of them refuse it outright, while each bounded range arrives at full
 * network speed; the player therefore asks for ranges so it can build a buffer.
 *
 * The total length comes from the address's `clen` value, which every YouTube media address
 * carries. An address without it is passed through unchanged.
 */
@OptIn(UnstableApi::class)
class RangedReadDataSource(
    private val upstream: DataSource,
    private val rangeBytes: Long,
) : DataSource {

    private var baseSpec: DataSpec? = null
    private var position = 0L
    private var bytesRemaining = 0L
    private var rangeRemaining = 0L
    private var rangeOpen = false
    private var passthrough = false

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        baseSpec = dataSpec
        position = dataSpec.position
        val total = totalLength(dataSpec.uri)
        if (total == null) {
            passthrough = true
            rangeOpen = true
            return upstream.open(dataSpec)
        }
        passthrough = false
        val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) total else minOf(total, position + dataSpec.length)
        bytesRemaining = (end - position).coerceAtLeast(0L)
        if (bytesRemaining > 0) openRange()
        return bytesRemaining
    }

    private fun openRange() {
        val length = minOf(rangeBytes, bytesRemaining)
        val spec = requireNotNull(baseSpec).buildUpon().setPosition(position).setLength(length).build()
        try {
            upstream.open(spec)
        } catch (e: Exception) {
            if (e !is InterruptedIOException) {
                val code = (e as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                Log.w(TAG, "range $position-${position + length - 1} refused for client " +
                    "${spec.uri.getQueryParameter("c")} (${code ?: e.javaClass.simpleName})")
            }
            throw e
        }
        rangeRemaining = length
        rangeOpen = true
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (passthrough) return upstream.read(buffer, offset, length)
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        // A range that ends early is opened again for the part that did not arrive; this is also
        // how the read moves on to the next range. The attempt limit stops a server that sends
        // nothing from holding the loader.
        repeat(MAX_EMPTY_RANGES) {
            if (rangeRemaining == 0L) {
                closeRange()
                openRange()
            }
            val read = upstream.read(buffer, offset, minOf(length.toLong(), rangeRemaining).toInt())
            if (read != C.RESULT_END_OF_INPUT) {
                position += read
                rangeRemaining -= read
                bytesRemaining -= read
                return read
            }
            rangeRemaining = 0L
        }
        return C.RESULT_END_OF_INPUT
    }

    private fun closeRange() {
        if (rangeOpen) {
            upstream.close()
            rangeOpen = false
        }
    }

    override fun getUri(): Uri? = upstream.uri ?: baseSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        closeRange()
        baseSpec = null
        bytesRemaining = 0L
        rangeRemaining = 0L
    }

    /** Creates ranged sources over [upstream]. */
    class Factory(
        private val upstream: DataSource.Factory,
        private val rangeBytes: Long,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = RangedReadDataSource(upstream.createDataSource(), rangeBytes)
    }

    companion object {
        private const val TAG = "SpowotifyVideo"

        /** Enough to recover from a short range, not enough to wait on a server that sends nothing. */
        private const val MAX_EMPTY_RANGES = 3

        /** The stream's total length from its `clen` value, or null when the address has none. */
        internal fun totalLength(uri: Uri): Long? =
            runCatching { uri.getQueryParameter("clen")?.toLongOrNull() }.getOrNull()?.takeIf { it > 0 }

        /**
         * A source factory for a YouTube stream: HTTP requests carry [headers] (the user agent of
         * the client that issued the address, and web origin headers where that client needs
         * them), and reads are split into ranges of [rangeBytes].
         */
        fun youTubeFactory(headers: Map<String, String>, rangeBytes: Long): DataSource.Factory {
            val agent = headers["User-Agent"]
            val http = DefaultHttpDataSource.Factory()
                .setConnectTimeoutMs(15_000)
                .setReadTimeoutMs(20_000)
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(headers.filterKeys { it != "User-Agent" })
            if (agent != null) http.setUserAgent(agent)
            return Factory(http, rangeBytes)
        }
    }
}
