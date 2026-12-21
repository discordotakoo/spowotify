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
package com.music.spotui.replay.stats

import android.content.Context

/**
 * Listening months recorded on other devices.
 *
 * BitChord merges months uploaded by the listener's other devices into the Replay.
 * Spowotify does not sync listening between devices yet, so this source is empty and
 * every Replay counts only this phone. [ListeningStats] keeps the merge points so a later
 * sync can fill them in without changing the charts.
 */
object PeerListening {
    fun init(context: Context) = Unit

    /** Other devices' copies of the month with key `yyyy-MM`. */
    fun buckets(month: String): List<StoredBucket> = emptyList()

    /** Months for which another device holds listening. */
    fun months(): List<java.time.YearMonth> = emptyList()
}
