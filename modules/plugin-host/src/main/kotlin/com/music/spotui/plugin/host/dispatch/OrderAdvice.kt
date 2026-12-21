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
package com.music.spotui.plugin.host.dispatch

import kotlin.math.roundToLong

/**
 * Works out a suggested playback order from the lookup times [SourceTimings] recorded.
 *
 * For every source with enough samples it estimates how long a lookup takes on average
 * (`p · served time + (1 − p) · time spent before giving up`, where `p` is the share of lookups
 * that returned audio) and ranks the sources by that time divided by `p`, the order that gives the
 * shortest expected wait when sources are asked one after another. A source without data is not
 * ranked: it stays right after the measured source it follows now, because nothing says how it
 * compares with the others, and sources without data ahead of every measured one keep their places.
 * At a lossless tier, sources that return lossless audio always stay ahead of the others.
 *
 * A suggestion is made only when the model expects it to save at least [MIN_SAVING_MS] and
 * [MIN_SAVING_SHARE] of the expected wait. This is arithmetic on the device's own measurements;
 * nothing is sent anywhere.
 */
object OrderAdvice {

    /** Samples a source needs before it is ranked. */
    const val MIN_SAMPLES: Int = 4

    /** Smallest expected saving, in milliseconds, worth suggesting. */
    const val MIN_SAVING_MS: Long = 400L

    /** Smallest expected saving, as a share of the current expected wait, worth suggesting. */
    const val MIN_SAVING_SHARE: Double = 0.15

    /** How one measured source performed. */
    data class Measure(
        val providerId: String,
        /** Share of lookups that returned audio, from 0 to 1. */
        val servedRate: Double,
        /** Median time of a lookup that returned audio. */
        val servedMs: Long,
        /** Median time spent on a lookup that did not return audio. */
        val unservedMs: Long,
        val samples: Int,
    ) {
        /** Expected time of one lookup. */
        val expectedMs: Double get() = servedRate * servedMs + (1.0 - servedRate) * unservedMs

        /** Rank key: expected time per lookup that returns audio. Lower goes first. */
        val rank: Double get() = if (servedRate <= 0.0) Double.MAX_VALUE else expectedMs / servedRate
    }

    /** A suggested order and what it is expected to change. */
    data class Advice(
        val current: List<String>,
        val suggested: List<String>,
        val currentExpectedMs: Long,
        val suggestedExpectedMs: Long,
        /** Measured sources in suggested order. */
        val measures: List<Measure>,
    ) {
        val savingMs: Long get() = currentExpectedMs - suggestedExpectedMs
    }

    /**
     * Builds a [Measure] from a timing summary, or null when it has too few samples. A source that
     * returned no audio in any of its lookups is measured with a served rate of 0, so it ranks
     * after every source that did and the time it spends before giving up counts against the
     * order that asks it first.
     */
    fun measureOf(summary: SourceTimings.Summary): Measure? {
        val decided = summary.served + summary.missing + summary.failed + summary.overtaken
        if (decided < MIN_SAMPLES) return null
        val rate = summary.served.toDouble() / decided
        val servedMs = summary.medianServedMs
        if (servedMs == null) {
            val unserved = summary.medianUnservedMs ?: return null
            return Measure(summary.providerId, 0.0, unserved, unserved, decided)
        }
        val unserved = summary.medianUnservedMs ?: servedMs
        return Measure(summary.providerId, rate, servedMs, unserved, decided)
    }

    /**
     * Suggests an order for [current] from [measures] (keyed by provider id). [isLossless] tells
     * which sources return lossless audio; [losslessTier] keeps those ahead of the rest. Returns
     * null when the order is already the suggested one or the expected saving is too small.
     */
    fun advise(
        current: List<String>,
        measures: Map<String, Measure>,
        losslessTier: Boolean,
        isLossless: (String) -> Boolean,
    ): Advice? {
        if (current.size < 2) return null
        val suggested = current.toMutableList()
        val groups: List<(String) -> Boolean> = if (losslessTier) {
            listOf({ id: String -> isLossless(id) }, { id: String -> !isLossless(id) })
        } else {
            listOf({ _: String -> true })
        }
        for (inGroup in groups) {
            val slots = current.indices.filter { inGroup(current[it]) }
            val members = slots.map { current[it] }
            if (members.count { measures[it] != null } < 2) continue
            // Each measured source moves together with the unmeasured sources that follow it, so a
            // source is never placed ahead of one that has not been measured yet.
            val head = members.takeWhile { measures[it] == null }
            val units = mutableListOf<MutableList<String>>()
            for (id in members.drop(head.size)) {
                if (measures[id] != null) units += mutableListOf(id) else units.last() += id
            }
            val ranked = head + units.sortedWith(
                compareBy<List<String>> { measures.getValue(it.first()).rank }.thenBy { current.indexOf(it.first()) },
            ).flatten()
            slots.forEachIndexed { n, slot -> suggested[slot] = ranked[n] }
        }
        // The host asks lossless sources first at a lossless tier whatever the saved order says,
        // so the model looks at the order the host actually uses.
        val effectiveCurrent = effective(current, losslessTier, isLossless)
        val effectiveSuggested = effective(suggested, losslessTier, isLossless)
        if (effectiveSuggested == effectiveCurrent) return null
        val before = expectedWaitMs(effectiveCurrent, measures)
        val after = expectedWaitMs(effectiveSuggested, measures)
        val saving = before - after
        if (saving < MIN_SAVING_MS || saving < before * MIN_SAVING_SHARE) return null
        return Advice(
            current = current,
            suggested = suggested,
            currentExpectedMs = before.roundToLong(),
            suggestedExpectedMs = after.roundToLong(),
            measures = effectiveSuggested.mapNotNull { measures[it] },
        )
    }

    /**
     * Expected time until a source returns audio when the measured sources in [order] are asked
     * one after another. Unmeasured sources are skipped.
     */
    fun expectedWaitMs(order: List<String>, measures: Map<String, Measure>): Double {
        var reach = 1.0
        var total = 0.0
        for (id in order) {
            val m = measures[id] ?: continue
            total += reach * m.expectedMs
            reach *= (1.0 - m.servedRate)
        }
        return total
    }

    private fun effective(order: List<String>, losslessTier: Boolean, isLossless: (String) -> Boolean): List<String> {
        if (!losslessTier) return order
        val (lossless, compressed) = order.partition(isLossless)
        return lossless + compressed
    }
}
