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

package com.music.spotui.play

import android.app.Application
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.CurrentSongState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Astra review L11: Smart Shuffle requests its picks for one list choice. When the listener
 * chooses a list again before the picks arrive (here a list that is still loading, which leaves
 * the queue, the song and its row unchanged), the picks are dropped.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SmartPickerChoiceTest {

    private val modeField = LocalShuffle::class.java.getDeclaredField("mode").apply { isAccessible = true }
    private var previousMode = -1

    @Before
    fun setUp() {
        previousMode = modeField.getInt(null)
        modeField.setInt(null, 2)
    }

    @After
    fun tearDown() {
        modeField.setInt(null, previousMode)
        LocalShuffle.adopt(null)
    }

    @Test
    fun picksForAnOlderListChoiceAreDropped() {
        val state = shuffled()
        val queue = LocalShuffle.queue(state)
        val choice = state.latestUserChoice()
        state.noteUserChoice()

        SmartPicker.insert(state, queue, 1, 0, choice, listOf(pick(98)))

        assertEquals(5, state.queue.value.size)
    }

    @Test
    fun picksForTheCurrentListChoiceAreInserted() {
        val state = shuffled()
        val queue = LocalShuffle.queue(state)
        val choice = state.latestUserChoice()

        SmartPicker.insert(state, queue, 1, 0, choice, listOf(pick(99)))

        assertEquals(6, state.queue.value.size)
    }

    private fun shuffled(): CurrentSongState {
        val state = CurrentSongState()
        val list = List(5) { song(it + 1) }
        state.replaceQueueByUser(list)
        state.updateSongState(list[0].coverUri, list[0].title, list[0].singer, false, list[0].id, 0, list[0].album)
        LocalShuffle.adopt(LocalShuffle.queue(state))
        return state
    }

    // Each test uses its own pick, because SmartPicker remembers the picks it has inserted.
    private fun pick(id: Int) = SmartPicker.Candidate().apply {
        song = Song.of(song(id))
        score = 1.0
    }

    private fun song(id: Int) = SongsModel(
        id = id,
        title = "Smart pick test $id",
        album = "Album",
        singer = "Artist $id",
        // A cover keeps the test away from the artwork lookup, which needs the running application.
        coverUri = "https://example.invalid/cover$id.jpg",
        url = "spotify:track:smartpick$id",
        durationMs = 200_000,
    )
}
