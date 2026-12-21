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
package com.music.spotui.orpheon

import kotlin.math.abs

/**
 * Turns samples of the player (taken about once a second while music plays) into the `track`,
 * `playback` and `queue` events of the Orpheon extension API.
 *
 * `playback` events: `start` (reason `play` for the first song, `next` after one ended, `skip`
 * after one was skipped), `progress` (every 10 s actually played), `pause`, `resume`, `seek`
 * (a jump of more than 3 s, reason `forward` or `backward`), `skip` (the song left more than 5 s
 * before its end, reason `forward`, `backward` or `other`) and `end` (reason `finished` within
 * 5 s of the end, `stop` when playback stopped). A song that started leaves with exactly one
 * `skip` or `end`. `playedMs` counts the time actually played, seeks and pauses excluded.
 *
 * The tracker holds no Android state; [sample] returns the events to deliver.
 */
class OrpheonPlaybackTracker {

    /** One sample of the player. [song] is null when nothing is loaded. */
    data class Sample(
        val track: Map<String, Any?>?,
        val key: String?,
        val queueIndex: Int,
        val positionMs: Long,
        val durationMs: Long,
        val playing: Boolean,
        val origin: String,
        val providerId: String?,
        val upcoming: List<Map<String, Any?>>,
        val nowMs: Long,
        val elapsedMs: Long,
    )

    /** One event to deliver: its name (`track`, `playback`, `queue`) and its argument. */
    data class Event(val name: String, val argument: Map<String, Any?>)

    private var key: String? = null
    private var track: Map<String, Any?>? = null
    private var index = -1
    private var durationMs = 0L
    private var origin = ORIGIN_SPOTIFY
    private var providerId: String? = null
    private var lastPosition = 0L
    private var lastElapsed = 0L
    private var playing = false
    private var playedMs = 0L
    private var progressMarks = 0L
    private var ended = false
    private var queueKey: String? = null

    /** Reads [sample] and returns the events it causes, in order. */
    fun sample(sample: Sample): List<Event> {
        val out = ArrayList<Event>()
        if (sample.track == null || sample.key == null) {
            leave(out, sample, stopped = true)
            return out
        }
        if (sample.key != key) {
            val reason = when {
                track == null -> "play"
                leave(out, sample, stopped = false) -> "next"
                else -> "skip"
            }
            begin(out, sample, reason)
        } else {
            follow(out, sample)
        }
        queue(out, sample)
        return out
    }

    private fun begin(out: MutableList<Event>, sample: Sample, reason: String) {
        key = sample.key
        track = sample.track
        index = sample.queueIndex
        durationMs = sample.durationMs
        origin = sample.origin
        providerId = sample.providerId
        lastPosition = sample.positionMs
        lastElapsed = sample.elapsedMs
        playing = sample.playing
        playedMs = 0L
        progressMarks = 0L
        ended = false
        out += Event("track", sample.track!! + mapOf("origin" to origin, "providerId" to providerId))
        out += playback("start", sample, reason)
        if (!sample.playing) out += playback("pause", sample, null)
    }

    private fun follow(out: MutableList<Event>, sample: Sample) {
        if (ended) {
            // The song ended without the player moving on; a new start of the same song (repeat,
            // or the listener playing it again from the start) begins it again.
            if (sample.playing && sample.positionMs < END_WINDOW_MS) begin(out, sample, "play")
            return
        }
        if (sample.durationMs > 0) durationMs = sample.durationMs
        if (sample.origin != origin || sample.providerId != providerId) {
            origin = sample.origin
            providerId = sample.providerId
        }
        val wall = (sample.elapsedMs - lastElapsed).coerceAtLeast(0L)
        val moved = sample.positionMs - lastPosition
        val expected = if (playing) wall else 0L
        val jumped = abs(moved - expected) > SEEK_THRESHOLD_MS
        if (jumped) {
            out += playback("seek", sample, if (moved > expected) "forward" else "backward")
        } else if (playing) {
            playedMs += moved.coerceIn(0L, wall + SAMPLE_SLACK_MS)
        }
        if (sample.playing != playing) {
            val nearEnd = durationMs > 0 && sample.positionMs >= durationMs - END_WINDOW_MS
            if (!sample.playing && nearEnd) {
                out += playback("end", sample, "finished")
                ended = true
                playing = false
                lastPosition = sample.positionMs
                lastElapsed = sample.elapsedMs
                return
            }
            out += playback(if (sample.playing) "resume" else "pause", sample, null)
            playing = sample.playing
        }
        val marks = playedMs / PROGRESS_MS
        if (marks > progressMarks) {
            progressMarks = marks
            out += playback("progress", sample, null)
        }
        lastPosition = sample.positionMs
        lastElapsed = sample.elapsedMs
    }

