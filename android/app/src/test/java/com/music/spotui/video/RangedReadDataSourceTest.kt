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

import android.app.Application
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.metrolist.innertube.models.YouTubeClient
import com.metrolist.music.utils.YTPlayerUtils
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ranged reads and request headers for YouTube streams played by the music video mode. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RangedReadDataSourceTest {

    /** Serves [bytes] for each opened range and records the ranges asked for. */
    private class FakeUpstream(private val bytes: ByteArray) : DataSource {
        val opened = mutableListOf<Pair<Long, Long>>()
        private var position = 0
        private var end = 0
        private var uri: Uri? = null

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            opened += dataSpec.position to dataSpec.length
            uri = dataSpec.uri
            position = dataSpec.position.toInt()
            end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) bytes.size else (position + dataSpec.length).toInt()
            return (end - position).toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= end) return C.RESULT_END_OF_INPUT
            val count = minOf(length, end - position)
            System.arraycopy(bytes, position, buffer, offset, count)
            position += count
            return count
        }

        override fun getUri(): Uri? = uri

        override fun close() = Unit
    }

    private fun readAll(source: DataSource): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(3)
        while (true) {
            val read = source.read(buffer, 0, buffer.size)
            if (read == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    @Test
    fun aStreamIsReadAsBoundedRangesUpToItsLength() {
        val bytes = ByteArray(10) { it.toByte() }
        val upstream = FakeUpstream(bytes)
        val source = RangedReadDataSource(upstream, rangeBytes = 4)
        val length = source.open(DataSpec(Uri.parse("https://r1.example.invalid/videoplayback?clen=10&c=VISIONOS")))
        assertEquals(10L, length)
        assertArrayEquals(bytes, readAll(source))
        assertEquals(listOf(0L to 4L, 4L to 4L, 8L to 2L), upstream.opened)
    }

    @Test
    fun aReadFromTheMiddleStartsThereAndKeepsToTheAskedLength() {
        val bytes = ByteArray(10) { it.toByte() }
        val upstream = FakeUpstream(bytes)
        val source = RangedReadDataSource(upstream, rangeBytes = 4)
        val spec = DataSpec.Builder()
            .setUri(Uri.parse("https://r1.example.invalid/videoplayback?clen=10"))
            .setPosition(3)
            .setLength(5)
            .build()
        assertEquals(5L, source.open(spec))
        assertArrayEquals(byteArrayOf(3, 4, 5, 6, 7), readAll(source))
        assertEquals(listOf(3L to 4L, 7L to 1L), upstream.opened)
    }

    @Test
    fun anAddressWithoutItsLengthIsPassedThrough() {
        val bytes = ByteArray(6) { it.toByte() }
        val upstream = FakeUpstream(bytes)
        val source = RangedReadDataSource(upstream, rangeBytes = 4)
        source.open(DataSpec(Uri.parse("https://example.invalid/file.mp4")))
        assertArrayEquals(bytes, readAll(source))
        assertEquals(listOf(0L to C.LENGTH_UNSET.toLong()), upstream.opened)
        assertNull(RangedReadDataSource.totalLength(Uri.parse("https://example.invalid/file.mp4?clen=0")))
    }

    @Test
    fun requestsRepeatTheClientNamedInTheAddress() {
        val fallback = YouTubeClient.ANDROID_VR_NO_AUTH
        val vision = YTPlayerUtils.streamHeadersFor("https://r1.example.invalid/videoplayback?c=VISIONOS&cver=0.1", fallback)
        assertEquals(YouTubeClient.VISIONOS.userAgent, vision["User-Agent"])
        assertFalse(vision.containsKey("Origin"))
        val web = YTPlayerUtils.streamHeadersFor("https://r1.example.invalid/videoplayback?c=WEB&cver=2", fallback)
        assertEquals(YouTubeClient.WEB.userAgent, web["User-Agent"])
        assertEquals("https://www.youtube.com", web["Origin"])
        assertEquals("https://www.youtube.com/", web["Referer"])
        val music = YTPlayerUtils.streamHeadersFor("https://r1.example.invalid/videoplayback?c=WEB_REMIX", fallback)
        assertEquals("https://music.youtube.com", music["Origin"])
        val vr = YTPlayerUtils.streamHeadersFor(
            "https://r1.example.invalid/videoplayback?c=ANDROID_VR&cver=${YouTubeClient.ANDROID_VR_1_43_32.clientVersion}",
            fallback,
        )
        assertEquals(YouTubeClient.ANDROID_VR_1_43_32.userAgent, vr["User-Agent"])
        val unknown = YTPlayerUtils.streamHeadersFor("https://r1.example.invalid/videoplayback?c=OTHER", fallback)
        assertEquals(fallback.userAgent, unknown["User-Agent"])
    }

    @Test
    fun narrowRangesForTheClientsThatNeedThem() {
        assertEquals(YTPlayerUtils.NARROW_STREAM_RANGE_BYTES, YTPlayerUtils.streamRangeBytesFor("https://x.invalid/v?c=ANDROID_VR"))
        assertEquals(YTPlayerUtils.NARROW_STREAM_RANGE_BYTES, YTPlayerUtils.streamRangeBytesFor("https://x.invalid/v?c=TVHTML5_SIMPLY_EMBEDDED_PLAYER"))
        assertEquals(YTPlayerUtils.STREAM_RANGE_BYTES, YTPlayerUtils.streamRangeBytesFor("https://x.invalid/v?c=VISIONOS"))
        assertEquals(4_096L, YTPlayerUtils.streamLength("https://x.invalid/v?clen=4096", null))
        assertNull(YTPlayerUtils.streamLength("https://x.invalid/v", null))
    }
}
