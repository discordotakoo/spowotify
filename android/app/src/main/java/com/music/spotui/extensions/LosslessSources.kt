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
package com.music.spotui.extensions

import com.music.spotui.orpheon.OrpheonRuntime
import com.music.spotui.plugin.api.PluginContract
import com.music.spotui.plugin.host.registry.ProviderCapability
import com.music.spotui.plugin.host.registry.ProviderDefaults
import com.music.spotui.plugins.SpowotifyPlugins

/**
 * Answers which installed, switched-on extensions return lossless audio.
 *
 * An extension counts when its manifest or catalog entry declares `lossless`, or when it is one of
 * the lossless sources Spowotify knows ([ProviderDefaults.KNOWN_LOSSLESS]). Extensions that accept
 * the Lossless quality setting but return compressed audio (for example AAC or Opus) do not count,
 * so choosing Lossless only means something when one of these is installed.
 */
object LosslessSources {

    /** What a source is needed for. */
    enum class Use { PLAYBACK, DOWNLOAD }

    /** Provider ids of installed, switched-on lossless sources that can serve [use]. */
    fun active(use: Use): List<String> {
        val host = SpowotifyPlugins.host ?: return emptyList()
        val flag = when (use) {
            Use.PLAYBACK -> PluginContract.Capability.CAP_MEDIA_STREAM
            Use.DOWNLOAD -> PluginContract.Capability.CAP_DOWNLOAD
        }
        val registry = host.registry
        val external = host.catalog.plugins.value.filter { plugin ->
            plugin.isValid &&
                host.trustStore.isPluginEnabled(plugin) &&
                host.trustStore.approvedCapabilitiesFor(plugin) and flag != 0 &&
                registry.returnsLossless(plugin.pluginId)
        }.map { it.pluginId }
        val capability = when (use) {
            Use.PLAYBACK -> ProviderCapability.STREAM
            Use.DOWNLOAD -> ProviderCapability.DOWNLOAD
        }
        val builtIn = registry.listBuiltInProviders().filter { provider ->
            capability in provider.capabilities &&
                registry.returnsLossless(provider.providerId) &&
                (!provider.providerId.startsWith(OrpheonRuntime.PROVIDER_PREFIX) ||
                    OrpheonRuntime.isEnabled(provider.providerId))
        }.map { it.providerId }
        return (external + builtIn).distinct()
    }

    /** True when at least one lossless source can serve [use]. */
    fun anyActive(use: Use = Use.PLAYBACK): Boolean = active(use).isNotEmpty()

    /** True when [providerId] returns lossless audio. */
    fun isLossless(providerId: String): Boolean =
        SpowotifyPlugins.host?.registry?.returnsLossless(providerId)
            ?: ProviderDefaults.returnsLossless(providerId)
}
