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

import com.music.spotui.plugin.api.PluginContract
import com.music.spotui.plugin.api.v1.ILyricsProvider
import com.music.spotui.plugin.api.v1.LyricsQuery
import com.music.spotui.plugin.api.v1.LyricsResult
import com.music.spotui.plugin.api.v1.TrackDescriptor
import com.music.spotui.plugin.host.ExampleTonePluginFixtureBinder
import com.music.spotui.plugin.host.FakeDeviceConditionsProvider
import com.music.spotui.plugin.host.FakePluginDiscoverySource
import com.music.spotui.plugin.host.FakePluginServiceConnector
import com.music.spotui.plugin.host.FakeServiceBindingHandle
import com.music.spotui.plugin.host.HostTimeoutConfig
import com.music.spotui.plugin.host.PluginHostError
import com.music.spotui.plugin.host.PluginHostResult
import com.music.spotui.plugin.host.TestPluginFixtures
import com.music.spotui.plugin.host.binding.MainThreadGuard
import com.music.spotui.plugin.host.binding.PluginBindingManager
import com.music.spotui.plugin.host.callback.PlaybackObserverFanOut
import com.music.spotui.plugin.host.discovery.DiscoveredPlugin
import com.music.spotui.plugin.host.discovery.PluginCatalog
import com.music.spotui.plugin.host.registry.ProviderRegistry
import com.music.spotui.plugin.host.trust.InMemoryPluginTrustStorage
import com.music.spotui.plugin.host.trust.PluginTrustStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Lyrics lookups made while the app is in the background ask only the lyrics extensions whose
 * process is already running ([PluginDispatcher.fetchLyrics] with `startStopped = false`), and a
 * lyrics call that does not return ends at the host's lyrics deadline.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LyricsRunningOnlyTest {

    private class Setup(
        val connector: FakePluginServiceConnector,
        val manager: PluginBindingManager,
        val dispatcher: PluginDispatcher,
        val first: DiscoveredPlugin,
        val second: DiscoveredPlugin,
        val firstCalls: AtomicInteger,
        val secondCalls: AtomicInteger,
        val fanOut: PlaybackObserverFanOut,
        /** Runs while the dispatcher completes the track identity, before any extension is asked. */
        val onIdentity: AtomicReference<(suspend () -> Unit)?>,
    ) : AutoCloseable {
        override fun close() {
            manager.close()
            fanOut.close()
        }
    }

    private fun lyricsBinder(
        calls: AtomicInteger,
        found: Boolean,
        block: CountDownLatch? = null,
    ) = object : ILyricsProvider.Stub() {
        override fun fetchLyrics(query: LyricsQuery): LyricsResult {
            calls.incrementAndGet()
            // Stands in for an extension whose request hangs: the calling thread stays blocked.
            block?.await(10, TimeUnit.SECONDS)
            return if (found) {
                LyricsResult(
                    found = true,
                    syncType = PluginContract.LyricsSyncType.LINE,
                    content = "[00:01.00] Hello",
                    format = "lrc",
                )
            } else {
                LyricsResult(found = false)
            }
        }
    }

    /** Two lyrics extensions; the registry orders them by descending priority, first before second. */
    private fun setup(
        secondFinds: Boolean = true,
        firstBlocks: CountDownLatch? = null,
        timeouts: HostTimeoutConfig = HostTimeoutConfig(),
    ): Setup {
        val first = TestPluginFixtures.discoveredPlugin(
            pluginId = "plugin.lyrics.first",
            capabilities = PluginContract.Capability.CAP_LYRICS,
        ).copy(defaultPriority = 2)
        val second = TestPluginFixtures.discoveredPlugin(
            pluginId = "plugin.lyrics.second",
            capabilities = PluginContract.Capability.CAP_LYRICS,
        ).copy(defaultPriority = 1)
        val catalog = PluginCatalog(FakePluginDiscoverySource(listOf(first, second))).apply { refresh() }
        val trust = PluginTrustStore(InMemoryPluginTrustStorage()).apply {
            approvePlugin(first.packageName, first.signingCertSha256, first.capabilities)
            approvePlugin(second.packageName, second.signingCertSha256, second.capabilities)
        }
        val firstCalls = AtomicInteger()
        val secondCalls = AtomicInteger()
        val connector = FakePluginServiceConnector().apply {
            register(first.componentName) {
                FakeServiceBindingHandle(
                    ExampleTonePluginFixtureBinder(
                        pluginId = first.pluginId,
                        defaultPriority = 2,
                        lyricsProviderOverride = lyricsBinder(firstCalls, found = false, block = firstBlocks),
                    ),
                )
            }
            register(second.componentName) {
                FakeServiceBindingHandle(
                    ExampleTonePluginFixtureBinder(
                        pluginId = second.pluginId,
                        defaultPriority = 1,
                        lyricsProviderOverride = lyricsBinder(secondCalls, found = secondFinds),
                    ),
                )
            }
        }
        val conditions = FakeDeviceConditionsProvider()
        val fanOut = PlaybackObserverFanOut()
        val onIdentity = AtomicReference<(suspend () -> Unit)?>()
        val manager = PluginBindingManager(
            connector = connector,
            trustStore = trust,
            observerFanOut = fanOut,
            deviceConditionsProvider = conditions,
            mainThreadGuard = MainThreadGuard { false },
            timeoutConfig = timeouts,
        )
        val dispatcher = PluginDispatcher(
            registry = ProviderRegistry(catalog, trust),
            bindingManager = manager,
            trustStore = trust,
            catalog = catalog,
            deviceConditionsProvider = conditions,
            timeoutConfig = timeouts,
            metadataResolver = { onIdentity.get()?.invoke(); null },
        )
        return Setup(connector, manager, dispatcher, first, second, firstCalls, secondCalls, fanOut, onIdentity)
    }

    private val query = LyricsQuery(track = TrackDescriptor("t-lyrics", title = "Lyrics Song"))

    @Test
    fun stoppedExtensionsAreLeftOutAndNotStarted() = runBlocking {
        setup().use { s ->
            val omitted = mutableListOf<String>()
            val result = s.dispatcher.fetchLyrics(query, startStopped = false, omitted = omitted)

            assertTrue(result is PluginHostResult.Failure)
            val error = (result as PluginHostResult.Failure).error as PluginHostError.AllProvidersFailed
            assertTrue(error.attempts.isEmpty())
            assertEquals(listOf(s.first.pluginId, s.second.pluginId), omitted)
            assertNull(s.connector.bindCalls[s.first.componentName])
            assertNull(s.connector.bindCalls[s.second.componentName])
            assertFalse(s.manager.isBound(s.first.pluginId))
        }
    }

    @Test
    fun runningExtensionIsAskedAndStoppedOneIsLeftOut() = runBlocking {
        setup().use { s ->
            // Only the first extension is running.
            assertTrue(s.manager.acquireSession(s.first) is PluginHostResult.Success)
            assertTrue(s.manager.isBound(s.first.pluginId))

            val omitted = mutableListOf<String>()
            val result = s.dispatcher.fetchLyrics(query, startStopped = false, omitted = omitted)

            assertEquals(1, s.firstCalls.get())
            assertEquals(0, s.secondCalls.get())
            assertEquals(listOf(s.second.pluginId), omitted)
            assertNull(s.connector.bindCalls[s.second.componentName])
            val error = (result as PluginHostResult.Failure).error as PluginHostError.AllProvidersFailed
            assertEquals(listOf(s.first.pluginId), error.attempts.map { it.providerId })
            val reported = error.attempts.single().error as PluginHostError.PluginReported
            assertEquals(PluginContract.ErrorCode.ERROR_NOT_FOUND, reported.pluginError.code)
            // The first extension was started once, before the lookup.
            assertEquals(1, s.connector.bindCalls[s.first.componentName])
        }
    }

    @Test
    fun closedSessionIsNotStartedAgainByARunningOnlyLookup() = runBlocking {
        setup().use { s ->
            assertTrue(s.manager.acquireSession(s.first) is PluginHostResult.Success)
            assertTrue(s.manager.isBound(s.first.pluginId))
            // The session closes, as it does when its idle time runs out.
            s.manager.unbind(s.first.pluginId)
            assertFalse(s.manager.isBound(s.first.pluginId))

            val omitted = mutableListOf<String>()
            s.dispatcher.fetchLyrics(query, startStopped = false, omitted = omitted)

            assertEquals(listOf(s.first.pluginId, s.second.pluginId), omitted)
            assertEquals(0, s.firstCalls.get())
            assertEquals(1, s.connector.bindCalls[s.first.componentName])
        }
    }

    /**
     * M3: the running session is held when the lookup selects it, and it is closed explicitly
     * while the track identity is being completed. The extension is left out; it is not bound
     * again by the call.
     */
    @Test
    fun sessionClosedWhileTheTrackIdentityIsCompletedIsNotStartedAgain() = runBlocking {
        setup().use { s ->
            assertTrue(s.manager.acquireSession(s.first) is PluginHostResult.Success)
            s.onIdentity.set { s.manager.unbind(s.first.pluginId) }

            val omitted = mutableListOf<String>()
            s.dispatcher.fetchLyrics(query, startStopped = false, omitted = omitted)

            assertEquals(listOf(s.first.pluginId, s.second.pluginId), omitted)
            assertEquals(0, s.firstCalls.get())
            assertEquals(1, s.connector.bindCalls[s.first.componentName])
            assertFalse(s.manager.isBound(s.first.pluginId))
        }
    }

    @Test
    fun lyricsCallThatBlocksEndsAtTheDeadlineAndTheNextExtensionIsAsked() = runBlocking {
        val release = CountDownLatch(1)
        setup(firstBlocks = release, timeouts = HostTimeoutConfig(fetchLyricsTimeoutMs = 300L)).use { s ->
            try {
                val started = System.nanoTime()
                val result = s.dispatcher.fetchLyrics(query)
                val elapsedMs = (System.nanoTime() - started) / 1_000_000L

                // The caller is not held by the blocked call (the bind of each extension and the
                // second call add a little time on top of the 300 ms deadline).
                assertTrue("waited $elapsedMs ms", elapsedMs < 2_500L)
                assertEquals(1, s.firstCalls.get())
                assertEquals(1, s.secondCalls.get())
                assertTrue(result is PluginHostResult.Success)
                assertEquals(s.second.pluginId, (result as PluginHostResult.Success).value.providerId)
            } finally {
                release.countDown()
            }
        }
    }

    @Test
    fun defaultCallStillStartsExtensionsInOrder() = runBlocking {
        setup().use { s ->
            val result = s.dispatcher.fetchLyrics(query)

            assertEquals(1, s.firstCalls.get())
            assertEquals(1, s.secondCalls.get())
            assertTrue(result is PluginHostResult.Success)
            assertEquals("[00:01.00] Hello", (result as PluginHostResult.Success).value.resolvedContent)
        }
    }
}
