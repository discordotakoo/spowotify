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

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi

/**
 * The part of the play queue that a car screen shows as its queue.
 *
 * The phone's player holds one song at a time, so its own timeline has a single item. While a
 * car is connected, the media session reports this timeline instead: up to [BEFORE] songs before
 * the current one and up to [AFTER] after it, with the current one marked, so the car's queue
 * lists the songs with their covers and a tap on one plays it.
 */
@UnstableApi
object CarQueue {
    /** Songs shown before the current one. */
    const val BEFORE = 10

    /** Songs shown after the current one. */
    const val AFTER = 60

    /**
     * The queue rows shown for a queue of [size] rows whose current row is [current]: from up
     * to [before] rows before it to up to [after] rows after it. Empty when [current] is not a
     * row of the queue.
     */
    fun window(size: Int, current: Int, before: Int = BEFORE, after: Int = AFTER): IntRange {
        if (size <= 0 || current !in 0 until size) return IntRange.EMPTY
        return (current - before).coerceAtLeast(0)..(current + after).coerceAtMost(size - 1)
    }

    /**
     * A timeline of [items], one window and one period each, with [current] as the playing
     * item. The current window takes the player's [currentDurationUs] and whether it can seek;
     * the others take their catalog length ([durationsUs], [C.TIME_UNSET] when unknown) and are
     * marked seekable, because starting another song always starts it from the beginning.
     * [uids] names each window and its period; a queue row keeps its id while the timeline is
     * rebuilt around it, so controllers do not take a rebuild for a change of song.
     */
    class QueueTimeline(
        private val items: List<MediaItem>,
        private val durationsUs: LongArray,
        private val current: Int,
        private val currentDurationUs: Long,
        private val currentSeekable: Boolean,
        private val uids: List<Any>,
    ) : Timeline() {

        init {
            require(items.size == durationsUs.size && items.size == uids.size) { "One length and one id per item" }
            require(items.isEmpty() || current in items.indices) { "The current item must be in the window" }
        }

        /** The index of the playing item. */
        val currentIndex: Int get() = current

        override fun getWindowCount(): Int = items.size

        override fun getPeriodCount(): Int = items.size

        private fun durationOf(index: Int): Long = if (index == current) currentDurationUs else durationsUs[index]

        private fun uidOf(index: Int): Any = uids[index]

        override fun getWindow(windowIndex: Int, window: Timeline.Window, defaultPositionProjectionUs: Long): Timeline.Window {
            val duration = durationOf(windowIndex)
            window.set(
                uidOf(windowIndex),
                items[windowIndex],
                null,
                C.TIME_UNSET,
                C.TIME_UNSET,
                C.TIME_UNSET,
                if (windowIndex == current) currentSeekable else true,
                false,
                null,
                0L,
                duration,
                windowIndex,
                windowIndex,
                0L,
            )
            return window
        }

        override fun getPeriod(periodIndex: Int, period: Timeline.Period, setIds: Boolean): Timeline.Period {
            val uid = uidOf(periodIndex)
            period.set(if (setIds) uid else null, if (setIds) uid else null, periodIndex, durationOf(periodIndex), 0L)
            return period
        }

        override fun getIndexOfPeriod(uid: Any): Int = uids.indexOf(uid).takeIf { it >= 0 } ?: C.INDEX_UNSET

        override fun getUidOfPeriod(periodIndex: Int): Any = uidOf(periodIndex)
    }

    /** The id of a queue row in the timeline: its row in the queue and the song it holds. */
    data class RowId(val row: Int, val songId: Int)
}
