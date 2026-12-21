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

package com.music.spotui.stream

import android.media.MediaMetadataRetriever
import com.music.spotui.plugin.api.v1.AudioMetadata
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Reads the facts the download path checks in a finished transfer before it is saved: the length
 * of its audio, and whether it holds lossless audio. Playback checks a stream the same way once
 * the player has prepared it (see [TrackIdentityCheck]).
 */
object DownloadFileCheck {
    /** Length of the audio in [file] in ms, or 0 when it cannot be read. */
    fun lengthMs(file: File): Long = runCatching {
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(file.absolutePath)
            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            reader.release()
        }
    }.getOrDefault(0L)

    /**
     * True when [file] holds lossless audio: a FLAC stream (after an optional ID3v2 tag), a WAV
     * file, or an MP4 file that the extension describes as ALAC. The extension's own description
     * is used only for MP4, because the container alone does not tell AAC from ALAC.
     */
    fun lossless(file: File, metadata: AudioMetadata?): Boolean {
        val head = readHead(file) ?: return false
        return when (containerOf(head)) {
            Container.FLAC, Container.WAV -> true
            Container.MP4 -> metadata?.codec.orEmpty().lowercase(Locale.ROOT) == "alac"
            Container.OTHER -> false
        }
    }

    /** The container a file starts with, read from its first bytes. */
    internal enum class Container { FLAC, WAV, MP4, OTHER }

    /** Identifies the container from [head], the first bytes after any ID3v2 tag. */
    internal fun containerOf(head: ByteArray): Container = when {
        head.size >= 4 && head.ascii(0, 4) == "fLaC" -> Container.FLAC
        head.size >= 12 && head.ascii(0, 4) == "RIFF" && head.ascii(8, 4) == "WAVE" -> Container.WAV
        head.size >= 8 && head.ascii(4, 4) == "ftyp" -> Container.MP4
        else -> Container.OTHER
    }

    /** Length of an ID3v2 tag that starts [head], including its 10-byte header, or 0. */
    internal fun id3Length(head: ByteArray): Long {
        if (head.size < 10 || head.ascii(0, 3) != "ID3") return 0L
        // The tag size is stored in four 7-bit bytes, and a footer adds another 10 bytes.
        var size = 0L
        for (i in 6..9) size = (size shl 7) or (head[i].toLong() and 0x7F)
        val footer = if (head[5].toInt() and 0x10 != 0) 10L else 0L
        return 10L + size + footer
    }

    private fun readHead(file: File): ByteArray? = runCatching {
        RandomAccessFile(file, "r").use { input ->
            val first = ByteArray(12)
            if (input.read(first) < 10) return@use null
            val skip = id3Length(first)
            if (skip == 0L) return@use first
            if (skip + 12 > input.length()) return@use null
            input.seek(skip)
            val head = ByteArray(12)
            if (input.read(head) < 4) null else head
        }
    }.getOrNull()

    private fun ByteArray.ascii(offset: Int, length: Int): String =
        String(this, offset, length, Charsets.ISO_8859_1)
}
