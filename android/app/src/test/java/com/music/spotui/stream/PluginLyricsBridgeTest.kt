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
package com.music.spotui.stream

import android.app.Application
import android.content.ComponentName
import com.music.spotui.plugin.api.PluginContract
import com.music.spotui.plugin.api.v1.LyricsQuery
import com.music.spotui.plugin.api.v1.LyricsResult
import com.music.spotui.plugin.host.PluginHostResult
import com.music.spotui.plugin.host.binding.MainThreadGuard
import com.music.spotui.plugin.host.binding.PluginBindingManager
import com.music.spotui.plugin.host.binding.PluginServiceConnector
import com.music.spotui.plugin.host.binding.ServiceBindingHandle
import com.music.spotui.plugin.host.callback.PlaybackObserverFanOut
import com.music.spotui.plugin.host.conditions.DeviceConditions
import com.music.spotui.plugin.host.conditions.DeviceConditionsProvider
import com.music.spotui.plugin.host.dispatch.PluginDispatcher
import com.music.spotui.plugin.host.registry.BuiltInProvider
import com.music.spotui.plugin.host.registry.ProviderCapability
import com.music.spotui.plugin.host.registry.ProviderRegistry
import com.music.spotui.ui.plugins.testCatalog
import com.music.spotui.ui.plugins.testOrdering
import com.music.spotui.ui.plugins.testTrust
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Lyrics lookups through [PluginLyricsBridge] and a real [PluginDispatcher]. The bridge waits for
 * the dispatcher on the calling thread for a limited time. That a call into an extension which
 * blocks its thread ends at the host's deadline is checked in the plugin host's
 * `LyricsRunningOnlyTest`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PluginLyricsBridgeTest {

    private class Conditions : DeviceConditionsProvider {
        override val conditions: StateFlow<DeviceConditions> = MutableStateFlow(DeviceConditions())
        override fun current(): DeviceConditions = conditions.value
    }

    private class FakeLyrics(
        override val providerId: String,
        override val defaultPriority: Int,
        val answer: suspend () -> PluginHostResult<LyricsResult>,
    ) : BuiltInProvider {
        override val displayName: String = providerId
        override val capabilities: Set<ProviderCapability> = setOf(ProviderCapability.LYRICS)
        val calls = AtomicInteger()
        override suspend fun fetchLyrics(query: LyricsQuery): PluginHostResult<LyricsResult> {
            calls.incrementAndGet()
            return answer()
        }
    }

    private val managers = mutableListOf<PluginBindingManager>()

    private fun dispatcher(vararg providers: BuiltInProvider): PluginDispatcher {
        val conditions = Conditions()
        val catalog = testCatalog()
        val trust = testTrust()
        val manager = PluginBindingManager(
            connector = object : PluginServiceConnector {
                override suspend fun bind(componentName: ComponentName): ServiceBindingHandle =
                    error("No extension process is started in this test")
            },
            trustStore = trust,
            observerFanOut = PlaybackObserverFanOut(),
            deviceConditionsProvider = conditions,
            mainThreadGuard = MainThreadGuard { false },
        ).also { managers += it }
        val registry = ProviderRegistry(catalog, trust, testOrdering(), providers.toList())
        return PluginDispatcher(registry, manager, trust, catalog, conditions)
    }

    private val lyrics = LyricsResult(
        found = true,
        syncType = PluginContract.LyricsSyncType.LINE,
        content = "[00:01.00] Hello\n[00:03.00] World",
        format = "lrc",
    )

    private fun fetch(
        dispatcher: PluginDispatcher,
        startExtensions: Boolean = true,
        omitted: MutableList<String>? = null,
        timeoutMs: Long = 8_000L,
    ) = PluginLyricsBridge.fetchWith(
        dispatcher = dispatcher,
        spotifyTrackId = "4uLU6hMCjMI75M1A2tKUQC",
        title = "Song",
        artist = "Artist",
        album = "Album",
        durationMs = 200_000L,
        startExtensions = startExtensions,
        omitted = omitted,
        timeoutMs = timeoutMs,
    )

    @After
    fun tearDown() {
        managers.forEach { it.close() }
    }

    @Test
    fun foundLyricsAreReturnedAsLyricsData() {
        val provider = FakeLyrics("lyrics", 1) { PluginHostResult.Success(lyrics) }

        val data = fetch(dispatcher(provider))

        assertNotNull(data)
        assertEquals("Line", data!!.optString("mode"))
        assertEquals(2, data.optJSONArray("lines")!!.length())
        assertEquals(1, provider.calls.get())
    }

    @Test
    fun lookupWithoutStartingExtensionsStillAsksBuiltInProviders() {
        val provider = FakeLyrics("lyrics", 1) { PluginHostResult.Success(lyrics) }
        val omitted = mutableListOf<String>()

        val data = fetch(dispatcher(provider), startExtensions = false, omitted = omitted)

        assertNotNull(data)
        assertTrue(omitted.isEmpty())
        assertEquals(1, provider.calls.get())
    }

    /**
     * M4: the first provider answers with lyrics the app cannot read. The answer counts as not
     * found, so the next provider is asked and its lyrics are returned.
     */
    @Test
    fun unreadableAnswerLetsTheNextProviderAnswer() {
        val unreadable = FakeLyrics("unreadable", 2) {
            PluginHostResult.Success(
                LyricsResult(
                    found = true,
                    syncType = PluginContract.LyricsSyncType.LINE,
                    content = "[ar:Artist]\n[ti:Song]",
                    format = "lrc",
                ),
            )
        }
        val readable = FakeLyrics("readable", 1) { PluginHostResult.Success(lyrics) }

        val data = fetch(dispatcher(unreadable, readable))

        assertNotNull(data)
        assertEquals("Line", data!!.optString("mode"))
        assertEquals("readable", data.optString("source"))
        assertEquals(1, unreadable.calls.get())
        assertEquals(1, readable.calls.get())
    }

    @Test
    fun lookupThatDoesNotAnswerEndsAtTheWait() {
        val slow = FakeLyrics("slow", 1) {
            delay(5_000L)
            PluginHostResult.Success(lyrics)
        }

        val started = System.nanoTime()
        val data = fetch(dispatcher(slow), timeoutMs = 200L)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L

        assertNull(data)
        assertTrue("waited $elapsedMs ms", elapsedMs < 2_000L)
    }
}
