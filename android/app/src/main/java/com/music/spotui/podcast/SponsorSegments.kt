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

package com.music.spotui.podcast

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * The pure part of sponsor segment skipping for podcast episodes ([SponsorSkip]): reading the
 * SponsorBlock answer, keeping the segments that fit the episode that plays, storing them, and
 * deciding which segment to skip.
 *
 * SponsorBlock (https://sponsor.ajay.app) is a community-maintained list of sponsor reads and
 * other parts of a recording. It also holds podcast episodes under `service=Spotify`, keyed by
 * the episode's base62 id. Requests name only the first [HASH_PREFIX] hex characters of the id's
 * SHA-256, so the server does not learn which episode plays.
 *
 * Adapted from Revera's `podcast/SponsorSegments.kt` (caruno-git/Revera, GPL-3.0).
 */
object SponsorSegments {
    /** The categories offered in Settings, as the server names them. */
    const val SPONSOR = "sponsor"
    const val SELF_PROMO = "selfpromo"
    const val INTRO = "intro"
    const val OUTRO = "outro"
    const val INTERACTION = "interaction"
    val ALL_CATEGORIES = listOf(SPONSOR, SELF_PROMO, INTRO, OUTRO, INTERACTION)

    /** Hex characters of the id's SHA-256 sent to the server. */
    const val HASH_PREFIX = 4

    /** A segment marked on a recording whose length differs by more than this is not used. */
    const val DURATION_TOLERANCE_MS = 3_000L

    /** Shorter segments are not skipped. */
    const val MIN_SEGMENT_MS = 1_000L

    /** Segments closer together than this are skipped as one. */
    const val MERGE_GAP_MS = 1_000L

    /** One part of an episode to skip. [recordingMs] is the length it was marked on, 0 when unknown. */
    data class Segment(
        val startMs: Long,
        val endMs: Long,
        val category: String,
        val uuid: String,
        val recordingMs: Long = 0L,
    )

    fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun hashPrefix(id: String): String = sha256Hex(id).take(HASH_PREFIX)

    /**
     * The skip segments of [episodeId] in a hash-prefix answer
     * (`[{videoID, segments: [{segment: [start, end], category, actionType, UUID, videoDuration}]}]`,
     * which also lists other ids that share the prefix). Only `skip` segments are kept. Returns an
     * empty list when the episode is not in the answer, and null when the answer cannot be read.
     */
    fun parse(body: String, episodeId: String): List<Segment>? {
        val root = runCatching { JSONArray(body) }.getOrNull() ?: return null
        var entry: JSONObject? = null
        for (i in 0 until root.length()) {
            val o = root.optJSONObject(i) ?: continue
            if (o.optString("videoID") == episodeId) {
                entry = o
                break
            }
        }
        val segments = entry?.optJSONArray("segments") ?: return emptyList()
        val out = ArrayList<Segment>()
        for (i in 0 until segments.length()) {
            val o = segments.optJSONObject(i) ?: continue
            if (o.optString("actionType", "skip").ifEmpty { "skip" } != "skip") continue
            val range = o.optJSONArray("segment") ?: continue
            if (range.length() != 2) continue
            val start = seconds(range.opt(0)) ?: continue
            val end = seconds(range.opt(1)) ?: continue
            val category = o.optString("category").takeIf { it.isNotEmpty() } ?: continue
            out += Segment(start, end, category, o.optString("UUID"), seconds(o.opt("videoDuration")) ?: 0L)
        }
        return out
    }

    private fun seconds(value: Any?): Long? {
        val d = when (value) {
            is Number -> value.toDouble()
            is String -> value.toDoubleOrNull()
            else -> null
        } ?: return null
        if (d.isNaN() || d < 0) return null
        return (d * 1000).roundToLong()
    }

    /**
     * The segments to skip in an episode [durationMs] long, of the chosen [categories], sorted and
     * merged. Nothing is returned while the length is unknown (0). A segment marked on a recording
     * of another length is left out, because inserted material moves everything after it. With
     * [requireLength] (audio from the show's public feed, which may be a different recording), a
     * segment without a known recording length is left out as well. Overlapping or nearly touching
     * segments become one, and a segment that runs past the end is cut at the end.
     */
    fun usable(
        segments: List<Segment>,
        durationMs: Long,
        categories: Set<String>,
        requireLength: Boolean = false,
    ): List<Segment> {
        if (durationMs <= 0L) return emptyList()
        val kept = segments.asSequence()
            .filter { it.category in categories }
            .filter { fits(it, durationMs, requireLength) }
            .map { it.copy(endMs = minOf(it.endMs, durationMs)) }
            .filter { it.endMs - it.startMs >= MIN_SEGMENT_MS }
            .sortedBy { it.startMs }
            .toList()
        val merged = ArrayList<Segment>()
        for (s in kept) {
            val last = merged.lastOrNull()
            if (last != null && s.startMs <= last.endMs + MERGE_GAP_MS) {
                merged[merged.size - 1] = last.copy(endMs = maxOf(last.endMs, s.endMs), uuid = last.uuid + "+" + s.uuid)
            } else {
                merged += s
            }
        }
        return merged
    }

    /**
     * [sponsor] (already [usable]) together with [inserted] (advertisements found in the file that
     * plays, see [InsertedAds]), cut at the end of an episode [durationMs] long when it is known,
     * sorted and merged like [usable]. A merged segment keeps the category of its longest part.
     */
    fun combine(sponsor: List<Segment>, inserted: List<Segment>, durationMs: Long): List<Segment> {
        if (inserted.isEmpty()) return sponsor
        val clipped = inserted.map { if (durationMs > 0L) it.copy(endMs = minOf(it.endMs, durationMs)) else it }
            .filter { it.endMs - it.startMs >= MIN_SEGMENT_MS }
        val sorted = (sponsor + clipped).sortedBy { it.startMs }
        val merged = ArrayList<Segment>()
        val longest = ArrayList<Long>()
        for (s in sorted) {
            val last = merged.lastOrNull()
            if (last != null && s.startMs <= last.endMs + MERGE_GAP_MS) {
                val length = s.endMs - s.startMs
                val category = if (length > longest.last()) s.category else last.category
                merged[merged.size - 1] = last.copy(endMs = maxOf(last.endMs, s.endMs), category = category, uuid = last.uuid + "+" + s.uuid)
                longest[longest.size - 1] = maxOf(longest.last(), length)
            } else {
                merged += s
                longest += s.endMs - s.startMs
            }
        }
        return merged
    }

    /** Whether [segment] was marked on a recording of [durationMs] (within the tolerance). */
    fun fits(segment: Segment, durationMs: Long, requireLength: Boolean): Boolean =
        if (segment.recordingMs <= 0L) !requireLength
        else abs(segment.recordingMs - durationMs) <= DURATION_TOLERANCE_MS

    /** Segments as one line for the on-device cache: `start,end,category,uuid,length;...`. */
    fun encode(segments: List<Segment>): String =
        segments.joinToString(";") { s ->
            listOf(s.startMs, s.endMs, s.category, s.uuid.replace(";", "").replace(",", ""), s.recordingMs).joinToString(",")
        }

    /** The reverse of [encode]; malformed parts are skipped. */
    fun decode(text: String): List<Segment> =
        text.split(';').mapNotNull { part ->
            val f = part.split(',')
            if (f.size != 5) return@mapNotNull null
            val start = f[0].toLongOrNull() ?: return@mapNotNull null
            val end = f[1].toLongOrNull() ?: return@mapNotNull null
            Segment(start, end, f[2], f[3], f[4].toLongOrNull() ?: 0L)
        }
}

/**
 * Which segment to skip. Each segment is skipped once: when the position enters it, it is skipped,
 * and going back into it afterwards (with Undo or by hand) plays it. A position already within the
 * last [END_MARGIN_MS] of a segment lets it end by itself.
 */
class SponsorSkipTracker(val segments: List<SponsorSegments.Segment>, handled: Set<String> = emptySet()) {
    private val done = HashSet<String>(handled)

    /** The segment to skip at [positionMs], or null. A returned segment is not returned again. */
    fun due(positionMs: Long): SponsorSegments.Segment? {
        val s = segments.firstOrNull {
            positionMs >= it.startMs && positionMs < it.endMs - END_MARGIN_MS && !isDone(it)
        } ?: return null
        done += keys(s)
        return s
    }

    /** How long until the next segment not skipped yet starts, or null when none is ahead. */
    fun untilNext(positionMs: Long): Long? =
        segments.filter { !isDone(it) && it.endMs - END_MARGIN_MS > positionMs }
            .minOfOrNull { (it.startMs - positionMs).coerceAtLeast(0L) }

    /** The ids of the segments skipped so far, for a tracker that replaces this one. */
    fun handled(): Set<String> = HashSet(done)

    /** A merged segment counts as skipped when one of its parts was. */
    private fun isDone(s: SponsorSegments.Segment) = keys(s).any { it in done }

    private fun keys(s: SponsorSegments.Segment): List<String> = s.uuid.ifEmpty { "${s.startMs}-${s.endMs}" }.split('+')

    companion object {
        const val END_MARGIN_MS = 1_500L

        /**
         * Where a skip of [segment] lands in an episode [durationMs] long: its end, but never
         * within the last second of the episode, so the episode still ends on its own.
         */
        fun target(segment: SponsorSegments.Segment, durationMs: Long): Long =
            if (durationMs > 0L) minOf(segment.endMs, durationMs - 1_000L) else segment.endMs
    }
}
