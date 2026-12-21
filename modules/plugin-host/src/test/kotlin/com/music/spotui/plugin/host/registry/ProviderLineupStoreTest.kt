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
import com.music.spotui.plugin.host.FakePluginDiscoverySource
import com.music.spotui.plugin.host.TestPluginFixtures
import com.music.spotui.plugin.host.discovery.PluginCatalog
import com.music.spotui.plugin.host.trust.InMemoryPluginTrustStorage
import com.music.spotui.plugin.host.trust.PluginTrustStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Checks how the saved lineups (order plus removed sources) are stored, how a new install is
 * placed into them, and that the registry asks only the sources of the lineup.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProviderLineupStoreTest {
    private val direct = ProviderDefaults.DIRECT_ID
    private val youtube = ProviderDefaults.YOUTUBE_ID
    private val lossless = PluginContract.Quality.LOSSLESS
    private val high = PluginContract.Quality.HIGH

    @Test
    fun lineupIsSavedPerTierWithItsRemovedSources() {
        val store = ProviderOrderingStore(InMemoryProviderOrderingStorage())
        assertNull(store.getSavedOrder(ProviderCapability.STREAM, lossless))
        store.setLineup(ProviderCapability.STREAM, listOf("ext.1", direct, youtube), setOf("ext.2"), lossless)
        assertEquals(listOf("ext.1", direct, youtube), store.getSavedOrder(ProviderCapability.STREAM, lossless))
        assertEquals(setOf("ext.2"), store.getLeftOut(ProviderCapability.STREAM, lossless))
        // Another tier and the download order are not touched.
        assertNull(store.getSavedOrder(ProviderCapability.STREAM, high))
        assertTrue(store.getLeftOut(ProviderCapability.DOWNLOAD, lossless).isEmpty())
        store.resetLineup(ProviderCapability.STREAM, lossless)
        assertNull(store.getSavedOrder(ProviderCapability.STREAM, lossless))
        assertTrue(store.getLeftOut(ProviderCapability.STREAM, lossless).isEmpty())
    }

    @Test
    fun aNewInstallJoinsEveryOrderExceptOrdersThatRemovedIt() {
        val store = ProviderOrderingStore(InMemoryProviderOrderingStorage())
        store.setLineup(ProviderCapability.STREAM, listOf(direct, youtube), emptySet(), high)
        store.setLineup(ProviderCapability.STREAM, listOf(direct, youtube), setOf("ext.new"), lossless)
        store.setLineup(ProviderCapability.STREAM, listOf(direct, youtube), emptySet(), PluginContract.Quality.DATA_SAVER)
        val changed = store.placeNewProvider(
            ProviderCapability.STREAM, "ext.new", direct, youtube,
            listOf(high, lossless, PluginContract.Quality.DATA_SAVER),
        )
        assertEquals(2, changed)
        assertEquals(listOf(direct, "ext.new", youtube), store.getSavedOrder(ProviderCapability.STREAM, high))
        assertEquals(listOf(direct, youtube), store.getSavedOrder(ProviderCapability.STREAM, lossless))
        assertEquals(listOf(direct, "ext.new", youtube), store.getSavedOrder(ProviderCapability.STREAM, PluginContract.Quality.DATA_SAVER))
    }

    @Test
    fun theRegistryAsksEverySourceOfTheLineup() {
        val plugins = (1..6).map { n ->
            TestPluginFixtures.discoveredPlugin(
                "ext.$n",
                displayName = "Ext $n",
                capabilities = PluginContract.Capability.CAP_MEDIA_STREAM,
            )
        } + TestPluginFixtures.discoveredPlugin(
            youtube,
            displayName = "YouTube",
            capabilities = PluginContract.Capability.CAP_MEDIA_STREAM,
        )
        val directProvider = object : BuiltInProvider {
            override val providerId = direct
            override val displayName = "Direct"
            override val capabilities = setOf(ProviderCapability.STREAM)
            override val defaultPriority = 0
        }
        val catalog = PluginCatalog(FakePluginDiscoverySource(plugins)).apply { refresh() }
        val trust = PluginTrustStore(InMemoryPluginTrustStorage()).apply {
            plugins.forEach { approvePlugin(it.packageName, it.signingCertSha256, it.capabilities) }
        }
        val store = ProviderOrderingStore(InMemoryProviderOrderingStorage())
        store.setLineup(
            ProviderCapability.STREAM,
            listOf("ext.3", "ext.1", "ext.2", "ext.4", "ext.5", direct, youtube),
            emptySet(),
            high,
        )
        val registry = ProviderRegistry(catalog, trust, store, listOf(directProvider))
        registry.losslessFirst = false
        val asked = registry.getOrderedProviders(ProviderCapability.STREAM, high).map { it.id }
        // ext.6 was never listed, so it joins at the end; there is no limit on the number of sources.
        assertEquals(listOf("ext.3", "ext.1", "ext.2", "ext.4", "ext.5", direct, youtube, "ext.6"), asked)
        val lineup = registry.lineup(ProviderCapability.STREAM, high)
        assertEquals(asked, lineup.active)
        assertTrue(lineup.spare.isEmpty())
        // A source the listener removed is not asked unless a song is pinned to it.
        store.setLineup(
            ProviderCapability.STREAM,
            listOf("ext.3", "ext.1", "ext.2", "ext.4", "ext.5", direct, youtube),
            setOf("ext.6"),
            high,
        )
        assertEquals(listOf("ext.6"), registry.lineup(ProviderCapability.STREAM, high).spare)
        assertEquals(
            listOf("ext.6"),
            registry.getOrderedProviders(ProviderCapability.STREAM, high, pinnedProviderId = "ext.6").map { it.id }.take(1),
        )
    }
}
