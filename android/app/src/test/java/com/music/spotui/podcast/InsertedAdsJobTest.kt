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

package com.music.spotui.podcast

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.music.spotui.cache.PlaybackCache
import com.music.spotui.di.SongPlayer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Runs whole [InsertedAds] checks against a local HTTP server that answers like a host that adds
 * advertisements: the episode's own parts are the same bytes in every copy, while the added parts
 * depend on the request. The player's cache is filled the way the player fills it (address as the
 * cache key, the player's User-Agent).
 *
 * Checked: on an unmetered network the added parts are found by comparing with a second copy; a
 * later episode on a metered network finds a known advertisement from the player's cached bytes
 * alone and makes no request; playing the first episode again uses the stored result without a
 * request.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InsertedAdsJobTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val instanceField = PlaybackCache::class.java.getDeclaredField("facade").apply { isAccessible = true }
    private var previousCache: Any? = null
    private lateinit var cache: SimpleCache
    private lateinit var server: ServerSocket

    /** Files the server answers with: path to (copy for the player, copy for a comparison request). */
    private val files = ConcurrentHashMap<String, Pair<ByteArray, ByteArray>>()
    private val playerRequests = ConcurrentHashMap<String, AtomicInteger>()
    private val comparisonRequests = ConcurrentHashMap<String, AtomicInteger>()

    // One frame of MPEG-1 Layer III at 44.1 kHz lasts 1152 / 44100 s, about 26.1 ms.
    private val adFrames = 1_149 // about 30 s
    private val adA1 = part(adFrames, seed = 101)
    private val adA2 = part(adFrames, seed = 102)
    private val adB1 = part(adFrames, seed = 201)
    private val adB2 = part(adFrames, seed = 202)
    private val c1 = part(4_594, seed = 1) // about 2 min
    private val c2 = part(4_594, seed = 2)
    private val c3 = part(2_297, seed = 3) // about 1 min
    private val d1 = part(4_594, seed = 11)
    private val d2 = part(2_297, seed = 12)

    @Before
    fun setUp() {
        InsertedAds.resetForTests()
        previousCache = instanceField.get(PlaybackCache)
        val folder = File(context.cacheDir, "inserted-ads-${System.nanoTime()}")
        cache = SimpleCache(folder, NoOpCacheEvictor(), StandaloneDatabaseProvider(context))
        instanceField.set(PlaybackCache, cache)
        server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                Thread { answer(socket) }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    @After
    fun tearDown() {
        InsertedAds.resetForTests()
        InsertedAds.unmeteredOverride = null
        SongPlayer.currentRequest = ""
        server.close()
        instanceField.set(PlaybackCache, previousCache)
        cache.release()
    }

    @Test
    fun findsAddedPartsThenRecognisesThemInLaterEpisodes() {
        // Episode A: the host adds an advertisement before the episode and one after its first
        // part, and chooses other advertisements for the comparison request.
        val fileA = mp3(adA1, c1, adA2, c2, c3)
        val copyA = mp3(adB1, c1, adB2, c2, c3)
        files["/a.mp3"] = fileA to copyA
        val urlA = url("/a.mp3")
        val listedA = ms(c1.size + c2.size + c3.size)
        val totalA = c1.size + c2.size + c3.size + 2 * adFrames
        cacheLikeThePlayer(urlA, limit = 1_000_000)

        InsertedAds.unmeteredOverride = { true }
        play("ep-a", urlA, totalA, listedA)
        awaitStored("ep-a")

        val expectedA = listOf(
            0L..ms(adFrames),
            ms(adFrames + c1.size)..ms(2 * adFrames + c1.size),
        )
        assertEquals(expectedA, ranges("ep-a"))
        assertEquals(1, comparisonRequests["/a.mp3"]?.get())

        // Episode B, on a metered network: the player cached the whole file, and one of episode
        // A's advertisements plays after its first part. It is found without any request.
        val fileB = mp3(d1, adA2, d2)
        files["/b.mp3"] = fileB to fileB
        val urlB = url("/b.mp3")
        cacheLikeThePlayer(urlB, limit = Int.MAX_VALUE)
        val requestsBefore = playerRequests["/b.mp3"]?.get() ?: 0

        InsertedAds.unmeteredOverride = { false }
        play("ep-b", urlB, d1.size + adFrames + d2.size, ms(d1.size + d2.size))
        awaitStored("ep-b")

        assertEquals(listOf(ms(d1.size)..ms(d1.size + adFrames)), ranges("ep-b"))
        assertEquals(requestsBefore, playerRequests["/b.mp3"]?.get() ?: 0)
        assertEquals(0, comparisonRequests["/b.mp3"]?.get() ?: 0)

        // Episode A again: the stored result for the same file is used without a request.
        val playerBefore = playerRequests["/a.mp3"]?.get() ?: 0
        InsertedAds.unmeteredOverride = { true }
        play("ep-a", urlA, totalA, listedA)
        val again = awaitSegments("ep-a")
        assertEquals(expectedA, again)
        Thread.sleep(500L)
        assertEquals(playerBefore, playerRequests["/a.mp3"]?.get() ?: 0)
        assertEquals(1, comparisonRequests["/a.mp3"]?.get())
    }

    @Test
    fun meteredNetworkWithNothingKnownFindsNothingAndRequestsNothing() {
        val file = mp3(adA1, c1, adA2, c2)
        files["/m.mp3"] = file to mp3(adB1, c1, adB2, c2)
        val url = url("/m.mp3")
        cacheLikeThePlayer(url, limit = Int.MAX_VALUE)
        val before = playerRequests["/m.mp3"]?.get() ?: 0

        InsertedAds.unmeteredOverride = { false }
        play("ep-m", url, 2 * adFrames + c1.size + c2.size, ms(c1.size + c2.size))
        awaitStored("ep-m")

        assertEquals(emptyList<LongRange>(), ranges("ep-m"))
        assertEquals(before, playerRequests["/m.mp3"]?.get() ?: 0)
        assertEquals(0, comparisonRequests["/m.mp3"]?.get() ?: 0)
    }

    // ---- helpers -------------------------------------------------------------------------

    private fun url(path: String) = "http://127.0.0.1:${server.localPort}$path"

    /**
     * Answers one HTTP/1.1 request on [socket]: the player's copy of the file, or the comparison
     * copy when the User-Agent names a podcast comparison. Ranges are not offered.
     */
    private fun answer(socket: Socket) {
        socket.use { s ->
            try {
                val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                val path = input.readLine()?.split(' ')?.getOrNull(1)?.substringBefore('?') ?: return
                var agent = ""
                while (true) {
                    val line = input.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("User-Agent:", ignoreCase = true)) agent = line.substringAfter(':').trim()
                }
                val comparison = agent.contains("podcast comparison")
                (if (comparison) comparisonRequests else playerRequests).getOrPut(path) { AtomicInteger() }.incrementAndGet()
                val out = s.getOutputStream()
                val pair = files[path]
                if (pair == null) {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                } else {
                    val body = if (comparison) pair.second else pair.first
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: audio/mpeg\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(body)
                }
                out.flush()
            } catch (_: Exception) {
                // The reader stopped early.
            }
        }
    }

    /** Frame time in milliseconds, as [Mp3FrameHashes.timeMs] gives it for these files. */
    private fun ms(frames: Int): Long = Mp3FrameHashes.framesToMs(frames.toLong(), 1152, 44_100)

    private fun play(episodeId: String, url: String, frames: Int, listedMs: Long) {
        SongPlayer.currentRequest = "episode:$episodeId"
        InsertedAds.observe(episodeId, ms(frames), 0L)
        InsertedAds.start(context, episodeId, url, listedMs)
    }

    private fun ranges(episodeId: String): List<LongRange> =
        InsertedAds.segments(context, episodeId).map { it.startMs..it.endMs }

    /** Waits until the check of [episodeId] stored its result, which is its last step. */
    private fun awaitStored(episodeId: String) {
        val prefs = context.getSharedPreferences("spowotify_inserted_ad_results", Context.MODE_PRIVATE)
        val until = System.currentTimeMillis() + 60_000L
        while (prefs.getString(episodeId, null) == null) {
            assertTrue("no result stored for $episodeId", System.currentTimeMillis() < until)
            Thread.sleep(50L)
        }
    }

    private fun awaitSegments(episodeId: String): List<LongRange> {
        val until = System.currentTimeMillis() + 20_000L
        while (true) {
            val found = ranges(episodeId)
            if (found.isNotEmpty()) return found
            assertTrue("no parts published for $episodeId", System.currentTimeMillis() < until)
            Thread.sleep(50L)
        }
    }

    /** Reads up to [limit] bytes of [url] through the playback cache the way the player does. */
    private fun cacheLikeThePlayer(url: String, limit: Int) {
        val upstream = DefaultHttpDataSource.Factory().setUserAgent(SongPlayer.STREAM_USER_AGENT)
        val source = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream).createDataSource()
        val spec = DataSpec.Builder().setUri(Uri.parse(url)).setKey(url).build()
        val buffer = ByteArray(64 * 1024)
        var read = 0
        try {
            source.open(spec)
            while (read < limit) {
                val n = source.read(buffer, 0, minOf(buffer.size, limit - read))
                if (n < 0) break
                read += n
            }
        } finally {
            source.close()
        }
        assertTrue(cache.isCached(url, 0L, minOf(read, 4_096).toLong()))
    }

    /** One separately encoded part: [frames] frames of random content. */
    private fun part(frames: Int, seed: Int): List<ByteArray> {
        val r = Random(seed)
        return List(frames) { i ->
            val padding = i % 3 == 1
            val frame = ByteArray(if (padding) 418 else 417)
            r.nextBytes(frame)
            byteArrayOf(0xFF.toByte(), 0xFB.toByte(), (0x90 or if (padding) 0x02 else 0).toByte(), 0xC4.toByte()).copyInto(frame)
            frame
        }
    }

    /** A file made of [parts] behind an ID3 tag. */
    private fun mp3(vararg parts: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0, 0, 0, 1, 0))
        out.write(ByteArray(128))
        parts.forEach { p -> p.forEach(out::write) }
        return out.toByteArray()
    }
}
