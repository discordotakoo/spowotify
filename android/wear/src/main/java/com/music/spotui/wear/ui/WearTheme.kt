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
package com.music.spotui.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import com.music.spotui.wear.R

/**
 * Spowotify's colours on the watch: true black, the Midnight Iris palette that new phone installs
 * start with, and the Montserrat type the phone app uses.
 */
object WearColors {
    val Black = Color(0xFF000000)
    val Surface = Color(0xFF191928)
    val SurfaceHigh = Color(0xFF25253B)
    val Line = Color(0xFF303048)
    val Text = Color(0xFFF2EEFF)
    val TextDim = Color(0xFFB2ACCC)
    val Accent = Color(0xFFBBA5FF)
    val Highlight = Color(0xFFF397CB)
    val OnAccent = Color(0xFF10101C)
    val Green = Color(0xFF1ED760)

    /** The cover colour the phone sent, made light enough to read on black; the accent otherwise. */
    fun coverTone(argb: Int): Color {
        if (argb == 0) return Accent
        val c = Color(argb or 0xFF000000.toInt())
        val light = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
        if (light >= 0.45f) return c
        // Mixed towards white until it reads on black.
        val t = ((0.45f - light) / 0.45f).coerceIn(0f, 0.75f)
        return Color(c.red + (1 - c.red) * t, c.green + (1 - c.green) * t, c.blue + (1 - c.blue) * t)
    }
}

val Montserrat = FontFamily(
    Font(R.font.montserrat_regular, FontWeight.Normal),
    Font(R.font.montserrat_bold, FontWeight.Bold),
)

@Composable
fun WearTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ColorScheme(
            primary = WearColors.Accent,
            onPrimary = WearColors.OnAccent,
            primaryContainer = WearColors.SurfaceHigh,
            onPrimaryContainer = WearColors.Text,
            secondary = WearColors.Highlight,
            background = WearColors.Black,
            onBackground = WearColors.Text,
            onSurface = WearColors.Text,
            onSurfaceVariant = WearColors.TextDim,
            surfaceContainer = WearColors.Surface,
            surfaceContainerHigh = WearColors.SurfaceHigh,
            surfaceContainerLow = WearColors.Black,
            outline = WearColors.Line,
        ),
        content = content,
    )
}
