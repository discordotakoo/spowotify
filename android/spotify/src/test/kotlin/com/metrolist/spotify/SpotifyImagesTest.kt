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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyImagesTest {
    private val hash = "f8141e891abf749375772343"
    private val small = "https://i.scdn.co/image/ab6765630000f68d$hash"
    private val medium = "https://i.scdn.co/image/ab67656300005f1f$hash"
    private val large = "https://i.scdn.co/image/ab6765630000ba8a$hash"

    @Test fun picksTheWidestImageWhateverTheOrder() {
        val images = listOf(
            SpotifyImage(url = "https://i.scdn.co/image/a", width = 64, height = 64),
            SpotifyImage(url = "https://i.scdn.co/image/c", width = 640, height = 640),
            SpotifyImage(url = "https://i.scdn.co/image/b", width = 300, height = 300),
        )
        assertEquals("https://i.scdn.co/image/c", SpotifyImages.largest(images))
    }

    @Test fun raisesASmallPodcastCoverToFullSize() {
        assertEquals(large, SpotifyImages.largest(listOf(SpotifyImage(url = small))))
        assertEquals(large, SpotifyImages.fullSize(medium))
        assertEquals(large, SpotifyImages.fullSize(large))
        assertEquals(
            "https://image-cdn-fa.spotifycdn.com/image/ab6765630000ba8a$hash",
            SpotifyImages.fullSize("https://image-cdn-fa.spotifycdn.com/image/ab67656300005f1f$hash"),
        )
    }

    @Test fun leavesOtherAddressesAlone() {
        val album = "https://i.scdn.co/image/ab67616d00004851$hash"
        assertEquals(album, SpotifyImages.fullSize(album))
        assertEquals("", SpotifyImages.fullSize(""))
        assertNull(SpotifyImages.largest(emptyList()))
    }
}
