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
package com.music.spotui.nerd

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Checks the value formatting of Stats for nerds. */
class NerdStatsTest {

    @Test
    fun codecNames() {
        assertEquals("AAC-LC", NerdStats.codecName("audio/mp4a-latm", "mp4a.40.2"))
        assertEquals("AAC-HE v2", NerdStats.codecName("audio/mp4a-latm", "mp4a.40.29"))
        assertEquals("FLAC", NerdStats.codecName("audio/flac", null))
        assertEquals("Opus", NerdStats.codecName("audio/opus", ""))
        assertEquals("X-WAV", NerdStats.codecName("audio/x-wav", null))
        assertEquals("Unknown", NerdStats.codecName(null, null))
    }

    @Test
    fun ratesAndDepths() {
        assertEquals("44.1 kHz", NerdStats.sampleRate(44_100))
        assertEquals("48 kHz", NerdStats.sampleRate(48_000))
        assertEquals("", NerdStats.sampleRate(0))
        assertEquals(24, NerdStats.bitDepth(C.ENCODING_PCM_24BIT))
        assertEquals(32, NerdStats.bitDepth(C.ENCODING_PCM_FLOAT))
        assertNull(NerdStats.bitDepth(C.ENCODING_AAC_LC))
        assertEquals("32-bit float PCM", NerdStats.encodingName(C.ENCODING_PCM_FLOAT))
        assertEquals("", NerdStats.encodingName(C.ENCODING_INVALID))
    }

    @Test
    fun bitratesChannelsAndTime() {
        assertEquals("320 kbps", NerdStats.bitrate(320_000))
        assertEquals("1.4 Mbps", NerdStats.bitrate(1_411_200))
        assertEquals("Stereo", NerdStats.channels(2))
        assertEquals("5.1", NerdStats.channels(6))
        assertEquals("3 channels", NerdStats.channels(3))
        assertEquals("12.5 s", NerdStats.seconds(12_500))
        assertEquals("0.0 s", NerdStats.seconds(-4))
        assertEquals("512 KB", NerdStats.bufferSize(512 * 1024))
        assertEquals("38.1 MB", NerdStats.bufferSize(39_062 * 1024))
    }
}
