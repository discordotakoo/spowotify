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

/**
 * Remembers that the listener chose Lossless quality while no installed extension returns
 * lossless audio. Settings then opens the store on its Lossless filter instead of saving the
 * choice; once a lossless source is installed, the store offers to switch the remembered setting
 * (Wi-Fi or mobile data quality) to Lossless.
 */
object LosslessPrompt {
    private const val PREFS = "spowotify_lossless_prompt"
    private const val KEY = "pending_quality_key"

    /** Remembers [qualityKey] ("wifi_quality" or "cell_quality") as waiting for a lossless source. */
    @JvmStatic
    fun remember(context: Context, qualityKey: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, qualityKey).apply()
    }

    /** The quality setting waiting for a lossless source, or null. */
    fun pending(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)

    /** Forgets the waiting setting without changing it. */
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    /**
     * Switches the waiting quality setting to Lossless, or the Wi-Fi quality when
     * none is waiting, and forgets it.
     */
    fun switchToLossless(context: Context) {
        val settings = context.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE)
        val keys = when (pending(context)) {
            "cell_quality" -> listOf("stream_quality_cellular")
            "wifi_quality" -> listOf("stream_quality_wifi")
            else -> listOf("stream_quality_wifi")
        }
        settings.edit().apply { keys.forEach { putString(it, "LOSSLESS") } }.apply()
        clear(context)
    }

    /** True when the playback quality on Wi-Fi is Lossless. */
    fun losslessChosen(context: Context): Boolean =
        context.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE)
            .getString("stream_quality_wifi", "HIGH") == "LOSSLESS"
}
