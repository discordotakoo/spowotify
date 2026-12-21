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

package com.music.spotui.audio

import android.content.Context
import android.content.SharedPreferences
import com.music.spotui.MyApplication

/**
 * The "Play alongside other audio" setting (Settings > Playback, off by default).
 *
 * Android coordinates apps that play sound through audio focus: an app that holds focus is told to
 * pause or lower its volume when another app starts playing. With this setting on, Spowotify's
 * players do not request audio focus, so they keep playing at full volume next to other apps, and
 * other apps are not asked to pause for Spowotify. Pausing when headphones are unplugged is a
 * separate Android signal and is not affected.
 *
 * Every place that hands focus handling to a player asks [focus] instead of passing `true`
 * directly. Changing the setting calls [Listener]s so the active player is updated without a
 * restart.
 */
object PlayAlongside {
    /** Key in the `settings_prefs` store, shared with the Settings > Playback switch and backups. */
    const val KEY = "play_alongside_other_audio"
    private const val PREFS = "settings_prefs"

    @Volatile
    private var cached: Boolean? = null
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<Runnable>()
    private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    /** True when Spowotify should play without requesting audio focus. */
    @JvmStatic
    fun enabled(): Boolean {
        cached?.let { return it }
        val context = runCatching { MyApplication.instance }.getOrNull() ?: return false
        return enabled(context)
    }

    /** True when Spowotify should play without requesting audio focus. */
    @JvmStatic
    fun enabled(context: Context): Boolean {
        cached?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        watch(prefs)
        val value = prefs.getBoolean(KEY, false)
        cached = value
        return value
    }

    /**
     * Returns the focus flag to pass to `ExoPlayer.setAudioAttributes`. A player that would
     * normally manage audio focus ([requested] true) does so only while the setting is off.
     */
    @JvmStatic
    fun focus(requested: Boolean): Boolean = requested && !enabled()

    /** Saves the setting and applies it to the playing audio at once. */
    @JvmStatic
    fun set(context: Context, on: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        watch(prefs)
        prefs.edit().putBoolean(KEY, on).apply()
        update(on)
    }

    /** Registers [listener] to run (on the calling thread of the change) after the setting changes. */
    @JvmStatic
    fun addListener(listener: Runnable) {
        listeners.addIfAbsent(listener)
    }

    private fun update(on: Boolean) {
        if (cached == on) return
        cached = on
        for (listener in listeners) runCatching { listener.run() }
    }

    // A restored backup writes the preference directly; the listener keeps the cached value and
    // the players in step with it.
    @Synchronized
    private fun watch(prefs: SharedPreferences) {
        if (prefListener != null) return
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { shared, key ->
            if (key == KEY || key == null) update(shared.getBoolean(KEY, false))
        }
        prefListener = listener
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }
}