    /**
     * Ends the song that was playing before [sample]. Returns true when it ended at its end
     * (a following start has reason `next`), false when it was skipped.
     */
    private fun leave(out: MutableList<Event>, sample: Sample, stopped: Boolean): Boolean {
        val previous = track ?: return false
        if (ended) {
            reset()
            return true
        }
        val finished = durationMs > 0 && lastPosition >= durationMs - END_WINDOW_MS
        val type: String
        val reason: String
        when {
            finished -> { type = "end"; reason = "finished" }
            stopped -> { type = "end"; reason = "stop" }
            else -> {
                type = "skip"
                reason = when {
                    sample.queueIndex > index -> "forward"
                    sample.queueIndex in 0 until index -> "backward"
                    else -> "other"
                }
            }
        }
        out += Event("playback", mapOf(
            "type" to type,
            "track" to previous,
            "positionMs" to lastPosition,
            "durationMs" to durationMs,
            "timestamp" to sample.nowMs,
            "source" to SOURCE_LOCAL,
            "contextUri" to "",
            "shuffle" to false,
            "reason" to reason,
            "playedMs" to playedMs,
            "origin" to origin,
            "providerId" to providerId,
        ))
        reset()
        return finished
    }

    private fun reset() {
        key = null
        track = null
        index = -1
        playedMs = 0L
        progressMarks = 0L
        ended = false
        playing = false
    }

    private fun playback(type: String, sample: Sample, reason: String?): Event = Event("playback", mapOf(
        "type" to type,
        "track" to track,
        "positionMs" to sample.positionMs.coerceAtLeast(0L),
        "durationMs" to durationMs,
        "timestamp" to sample.nowMs,
        "source" to SOURCE_LOCAL,
        "contextUri" to "",
        "shuffle" to false,
        "reason" to reason,
        "playedMs" to playedMs,
        "origin" to origin,
        "providerId" to providerId,
    ))

    private fun queue(out: MutableList<Event>, sample: Sample) {
        val next = sample.upcoming.take(QUEUE_SIZE)
        val signature = next.joinToString("|") { it["uri"]?.toString().orEmpty() + "#" + it["title"] }
        if (signature == queueKey) return
        queueKey = signature
        out += Event("queue", mapOf("next" to next))
    }

    companion object {
        const val SOURCE_LOCAL = "local"
        const val ORIGIN_SPOTIFY = "spotify"
        const val ORIGIN_DOWNLOAD = "download"
        const val ORIGIN_AUDIO_SOURCE = "audio-source"
        const val ORIGIN_LOCAL_FILE = "local-file"

        /** A `progress` event per this much time actually played. */
        const val PROGRESS_MS = 10_000L

        /** A position change this much larger than the time that passed counts as a seek. */
        const val SEEK_THRESHOLD_MS = 3_000L

        /** A song that leaves within this much of its end ended rather than being skipped. */
        const val END_WINDOW_MS = 5_000L

        /** How many upcoming songs the `queue` event lists. */
        const val QUEUE_SIZE = 5

        private const val SAMPLE_SLACK_MS = 500L
    }
}
