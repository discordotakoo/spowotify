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
package com.music.spotui.extensions

import android.content.Context
import com.music.spotui.plugin.host.dispatch.PluginDispatcher

/**
 * The listener's choices for how the source orders are followed, stored in the private
 * preferences `spowotify_source_rules`:
 *
 * - Follow my order exactly: a tap asks the sources strictly one after another
 *   ([PluginDispatcher.strictOrder]). Off by default, so a tap may start a lower source that
 *   already holds the song on the phone, and asks the next source as well after 2 s.
 * - Find the best quality, for downloads only: every lossless source of the Lossless download
 *   order is asked and the best file is kept (the download search of
 *   [com.music.spotui.stream.PluginProviderBridge]). Off by default, because it takes longer.
 *   With it off, a Lossless download still asks every lossless source until one sends a lossless
 *   file, and only then the sources without lossless audio. Playback always takes the first source
 *   that has the song.
 */
object SourceRules {
    private const val PREFS = "spowotify_source_rules"
    private const val STRICT = "strict_order"
    /** The removed best-quality choice for playback; cleared when the download choice is saved. */
    private const val OLD_BEST_PLAY = "best_quality_play"
    private const val BEST_DOWNLOAD = "best_quality_download"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** True when a tap follows the order exactly. */
    @JvmStatic
    fun strict(context: Context): Boolean = prefs(context).getBoolean(STRICT, false)

    /** Saves the Follow my order exactly choice. */
    @JvmStatic
    fun setStrict(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(STRICT, on).apply()
    }

    /** True when Lossless downloads ask every lossless source and keep the best file. */
    @JvmStatic
    fun bestQuality(context: Context): Boolean = prefs(context).getBoolean(BEST_DOWNLOAD, false)

    /** Saves the Find the best quality choice for downloads. */
    @JvmStatic
    fun setBestQuality(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(BEST_DOWNLOAD, on).remove(OLD_BEST_PLAY).apply()
    }

    /**
     * Connects the choices to [dispatcher]. The dispatcher reads them on each request, so a change
     * applies to the next song without a restart.
     */
    fun install(context: Context, dispatcher: PluginDispatcher) {
        val app = context.applicationContext
        dispatcher.strictOrder = { strict(app) }
    }
}
