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

import android.app.Application
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Checks the queue timeline that a car screen shows while the phone plays one song at a time. */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CarQueueTest {

    @Test
    fun theWindowStaysInsideTheQueue() {
        assertEquals(0..60, CarQueue.window(200, 0))
        assertEquals(40..110, CarQueue.window(200, 50))
        assertEquals(189..199, CarQueue.window(200, 199, before = 10, after = 60))
        assertEquals(197..199, CarQueue.window(200, 198, before = 1, after = 1))
        assertEquals(0..2, CarQueue.window(3, 1))
        assertTrue(CarQueue.window(0, 0).isEmpty())
        assertTrue(CarQueue.window(5, 5).isEmpty())
        assertTrue(CarQueue.window(5, -1).isEmpty())
    }

    private fun timeline(current: Int): CarQueue.QueueTimeline {
        val rows = 5..9
        val items = rows.map { MediaItem.Builder().setMediaId("queue/$it/${it * 10}").build() }
        val lengths = LongArray(items.size) { if (it == 1) C.TIME_UNSET else (it + 1) * 60_000_000L }
        return CarQueue.QueueTimeline(items, lengths, current, 123_000_000L, false, rows.map { CarQueue.RowId(it, it * 10) })
    }

    @Test
    fun everyRowIsOneWindowAndOnePeriod() {
        val timeline = timeline(current = 2)
        assertEquals(5, timeline.windowCount)
        assertEquals(5, timeline.periodCount)
        assertEquals(2, timeline.currentIndex)
        val window = Timeline.Window()
        for (index in 0 until timeline.windowCount) {
            timeline.getWindow(index, window)
            assertEquals("queue/${index + 5}/${(index + 5) * 10}", window.mediaItem.mediaId)
            assertEquals(index, window.firstPeriodIndex)
            assertEquals(index, window.lastPeriodIndex)
            assertEquals(CarQueue.RowId(index + 5, (index + 5) * 10), window.uid)
            val period = timeline.getPeriod(index, Timeline.Period(), true)
            assertEquals(window.uid, period.uid)
            assertEquals(index, timeline.getIndexOfPeriod(period.uid!!))
        }
    }

    @Test
    fun theCurrentRowTakesThePlayersLengthAndSeekability() {
        val timeline = timeline(current = 2)
        val window = Timeline.Window()
        timeline.getWindow(2, window)
        assertEquals(123_000_000L, window.durationUs)
        assertFalse(window.isSeekable)
        timeline.getWindow(1, window)
        assertEquals(C.TIME_UNSET, window.durationUs)
        assertTrue(window.isSeekable)
        timeline.getWindow(4, window)
        assertEquals(5 * 60_000_000L, window.durationUs)
    }

    @Test
    fun rebuiltTimelinesKeepTheIdsOfTheSameRows() {
        val before = timeline(current = 1)
        val after = timeline(current = 2)
        assertEquals(before.getUidOfPeriod(3), after.getUidOfPeriod(3))
        assertEquals(C.INDEX_UNSET, after.getIndexOfPeriod(CarQueue.RowId(99, 1)))
    }
}
