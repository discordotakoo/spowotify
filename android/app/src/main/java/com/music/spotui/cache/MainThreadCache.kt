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
package com.music.spotui.cache

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.DefaultContentMetadata
import java.io.File
import java.util.NavigableSet
import java.util.concurrent.ConcurrentHashMap

/**
 * A lock-free copy of what the media cache holds: the cached byte ranges and the stored metadata
 * of every key.
 *
 * Media3's [androidx.media3.datasource.cache.SimpleCache] guards every call with one monitor. That
 * monitor is held while the cache indexes its folder after the app starts (thousands of fragment
 * files on a full cache) and during each write, metadata update and eviction. A read on the main
 * thread that has to wait for it can stall the interface for seconds on a slow phone, which the
 * system reports as "not responding". This copy lets the main thread answer the same read-only
 * questions without that monitor.
 *
 * Writes come only from the cache's evictor callbacks ([SmartCacheEvictor]), which the cache makes
 * while it holds its monitor, so they are serialised; readers see immutable values through
 * concurrent maps.
 */
@OptIn(UnstableApi::class)
class CacheMirror {

    /** Cached ranges per key as `[position0, length0, position1, length1, …]`, sorted by position. */
    private val ranges = ConcurrentHashMap<String, LongArray>()
    private val metadata = ConcurrentHashMap<String, ContentMetadata>()

    /** True once the cache has indexed its folder, so the copy is complete. */
    @Volatile
    var ready: Boolean = false
        internal set

    /** Bytes held by the cache, as reported by its span callbacks. */
    @Volatile
    var cacheSpace: Long = 0L
        private set

    internal fun onSpanAdded(cache: Cache, key: String, position: Long, length: Long) {
        val old = ranges[key] ?: LongArray(0)
        var at = 0
        while (at < old.size && old[at] < position) at += 2
        if (at < old.size && old[at] == position) {
            cacheSpace -= old[at + 1]
            val copy = old.copyOf()
            copy[at + 1] = length
            ranges[key] = copy
        } else {
            val copy = LongArray(old.size + 2)
            System.arraycopy(old, 0, copy, 0, at)
            copy[at] = position
            copy[at + 1] = length
            System.arraycopy(old, at, copy, at + 2, old.size - at)
            ranges[key] = copy
        }
        cacheSpace += length
        // The callback runs while the cache holds its monitor, so this read does not wait.
        runCatching { cache.getContentMetadata(key) }.getOrNull()?.let { metadata[key] = it }
    }

    internal fun onSpanRemoved(key: String, position: Long, length: Long) {
        val old = ranges[key] ?: return
        var at = 0
        while (at < old.size && old[at] != position) at += 2
        if (at >= old.size) return
        cacheSpace -= old[at + 1]
        if (old.size == 2) {
            ranges.remove(key)
            metadata.remove(key)
            return
        }
        val copy = LongArray(old.size - 2)
        System.arraycopy(old, 0, copy, 0, at)
        System.arraycopy(old, at + 2, copy, at, old.size - at - 2)
        ranges[key] = copy
    }

    internal fun putMetadata(key: String, value: ContentMetadata?) {
        if (value == null) metadata.remove(key) else metadata[key] = value
    }

    fun keys(): Set<String> = HashSet(ranges.keys)

    fun contentMetadata(key: String): ContentMetadata = metadata[key] ?: DefaultContentMetadata.EMPTY

    /**
     * The same answer as [Cache.getCachedLength]: the cached bytes that follow [position] without a
     * gap, up to [length], or the negative length of the gap that starts at [position].
     */
    fun cachedLength(key: String, position: Long, length: Long): Long {
        val r = ranges[key] ?: return -length
        // The range that contains position, if any.
        var hit = -1
        var nextStart = Long.MAX_VALUE
        var i = 0
        while (i < r.size) {
            val start = r[i]
            if (start <= position && position < start + r[i + 1]) {
                hit = i
                break
            }
            if (start > position) {
                nextStart = start
                break
            }
            i += 2
        }
        if (hit < 0) {
            val hole = if (nextStart == Long.MAX_VALUE) Long.MAX_VALUE else nextStart - position
            return -minOf(hole, length)
        }
        var queryEnd = position + length
        if (queryEnd < 0) queryEnd = Long.MAX_VALUE
        var end = r[hit] + r[hit + 1]
        var j = hit + 2
        while (end < queryEnd && j < r.size) {
            if (r[j] > end) break
            end = maxOf(end, r[j] + r[j + 1])
            j += 2
        }
        return minOf(end - position, length)
    }

