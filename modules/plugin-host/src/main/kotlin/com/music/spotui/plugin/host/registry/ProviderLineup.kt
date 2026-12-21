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
package com.music.spotui.plugin.host.registry

/**
 * The rule that decides which installed sources take part in one order (one capability at one
 * quality tier), and in which sequence.
 *
 * An order holds any number of sources. The built-in Direct source and the YouTube extension are
 * always part of it when they are available ([ALWAYS_INCLUDED]); they can be moved but not removed,
 * so every order keeps a source that works without an account. The other sources come from the
 * saved order. A source the listener removed from the order is kept out ([leftOut]) and returned
 * as [Lineup.spare]: it stays installed but is not asked at this tier. An installed source the
 * order has never listed joins it at the end, so a newly installed extension starts working
 * without a visit to the order screen.
 */
object ProviderLineup {
    /** Sources that every order contains when they are available. */
    val ALWAYS_INCLUDED: Set<String> = setOf(ProviderDefaults.DIRECT_ID, ProviderDefaults.YOUTUBE_ID)

    /** The sources asked at one tier ([active], in order) and the installed sources that are not ([spare]). */
    data class Lineup(val active: List<String>, val spare: List<String>)

    /** Whether [providerId] can be moved but never removed from an order. */
    fun isAlwaysIncluded(providerId: String): Boolean = providerId in ALWAYS_INCLUDED

    /**
     * Arranges [available] (the installed sources that can serve the tier, in their default
     * order) into a [Lineup].
     *
     * [saved] is the listener's saved order, or null when none was saved, in which case [seed]
     * gives the start of the order. Saved entries that are no longer available are ignored. Sources
     * in [leftOut] join only when they are always included.
     */
    fun arrange(
        saved: List<String>?,
        seed: List<String>,
        available: List<String>,
        leftOut: Set<String> = emptySet(),
    ): Lineup {
        val present = available.distinct()
        val presentSet = present.toSet()
        val listed = (saved ?: seed).distinct().filter { it in presentSet }
        val joining = present.filter { it !in listed && (saved == null || it !in leftOut) }
        val candidates = (listed + joining).filter { it !in leftOut || isAlwaysIncluded(it) }
        val required = present.filter { isAlwaysIncluded(it) }
        val active = candidates + required.filter { it !in candidates }
        val activeSet = active.toSet()
        val spare = (listed + present).distinct().filter { it !in activeSet }
        return Lineup(active, spare)
    }
}
