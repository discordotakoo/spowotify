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

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.util.Locale

/**
 * The name this phone or TV shows in other Spotify apps' device lists: the device name the owner
 * set in the system settings (for example "Galaxy A17"), else the maker and model. Several
 * phones and TVs running Spowotify on one account can then be told apart (GitHub issue 4).
 */
object ConnectDeviceName {

    private const val FALLBACK = "Spowotify"
    private const val MAX_LENGTH = 64

    @JvmStatic
    fun of(context: Context): String {
        val resolver = context.applicationContext.contentResolver
        val chosen = runCatching { Settings.Global.getString(resolver, Settings.Global.DEVICE_NAME) }.getOrNull()
        return clean(chosen) ?: clean(modelName(Build.MANUFACTURER, Build.MODEL)) ?: FALLBACK
    }

    /** "samsung" and "SM-A175F" become "Samsung SM-A175F"; a model that names its maker is kept as it is. */
    internal fun modelName(manufacturer: String?, model: String?): String {
        val m = model.orEmpty().trim()
        val maker = manufacturer.orEmpty().trim()
        if (m.isEmpty()) return maker.replaceFirstChar { it.titlecase(Locale.ROOT) }
        if (maker.isEmpty() || m.startsWith(maker, ignoreCase = true)) return m
        return maker.replaceFirstChar { it.titlecase(Locale.ROOT) } + " " + m
    }

    internal fun clean(value: String?): String? =
        value?.replace(Regex("[\\p{Cntrl}\"\\\\]"), " ")?.trim()?.take(MAX_LENGTH)?.takeIf { it.isNotEmpty() }
}
