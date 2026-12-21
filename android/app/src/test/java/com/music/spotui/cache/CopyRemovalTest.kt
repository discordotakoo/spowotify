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
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Astra review M63: every removal of one cached copy outside the size trim goes through
 * [PlaybackCache.removeCopy], which claims the key and checks the copy again before deleting
 * it. A copy that a player adopted before the removal ran stays, and the new stream is not
 * written under it; a copy written under the key after the removal was decided stays; an
 * unread copy of another length is removed.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CopyRemovalTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val key = "extension|first|spotify:track:4Do4JWdvKWwIAuR0e931Zb"
    private val owner = Any()
    private val instanceField = PlaybackCache::class.java.getDeclaredField("facade").apply { isAccessible = true }
    private var previous: Any? = null
    private lateinit var cache: SimpleCache

    @Before
    fun setUp() {
        previous = instanceField.get(PlaybackCache)
        val folder = File(context.cacheDir, "copy-removal-${System.nanoTime()}")
        cache = SimpleCache(folder, NoOpCacheEvictor(), StandaloneDatabaseProvider(context))
        instanceField.set(PlaybackCache, cache)
    }

    @After
    fun tearDown() {
        PlaybackCache.beforeDuplicateRemoval = null
        PlaybackCache.drop(owner)
        instanceField.set(PlaybackCache, previous)
        cache.release()
    }

    /** The stream has another length while a player reads the old copy: the copy stays. */
    @Test
    fun copyAPlayerAdoptedIsKeptAndTheOtherStreamIsNotCachedUnderIt() {
        write(key, 4L)
        PlaybackCache.hold(owner, key)

        assertFalse(PlaybackCache.admitStream(context, key, 9L))

        assertEquals(4L, PlaybackCache.cachedPrefixBytes(context, key))
        assertEquals(4L, PlaybackCache.contentLength(context, key))
    }

    /**
     * A removal decided for the copy of length 4 is delayed; meanwhile the copy is replaced by
     * one of length 6. The delayed removal leaves the replacement.
     */
    @Test
    fun delayedRemovalLeavesAReplacementWrittenUnderTheKey() {
        write(key, 4L)
        PlaybackCache.beforeDuplicateRemoval = {
            PlaybackCache.beforeDuplicateRemoval = null
            cache.removeResource(key)
            write(key, 6L)
        }

        assertFalse(PlaybackCache.removeCopy(context, key, expectedLength = 4L))

        assertEquals(6L, PlaybackCache.cachedPrefixBytes(context, key))
        assertEquals(6L, PlaybackCache.contentLength(context, key))
    }

    /** A copy of another length that nothing reads is removed, and the stream may be cached. */
    @Test
    fun unreadCopyOfAnotherLengthIsRemoved() {
        write(key, 4L)

        assertTrue(PlaybackCache.admitStream(context, key, 9L))

        assertEquals(0L, PlaybackCache.cachedPrefixBytes(context, key))
    }

    /** A player that adopts the copy while the removal is delayed is told not to rely on it. */
    @Test
    fun holdTakenWhileTheRemovalIsDelayedReportsIt() {
        write(key, 4L)
        var heldDuringRemoval = true
        PlaybackCache.beforeDuplicateRemoval = { heldDuringRemoval = PlaybackCache.hold(owner, key) }

        assertTrue(PlaybackCache.removeCopy(context, key, expectedLength = 4L))

        assertFalse(heldDuringRemoval)
    }

    private fun write(key: String, length: Long) {
        val span = cache.startReadWrite(key, 0L, length)
        val file = cache.startFile(key, 0L, length)
        file.writeBytes(ByteArray(length.toInt()) { it.toByte() })
        cache.commitFile(file, length)
        cache.releaseHoleSpan(span)
        PlaybackCache.recordContentLength(context, key, length)
    }
}
