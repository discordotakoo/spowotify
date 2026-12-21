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

/**
 * The pure part of finding advertisements that a podcast host added to an episode file
 * ([InsertedAds]). It works on frame hashes from [Mp3FrameHashes]; frame indexes stand for time.
 *
 * Three facts are used:
 * - Two copies of one episode share the episode's own frames, in the same order, while the added
 *   parts usually differ ([compareCopies]).
 * - Two different episodes never share encoded frames of their own recordings, because each is
 *   encoded separately. Frames they share were joined in from the same separate file: an
 *   advertisement or promotion ([sharedWithOtherEpisode]).
 * - An advertisement found once has the same frames wherever it is joined in, so a library of
 *   found advertisements recognises it in later episodes ([AdLibrary]).
 *
 * Silence encodes to identical frames, so a run must vary ([MIN_CHANGES_PER_FRAME]) to count.
 */
object InsertedAdMatcher {
    /** Shortest run of shared frames that counts (about one second at 44.1 kHz). */
    const val MIN_RUN = 40

    /** A run must change hash on at least this share of its frames, so silence does not count. */
    const val MIN_CHANGES_PER_FRAME = 0.5

    /** A hash seen more often than this in one sequence is not used to find runs. */
    private const val MAX_OCCURRENCES = 4

    /** Frames [aStart, aStart + length) of one sequence equal frames [bStart, bStart + length) of another. */
    data class Run(val aStart: Int, val bStart: Int, val length: Int) {
        val aEnd: Int get() = aStart + length
        val bEnd: Int get() = bStart + length
    }

    /** One quarter of all frames serve as anchors; a run of [MIN_RUN] frames holds several. */
    internal fun isAnchor(hash: Long): Boolean = hash != 0L && (hash and 3L) == 0L

    /** Positions of the anchor frames of a sequence, by hash. Common hashes map to an empty array. */
    class AnchorIndex(seq: LongArray, count: Int) {
        private val positions = HashMap<Long, IntArray>()

        init {
            for (j in 0 until count) {
                val h = seq[j]
                if (!isAnchor(h)) continue
                val list = positions[h]
                when {
                    list == null -> positions[h] = intArrayOf(j, -1, -1, -1)
                    list.isEmpty() -> Unit
                    else -> {
                        val free = list.indexOf(-1)
                        if (free < 0) positions[h] = EMPTY else list[free] = j
                    }
                }
            }
        }

        /** Where [hash] occurs, with -1 for unused places; empty when unknown or too common. */
        fun at(hash: Long): IntArray = positions[hash] ?: EMPTY

        private companion object {
            val EMPTY = IntArray(0)
        }
    }

    /**
     * The runs of at least [minRun] equal, varied frames between sequence [a] and sequence [b]
     * ([b] indexed as [bIndex]), in the order they start in [a]. A part of [a] that occurs at two
     * places in [b] gives two runs.
     */
    fun runs(
        a: LongArray,
        aCount: Int,
        b: LongArray,
        bCount: Int,
        minRun: Int = MIN_RUN,
        bIndex: AnchorIndex = AnchorIndex(b, bCount),
        aFrom: Int = 0,
    ): List<Run> {
        val out = ArrayList<Run>()
        var i = aFrom.coerceIn(0, aCount)
        while (i < aCount) {
            val h = a[i]
            if (!isAnchor(h)) {
                i++
                continue
            }
            var furthest = -1
            for (j in bIndex.at(h)) {
                if (j < 0) break
                var back = 0
                while (i - back - 1 >= 0 && j - back - 1 >= 0 && a[i - back - 1] == b[j - back - 1] && a[i - back - 1] != 0L) back++
                var ahead = 1
                while (i + ahead < aCount && j + ahead < bCount && a[i + ahead] == b[j + ahead] && a[i + ahead] != 0L) ahead++
                val start = i - back
                val length = back + ahead
                if (length >= minRun && varied(a, start, length)) {
                    val run = Run(start, j - back, length)
                    if (out.none { it.aStart == run.aStart && it.bStart == run.bStart }) out += run
                    furthest = maxOf(furthest, run.aEnd)
                }
            }
            i = if (furthest > i) furthest else i + 1
        }
        out.sortBy { it.aStart }
        return out
    }

