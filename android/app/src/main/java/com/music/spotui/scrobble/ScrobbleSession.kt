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
package com.music.spotui.scrobble

import kotlin.math.min

/** A track as the scrobbling services receive it. */
data class ScrobbleTrack(
    val artist: String,
    val title: String,
    val album: String = "",
    /** Length in milliseconds, or 0 when unknown. */
    val durationMs: Long = 0,
    /** The catalog track id, sent to ListenBrainz as additional information when known. */
    val spotifyId: String = "",
    /** When the listen began, in Unix seconds. */
    val startedAt: Long = 0,
) {
    /** Whether the services can take this track: both an artist and a title are needed. */
    val usable: Boolean get() = artist.isNotBlank() && title.isNotBlank() && !artist.equals(UNKNOWN_ARTIST, true)

    companion object {
        /** The name the local library gives files without an artist tag. */
        const val UNKNOWN_ARTIST = "Unknown artist"
    }
}

/**
 * Decides, from regular player samples, when a track starts playing and when it has played long
 * enough to count as a listen.
 *
 * The rule is the one both Last.fm and ListenBrainz publish: a track longer than 30 seconds
 * counts once half of it, or 4 minutes, has played, whichever comes first. Played time is
 * measured from the sample clock, not from the position, so seeking forward does not count as
 * listening. A track whose length is unknown counts after 4 minutes. A replay of the same track
 * (the position goes back to the start after the listen counted, or after 30 seconds of play)
 * starts a new listen.
 *
 * The class holds no Android state, so the rules are covered by plain unit tests.
 */
class ScrobbleSession {

    /** What the services should be told after a sample. */
    sealed class Event {
        abstract val track: ScrobbleTrack

        /** [track] is now playing. */
        data class NowPlaying(override val track: ScrobbleTrack) : Event()

        /** [track] has played long enough to be submitted as a listen. */
        data class Listen(override val track: ScrobbleTrack) : Event()
    }

    private var key: String? = null
    private var track: ScrobbleTrack? = null
    private var lastSampleAt = 0L
    private var lastPositionMs = 0L
    private var playedMs = 0L
    private var counted = false
    private var paused = false

    /** Played time of the current listen, for tests and diagnostics. */
    val played: Long get() = playedMs

    /**
     * One sample while audio plays. [key] identifies the track (the same value on every sample
     * of one track), [describe] builds its description when a new listen starts, [positionMs]
     * and [durationMs] come from the player and [nowMs] is the wall clock.
     */
    fun onSample(
        key: String,
        describe: () -> ScrobbleTrack?,
        positionMs: Long,
        durationMs: Long,
        nowMs: Long,
    ): List<Event> {
        val replay = key == this.key && positionMs + REPLAY_JUMP_MS < lastPositionMs &&
            positionMs < REPLAY_START_MS && (counted || playedMs >= MIN_TRACK_MS)
        if (key != this.key || replay) {
            val described = describe() ?: return emptyList<Event>().also { reset(null) }
            val started = described.copy(
                durationMs = durationMs.takeIf { it > 0 } ?: described.durationMs,
                startedAt = (nowMs - positionMs.coerceAtLeast(0)) / 1000,
            )
            reset(key)
            track = started
            lastSampleAt = nowMs
            lastPositionMs = positionMs
            return if (started.usable) listOf(Event.NowPlaying(started)) else emptyList()
        }
        val current = track ?: return emptyList()
        val events = ArrayList<Event>(1)
        if (paused) {
            // The first sample after a pause anchors the clock again; the paused time is not
            // listening. The service is told the track is playing again.
            paused = false
            if (current.usable && !counted) events += Event.NowPlaying(current)
        } else {
            playedMs += (nowMs - lastSampleAt).coerceIn(0L, MAX_STEP_MS)
        }
        lastSampleAt = nowMs
        lastPositionMs = positionMs
        if (durationMs > 0 && current.durationMs != durationMs) track = current.copy(durationMs = durationMs)
        val length = track?.durationMs ?: 0L
        if (!counted && current.usable && qualifies(length, playedMs)) {
            counted = true
            events += Event.Listen(track ?: current)
        }
        return events
    }

    /** Playback paused or stopped. The listen continues if the same track resumes. */
    fun onStopped() {
        paused = true
    }

    private fun reset(newKey: String?) {
        key = newKey
        track = null
        playedMs = 0L
        counted = false
        paused = false
        lastPositionMs = 0L
    }

    companion object {
        /** Tracks this short or shorter are never submitted. */
        const val MIN_TRACK_MS = 30_000L

        /** A listen always counts after this much play. */
        const val MAX_THRESHOLD_MS = 4 * 60_000L

        /** The most one sample may add, so a late sample is counted but a long gap is not. */
        const val MAX_STEP_MS = 8_000L

        private const val REPLAY_JUMP_MS = 10_000L
        private const val REPLAY_START_MS = 15_000L

        /** How long a track of [lengthMs] (0 when unknown) must play to count as a listen. */
        fun threshold(lengthMs: Long): Long? = when {
            lengthMs <= 0 -> MAX_THRESHOLD_MS
            lengthMs <= MIN_TRACK_MS -> null
            else -> min(lengthMs / 2, MAX_THRESHOLD_MS)
        }

        fun qualifies(lengthMs: Long, playedMs: Long): Boolean {
            val needed = threshold(lengthMs) ?: return false
            return playedMs >= needed
        }
    }
}
