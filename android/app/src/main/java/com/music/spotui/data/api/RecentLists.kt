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

package com.music.spotui.data.api

/**
 * An in-memory map of the most recently used entries, limited by entry count and by a total
 * weight (for track lists, the number of tracks). The entry stored last is always kept, even
 * when it alone exceeds the weight limit. Evicted entries are read again from the offline
 * catalog on disk when they are next needed. All methods are thread-safe.
 */
class RecentLists<V : Any>(
    private val maxEntries: Int,
    private val maxWeight: Int = Int.MAX_VALUE,
    private val weigh: (V) -> Int = { 1 },
) {
    private val map = LinkedHashMap<String, V>(16, 0.75f, true)
    private var weight = 0

    @Synchronized
    operator fun get(key: String): V? = map[key]

    @Synchronized
    operator fun set(key: String, value: V) {
        map.put(key, value)?.let { weight -= weigh(it) }
        weight += weigh(value)
        val entries = map.entries.iterator()
        while ((map.size > maxEntries || weight > maxWeight) && entries.hasNext()) {
            val entry = entries.next()
            if (entry.key == key) continue
            weight -= weigh(entry.value)
            entries.remove()
        }
    }

    @Synchronized
    fun remove(key: String): V? = map.remove(key)?.also { weight -= weigh(it) }

    @Synchronized
    fun clear() {
        map.clear()
        weight = 0
    }

    /** A copy of the stored values, most recently used last. */
    val values: List<V>
        @Synchronized get() = map.values.toList()

    val size: Int
        @Synchronized get() = map.size
}