    /** Whether frames [start, start + length) of [seq] change often enough not to be silence. */
    internal fun varied(seq: LongArray, start: Int, length: Int): Boolean {
        var changes = 0
        for (k in start + 1 until start + length) if (seq[k] != seq[k - 1]) changes++
        return changes >= (length * MIN_CHANGES_PER_FRAME).toInt()
    }

    /** The result of comparing two copies of one episode. */
    data class Comparison(
        /** Frame ranges of the first copy that the second copy does not have in the same place. */
        val inserted: List<IntRange>,
        /** The shared runs that form the episode itself, in order. */
        val chain: List<Run>,
    )

    /**
     * Compares copy [a] of an episode with copy [b]. The episode itself is the longest chain of
     * shared runs that keeps its order in both copies; the frames of [a] outside that chain, in
     * ranges of at least [minFrames], were added to [a]. A shared run that sits elsewhere in [b]
     * (the same advertisement in another place) is outside the chain and counts as added.
     * Copies that share nothing give no result.
     */
    fun compareCopies(a: LongArray, aCount: Int, b: LongArray, bCount: Int, minFrames: Int): Comparison {
        val shared = runs(a, aCount, b, bCount)
        if (shared.isEmpty()) return Comparison(emptyList(), emptyList())
        val chain = longestChain(shared)
        val inserted = ArrayList<IntRange>()
        var at = 0
        for (run in chain) {
            if (run.aStart - at >= minFrames) inserted += at until run.aStart
            at = maxOf(at, run.aEnd)
        }
        if (aCount - at >= minFrames) inserted += at until aCount
        return Comparison(inserted, chain)
    }

    /** The runs, in order in both sequences and without overlap, with the most frames in total. */
    internal fun longestChain(runs: List<Run>): List<Run> {
        val sorted = runs.sortedWith(compareBy({ it.aStart }, { it.bStart }))
        val n = sorted.size
        val best = LongArray(n)
        val previous = IntArray(n) { -1 }
        for (k in 0 until n) {
            best[k] = sorted[k].length.toLong()
            for (m in 0 until k) {
                if (sorted[m].aEnd <= sorted[k].aStart && sorted[m].bEnd <= sorted[k].bStart && best[m] + sorted[k].length > best[k]) {
                    best[k] = best[m] + sorted[k].length
                    previous[k] = m
                }
            }
        }
        var k = (0 until n).maxByOrNull { best[it] } ?: return emptyList()
        val chain = ArrayList<Run>()
        while (k >= 0) {
            chain += sorted[k]
            k = previous[k]
        }
        chain.reverse()
        return chain
    }

    /**
     * Runs of the episode chain that are probably an advertisement both copies received in the
     * same place: shorter than [maxFrames] and with added frames right before and right after
     * them (within [gapFrames]). Shortest first.
     */
    fun sandwiched(comparison: Comparison, gapFrames: Int, maxFrames: Int): List<Run> {
        val inserted = comparison.inserted
        return comparison.chain.filter { run ->
            run.length <= maxFrames &&
                inserted.any { run.aStart - (it.last + 1) in 0..gapFrames } &&
                inserted.any { it.first - run.aEnd in 0..gapFrames }
        }.sortedBy { it.length }
    }

    /**
     * Frame ranges of episode [a] (searched from frame [from] on) that also occur in another
     * episode [other]. Nothing is returned when the two look like the same recording: a shared run
     * longer than [maxRunFrames], or more than [maxShare] of [a] shared.
     */
    fun sharedWithOtherEpisode(
        a: LongArray,
        aCount: Int,
        other: LongArray,
        otherCount: Int,
        maxRunFrames: Int,
        maxShare: Double = 0.4,
        from: Int = 0,
    ): List<IntRange> {
        val shared = runs(a, aCount, other, otherCount, aFrom = from)
        if (shared.isEmpty()) return emptyList()
        if (shared.any { it.length > maxRunFrames }) return emptyList()
        val ranges = merge(shared.map { it.aStart until it.aEnd }, joinGap = 0, minLength = 1)
        if (ranges.sumOf { it.last - it.first + 1 } > aCount * maxShare) return emptyList()
        return ranges
    }

