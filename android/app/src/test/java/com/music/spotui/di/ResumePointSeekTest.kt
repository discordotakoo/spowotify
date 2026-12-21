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
import androidx.media3.exoplayer.ExoPlayer
import com.music.spotui.MyApplication
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Checks that a seek whose position cannot be read while the player buffers stays pending after
 * the timed retries, so the player becoming ready later still stores it (M19), and that
 * releasing the player drops it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ResumePointSeekTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private var exo: ExoPlayer? = null

    @Before
    fun setUp() {
        val app = MyApplication()
        ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible = true }.set(app, context)
        MyApplication::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, app)
        reset()
    }

    @After
    fun tearDown() {
        ResumePoint.forgetSeek()
        reset()
        exo?.release()
        exo = null
    }

    /**
     * The player buffers for longer than the retries last (the position cannot be read: the
     * player has not loaded the song yet). The seek is still saved when the player is ready.
     */
    @Test
    fun slowSeekIsSavedWhenThePlayerBecomesReady() {
        val query = "spotify:track:resume-slow-seek"
        val player = ExoPlayer.Builder(context).build().also { exo = it }
        songPlayerField("player").set(null, player)
        songPlayerField("boundState").set(null, CurrentSongState())
        SongPlayer.currentRequest = query
        player.seekTo(5_000L)

        ResumePoint.noteSeek()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        // Every timed retry has run; the seek still waits for the player.
        assertEquals(query, seekQuery())

        identities()[player] = SongPlayer.NativePlaybackIdentity(1L, query, null)
        ResumePoint.playerReady()

        assertNull(seekQuery())
        assertEquals(query, throttleField("query"))
        assertEquals(5_000L, throttleField("positionMs"))
    }

    /** Releasing the player drops a seek that still waits. */
    @Test
    fun releaseDropsAWaitingSeek() {
        SongPlayer.currentRequest = "spotify:track:resume-released"
        ResumePoint.noteSeek()
        assertEquals("spotify:track:resume-released", seekQuery())

        ResumePoint.forgetSeek()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))

        assertNull(seekQuery())
    }

    private fun reset() {
        SongPlayer.currentRequest = ""
        identities().clear()
        songPlayerField("player").set(null, null)
        songPlayerField("boundState").set(null, null)
    }

    private fun seekQuery(): String? =
        ResumePoint::class.java.getDeclaredField("seekQuery").apply { isAccessible = true }.get(ResumePoint) as String?

    private fun throttleField(name: String): Any? {
        val throttle = ResumePoint::class.java.getDeclaredField("throttle").apply { isAccessible = true }.get(ResumePoint)
        return ResumeThrottle::class.java.getDeclaredField(name).apply { isAccessible = true }.get(throttle)
    }

    private fun songPlayerField(name: String) =
        SongPlayer::class.java.getDeclaredField(name).apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    private fun identities() =
        songPlayerField("nativeIdentityByPlayer").get(null) as MutableMap<ExoPlayer, SongPlayer.NativePlaybackIdentity>
}
