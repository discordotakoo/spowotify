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

package com.music.spotui.video

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/**
 * Reads the opening of a YouTube audio stream and reduces it to the energy envelope that
 * [VersionAligner] compares. The file is read in bounded ranges with the headers of the client
 * that issued the address, as the media servers expect, and decoded with the platform's decoders.
 * Only the opening is read: about a megabyte for 45 seconds of sound.
 */
internal object AudioOpening {
    private const val TAG = "SpowotifyVideo"

    /** Length of the opening that is measured. */
    const val OPENING_MS = 45_000L

    /** Size of one range request. */
    private const val BLOCK_BYTES = 256 * 1024

    /** Most bytes one opening may read, so an unexpected file layout cannot read a whole video. */
    private const val MAX_BYTES = 6L * 1024 * 1024

    /**
     * The envelope of the first [OPENING_MS] of the stream at [url], or null when it cannot be
     * read or decoded. Blocking; call it off the main thread.
     */
    fun envelope(url: String, headers: Map<String, String>, lengthBytes: Long?): FloatArray? {
        val source = RangedHttpSource(url, headers, lengthBytes ?: -1L)
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(source)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()
            return decode(extractor, codec, format)
        } catch (e: Exception) {
            Log.w(TAG, "could not read the opening of a stream: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { source.close() }
        }
    }

    private fun decode(extractor: MediaExtractor, codec: MediaCodec, input: MediaFormat): FloatArray? {
        var sampleRate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var floatPcm = false
        var hopSamples = (sampleRate / 100).coerceAtLeast(1)
        val maxHops = (OPENING_MS / VersionAligner.HOP_MS).toInt() + VersionAligner.WINDOW_HOPS
        val energies = DoubleArray(maxHops)
        var hop = 0
        var inHop = 0
        var hopSum = 0.0
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (hop < maxHops && System.nanoTime() < deadline) {
            if (!inputDone) {
                val index = codec.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val buffer = codec.getInputBuffer(index) ?: return null
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0 || extractor.sampleTime > (OPENING_MS + 2_000L) * 1000L) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val out = codec.dequeueOutputBuffer(info, 10_000)
            when {
                out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val format = codec.outputFormat
                    sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floatPcm = format.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    hopSamples = (sampleRate / 100).coerceAtLeast(1)
                }
                out >= 0 -> {
                    val buffer = codec.getOutputBuffer(out)
                    if (buffer != null && info.size > 0) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val data = buffer.slice().order(ByteOrder.nativeOrder())
                        val frameBytes = channels * if (floatPcm) 4 else 2
                        val frames = info.size / frameBytes
                        for (f in 0 until frames) {
                            var mono = 0.0
                            for (c in 0 until channels) {
                                mono += if (floatPcm) data.getFloat((f * channels + c) * 4).toDouble()
                                else data.getShort((f * channels + c) * 2) / 32768.0
                            }
                            mono /= channels
                            hopSum += mono * mono
                            if (++inHop >= hopSamples) {
                                if (hop < maxHops) energies[hop] = hopSum
                                hop++
                                inHop = 0
                                hopSum = 0.0
                            }
                        }
                    }
                    codec.releaseOutputBuffer(out, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }
        if (hop < (VersionAligner.MIN_OVERLAP_MS / VersionAligner.HOP_MS)) return null
        return VersionAligner.envelope(energies.copyOf(minOf(hop, maxHops)), hopSamples)
    }

    /**
     * A media source over HTTP that reads [BLOCK_BYTES] ranges on demand and keeps the blocks it
     * read, so the extractor's small reads cost one request per block.
     */
    private class RangedHttpSource(
        private val url: String,
        private val headers: Map<String, String>,
        private var length: Long,
    ) : MediaDataSource() {
        private val blocks = HashMap<Long, ByteArray>()
        private var fetched = 0L

        override fun getSize(): Long = length

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            if (length in 0..position) return -1
            var copied = 0
            var at = position
            while (copied < size) {
                if (length in 0..at) break
                val index = at / BLOCK_BYTES
                val block = blocks[index] ?: fetch(index) ?: break
                val within = (at - index * BLOCK_BYTES).toInt()
                if (within >= block.size) break
                val count = minOf(size - copied, block.size - within)
                System.arraycopy(block, within, buffer, offset + copied, count)
                copied += count
                at += count
                if (block.size < BLOCK_BYTES) break
            }
            return if (copied == 0) -1 else copied
        }

        private fun fetch(index: Long): ByteArray? {
            if (fetched >= MAX_BYTES) throw IOException("opening read limit reached")
            val start = index * BLOCK_BYTES
            var end = start + BLOCK_BYTES - 1
            if (length > 0) end = minOf(end, length - 1)
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 15_000
                connection.instanceFollowRedirects = true
                headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
                connection.setRequestProperty("Range", "bytes=$start-$end")
                val code = connection.responseCode
                if (code != 206 && code != 200) throw IOException("HTTP $code")
                if (length < 0) {
                    connection.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.let { length = it }
                }
                val bytes = connection.inputStream.use { stream ->
                    if (code == 200 && start > 0) stream.skip(start)
                    val out = java.io.ByteArrayOutputStream(BLOCK_BYTES)
                    val chunk = ByteArray(16 * 1024)
                    var total = 0
                    while (total < BLOCK_BYTES) {
                        val read = stream.read(chunk, 0, minOf(chunk.size, BLOCK_BYTES - total))
                        if (read < 0) break
                        out.write(chunk, 0, read)
                        total += read
                    }
                    out.toByteArray()
                }
                fetched += bytes.size
                blocks[index] = bytes
                return bytes
            } finally {
                connection.disconnect()
            }
        }

        override fun close() {
            blocks.clear()
        }
    }
}