    /**
     * Sorted, non-overlapping ranges from [ranges]: ranges at most [joinGap] frames apart become
     * one, and ranges shorter than [minLength] are left out afterwards.
     */
    fun merge(ranges: List<IntRange>, joinGap: Int, minLength: Int): List<IntRange> {
        val sorted = ranges.filter { !it.isEmpty() }.sortedBy { it.first }
        val out = ArrayList<IntRange>()
        for (r in sorted) {
            val last = out.lastOrNull()
            if (last != null && r.first <= last.last + 1 + joinGap) {
                out[out.size - 1] = last.first..maxOf(last.last, r.last)
            } else {
                out += r
            }
        }
        return out.filter { it.last - it.first + 1 >= minLength }
    }

    /** Frames of [ranges] that are also in [other]. */
    fun overlap(ranges: List<IntRange>, other: List<IntRange>): Int {
        var total = 0
        for (r in ranges) for (o in other) {
            val from = maxOf(r.first, o.first)
            val to = minOf(r.last, o.last)
            if (to >= from) total += to - from + 1
        }
        return total
    }

    /** Ranges of [ranges] with their parts that lie in [remove] cut out. */
    fun subtract(ranges: List<IntRange>, remove: List<IntRange>): List<IntRange> {
        var current = ranges
        for (cut in remove) {
            current = current.flatMap { r ->
                if (cut.last < r.first || cut.first > r.last) listOf(r)
                else listOfNotNull(
                    (r.first until cut.first).takeIf { !it.isEmpty() },
                    (cut.last + 1..r.last).takeIf { !it.isEmpty() },
                )
            }
        }
        return current
    }

    /**
     * Advertisements found before, each as the frame hashes it had. [match] finds them in an
     * episode wherever they were joined in.
     */
    class AdLibrary(val entries: List<LongArray>) {
        private val anchors = HashMap<Long, LongArray>()

        init {
            entries.forEachIndexed { e, seq ->
                for (o in seq.indices) {
                    val h = seq[o]
                    if (!isAnchor(h)) continue
                    val packed = (e.toLong() shl 32) or o.toLong()
                    val list = anchors[h]
                    when {
                        list == null -> anchors[h] = longArrayOf(packed)
                        list.size >= MAX_OCCURRENCES -> Unit
                        else -> anchors[h] = list + packed
                    }
                }
            }
        }

        /** A part of an episode that equals part of library entry [entry]. */
        data class Match(val range: IntRange, val entry: Int)

        /**
         * The parts of [a] (from frame [from] on) that equal at least [minRun] frames of an entry,
         * or a whole entry when it is shorter.
         */
        fun match(a: LongArray, aCount: Int, minRun: Int = MIN_RUN, from: Int = 0): List<Match> {
            val out = ArrayList<Match>()
            var i = from.coerceIn(0, aCount)
            while (i < aCount) {
                val h = a[i]
                val candidates = if (isAnchor(h)) anchors[h] else null
                if (candidates == null) {
                    i++
                    continue
                }
                var furthest = -1
                for (packed in candidates) {
                    val e = (packed ushr 32).toInt()
                    val o = (packed and 0xFFFFFFFFL).toInt()
                    val seq = entries[e]
                    var back = 0
                    while (i - back - 1 >= 0 && o - back - 1 >= 0 && a[i - back - 1] == seq[o - back - 1] && a[i - back - 1] != 0L) back++
                    var ahead = 1
                    while (i + ahead < aCount && o + ahead < seq.size && a[i + ahead] == seq[o + ahead] && a[i + ahead] != 0L) ahead++
                    val length = back + ahead
                    if (length >= minOf(minRun, seq.size) && varied(a, i - back, length)) {
                        val start = i - back
                        if (out.none { it.range.first == start && it.entry == e }) out += Match(start until start + length, e)
                        furthest = maxOf(furthest, start + length)
                    }
                }
                i = if (furthest > i) furthest else i + 1
            }
            return out
        }
    }
}
