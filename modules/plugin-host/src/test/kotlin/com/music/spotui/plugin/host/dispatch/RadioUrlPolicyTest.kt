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
import com.music.spotui.plugin.host.bundle.BundleManifest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks which radio stream addresses Spowotify accepts and how the radio capability is declared. */
class RadioUrlPolicyTest {
    @Test
    fun acceptsHttpsStreams() {
        assertTrue(PluginDispatcher.isPlayableRadioUrl("https://stream.example.org/live.mp3"))
        assertTrue(PluginDispatcher.isPlayableRadioUrl("HTTPS://radio.example.net:8443/stream?type=aac"))
    }

    @Test
    fun refusesOtherAddresses() {
        assertFalse(PluginDispatcher.isPlayableRadioUrl(null))
        assertFalse(PluginDispatcher.isPlayableRadioUrl(""))
        assertFalse(PluginDispatcher.isPlayableRadioUrl("http://stream.example.org/live.mp3"))
        assertFalse(PluginDispatcher.isPlayableRadioUrl("https://user:secret@stream.example.org/live"))
        assertFalse(PluginDispatcher.isPlayableRadioUrl("file:///sdcard/music.mp3"))
        assertFalse(PluginDispatcher.isPlayableRadioUrl("content://media/external/audio/1"))
        assertFalse(PluginDispatcher.isPlayableRadioUrl("https:///no-host"))
        assertFalse(PluginDispatcher.isPlayableRadioUrl("not a url"))
    }

    @Test
    fun radioTokenAndFeatureMapToTheCapability() {
        assertTrue((PluginContract.Capability.parseTokens("radio") and PluginContract.Capability.CAP_RADIO) != 0)
        val manifest = BundleManifest(
            id = "com.example.radio",
            name = "Radio",
            version = "1.0.0",
            apiVersion = PluginContract.API_VERSION,
            entryClass = "com.example.Radio",
            features = listOf("radio"),
            sites = listOf("api.example.org"),
        )
        assertTrue((manifest.capabilitiesMask() and PluginContract.Capability.CAP_RADIO) != 0)
    }
}
