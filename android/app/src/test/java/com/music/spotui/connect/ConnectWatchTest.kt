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

package com.music.spotui.connect

import android.app.Application
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Review M32: Connect watches one player at a time. Watching a new player removes the listener
 * from the previous one, and the playback service removes the last one when it stops watching,
 * so a parked or released player keeps no listener that leads back to the service.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConnectWatchTest {

    /** Forwards to a real player and records the listeners that are currently registered. */
    private class Recording(player: Player) : ForwardingPlayer(player) {
        val listeners = LinkedHashSet<Player.Listener>()

        override fun addListener(listener: Player.Listener) {
            listeners += listener
            super.addListener(listener)
        }

        override fun removeListener(listener: Player.Listener) {
            listeners -= listener
            super.removeListener(listener)
        }
    }

    private val created = ArrayList<ExoPlayer>()

    private fun player(): Recording =
        Recording(ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build().also { created += it })

    @After
    fun tearDown() {
        ConnectManager.unwatchPlayer()
        created.forEach { it.release() }
        created.clear()
    }

    @Test
    fun watchingAnotherPlayerRemovesTheListenerFromThePreviousOne() {
        val first = player()
        val second = player()

        ConnectManager.watchPlayer(first)
        assertEquals(1, first.listeners.size)

        ConnectManager.watchPlayer(second)
        assertEquals(0, first.listeners.size)
        assertEquals(1, second.listeners.size)

        // Watching the same player again keeps a single listener on it.
        ConnectManager.watchPlayer(second)
        assertEquals(1, second.listeners.size)
    }

    @Test
    fun unwatchingRemovesTheLastListener() {
        val only = player()
        ConnectManager.watchPlayer(only)

        ConnectManager.unwatchPlayer()

        assertEquals(0, only.listeners.size)
    }
}
