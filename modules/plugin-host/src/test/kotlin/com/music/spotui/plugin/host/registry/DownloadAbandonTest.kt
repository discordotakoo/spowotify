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

import com.music.spotui.plugin.api.PluginContract
import com.music.spotui.plugin.api.v1.DownloadRequest
import com.music.spotui.plugin.api.v1.IDownloadCallback
import com.music.spotui.plugin.api.v1.IDownloadProvider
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
import com.music.spotui.plugin.host.discovery.PluginCatalog
import com.music.spotui.plugin.host.dispatch.PluginDispatcher
import com.music.spotui.plugin.host.trust.InMemoryPluginTrustStorage
import com.music.spotui.plugin.host.trust.PluginTrustStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections

/**
 * Checks a download whose start the extension accepts only after the host stopped waiting: the
 * job is asked to stop by its request id after it was accepted, and its later callbacks reach
 * nobody.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadAbandonTest {

    @Test
    fun startAcceptedAfterTheHandshakeDeadlineIsCancelledAndItsCallbacksIgnored() = runBlocking {
        val plugin = TestPluginFixtures.discoveredPlugin(
            pluginId = "plugin.slowstart",
            displayName = "SlowStart",
            capabilities = PluginContract.Capability.CAP_DOWNLOAD,
        )
        val events = Collections.synchronizedList(mutableListOf<String>())
        val provider = object : IDownloadProvider.Stub() {
            override fun canDownload(track: TrackDescriptor): Boolean = true

            override fun startDownload(request: DownloadRequest, callback: IDownloadCallback) {
                // The extension accepts the request after the host's handshake deadline, then
                // keeps reporting progress for the job it started.
                Thread.sleep(400L)
                events += "started:${request.requestId}"
                Thread {
                    Thread.sleep(150L)
                    callback.onProgress(request.requestId, 10L, 100L)
                    callback.onCompleted(request.requestId, null)
                }.start()
            }

            override fun cancelDownload(requestId: String) {
                events += "cancelled:$requestId"
            }
        }
        val catalog = PluginCatalog(FakePluginDiscoverySource(listOf(plugin))).apply { refresh() }
        val trustStore = PluginTrustStore(InMemoryPluginTrustStorage()).apply {
            approvePlugin(plugin.packageName, plugin.signingCertSha256, plugin.capabilities)
        }
        val ordering = ProviderOrderingStore(InMemoryProviderOrderingStorage()).apply {
            setProviderOrder(ProviderCapability.DOWNLOAD, listOf(plugin.pluginId))
        }
        val connector = FakePluginServiceConnector()
        connector.register(plugin.componentName) {
            FakeServiceBindingHandle(
                ExampleTonePluginFixtureBinder(pluginId = plugin.pluginId, downloadProviderOverride = provider),
            )
        }
        val conditions = FakeDeviceConditionsProvider()
        val fanOut = PlaybackObserverFanOut()
        val timeoutConfig = HostTimeoutConfig(downloadHandshakeTimeoutMs = 150L)
        val bindingManager = PluginBindingManager(
            connector = connector,
            trustStore = trustStore,
            observerFanOut = fanOut,
            deviceConditionsProvider = conditions,
            timeoutConfig = timeoutConfig,
            mainThreadGuard = MainThreadGuard { false },
        )
        val dispatcher = PluginDispatcher(
            registry = ProviderRegistry(catalog, trustStore, ordering),
            bindingManager = bindingManager,
            trustStore = trustStore,
            catalog = catalog,
            deviceConditionsProvider = conditions,
            timeoutConfig = timeoutConfig,
        )
        val stagingDir = kotlin.io.path.createTempDirectory("spowotify-dl-abandon").toFile()
        try {
            val progress = Collections.synchronizedList(mutableListOf<Long>())
            val outcome = dispatcher.startDownload(
                track = TrackDescriptor("track-slow", title = "Slow"),
                stagingDir = stagingDir,
                onProgress = { progress += it.bytesWritten },
            )
            assertTrue(outcome is PluginHostResult.Failure)
            // A cancellation reaches the job after the extension accepted it (one sent before
            // the start returned would arrive too early to stop it).
            // The worker thread may append while the list is searched, so the search holds its lock.
            fun started() = synchronized(events) { events.indexOfFirst { it.startsWith("started:") } }
            fun cancelled() = synchronized(events) { events.indexOfLast { it.startsWith("cancelled:") } }
            withTimeout(3_000L) { while (started() < 0 || cancelled() < started()) delay(10L) }
            val started = started()
            val cancelled = cancelled()
            assertEquals(events[started].removePrefix("started:"), events[cancelled].removePrefix("cancelled:"))
            // Its later progress reaches nobody.
            delay(400L)
            assertTrue(progress.isEmpty())
        } finally {
            stagingDir.deleteRecursively()
            bindingManager.close()
            fanOut.close()
        }
    }
}
