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
package com.music.spotui.ui.components

import androidx.compose.runtime.compositionLocalOf
import com.music.spotui.data.entity.SongsModel

/**
 * The songs that a list page's header actions apply to. The playlist page provides it around its
 * header, so the download button there gets the whole list without passing it through every
 * header composable.
 */
val LocalQueueAllSongs = compositionLocalOf<(() -> List<SongsModel>)?> { null }
