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
package com.music.spotui.plugin.host.bundle

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import com.music.spotui.plugin.api.PluginContract
import com.music.spotui.plugin.api.v1.HeaderEntry
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ListenerSitesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun onlyEncryptedAddressesWithoutCredentialsAreAccepted() {
        assertEquals("music.example.net", ListenerSites.hostOf("https://Music.Example.net/remote.php/dav/files/me/").getOrThrow())
        assertEquals("192.168.1.20", ListenerSites.hostOf(" https://192.168.1.20:8443/dav ").getOrThrow())
        assertTrue(ListenerSites.hostOf("http://music.example.net/").exceptionOrNull()!!.message!!.contains("https://"))
        assertTrue(ListenerSites.hostOf("https://me:secret@music.example.net/").isFailure)
        assertTrue(ListenerSites.hostOf("ftp://music.example.net/").isFailure)
        assertTrue(ListenerSites.hostOf("").isFailure)
        assertTrue(ListenerSites.hostOf("not an address").isFailure)
    }

    @Test
    fun grantedHostsArePerExtensionAndCanBeRemoved() {
        ListenerSites.grant(context, "ext.one", "https://nas.example.net/dav").getOrThrow()
        ListenerSites.grant(context, "ext.one", "https://nas.example.net/other").getOrThrow()
        assertEquals(listOf("nas.example.net"), ListenerSites.hosts(context, "ext.one"))
        assertEquals(emptyList<String>(), ListenerSites.hosts(context, "ext.two"))
        ListenerSites.revoke(context, "ext.one", "nas.example.net")
        assertEquals(emptyList<String>(), ListenerSites.hosts(context, "ext.one"))
    }

    @Test
    fun brokerAllowsAListenerAddedServerOnlyWhileItIsAdded() {
        val added = mutableListOf<String>()
        val broker = ExtensionNetBroker(
            extensionId = "ext.one",
            allowedSites = emptyList(),
            listenerSites = { added.toList() },
            transport = { _, _, _, _ ->
                ExtensionNetBroker.HopResponse(207, "Multi-Status", listOf(HeaderEntry("Content-Type", "text/xml")), ByteArrayInputStream(ByteArray(0)))
            },
            onSiteDenied = { _, _, _ -> },
        )
        assertEquals(0, broker.request("PROPFIND", "https://nas.example.net/dav/", mutableListOf(), null).statusCode)
        added += "nas.example.net"
        assertEquals(207, broker.request("PROPFIND", "https://nas.example.net/dav/", mutableListOf(), null).statusCode)
        assertEquals(0, broker.request("GET", "https://elsewhere.example.org/", mutableListOf(), null).statusCode)
    }

    @Test
    fun manifestCarriesTheLibraryFeatureAndListenerSites() {
        val manifest = BundleManifest.parse(
            """{"id":"com.music.spotui.plugin.webdav","name":"Home server","version":"1.0.0","apiVersion":7,
               "entryClass":"a.B","features":["library"],"sites":[],"listenerSites":true}""",
        )
        assertTrue(manifest.listenerSites)
        assertTrue((manifest.capabilitiesMask() and PluginContract.Capability.CAP_LIBRARY) != 0)
        assertEquals(emptyList<String>(), manifest.validate())
        assertTrue(BundleManifest.parse(manifest.toJson().toString()).listenerSites)
    }
}
