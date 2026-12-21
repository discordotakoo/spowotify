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

package com.metrolist.spotify

import com.metrolist.spotify.models.SpotifyImage

/**
 * Chooses the largest picture from the image lists the catalog returns. The catalog lists the
 * sizes of a cover in no fixed order, so the first entry is sometimes the 64 px thumbnail.
 */
object SpotifyImages {
    /** Image address prefix for podcast shows and episodes, followed by a size code. */
    private const val SHOW_PREFIX = "ab676563"

    /** Size codes for show and episode covers: 64 px, 300 px and 640 px. */
    private const val SHOW_64 = "0000f68d"
    private const val SHOW_300 = "00005f1f"
    private const val SHOW_640 = "0000ba8a"

    /**
     * The address of the widest image in [images], raised to the 640 px size when it is a
     * smaller podcast cover. When no image states its width, the first one is used.
     */
    fun largest(images: List<SpotifyImage>): String? {
        val widest = images.maxByOrNull { it.width ?: 0 }
        val chosen = if ((widest?.width ?: 0) > 0) widest else images.firstOrNull()
        return chosen?.url?.let(::fullSize)
    }

    /**
     * Returns [url] with a 64 px or 300 px podcast size code replaced by the 640 px code. Other
     * addresses are returned unchanged. The three sizes share the same image hash, so the larger
     * picture exists whenever the smaller one does.
     */
    fun fullSize(url: String): String {
        for (small in arrayOf(SHOW_64, SHOW_300)) {
            val marker = "/image/$SHOW_PREFIX$small"
            val at = url.indexOf(marker)
            if (at >= 0) {
                return url.substring(0, at) + "/image/$SHOW_PREFIX$SHOW_640" + url.substring(at + marker.length)
            }
        }
        return url
    }
}
