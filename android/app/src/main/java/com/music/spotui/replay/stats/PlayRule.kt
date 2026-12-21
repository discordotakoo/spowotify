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

import kotlin.math.min

/**
 * When listening to a track counts as a play in Replay.
 *
 * A track counts once half of it, or four minutes, has played, whichever comes first, and
 * never before thirty seconds. A track whose length is unknown counts after thirty seconds.
 * The live recorder ([ListeningRecorder]) and the history import ([HistoryImport]) both use
 * this one rule, so a play means the same thing in both sources.
 */
object PlayRule {

    /** Under half a minute is not a listen, however it ended. */
    const val FLOOR_MS = 30_000L

    /** Past four minutes, half a track is more listening than anyone disputes. */
    const val CEILING_MS = 4 * 60 * 1000L

    /** How long a track of [lengthMs] (0 or less when unknown) must play to count as a play. */
    fun threshold(lengthMs: Long): Long =
        if (lengthMs > 0) min(lengthMs / 2, CEILING_MS).coerceAtLeast(FLOOR_MS) else FLOOR_MS

    /** Whether [playedMs] of a track of [lengthMs] counts as a play. */
    fun counts(playedMs: Long, lengthMs: Long): Boolean = playedMs >= threshold(lengthMs)
}
