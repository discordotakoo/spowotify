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

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import com.music.spotui.MyApplication
import com.music.spotui.cast.CastDevice
import com.music.spotui.cast.CastMediaStatus
import com.music.spotui.cast.SpeakerCast
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.tvsync.PairedTv
import com.music.spotui.tvsync.TvCast
import com.music.spotui.tvsync.TvRemoteState
import com.music.spotui.tvsync.TvSyncCrypto
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Starts that move between the phone and another output. Astra review M54: returning from a
 * paused speaker loads the speaker's song on the phone at the speaker's position and keeps it
 * paused, so a later Play continues that song. Astra review M64: a start handed over with a
 * position while a TV is the output reaches the TV at that position and is used up there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OutputStartTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val a = song(1)
    private val b = song(2)
    private lateinit var state: CurrentSongState

    @Before
    fun setUp() {
        val app = MyApplication()
        ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible = true }.set(app, context)
        MyApplication::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, app)
        SongPlayer.appCtx = context
        SongPlayer.currentRequest = ""
        state = CurrentSongState()
        state.replaceQueueByUser(listOf(a, b))
        state.updateSongState(a.coverUri, a.title, a.singer, false, a.id, 0, a.album)
        SongPlayer.bindState(state)
    }

    @After
    fun tearDown() {
        set(SpeakerCast, "device", null)
        set(SpeakerCast, "status", null)
        set(SpeakerCast, "loadedSong", null)
        set(TvCast, "target", null)
        set(TvCast, "last", null)
        SongPlayer::class.java.getDeclaredField("boundState").apply { isAccessible = true }.set(null, null)
        restorePoint().clearStart()
        restorePoint().query = null
        restorePoint().positionMs = 0L
        SongPlayer.currentRequest = ""
        SongPlayer.appCtx = null
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun returnFromAPausedSpeakerLoadsItsSongPausedAtItsPosition() {
        set(SpeakerCast, "device", CastDevice("speaker", "Speaker", "Model", "127.0.0.1", 1, false))
        set(SpeakerCast, "appContext", context)
        set(SpeakerCast, "loadedSong", b)
        set(SpeakerCast, "status", CastMediaStatus(1, CastMediaStatus.PAUSED, "", 90_000L, 200_000L, b.url))

        SpeakerCast.returnToPhone(resumeHere = true)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(b.id, state.songId.value)
        assertEquals(b.url, SongPlayer.currentRequest)
        val token = SongPlayer::class.java.getDeclaredField("currentRequestToken").apply { isAccessible = true }
            .getLong(null)
        val paused = SongPlayer::class.java.getDeclaredField("userPausedRequestToken").apply { isAccessible = true }
            .getLong(null)
        assertEquals("loaded paused", token, paused)
        assertEquals(90_000L, SongPlayer.takeRestorePositionFor(b.url))
    }

    @Test
    fun handedOverStartReachesTheTvAtItsPosition() {
        val key = ByteArray(32) { 7 }
        val tv = TvReceiver(key)
        try {
            set(TvCast, "target", PairedTv("pair", "tv", "TV", "127.0.0.1", tv.port, Base64.getUrlEncoder().withoutPadding().encodeToString(key), 0L))
            set(TvCast, "last", TvRemoteState(playing = false))

            state.updateSongState(b.coverUri, b.title, b.singer, true, b.id, 1, b.album)
            SongPlayer.handOverStart(b.url, 90_000L)
            SongPlayer.markNextPlayOrigin("user")
            SongPlayer.playSong(b.url, context)

            assertEquals(90_000L, TvCast.positionMs())
            assertEquals("used up on the TV", 0L, restorePoint().storedTarget(null, b.url))
            assertEquals("the queue command the TV receives", 90_000L, tv.nextQueuePosition())

            // A start without a handed-over position begins at 0 there.
            state.updateSongState(a.coverUri, a.title, a.singer, true, a.id, 0, a.album)
            SongPlayer.markNextPlayOrigin("user")
            SongPlayer.playSong(a.url, context)
            assertEquals(0L, TvCast.positionMs())
            assertEquals(0L, tv.nextQueuePosition())
        } finally {
            tv.close()
        }
    }

    /**
     * A stand-in for a paired TV on this machine: it answers every request with 404 and decrypts
     * the remote commands it receives, so the queue command can be read back.
     */
    private class TvReceiver(private val key: ByteArray) : AutoCloseable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val commands = LinkedBlockingQueue<JSONObject>()
        val port: Int get() = server.localPort

        init {
            Thread {
                while (!server.isClosed) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    runCatching { socket.use { serve(it.getInputStream(), it.getOutputStream()) } }
                }
            }.apply { isDaemon = true }.start()
        }

        private fun serve(input: InputStream, output: OutputStream) {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) {
                val c = input.read()
                if (c < 0) return
                head.append(c.toChar())
            }
            val length = Regex("(?i)content-length: *(\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(body, read, length - read)
                if (n < 0) break
                read += n
            }
            if (head.startsWith("POST /v1/remote") && read == length) {
                commands.add(JSONObject(String(TvSyncCrypto.decryptAesGcm(key, body), Charsets.UTF_8)))
            }
            output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            output.flush()
        }

        /** The position of the next queue command, waiting up to 5 s for it. */
        fun nextQueuePosition(): Long {
            val until = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < until) {
                val command = commands.poll(100, TimeUnit.MILLISECONDS) ?: continue
                if (command.optString("cmd") == "playQueue") return command.getLong("positionMs")
            }
            throw AssertionError("no queue command reached the TV")
        }

        override fun close() {
            server.close()
        }
    }

    private fun set(owner: Any, name: String, value: Any?) {
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(null, value)
    }

    private fun restorePoint() =
        SongPlayer::class.java.getDeclaredField("restorePoint").apply { isAccessible = true }.get(null) as RestorePoint

    private fun song(id: Int) = SongsModel(
        id = id,
        title = "Output song $id",
        album = "Album",
        singer = "Artist",
        coverUri = "https://example.invalid/cover$id.jpg",
        url = "spotify:track:output$id",
        spotifyTrackId = "output$id",
        durationMs = 200_000,
    )
}
