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

package com.music.spotui.auto

import android.content.Context
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.MediaItem
import com.music.spotui.stream.ThemeStore

/**
 * The colours and icons of the templated car screens.
 *
 * The colours come from the listener's own Spowotify palette (Customize > colours): the accent
 * for buttons, the playing row, the player controls and tabs, and the highlight for the current
 * lyric line. A host that does not take custom colours falls back to the car colours of the
 * SpowotifyCarAppTheme style (Midnight Iris).
 */
object CarStyle {

    /** Palette slots, as in ThemeStore.LABELS. */
    private const val SLOT_ACCENT = 6
    private const val SLOT_HIGHLIGHT = 8
    private const val SLOT_SURFACE = 1

    /** The listener's palette, or the default palette when the saved one cannot be read. */
    private fun palette(context: Context): IntArray =
        runCatching { ThemeStore.palette(ThemeStore.current(context)) }
            .getOrElse { ThemeStore.palette(ThemeStore.DEFAULT_PALETTE) }

    /** The accent: buttons, the playing row, the player controls and the selected tab. */
    fun accent(context: Context): CarColor = custom(palette(context)[SLOT_ACCENT])

    /** The highlight: the line being sung on the lyrics screen. */
    fun highlight(context: Context): CarColor = custom(palette(context)[SLOT_HIGHLIGHT])

    /** A dark surface in the palette's tone, for the selected tab background. */
    fun surface(context: Context): CarColor = custom(palette(context)[SLOT_SURFACE])

    /**
     * The selected tab's background: the accent mixed into the palette's surface, dark enough
     * for the tab's white text.
     */
    fun tabTone(context: Context): CarColor {
        val p = palette(context)
        return custom(mix(p[SLOT_SURFACE], p[SLOT_ACCENT], 0.4f))
    }

    /** [a] moved [amount] of the way towards [b], per channel. */
    private fun mix(a: Int, b: Int, amount: Float): Int {
        fun ch(shift: Int): Int {
            val x = (a shr shift) and 0xFF
            val y = (b shr shift) and 0xFF
            return (x + (y - x) * amount).toInt().coerceIn(0, 255) shl shift
        }
        return OPAQUE or ch(16) or ch(8) or ch(0)
    }

    /** The accent as an ARGB value. */
    fun accentArgb(context: Context): Int = palette(context)[SLOT_ACCENT]

    /** [argb] for both day and night: the car screens are always dark in Spowotify's colours. */
    private fun custom(argb: Int): CarColor = CarColor.createCustom(argb or OPAQUE, argb or OPAQUE)

    /** A white line icon from the app's drawables, which the host tints to fit its theme. */
    fun icon(context: CarContext, @DrawableRes id: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(context, id)).build()

    /** A line icon drawn in [color]. */
    fun tinted(context: CarContext, @DrawableRes id: Int, color: CarColor): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(context, id)).setTint(color).build()

    /**
     * The cover of [item] for a row or grid tile: its artwork address (a car artwork address
     * from CarArtwork, or one of the app's own drawables), or [fallback] when it has none.
     */
    fun cover(context: CarContext, item: MediaItem, @DrawableRes fallback: Int): CarIcon =
        cover(context, item.mediaMetadata.artworkUri, fallback)

    /** The picture at [uri], or [fallback] when there is none. */
    fun cover(context: CarContext, uri: Uri?, @DrawableRes fallback: Int): CarIcon {
        if (uri == null) return icon(context, fallback)
        return when (uri.scheme) {
            "content" -> CarIcon.Builder(IconCompat.createWithContentUri(uri)).build()
            "android.resource" -> {
                // The tree hands out the app's own icons as resource addresses.
                val id = uri.lastPathSegment?.toIntOrNull()
                    ?: context.resources.getIdentifier(uri.lastPathSegment, "drawable", context.packageName)
                if (id != 0) icon(context, id) else icon(context, fallback)
            }
            else -> icon(context, fallback)
        }
    }

    private const val OPAQUE = 0xFF000000.toInt()
}
