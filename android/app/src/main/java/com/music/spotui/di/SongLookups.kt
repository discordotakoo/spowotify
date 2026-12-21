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

package com.music.spotui.di

import com.music.spotui.data.entity.SongsModel

/**
 * The songs the player can look up by playback query (url) or Spotify track id, with a bounded
 * memory footprint:
 *
 *  - the active queue and the queue before it are indexed as a whole, so every queued song is
 *    always found;
 *  - the last [listLimit] large lists registered by screens (an opened playlist, Liked Songs)
 *    are indexed by reference, so re-registering the same list costs nothing;
 *  - single songs and small batches are kept in [SongRegistry] tables of the most recently
 *    registered entries.
 *
 * Before, every song registered by any screen stayed in unbounded maps for the life of the
 * process. All methods are thread-safe.
 */
internal class SongLookups(private val listLimit: Int = 3) {

    /** One list indexed by url and by Spotify track id; later entries win, as with map writes. */
    class Indexed(val songs: List<SongsModel>) {
        val byUrl: HashMap<String, SongsModel> = HashMap(songs.size * 4 / 3 + 1)
        val bySpotifyId: HashMap<String, SongsModel> = HashMap(songs.size * 4 / 3 + 1)

        init {
            for (song in songs) {
                byUrl[song.url] = song
                if (song.spotifyTrackId.isNotBlank()) bySpotifyId[song.spotifyTrackId] = song
            }
        }
    }

    @Volatile
    private var queue: Indexed? = null
    @Volatile
    private var previousQueue: Indexed? = null
    @Volatile
    private var lists: List<Indexed> = emptyList()
    private val registries = java.util.concurrent.CopyOnWriteArrayList<SongRegistry<*>>()

    /** Replaces the indexed queue. The previous queue stays findable until the next change. */
    fun setQueue(songs: List<SongsModel>) {
        val current = queue
        if (current != null && current.songs === songs) return
        val indexed = Indexed(songs)
        synchronized(this) {
            previousQueue = queue
            queue = indexed
        }
        // Entries registered earlier for these songs would shadow the queue's current copies.
        for (registry in registries) registry.forget(indexed)
    }

    /**
     * Re-indexes the active queue after its songs were patched (a cover or a length filled in)
     * without changing which songs it holds; unlike [setQueue], the previous queue is kept.
     */
    fun replaceQueue(songs: List<SongsModel>) {
        val current = queue
        if (current != null && current.songs === songs) return
        val indexed = Indexed(songs)
        synchronized(this) { queue = indexed }
        for (registry in registries) registry.forget(indexed)
    }

    /** Indexes a list shown by a screen; the same list object is indexed only once. */
    fun addList(songs: List<SongsModel>) {
        synchronized(this) {
            val existing = lists.firstOrNull { it.songs === songs }
            lists = if (existing != null) {
                listOf(existing) + lists.filter { it !== existing }
            } else {
                (listOf(Indexed(songs)) + lists).take(listLimit)
            }
        }
    }

    fun queueByUrl(url: String): SongsModel? = queue?.byUrl?.get(url) ?: previousQueue?.byUrl?.get(url)

    fun byUrl(url: String): SongsModel? {
        queueByUrl(url)?.let { return it }
        for (list in lists) list.byUrl[url]?.let { return it }
        return null
    }

    fun bySpotifyId(id: String): SongsModel? {
        queue?.bySpotifyId?.get(id)?.let { return it }
        previousQueue?.bySpotifyId?.get(id)?.let { return it }
        for (list in lists) list.bySpotifyId[id]?.let { return it }
        return null
    }

    /** Every indexed song, queue first. */
    fun allSongs(): Sequence<SongsModel> =
        (listOfNotNull(queue, previousQueue) + lists).asSequence().flatMap { it.songs.asSequence() }

    fun queueSize(): Int = queue?.songs?.size ?: 0

    internal fun attach(registry: SongRegistry<*>) {
        registries += registry
    }
}

/**
 * A lookup table whose own entries are limited to the [limit] most recently written; a key that
 * has no entry of its own is answered from the songs indexed in [lookups] through [derive].
 * Entries written with [set] take precedence, so a later update of a song (for example its
 * cover) is returned until the queue is replaced with fresher copies.
 */
internal class SongRegistry<V : Any>(
    private val lookups: SongLookups,
    private val limit: Int = 2_048,
    private val derive: (SongLookups, String) -> V?,
) {
    private val own = object : LinkedHashMap<String, V>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?): Boolean = size > limit
    }

    init {
        lookups.attach(this)
    }

    operator fun get(key: String): V? = synchronized(own) { own[key] } ?: derive(lookups, key)

    operator fun set(key: String, value: V) {
        synchronized(own) { own[key] = value }
    }

    fun remove(key: String): V? = synchronized(own) { own.remove(key) }

    /** The table's own values followed by the indexed songs mapped through [derive]. */
    val values: List<V>
        get() {
            val mine = synchronized(own) { own.values.toList() }
            return mine + lookups.allSongs().mapNotNull { derive(lookups, it.url) ?: derive(lookups, it.spotifyTrackId) }
        }

    val ownSize: Int
        get() = synchronized(own) { own.size }

    /** Drops own entries for the songs of [indexed], so the indexed copies are answered. */
    fun forget(indexed: SongLookups.Indexed) {
        synchronized(own) {
            if (own.isEmpty()) return
            for (song in indexed.songs) {
                own.remove(song.url)
                if (song.spotifyTrackId.isNotBlank()) own.remove(song.spotifyTrackId)
            }
        }
    }
}