    /** The same answer as [Cache.getCachedBytes]: every cached byte between the two positions. */
    fun cachedBytes(key: String, position: Long, length: Long): Long {
        var end = if (length == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else position + length
        if (end < 0) end = Long.MAX_VALUE
        var at = position
        var total = 0L
        while (at < end) {
            var block = cachedLength(key, at, end - at)
            if (block > 0) total += block else block = -block
            if (block == 0L) break
            at += block
        }
        return total
    }
}

/**
 * The media cache as the rest of the app sees it. Every call goes to [real], except the
 * read-only questions asked on the main thread, which [mirror] answers without waiting for the
 * cache's monitor (see [CacheMirror]). Until the cache has indexed its folder, the main thread
 * sees an empty cache: playback then takes its network route instead of waiting.
 */
@OptIn(UnstableApi::class)
class MainThreadCache(private val real: Cache, private val mirror: CacheMirror) : Cache {

    private fun onMain(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    override fun getUid(): Long = real.uid

    override fun release() = real.release()

    override fun addListener(key: String, listener: Cache.Listener): NavigableSet<CacheSpan> =
        real.addListener(key, listener)

    override fun removeListener(key: String, listener: Cache.Listener) = real.removeListener(key, listener)

    override fun getCachedSpans(key: String): NavigableSet<CacheSpan> = real.getCachedSpans(key)

    override fun getKeys(): Set<String> = if (onMain()) mirror.keys() else real.keys

    override fun getCacheSpace(): Long = if (onMain()) mirror.cacheSpace else real.cacheSpace

    override fun startReadWrite(key: String, position: Long, length: Long): CacheSpan =
        real.startReadWrite(key, position, length)

    override fun startReadWriteNonBlocking(key: String, position: Long, length: Long): CacheSpan? =
        real.startReadWriteNonBlocking(key, position, length)

    override fun startFile(key: String, position: Long, length: Long): File = real.startFile(key, position, length)

    override fun commitFile(file: File, length: Long) = real.commitFile(file, length)

    override fun releaseHoleSpan(holeSpan: CacheSpan) = real.releaseHoleSpan(holeSpan)

    override fun removeResource(key: String) = real.removeResource(key)

    override fun removeSpan(span: CacheSpan) = real.removeSpan(span)

    override fun isCached(key: String, position: Long, length: Long): Boolean =
        if (onMain()) mirror.cachedLength(key, position, length) >= length else real.isCached(key, position, length)

    override fun getCachedLength(key: String, position: Long, length: Long): Long =
        if (onMain()) mirror.cachedLength(key, position, length) else real.getCachedLength(key, position, length)

    override fun getCachedBytes(key: String, position: Long, length: Long): Long =
        if (onMain()) mirror.cachedBytes(key, position, length) else real.getCachedBytes(key, position, length)

    override fun applyContentMetadataMutations(key: String, mutations: ContentMetadataMutations) {
        real.applyContentMetadataMutations(key, mutations)
        // Metadata changes do not reach the evictor, so the copy is refreshed here. Off the main
        // thread the read may wait for the monitor; on it, the mutation is applied to the copy.
        if (onMain()) {
            val current = mirror.contentMetadata(key) as? DefaultContentMetadata ?: DefaultContentMetadata.EMPTY
            mirror.putMetadata(key, current.copyWithMutationsApplied(mutations))
        } else {
            mirror.putMetadata(key, runCatching { real.getContentMetadata(key) }.getOrNull())
        }
    }

    override fun getContentMetadata(key: String): ContentMetadata =
        if (onMain()) mirror.contentMetadata(key) else real.getContentMetadata(key)
}
