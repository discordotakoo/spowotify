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

import com.music.spotui.plugin.api.v1.AudioMetadata
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks how the download path tells lossless files from compressed ones by their first bytes. */
class DownloadFileCheckTest {
    private fun file(vararg parts: ByteArray): File =
        File.createTempFile("download-check", ".part").apply {
            deleteOnExit()
            writeBytes(parts.fold(ByteArray(0)) { all, part -> all + part })
        }

    private fun ascii(text: String) = text.toByteArray(Charsets.ISO_8859_1)

    @Test
    fun flacIsLossless() {
        assertTrue(DownloadFileCheck.lossless(file(ascii("fLaC"), ByteArray(40)), null))
    }

    @Test
    fun flacAfterAnId3TagIsLossless() {
        // ID3v2.4 header with a 20-byte body, written as four 7-bit bytes.
        val tag = ascii("ID3") + byteArrayOf(4, 0, 0, 0, 0, 0, 20) + ByteArray(20)
        assertEquals(30L, DownloadFileCheck.id3Length(tag))
        assertTrue(DownloadFileCheck.lossless(file(tag, ascii("fLaC"), ByteArray(40)), null))
    }

    @Test
    fun wavIsLossless() {
        assertTrue(DownloadFileCheck.lossless(file(ascii("RIFF"), ByteArray(4), ascii("WAVE"), ByteArray(40)), null))
    }

    @Test
    fun mp4IsLosslessOnlyWhenDescribedAsAlac() {
        val mp4 = file(byteArrayOf(0, 0, 0, 32), ascii("ftypM4A "), ByteArray(40))
        assertFalse(DownloadFileCheck.lossless(mp4, AudioMetadata(container = "m4a", codec = "aac")))
        assertTrue(DownloadFileCheck.lossless(mp4, AudioMetadata(container = "m4a", codec = "alac")))
        // A FLAC description does not make an MP4 file lossless.
        assertFalse(DownloadFileCheck.lossless(mp4, AudioMetadata(container = "flac", codec = "flac", lossless = true)))
    }

    @Test
    fun otherFilesAreNotLossless() {
        assertFalse(DownloadFileCheck.lossless(file(ascii("OggS"), ByteArray(40)), AudioMetadata(lossless = true)))
        assertFalse(DownloadFileCheck.lossless(file(byteArrayOf(0xFF.toByte(), 0xFB.toByte()), ByteArray(40)), null))
        assertFalse(DownloadFileCheck.lossless(file(ascii("fL")), null))
    }
}
