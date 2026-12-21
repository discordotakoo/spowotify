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

package com.music.spotui.playlistedit.cover

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Line icons for the cover editor, drawn here because the core icon set has none of them. Each is a
 * 24 by 24 outline that the icon's tint colours.
 */
internal object CoverIcons {
    private fun icon(name: String, width: Float = 2f, filled: (PathBuilder.() -> Unit)? = null, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
            if (filled != null) path(fill = SolidColor(Color.White), pathBuilder = filled)
        }.build()

    /** A price tag, for the Labels tool. */
    val Label: ImageVector by lazy {
        icon("CoverLabel", filled = {
            moveTo(8.5f, 7f)
            arcToRelative(1.5f, 1.5f, 0f, true, true, 0f, 3f)
            arcToRelative(1.5f, 1.5f, 0f, true, true, 0f, -3f)
            close()
        }) {
            moveTo(3.5f, 4.5f)
            lineTo(11.5f, 4f)
            lineTo(20.5f, 13f)
            lineTo(13f, 20.5f)
            lineTo(4f, 11.5f)
            close()
        }
    }

    /** A capital T, for the Text tool. */
    val Text: ImageVector by lazy {
        icon("CoverText", width = 2.4f) {
            moveTo(5f, 5.5f)
            lineTo(19f, 5.5f)
            moveTo(12f, 5.5f)
            lineTo(12f, 19.5f)
            moveTo(9f, 19.5f)
            lineTo(15f, 19.5f)
        }
    }

