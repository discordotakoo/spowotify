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

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import com.music.spotui.wear.shared.WearProtocol
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/**
 * Reads a song's audio from the phone over a Wear OS Data Layer channel.
 *
 * Each open sends one JSON request line naming the track and the byte range, and the phone
 * answers with an HTTP/1.1 response from its own sources and playback cache (the same responses it
 * gives a paired TV). Media items carry the track in their address:
 * `spowotify-phone://track/<id>?title=..&artist=..&album=..&durationMs=..`.
 */
@OptIn(UnstableApi::class)
class PhoneChannelDataSource(
    private val context: Context,
    private val phoneNode: () -> String?,
) : BaseDataSource(true) {

    /** Builds a data source for each player read. */
    class Factory(private val context: Context, private val phoneNode: () -> String?) : DataSource.Factory {
        override fun createDataSource(): DataSource = PhoneChannelDataSource(context.applicationContext, phoneNode)
    }

    private var uri: Uri? = null
    private var channel: ChannelClient.Channel? = null
    private var input: InputStream? = null
    private var remaining: Long = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val node = phoneNode() ?: throw DataSourceException(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        val client = Wearable.getChannelClient(context)
        try {
            val open = Tasks.await(client.openChannel(node, WearProtocol.STREAM_PATH), OPEN_TIMEOUT_S, TimeUnit.SECONDS)
            channel = open
            val out = Tasks.await(client.getOutputStream(open), OPEN_TIMEOUT_S, TimeUnit.SECONDS)
            val request = JSONObject()
            val address = dataSpec.uri
            request.put("spotifyId", address.lastPathSegment.orEmpty())
            for (key in listOf("title", "artist", "album", "durationMs")) {
                address.getQueryParameter(key)?.let { request.put(key, it) }
            }
            val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) "" else (dataSpec.position + dataSpec.length - 1).toString()
            request.put("range", "bytes=${dataSpec.position}-$end")
            out.write((request.toString() + "\n").toByteArray(Charsets.UTF_8))
            out.flush()
            val stream = Tasks.await(client.getInputStream(open), OPEN_TIMEOUT_S, TimeUnit.SECONDS)
            input = stream
            val head = readHead(stream)
            val status = head.firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
            val headers = head.drop(1).mapNotNull { line ->
                val colon = line.indexOf(':')
                if (colon <= 0) null else line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).trim()
            }.toMap()
            if (status != 200 && status != 206) {
                throw DataSourceException(
                    if (status == 404) PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND else PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
                )
            }
            if (status == 200 && dataSpec.position > 0) {
                // The phone did not honour the range: skip to the requested byte.
                skipFully(stream, dataSpec.position)
            }
            val length = headers["content-length"]?.toLongOrNull() ?: C.LENGTH_UNSET.toLong()
            remaining = when {
                length < 0 -> C.LENGTH_UNSET.toLong()
                status == 200 -> length - dataSpec.position
                else -> length
            }
            if (dataSpec.length != C.LENGTH_UNSET.toLong() && remaining != C.LENGTH_UNSET.toLong()) {
                remaining = minOf(remaining, dataSpec.length)
            }
        } catch (e: DataSourceException) {
            closeChannel()
            throw e
        } catch (e: Exception) {
            closeChannel()
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val stream = input ?: return C.RESULT_END_OF_INPUT
        val wanted = if (remaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), remaining).toInt()
        val n = try {
            stream.read(buffer, offset, wanted)
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        if (n < 0) return C.RESULT_END_OF_INPUT
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        closeChannel()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun closeChannel() {
        runCatching { input?.close() }
        input = null
        channel?.let { open -> runCatching { Wearable.getChannelClient(context).close(open) } }
        channel = null
    }

    /** The response's status line and header lines, up to the blank line. */
    private fun readHead(stream: InputStream): List<String> {
        val lines = ArrayList<String>()
        val line = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val b = stream.read()
            if (b < 0) throw IOException("The phone closed the stream")
            if (++total > MAX_HEAD_BYTES) throw IOException("Response head too long")
            if (b == '\n'.code) {
                val text = line.toString(Charsets.ISO_8859_1.name()).trimEnd('\r')
                line.reset()
                if (text.isEmpty()) return lines
                lines += text
            } else {
                line.write(b)
            }
        }
    }

    private fun skipFully(stream: InputStream, count: Long) {
        var left = count
        val scratch = ByteArray(16 * 1024)
        while (left > 0) {
            val n = stream.read(scratch, 0, minOf(scratch.size.toLong(), left).toInt())
            if (n < 0) throw IOException("Stream ended before the requested position")
            left -= n
        }
    }

    companion object {
        private const val OPEN_TIMEOUT_S = 25L
        private const val MAX_HEAD_BYTES = 16 * 1024

        /** The media address for [trackId] with the metadata the phone uses to find the song. */
        fun address(trackId: String, title: String, artist: String, album: String, durationMs: Long): Uri =
            Uri.Builder().scheme("spowotify-phone").authority("track").appendPath(trackId)
                .appendQueryParameter("title", title)
                .appendQueryParameter("artist", artist)
                .appendQueryParameter("album", album)
                .appendQueryParameter("durationMs", durationMs.toString())
                .build()
    }
}
