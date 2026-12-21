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

package com.music.spotui.automix

import java.util.Base64
import org.json.JSONObject
import kotlin.math.abs

/**
 * What Automix has learned about one song: its loudness over the first and last minute, its loud
 * reference level, and an estimate of its tempo and beat positions.
 *
 * The levels are stored in [STEP_MS] steps (see [AutomixLevels]). [head] starts at the beginning
 * of the song. [tail] ends at [tailEndMs], which is the end of the song when the tail is
 * complete. Beat positions are song times of one beat near the start and one near the end.
 */
class TrackShape(
    val key: String,
    val durationMs: Long,
    val head: ByteArray,
    val headLow: ByteArray,
    val tail: ByteArray,
    val tailLow: ByteArray,
    val tailEndMs: Long,
    val refDb: Float,
    val refSteps: Int,
    val bpm: Float,
    val bpmConfidence: Float,
    val headBeatMs: Long,
    val tailBeatMs: Long,
    val updatedAt: Long,
) {
    /** Song time of the first tail step. */
    val tailStartMs: Long get() = tailEndMs - tail.size.toLong() * STEP_MS

    /** True when the tail reaches the end of the song. */
    val tailComplete: Boolean get() = tail.isNotEmpty() && durationMs > 0 && tailEndMs >= durationMs - COMPLETE_SLACK_MS

    /** Length of the measured head. */
    val headMs: Long get() = head.size.toLong() * STEP_MS

    fun json(): String = JSONObject().apply {
        put("v", 1)
        put("key", key)
        put("duration", durationMs)
        put("head", encode(head))
        put("headLow", encode(headLow))
        put("tail", encode(tail))
        put("tailLow", encode(tailLow))
        put("tailEnd", tailEndMs)
        put("ref", refDb.toDouble().takeIf { it.isFinite() } ?: JSONObject.NULL)
        put("refSteps", refSteps)
        put("bpm", bpm.toDouble())
        put("bpmConfidence", bpmConfidence.toDouble())
        put("headBeat", headBeatMs)
        put("tailBeat", tailBeatMs)
        put("updated", updatedAt)
    }.toString()

    private fun copy(
        durationMs: Long = this.durationMs,
        head: ByteArray = this.head,
        headLow: ByteArray = this.headLow,
        tail: ByteArray = this.tail,
        tailLow: ByteArray = this.tailLow,
        tailEndMs: Long = this.tailEndMs,
        refDb: Float = this.refDb,
        refSteps: Int = this.refSteps,
        bpm: Float = this.bpm,
        bpmConfidence: Float = this.bpmConfidence,
        headBeatMs: Long = this.headBeatMs,
        tailBeatMs: Long = this.tailBeatMs,
        updatedAt: Long = this.updatedAt,
    ) = TrackShape(key, durationMs, head, headLow, tail, tailLow, tailEndMs, refDb, refSteps, bpm, bpmConfidence, headBeatMs, tailBeatMs, updatedAt)

    companion object {
        /** Length of one stored step. */
        const val STEP_MS = 50
        /** Longest stored head and tail. */
        const val HEAD_MS = 60_000L
        const val TAIL_MS = 60_000L
        /** A tail that ends this close to the song's end counts as complete. */
        const val COMPLETE_SLACK_MS = 1_500L
        /** Two lengths further apart than this belong to different recordings. */
        const val LENGTH_TOLERANCE_MS = 3_000L
        private const val FACTOR = STEP_MS / AutomixMeter.HOP_MS
        /** A run needs this many 10 ms steps to set the loud reference (60 seconds). */
        private const val REFERENCE_HOPS = 6_000
        /** A run needs this many 10 ms steps to estimate a tempo (30 seconds). */
        private const val TEMPO_HOPS = 3_000
        /** Region at each end of a run used to place the beat grid (30 seconds). */
        private const val PHASE_HOPS = 3_000

        /** An empty shape for [key], used as the starting point of a merge. */
        fun empty(key: String) = TrackShape(
            key, 0, ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0), 0, Float.NaN, 0, 0f, 0f, -1, -1, 0,
        )

        fun parse(text: String): TrackShape? = runCatching {
            val o = JSONObject(text)
            TrackShape(
                key = o.getString("key"),
                durationMs = o.optLong("duration"),
                head = decode(o.optString("head")),
                headLow = decode(o.optString("headLow")),
                tail = decode(o.optString("tail")),
                tailLow = decode(o.optString("tailLow")),
                tailEndMs = o.optLong("tailEnd"),
                refDb = if (o.isNull("ref")) Float.NaN else o.optDouble("ref").toFloat(),
                refSteps = o.optInt("refSteps"),
                bpm = o.optDouble("bpm", 0.0).toFloat(),
                bpmConfidence = o.optDouble("bpmConfidence", 0.0).toFloat(),
                headBeatMs = o.optLong("headBeat", -1),
                tailBeatMs = o.optLong("tailBeat", -1),
                updatedAt = o.optLong("updated"),
            ).takeIf { it.head.size == it.headLow.size && it.tail.size == it.tailLow.size }
        }.getOrNull()

        private fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
        private fun decode(text: String): ByteArray = if (text.isEmpty()) ByteArray(0) else Base64.getDecoder().decode(text)

        /**
         * Adds what [run] measured to [old] and returns the updated shape, or [old] when the run
         * adds nothing. A run from a recording of a clearly different length replaces the old
         * shape.
         */
        fun merge(old: TrackShape?, run: AutomixMeter.Run, now: Long): TrackShape? {
            var shape = old ?: empty(run.track)
            val runDuration = if (run.durationMs > 0) run.durationMs else if (run.ended) run.endMs() else 0L
            if (runDuration > 0 && shape.durationMs > 0 && abs(runDuration - shape.durationMs) > LENGTH_TOLERANCE_MS) {
                shape = empty(run.track)
            }
            val duration = if (runDuration > 0) runDuration else shape.durationMs
            var changed = shape.durationMs != duration
            shape = shape.copy(durationMs = duration)

            // Head: only a run that began at the start of the song shows the head.
            if (run.startMs == 0L) {
                val hops = minOf(run.hops, (HEAD_MS / AutomixMeter.HOP_MS).toInt())
                val steps = hops / FACTOR
                if (steps > 0 && steps >= shape.head.size) {
                    shape = shape.copy(
                        head = AutomixLevels.downsample(run.level, 0, steps * FACTOR, FACTOR),
                        headLow = AutomixLevels.downsample(run.low, 0, steps * FACTOR, FACTOR),
                    )
                    changed = true
                }
            }

            // Tail: the last minute the run covered, ending at the song's end when it got there.
            if (duration > 0) {
                val runEnd = minOf(run.endMs(), duration)
                val complete = run.ended || runEnd >= duration - COMPLETE_SLACK_MS
                val tailFrom = maxOf(run.startMs, duration - TAIL_MS)
                val endHop = ((runEnd - run.startMs) / AutomixMeter.HOP_MS).toInt().coerceAtMost(run.hops)
                var startHop = ((tailFrom - run.startMs) / AutomixMeter.HOP_MS).toInt().coerceAtLeast(0)
                startHop = endHop - ((endHop - startHop) / FACTOR) * FACTOR
                val steps = (endHop - startHop) / FACTOR
                val better = when {
                    steps < 200 -> false
                    complete -> true
                    shape.tailComplete -> false
                    else -> runEnd > shape.tailEndMs
                }
                if (better) {
                    shape = shape.copy(
                        tail = AutomixLevels.downsample(run.level, startHop, endHop, FACTOR),
                        tailLow = AutomixLevels.downsample(run.low, startHop, endHop, FACTOR),
                        tailEndMs = if (complete) duration else run.startMs + endHop.toLong() * AutomixMeter.HOP_MS,
                    )
                    changed = true
                }
            }

            // Loud reference: the longest run that covered at least a minute.
            if (run.hops >= REFERENCE_HOPS && run.hops >= shape.refSteps) {
                val ref = AutomixLevels.percentileDb(run.level, 0, run.hops)
                if (ref.isFinite()) {
                    shape = shape.copy(refDb = ref, refSteps = run.hops)
                    changed = true
                }
            }

            // Tempo and beat grid: kept from the run that showed the tempo most clearly.
            if (run.hops >= TEMPO_HOPS) {
                val middle = run.hops / 2
                val half = minOf(run.hops / 2, 4_500)
                val tempo = AutomixTempo.estimate(run.level, run.low, middle - half, middle + half)
                if (tempo != null && tempo.confidence >= shape.bpmConfidence) {
                    val headPhase = AutomixTempo.phase(run.level, run.low, 0, minOf(run.hops, PHASE_HOPS), tempo.bpm)
                    val tailFrom = (run.hops - PHASE_HOPS).coerceAtLeast(0)
                    val tailPhase = AutomixTempo.phase(run.level, run.low, tailFrom, run.hops, tempo.bpm)
                    shape = shape.copy(
                        bpm = tempo.bpm.toFloat(),
                        bpmConfidence = tempo.confidence.toFloat(),
                        headBeatMs = if (headPhase >= 0) run.startMs + headPhase.toLong() * AutomixMeter.HOP_MS else -1,
                        tailBeatMs = if (tailPhase >= 0) run.startMs + (tailFrom + tailPhase).toLong() * AutomixMeter.HOP_MS else -1,
                    )
                    changed = true
                }
            }
            if (!changed) return old
            return shape.copy(updatedAt = now)
        }
    }
}
