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
package com.music.spotui.ui.extensions

import androidx.compose.ui.graphics.Color
import com.music.spotui.stream.SettingsKit

/**
 * The fixed colours of the extension store and its pages: the true-black palette of the Settings
 * screens (SettingsKit), whose layout follows BitChord (GPL-3.0, credited in NOTICE.md). The store
 * keeps these colours whatever colours the listener picks for the rest of the app. The files of
 * this package import these values under the names of the app theme colours they replace.
 */
internal object StorePalette {
    val Background = Color(SettingsKit.BACKGROUND)
    val Surface = Color(SettingsKit.GROUP)
    val Raised = Color(SettingsKit.PRESSED)
    val Outline = Color(SettingsKit.LINE)
    val TextPrimary = Color(SettingsKit.TEXT)
    val TextSecondary = Color(SettingsKit.MUTED)
    val Faint = Color(SettingsKit.FAINT)
    val Accent = Color(SettingsKit.ACCENT)
    val Red = Color(SettingsKit.DANGER)
    /** Amber used for warnings, as in the download screens. */
    val Warning = Color(0xFFFF9F0A)
}
