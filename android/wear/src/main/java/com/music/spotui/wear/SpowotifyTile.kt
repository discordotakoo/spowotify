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
package com.music.spotui.wear

import android.content.Context
import android.os.SystemClock
import androidx.wear.tiles.TileService
import com.music.spotui.wear.tile.SpowotifyTileService

/** Asks the system to redraw the Spowotify tile when the song changes, at most every 5 seconds. */
object SpowotifyTile {
    private const val MIN_GAP_MS = 5_000L
    @Volatile private var lastTitle = ""
    @Volatile private var lastPlaying = false
    @Volatile private var lastAt = 0L

    fun changed(context: Context) {
        val now = PhoneLink.now.value
        if (now.title == lastTitle && now.playing == lastPlaying) return
        val at = SystemClock.elapsedRealtime()
        if (at - lastAt < MIN_GAP_MS && now.title == lastTitle) return
        lastTitle = now.title
        lastPlaying = now.playing
        lastAt = at
        runCatching { TileService.getUpdater(context.applicationContext).requestUpdate(SpowotifyTileService::class.java) }
    }
}
