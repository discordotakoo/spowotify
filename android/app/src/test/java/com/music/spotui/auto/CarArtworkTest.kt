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

package com.music.spotui.auto

import android.app.Application
import android.net.Uri
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Checks the signed cover addresses handed to car screens: a valid address gives back its cover
 * address, and a changed or made-up one is refused.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CarArtworkTest {

    private val key = ByteArray(32) { it.toByte() }

    @Test
    fun aTagIsAcceptedOnlyForItsOwnAddress() {
        val encoded = CarArtwork.encode("https://i.scdn.co/image/ab67616d0000b273")
        val tag = CarArtwork.tag(key, encoded)
        assertEquals("https://i.scdn.co/image/ab67616d0000b273", CarArtwork.verify(key, encoded, tag))
        val other = CarArtwork.encode("https://example.org/other.jpg")
        assertNull(CarArtwork.verify(key, other, tag))
        assertNull(CarArtwork.verify(ByteArray(32), encoded, tag))
        assertNull(CarArtwork.verify(key, encoded, tag.dropLast(1) + if (tag.last() == 'A') "B" else "A"))
    }

    @Test
    fun onlyWebFileAndContentAddressesAreServed() {
        assertTrue(CarArtwork.servable("https://x/y.jpg"))
        assertTrue(CarArtwork.servable("/data/user/0/app/files/cover.jpg"))
        assertTrue(CarArtwork.servable("content://media/external/audio/albumart/1"))
        assertFalse(CarArtwork.servable("javascript:alert(1)"))
        assertFalse(CarArtwork.servable("ftp://x/y"))
        // A correctly tagged address that names something unsupported is still refused.
        val encoded = CarArtwork.encode("ftp://x/y")
        assertNull(CarArtwork.verify(key, encoded, CarArtwork.tag(key, encoded)))
    }

    @Test
    fun contentAddressesRoundTripThroughTheProviderAuthority() {
        val context = RuntimeEnvironment.getApplication()
        val cover = "https://i.scdn.co/image/ab67616d0000b273abc?size=640&x=1"
        val uri = CarArtwork.uri(context, cover)
        assertNotNull(uri)
        assertEquals("content", uri!!.scheme)
        assertEquals(CarArtwork.authority(context), uri.authority)
        assertEquals(cover, CarArtwork.source(context, uri))
        // The same address is signed the same way each time, so car screens can cache it.
        assertEquals(uri, CarArtwork.uri(context, cover))
        // An address the provider already serves, and app resources, are kept as they are.
        assertEquals(uri, CarArtwork.uri(context, uri.toString()))
        val resource = "android.resource://" + context.packageName + "/drawable/car_liked"
        assertEquals(Uri.parse(resource), CarArtwork.uri(context, resource))
        assertNull(CarArtwork.uri(context, ""))
        assertNull(CarArtwork.uri(context, null))
        // Another address with the tag of the first one is refused.
        val forged = Uri.Builder()
            .scheme("content")
            .authority(CarArtwork.authority(context))
            .appendPath("c")
            .appendPath(CarArtwork.encode("/data/data/" + context.packageName + "/shared_prefs/spowotify_car.xml"))
            .appendPath(uri.pathSegments[2])
            .build()
        assertNull(CarArtwork.source(context, forged))
    }
}
