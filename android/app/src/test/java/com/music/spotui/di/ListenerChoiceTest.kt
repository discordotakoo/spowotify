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

package com.music.spotui.di

import android.app.Application
import com.music.spotui.data.entity.SongsModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Review M14: starts the listener asks for within a list (a queue row, Next or Previous, the
 * pager, a widget queue jump, Replay, a media button or another device) count as choices, so a
 * media browser pick that is still loading its list does not replace them. Such a start does not
 * count as a new list, so autoplay of the current list is not stopped by it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ListenerChoiceTest {

    private fun song(id: Int) = SongsModel(
        id = id,
        title = "Song $id",
        album = "",
        singer = "Singer",
        coverUri = "",
        url = "spotify:track:$id",
        spotifyTrackId = "track$id",
    )

    @Test
    fun onlyMarkedListenerOriginsCount() {
        assertTrue(SongPlayer.isListenerChoice("user", "user"))
        assertTrue(SongPlayer.isListenerChoice("media-button", "media-button"))
        assertTrue(SongPlayer.isListenerChoice("remote", "remote"))
        // An unmarked start can be automatic; a failure skip reports its own origin.
        assertFalse(SongPlayer.isListenerChoice(null, "user"))
        assertFalse(SongPlayer.isListenerChoice("", "user"))
        assertFalse(SongPlayer.isListenerChoice("user", "auto-skip"))
        assertFalse(SongPlayer.isListenerChoice("auto", "auto"))
        assertFalse(SongPlayer.isListenerChoice("restore", "restore"))
    }

    @Test
    fun selectionWithinTheListSupersedesAPendingPickButNotTheList() {
        val state = CurrentSongState()
        val pending = state.noteUserChoice()
        val list = state.latestUserChoice()
        assertTrue(state.isLatestPendingChoice(pending))
        state.noteUserSelection()
        assertFalse("a queue row chosen meanwhile wins over the pick", state.isLatestPendingChoice(pending))
        assertTrue("autoplay of the current list continues", state.isLatestUserChoice(list))
    }

    @Test
    fun startedListCountsAsBothKindsAndAnEmptyListAsNeither() {
        val state = CurrentSongState()
        val pending = state.noteUserChoice()
        val list = state.latestUserChoice()
        state.startOrdered(emptyList())
        assertTrue(state.isLatestPendingChoice(pending))
        assertTrue(state.isLatestUserChoice(list))
        state.startOrdered(listOf(song(1), song(2)))
        assertFalse(state.isLatestPendingChoice(pending))
        assertFalse(state.isLatestUserChoice(list))
    }
}
