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

package com.music.spotui.data.entity

/**
 * Rich artist page data: header art, monthly listeners, biography, popular tracks with
 * play counts, discography and related artists. Filled from the connected account's
 * artist overview query.
 */
data class ArtistOverviewModel(
    val id: String = "",
    val name: String = "",
    val verified: Boolean = false,
    val monthlyListeners: Long? = null,
    val biography: String? = null,
    val headerImage: String = "",
    val avatarImage: String = "",
    val topTracks: List<ArtistTrackUi> = emptyList(),
    val popularReleases: List<AlbumsModel> = emptyList(),
    val appearsOn: List<AlbumsModel> = emptyList(),
    val relatedArtists: List<ArtistsModel> = emptyList(),
    // Every release by the artist, newest first, loaded after the overview. Empty until then
    // or when the request fails; the curated [popularReleases] stay the page preview.
    val discography: List<AlbumsModel> = emptyList(),
    // True while [discography] is still being requested after the overview was shown.
    val discographyPending: Boolean = false,
)

/** One popular track on an artist page, with its play count when the provider reports one. */
data class ArtistTrackUi(
    val song: SongsModel,
    val playcount: Long? = null,
)
