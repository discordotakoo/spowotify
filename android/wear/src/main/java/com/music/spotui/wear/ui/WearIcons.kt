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

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The watch app's icons, drawn on a 24-unit grid in the line style of the phone app's icons. */
object WearIcons {
    private fun filled(name: String, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (p in paths) addPath(addPathNodes(p), fill = SolidColor(Color.White))
        }.build()

    private fun line(name: String, width: Float, vararg paths: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            for (p in paths) {
                addPath(
                    addPathNodes(p),
                    stroke = SolidColor(Color.White),
                    strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    val Play = filled("play", "M8.2,5.2 C8.2,4.4 9.1,3.9 9.8,4.4 L19.2,10.9 C19.8,11.3 19.8,12.7 19.2,13.1 L9.8,19.6 C9.1,20.1 8.2,19.6 8.2,18.8 Z")
    val Pause = filled(
        "pause",
        "M6.5,5.5 Q6.5,4.5 7.5,4.5 L9.5,4.5 Q10.5,4.5 10.5,5.5 L10.5,18.5 Q10.5,19.5 9.5,19.5 L7.5,19.5 Q6.5,19.5 6.5,18.5 Z",
        "M13.5,5.5 Q13.5,4.5 14.5,4.5 L16.5,4.5 Q17.5,4.5 17.5,5.5 L17.5,18.5 Q17.5,19.5 16.5,19.5 L14.5,19.5 Q13.5,19.5 13.5,18.5 Z",
    )
    val Next = filled(
        "next",
        "M5,6.3 C5,5.5 5.9,5.1 6.5,5.6 L14.2,11.2 C14.8,11.6 14.8,12.4 14.2,12.8 L6.5,18.4 C5.9,18.9 5,18.5 5,17.7 Z",
        "M16.5,5.5 Q16.5,5 17,5 L18.5,5 Q19,5 19,5.5 L19,18.5 Q19,19 18.5,19 L17,19 Q16.5,19 16.5,18.5 Z",
    )
    val Previous = filled(
        "previous",
        "M19,6.3 C19,5.5 18.1,5.1 17.5,5.6 L9.8,11.2 C9.2,11.6 9.2,12.4 9.8,12.8 L17.5,18.4 C18.1,18.9 19,18.5 19,17.7 Z",
        "M7.5,5.5 Q7.5,5 7,5 L5.5,5 Q5,5 5,5.5 L5,18.5 Q5,19 5.5,19 L7,19 Q7.5,19 7.5,18.5 Z",
    )
    val Heart = line("heart", 1.8f, "M12,19.5 C7,16 3.8,13.1 3.8,9.4 C3.8,7 5.6,5.2 7.9,5.2 C9.6,5.2 11,6.1 12,7.6 C13,6.1 14.4,5.2 16.1,5.2 C18.4,5.2 20.2,7 20.2,9.4 C20.2,13.1 17,16 12,19.5 Z")
    val HeartFilled = filled("heartFilled", "M12,19.5 C7,16 3.8,13.1 3.8,9.4 C3.8,7 5.6,5.2 7.9,5.2 C9.6,5.2 11,6.1 12,7.6 C13,6.1 14.4,5.2 16.1,5.2 C18.4,5.2 20.2,7 20.2,9.4 C20.2,13.1 17,16 12,19.5 Z")
    val Queue = line("queue", 1.8f, "M4,6.5 L15,6.5", "M4,11.5 L15,11.5", "M4,16.5 L10,16.5", "M17.5,13.5 L17.5,19", "M15,16.5 L20,16.5")
    val Library = line("library", 1.8f, "M5,4.5 L5,19.5", "M9.5,4.5 L9.5,19.5", "M13.5,5.5 L18.5,19")
    val Mic = line("mic", 1.8f, "M12,3.5 C10.3,3.5 9,4.8 9,6.5 L9,11.5 C9,13.2 10.3,14.5 12,14.5 C13.7,14.5 15,13.2 15,11.5 L15,6.5 C15,4.8 13.7,3.5 12,3.5 Z", "M5.8,11 C5.8,14.4 8.6,17.2 12,17.2 C15.4,17.2 18.2,14.4 18.2,11", "M12,17.2 L12,20.5")
    val Watch = line("watch", 1.8f, "M8.5,7 L15.5,7 Q17.5,7 17.5,9 L17.5,15 Q17.5,17 15.5,17 L8.5,17 Q6.5,17 6.5,15 L6.5,9 Q6.5,7 8.5,7 Z", "M9,7 L9.8,3.8 L14.2,3.8 L15,7", "M9,17 L9.8,20.2 L14.2,20.2 L15,17")
    val Phone = line("phone", 1.8f, "M8.5,3.5 L15.5,3.5 Q17,3.5 17,5 L17,19 Q17,20.5 15.5,20.5 L8.5,20.5 Q7,20.5 7,19 L7,5 Q7,3.5 8.5,3.5 Z", "M11,17.8 L13,17.8")
    val Shuffle = line("shuffle", 1.8f, "M4,7 L7.5,7 C11,7 12,17 16.5,17 L20,17", "M4,17 L7.5,17 C9.2,17 10.3,15.2 11.2,13.2", "M13,10.5 C13.9,8.6 15,7 16.5,7 L20,7", "M17.5,4.5 L20,7 L17.5,9.5", "M17.5,14.5 L20,17 L17.5,19.5")
    val Repeat = line("repeat", 1.8f, "M5,11 L5,9.5 Q5,7 7.5,7 L19,7", "M16.5,4.5 L19,7 L16.5,9.5", "M19,13 L19,14.5 Q19,17 16.5,17 L5,17", "M7.5,19.5 L5,17 L7.5,14.5")
    val Back = line("back", 2f, "M14.5,5.5 L8,12 L14.5,18.5")
    val Folder = line("folder", 1.8f, "M4,7 Q4,5.5 5.5,5.5 L9.5,5.5 L11.5,7.5 L18.5,7.5 Q20,7.5 20,9 L20,17 Q20,18.5 18.5,18.5 L5.5,18.5 Q4,18.5 4,17 Z")
    val Note = line("note", 1.8f, "M9,17.5 L9,6 L18,4.5 L18,16", "M9,17.5 C9,19 7.9,20 6.5,20 C5.1,20 4,19 4,17.5 C4,16.1 5.1,15 6.5,15 C7.9,15 9,16.1 9,17.5 Z", "M18,16 C18,17.5 16.9,18.5 15.5,18.5 C14.1,18.5 13,17.5 13,16 C13,14.6 14.1,13.5 15.5,13.5 C16.9,13.5 18,14.6 18,16 Z")
    val More = filled(
        "more",
        "M6,10.5 A1.5,1.5 0 1 1 6,13.5 A1.5,1.5 0 1 1 6,10.5 Z",
        "M12,10.5 A1.5,1.5 0 1 1 12,13.5 A1.5,1.5 0 1 1 12,10.5 Z",
        "M18,10.5 A1.5,1.5 0 1 1 18,13.5 A1.5,1.5 0 1 1 18,10.5 Z",
    )
}
