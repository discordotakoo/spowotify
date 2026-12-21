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

import android.app.Application
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The main thread reads the media cache through [MainThreadCache], which answers from
 * [CacheMirror] instead of waiting for the cache's lock (GitHub issue 5: the app stopped
 * responding when play was pressed soon after launch). These tests check that the copy gives the
 * same answers as the Media3 cache, after writes, removals and a restart that re-indexes the
 * folder. Robolectric runs tests on the main thread, so the facade uses the copy here.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MainThreadCacheTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val folder = File(context.cacheDir, "mirror-${System.nanoTime()}")

    @Test
    fun mirrorAnswersLikeTheCache() {
        val (cache, facade) = open()
        try {
            write(cache, "a", 0L, 10)
            write(cache, "a", 10L, 5)
            write(cache, "a", 30L, 8)
            write(cache, "b", 4L, 6)
            setLength(facade, "a", 38L)
            assertSame(cache, facade, listOf("a", "b", "missing"))
            assertEquals(cache.keys, facade.keys)
            assertEquals(cache.cacheSpace, facade.cacheSpace)
            assertEquals(38L, ContentMetadata.getContentLength(facade.getContentMetadata("a")))
        } finally {
            cache.release()
        }
    }

    @Test
    fun mirrorFollowsRemovalsAndRestarts() {
        val (cache, facade) = open()
        write(cache, "a", 0L, 10)
        write(cache, "a", 10L, 10)
        write(cache, "c", 0L, 4)
        setLength(facade, "a", 20L)
        cache.removeSpan(cache.getCachedSpans("a").first())
        assertSame(cache, facade, listOf("a", "c"))
        cache.removeResource("c")
        assertSame(cache, facade, listOf("a", "c"))
        assertEquals(cache.keys, facade.keys)
        cache.release()

        // A restart indexes the folder again; the copy is rebuilt from those spans.
        val (reopened, again) = open()
        try {
            assertTrue(reopened.keys.isNotEmpty())
            assertSame(reopened, again, listOf("a", "c"))
            assertEquals(20L, ContentMetadata.getContentLength(again.getContentMetadata("a")))
        } finally {
            reopened.release()
        }
    }

    private fun open(): Pair<SimpleCache, MainThreadCache> {
        val mirror = CacheMirror()
        val evictor = SmartCacheEvictor(
            limitBytes = { Long.MAX_VALUE },
            valueOf = { 0.0 },
            isProtected = { false },
            mirror = mirror,
        )
        val cache = SimpleCache(folder, evictor, StandaloneDatabaseProvider(context))
        // Waits for the index, as a background reader would.
        cache.keys
        assertTrue(mirror.ready)
        return cache to MainThreadCache(cache, mirror)
    }

    private fun assertSame(cache: SimpleCache, facade: MainThreadCache, keys: List<String>) {
        for (key in keys) {
            for (position in 0L..40L) {
                for (length in listOf(1L, 3L, 5L, 10L, 25L, 100L, C.LENGTH_UNSET.toLong(), Long.MAX_VALUE)) {
                    if (length != C.LENGTH_UNSET.toLong()) {
                        assertEquals(
                            "cachedLength $key $position $length",
                            cache.getCachedLength(key, position, length),
                            facade.getCachedLength(key, position, length),
                        )
                        assertEquals(
                            "isCached $key $position $length",
                            cache.isCached(key, position, length),
                            facade.isCached(key, position, length),
                        )
                    }
                    assertEquals(
                        "cachedBytes $key $position $length",
                        cache.getCachedBytes(key, position, length),
                        facade.getCachedBytes(key, position, length),
                    )
                }
            }
        }
    }

    private fun setLength(facade: MainThreadCache, key: String, length: Long) {
        val mutations = ContentMetadataMutations()
        ContentMetadataMutations.setContentLength(mutations, length)
        facade.applyContentMetadataMutations(key, mutations)
    }

    private fun write(cache: SimpleCache, key: String, position: Long, size: Int) {
        val span = cache.startReadWrite(key, position, size.toLong())
        val file = cache.startFile(key, position, size.toLong())
        file.writeBytes(ByteArray(size) { 1 })
        cache.commitFile(file, size.toLong())
        cache.releaseHoleSpan(span)
    }
}
