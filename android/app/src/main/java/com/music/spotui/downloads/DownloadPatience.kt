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
package com.music.spotui.downloads

import android.content.Context
import com.music.spotui.plugin.host.PluginHost
import com.music.spotui.plugins.SpowotifyPlugins
import com.music.spotui.stream.DownloadRules

/**
 * The "Wait for slow extensions" download setting. Some sources, lossless ones in particular,
 * take a long time to accept a download or to start sending the file. With the setting on, each
 * source gets 30 s to accept a download and 3 minutes without progress (instead of 5 s and 1
 * minute) before the next source in the Downloads order is asked, and a song may stay in progress
 * for 15 minutes. Playback is not affected. Off by default.
 */
object DownloadPatience {
    private const val PREFS = "spowotify_downloads"
    private const val KEY = "wait_for_slow_extensions"

    /** True when downloads wait for slow extensions. */
    @JvmStatic
    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    /** Turns the setting on or off and applies it to downloads that start from now on. */
    @JvmStatic
    fun set(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
        apply(context, SpowotifyPlugins.host)
    }

    /** Applies the saved setting to the download limits and to [host]'s dispatcher. */
    fun apply(context: Context, host: PluginHost?) {
        val on = enabled(context)
        DownloadRules.patient = on
        host?.dispatcher?.patientDownloads = on
    }
}
