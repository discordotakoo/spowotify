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
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Astra review M42: the size trim plans its victims from the keys that were free when it
 * started. A player that holds a planned key before its spans are removed keeps it, because the
 * trim claims each key again right before removing it.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SizeTrimHoldTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun keyHeldAfterThePlanIsKept() {
        val held = HashSet<String>()
        val cache = cacheWith(
            isProtected = { it in held },
            // A player holds "first" after the plan was made, right before its removal.
            claim = { key ->
                if (key == "first") held += key
                key !in held
            },
        )
        try {
            write(cache, "first")
            write(cache, "second")
            assertEquals(4L, cache.getCachedBytes("first", 0L, 4L))
        } finally {
            cache.release()
        }
    }

    @Test
    fun freeKeyIsStillTrimmed() {
        val cache = cacheWith(isProtected = { false }, claim = { true })
        try {
            write(cache, "first")
            write(cache, "second")
            assertEquals(0L, cache.getCachedBytes("first", 0L, 4L))
        } finally {
            cache.release()
        }
    }

    private fun cacheWith(isProtected: (String) -> Boolean, claim: (String) -> Boolean): SimpleCache {
        val evictor = SmartCacheEvictor(
            limitBytes = { 6L },
            valueOf = { 0.0 },
            isProtected = isProtected,
            claim = claim,
        )
        val folder = File(context.cacheDir, "size-trim-${System.nanoTime()}")
        return SimpleCache(folder, evictor, StandaloneDatabaseProvider(context))
    }

    private fun write(cache: SimpleCache, key: String) {
        val span = cache.startReadWrite(key, 0L, 4L)
        val file = cache.startFile(key, 0L, 4L)
        file.writeBytes(byteArrayOf(1, 2, 3, 4))
        cache.commitFile(file, 4L)
        cache.releaseHoleSpan(span)
    }
}