    /** A framed landscape, for the Image tool. */
    val Image: ImageVector by lazy {
        icon("CoverImage", filled = {
            moveTo(16f, 7.5f)
            arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, 3.2f)
            arcToRelative(1.6f, 1.6f, 0f, true, true, 0f, -3.2f)
            close()
        }) {
            moveTo(5f, 4f)
            lineTo(19f, 4f)
            quadTo(20f, 4f, 20f, 5f)
            lineTo(20f, 19f)
            quadTo(20f, 20f, 19f, 20f)
            lineTo(5f, 20f)
            quadTo(4f, 20f, 4f, 19f)
            lineTo(4f, 5f)
            quadTo(4f, 4f, 5f, 4f)
            close()
            moveTo(4.5f, 17f)
            lineTo(9.5f, 12f)
            lineTo(14f, 16.5f)
            lineTo(16f, 14.5f)
            lineTo(19.5f, 18f)
        }
    }

    /** A square half filled along its diagonal, for the Background tool. */
    val Background: ImageVector by lazy {
        icon("CoverBackground", filled = {
            moveTo(20f, 8f)
            lineTo(20f, 19f)
            quadTo(20f, 20f, 19f, 20f)
            lineTo(8f, 20f)
            close()
        }) {
            moveTo(5f, 4f)
            lineTo(19f, 4f)
            quadTo(20f, 4f, 20f, 5f)
            lineTo(20f, 19f)
            quadTo(20f, 20f, 19f, 20f)
            lineTo(5f, 20f)
            quadTo(4f, 20f, 4f, 19f)
            lineTo(4f, 5f)
            quadTo(4f, 4f, 5f, 4f)
            close()
        }
    }

    /** A smiling face, for the Stickers tool. */
    val Sticker: ImageVector by lazy {
        icon("CoverSticker", filled = {
            moveTo(9f, 8.6f)
            arcToRelative(1.3f, 1.3f, 0f, true, true, 0f, 2.6f)
            arcToRelative(1.3f, 1.3f, 0f, true, true, 0f, -2.6f)
            close()
            moveTo(15f, 8.6f)
            arcToRelative(1.3f, 1.3f, 0f, true, true, 0f, 2.6f)
            arcToRelative(1.3f, 1.3f, 0f, true, true, 0f, -2.6f)
            close()
        }) {
            moveTo(12f, 3.5f)
            arcToRelative(8.5f, 8.5f, 0f, true, true, 0f, 17f)
            arcToRelative(8.5f, 8.5f, 0f, true, true, 0f, -17f)
            close()
            moveTo(8.2f, 14.2f)
            quadTo(12f, 18f, 15.8f, 14.2f)
        }
    }

    /** A curved arrow pointing back. */
    val Undo: ImageVector by lazy {
        icon("CoverUndo") {
            moveTo(8.5f, 5f)
            lineTo(4f, 9.5f)
            lineTo(8.5f, 14f)
            moveTo(4f, 9.5f)
            lineTo(14.5f, 9.5f)
            curveTo(17.5f, 9.5f, 20f, 12f, 20f, 15f)
            curveTo(20f, 18f, 17.5f, 20f, 14.5f, 20f)
            lineTo(10f, 20f)
        }
    }

    /** A curved arrow pointing forward. */
    val Redo: ImageVector by lazy {
        icon("CoverRedo") {
            moveTo(15.5f, 5f)
            lineTo(20f, 9.5f)
            lineTo(15.5f, 14f)
            moveTo(20f, 9.5f)
            lineTo(9.5f, 9.5f)
            curveTo(6.5f, 9.5f, 4f, 12f, 4f, 15f)
            curveTo(4f, 18f, 6.5f, 20f, 9.5f, 20f)
            lineTo(14f, 20f)
        }
    }

    /** A bin. */
    val Delete: ImageVector by lazy {
        icon("CoverDelete") {
            moveTo(4f, 7f)
            lineTo(20f, 7f)
            moveTo(9.5f, 7f)
            lineTo(9.5f, 4.5f)
            lineTo(14.5f, 4.5f)
            lineTo(14.5f, 7f)
            moveTo(6.5f, 7f)
            lineTo(7.5f, 20f)
            lineTo(16.5f, 20f)
            lineTo(17.5f, 7f)
            moveTo(10.2f, 11f)
            lineTo(10.2f, 16f)
            moveTo(13.8f, 11f)
            lineTo(13.8f, 16f)
        }
    }

    /** Two overlapping squares. */
    val Duplicate: ImageVector by lazy {
        icon("CoverDuplicate") {
            moveTo(9f, 9f)
            lineTo(20f, 9f)
            lineTo(20f, 20f)
            lineTo(9f, 20f)
            close()
            moveTo(15f, 9f)
            lineTo(15f, 4f)
            lineTo(4f, 4f)
            lineTo(4f, 15f)
            lineTo(9f, 15f)
        }
    }

    /** An arrow rising to a bar: bring a layer to the front. */
    val Front: ImageVector by lazy {
        icon("CoverFront") {
            moveTo(5f, 4.5f)
            lineTo(19f, 4.5f)
            moveTo(12f, 20f)
            lineTo(12f, 9f)
            moveTo(7.5f, 13.5f)
            lineTo(12f, 9f)
            lineTo(16.5f, 13.5f)
        }
    }

    /** An arrow falling to a bar: send a layer to the back. */
    val Back: ImageVector by lazy {
        icon("CoverBack") {
            moveTo(5f, 19.5f)
            lineTo(19f, 19.5f)
            moveTo(12f, 4f)
            lineTo(12f, 15f)
            moveTo(7.5f, 10.5f)
            lineTo(12f, 15f)
            lineTo(16.5f, 10.5f)
        }
    }

    /** Lines aligned to the left. */
    val AlignLeft: ImageVector by lazy { lines("CoverAlignLeft", floatArrayOf(4f, 20f, 4f, 14f, 4f, 20f, 4f, 12f)) }

    /** Lines centred. */
    val AlignCenter: ImageVector by lazy { lines("CoverAlignCenter", floatArrayOf(4f, 20f, 7f, 17f, 4f, 20f, 8f, 16f)) }

    /** Lines aligned to the right. */
    val AlignRight: ImageVector by lazy { lines("CoverAlignRight", floatArrayOf(4f, 20f, 10f, 20f, 4f, 20f, 12f, 20f)) }

    private fun lines(name: String, spans: FloatArray): ImageVector = icon(name) {
        for (i in 0 until 4) {
            val y = 6f + i * 4f
            moveTo(spans[i * 2], y)
            lineTo(spans[i * 2 + 1], y)
        }
    }

    /** Four corners pointing outwards: fill the cover. */
    val Fill: ImageVector by lazy {
        icon("CoverFill") {
            moveTo(4f, 9f)
            lineTo(4f, 4f)
            lineTo(9f, 4f)
            moveTo(15f, 4f)
            lineTo(20f, 4f)
            lineTo(20f, 9f)
            moveTo(20f, 15f)
            lineTo(20f, 20f)
            lineTo(15f, 20f)
            moveTo(9f, 20f)
            lineTo(4f, 20f)
            lineTo(4f, 15f)
        }
    }

    /** Two arrows turning: rotate the gradient. */
    val Turn: ImageVector by lazy {
        icon("CoverTurn") {
            moveTo(19.5f, 12f)
            curveTo(19.5f, 16.1f, 16.1f, 19.5f, 12f, 19.5f)
            curveTo(9.6f, 19.5f, 7.5f, 18.4f, 6.1f, 16.6f)
            moveTo(4.5f, 12f)
            curveTo(4.5f, 7.9f, 7.9f, 4.5f, 12f, 4.5f)
            curveTo(14.4f, 4.5f, 16.5f, 5.6f, 17.9f, 7.4f)
            moveTo(18f, 3.5f)
            lineTo(18f, 7.5f)
            lineTo(14f, 7.5f)
            moveTo(6f, 20.5f)
            lineTo(6f, 16.5f)
            lineTo(10f, 16.5f)
        }
    }
}
