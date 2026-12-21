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

package com.music.spotui.ui.notification

import com.music.spotui.data.api.RecentLists
import com.music.spotui.data.entity.SongsModel
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * The track lists most recently shown to a media browser (for example Android Auto) and the
 * media ids of their tracks.
 *
 * Each track's media id names the list it was shown in and its position there, so a pick
 * resolves to the list the listener saw, even when the same song appears in several lists or
 * twice in one list. Only the last [maxLists] lists are held in memory; a pick from a list
 * that is no longer held loads that list again through [load].
 *
 * Lists are held per account scope ([scope]; the media service passes the account data
 * generation, which changes with every sign-in, sign-out and language change) and all of them
 * are dropped when the scope changes, so a browser
 * never pages through, or starts, a list loaded for a previous account; switching from one
 * account to another and back also counts as a change. A load that finishes after the scope
 * changed is discarded.
 *
 * Each load of a list gets a revision. When two loads of one list finish out of order, the
 * older one does not replace the list the newer one stored. The list a browser loaded for its
 * first page is also kept for that browser, so its later pages come from the same list even
 * when another browser reloads it in between.
 */
class BrowserLists(
    maxLists: Int,
    private val scope: () -> String,
    private val load: suspend (parentId: String) -> List<SongsModel>?,
) {
    private val lists = RecentLists<Held>(maxLists)
    /** The list each browser is paging through, by browser and list. */
    private val pages = RecentLists<List<SongsModel>>(maxLists)
    private val lock = Any()
    private var listScope: String? = null
    private var loadCounter = 0L

    /** A held list and the revision of the load that produced it. */
    private class Held(val songs: List<SongsModel>, val revision: Long)

    /** A picked track: the song, the list it was picked from and its position in that list. */
    data class Pick(val song: SongsModel, val list: List<SongsModel>, val index: Int)

    /** The parts of a track media id; [parentId] and [index] are null for ids without them. */
    data class Ref(val songId: Int, val parentId: String?, val index: Int?)

    /** The list of [parentId] held for the current scope, or null. */
    fun retained(parentId: String): List<SongsModel>? = lists[keyOf(currentScope(), parentId)]?.songs

    /** The scope lists are currently held for; see [inScope]. */
    fun scopeNow(): String = currentScope()

    /** True while the scope is still [started], as read by [scopeNow] earlier. */
    fun inScope(started: String): Boolean = currentScope() == started

    /**
     * Loads the list of [parentId] again and holds it. When a newer load of the same list
     * finished first, its list is kept and returned instead. When [browser] is given, the
     * returned list is also kept for that browser's later pages (see [listOf]). Null when the
     * list could not be loaded or the scope changed.
     */
    suspend fun reload(parentId: String, browser: String? = null): List<SongsModel>? {
        val started = currentScope()
        val revision = synchronized(lock) { ++loadCounter }
        val songs = load(parentId) ?: return null
        synchronized(lock) {
            if (currentScope() != started) return null
            val key = keyOf(started, parentId)
            val held = lists[key]
            val result = if (held != null && held.revision > revision) {
                held.songs
            } else {
                lists[key] = Held(songs, revision)
                songs
            }
            if (browser != null) pages[pageKey(browser, key)] = result
            return result
        }
    }

    /**
     * The list [browser] is paging through for [parentId]: the one it loaded for its first page,
     * else the held list, else a freshly loaded one.
     */
    suspend fun listOf(parentId: String, browser: String? = null): List<SongsModel>? {
        val scope = currentScope()
        if (browser != null) pages[pageKey(browser, keyOf(scope, parentId))]?.let { return it }
        return retained(parentId) ?: reload(parentId, browser)
    }

    /**
     * The track named by [mediaId] and the list it was shown in. A list that is no longer held
     * is loaded again. Ids without a list (written by builds before the list was recorded) are
     * looked up in the held lists, newest first.
     */
    suspend fun resolve(mediaId: String): Pick? {
        val ref = parse(mediaId) ?: return null
        val parentId = ref.parentId
        if (parentId == null) {
            val scope = currentScope()
            // The held lists are searched under the lock and only while they still belong to
            // that scope, so a scope change in between cannot resolve the id in another
            // account's list.
            synchronized(lock) {
                if (listScope != scope) return null
                for (held in lists.values.asReversed()) {
                    val songs = held.songs
                    val index = songs.indexOfFirst { it.id == ref.songId }
                    if (index >= 0) return Pick(songs[index], songs, index)
                }
            }
            return null
        }
        val held = retained(parentId)
        (held?.let { pick(it, ref) })?.let { return it }
        // The list was evicted, or it changed since the browser showed it: load it again.
        val songs = reload(parentId) ?: return null
        return pick(songs, ref)
    }

    /** Drops every held list. */
    fun clear() = synchronized(lock) {
        lists.clear()
        pages.clear()
    }

    /** The current scope; every held list is dropped when it differs from the scope they were loaded for. */
    private fun currentScope(): String {
        val now = runCatching(scope).getOrDefault("")
        synchronized(lock) {
            if (now != listScope) {
                lists.clear()
                pages.clear()
                listScope = now
            }
        }
        return now
    }

    companion object {
        private const val PREFIX = "song/"
        private const val PARENT = "?in="
        private const val AT = "&at="

        private fun keyOf(scope: String, parentId: String) = "$scope|$parentId"

        private fun pageKey(browser: String, listKey: String) = "$browser|$listKey"

        private fun pick(songs: List<SongsModel>, ref: Ref): Pick? {
            val at = ref.index
            if (at != null && at in songs.indices && songs[at].id == ref.songId) {
                return Pick(songs[at], songs, at)
            }
            val index = songs.indexOfFirst { it.id == ref.songId }
            return if (index >= 0) Pick(songs[index], songs, index) else null
        }

        /** The media id of [song] shown at [index] of the list [parentId]. */
        fun mediaId(song: SongsModel, parentId: String, index: Int): String =
            PREFIX + song.id + PARENT + URLEncoder.encode(parentId, "UTF-8") + AT + index

        /** Reads a track media id written by [mediaId], or the older form `song/<id>`. */
        fun parse(mediaId: String): Ref? {
            if (!mediaId.startsWith(PREFIX)) return null
            val rest = mediaId.substring(PREFIX.length)
            val parentMark = rest.indexOf(PARENT)
            if (parentMark < 0) return rest.toIntOrNull()?.let { Ref(it, null, null) }
            val songId = rest.substring(0, parentMark).toIntOrNull() ?: return null
            val tail = rest.substring(parentMark + PARENT.length)
            val atMark = tail.lastIndexOf(AT)
            val encodedParent = if (atMark >= 0) tail.substring(0, atMark) else tail
            val index = if (atMark >= 0) tail.substring(atMark + AT.length).toIntOrNull() else null
            val parentId = runCatching { URLDecoder.decode(encodedParent, "UTF-8") }.getOrNull() ?: return null
            return Ref(songId, parentId.ifEmpty { null }, index)
        }

        /**
         * The range of rows on page [page] of [pageSize] rows in a list of [size] rows. A page
         * size outside 1 until Int.MAX_VALUE, or a negative page, means the whole list. The
         * bounds are computed as Long, so a large page number cannot overflow.
         */
        fun pageRange(size: Int, page: Int, pageSize: Int): IntRange {
            if (page < 0 || pageSize !in 1 until Int.MAX_VALUE) return 0 until size
            val from = (page.toLong() * pageSize).coerceAtMost(size.toLong()).toInt()
            val to = (from.toLong() + pageSize).coerceAtMost(size.toLong()).toInt()
            return from until to
        }
    }
}
