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

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Turns cover addresses into `content://` addresses served by [CarArtworkProvider].
 *
 * Android Auto shows browse and queue artwork only from `content://` and `android.resource://`
 * addresses; it does not download web addresses itself. Each cover address is carried in the
 * content address together with an HMAC-SHA256 tag made with a key that is created once per
 * installation and never leaves the app. The provider serves an address only when its tag
 * matches, so other apps can read the covers Spowotify handed out but cannot make it fetch or
 * open anything else.
 */
object CarArtwork {
    /** The provider authority suffix; the authority is `<application id>.carart`. */
    private const val AUTHORITY_SUFFIX = ".carart"
    private const val PATH = "c"
    private const val PREFS = "spowotify_car"
    private const val KEY_SECRET = "art_key"
    private const val TAG_BYTES = 16

    @Volatile
    private var secret: ByteArray? = null

    /** The provider authority of this installation. */
    fun authority(context: Context): String = context.packageName + AUTHORITY_SUFFIX

    /**
     * The `content://` address for the cover at [source], or null when [source] is blank.
     * `android.resource://` and this provider's own addresses are returned unchanged, because
     * car screens read them directly.
     */
    fun uri(context: Context, source: String?): Uri? {
        val value = source?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (value.startsWith(ContentResolver.SCHEME_ANDROID_RESOURCE + "://")) return Uri.parse(value)
        if (value.startsWith("content://" + authority(context) + "/")) return Uri.parse(value)
        if (!servable(value)) return null
        val encoded = encode(value)
        return Uri.Builder()
            .scheme(ContentResolver.SCHEME_CONTENT)
            .authority(authority(context))
            .appendPath(PATH)
            .appendPath(encoded)
            .appendPath(tag(key(context), encoded))
            .build()
    }

    /**
     * The cover address carried by [uri] when its tag is valid for this installation, otherwise
     * null.
     */
    fun source(context: Context, uri: Uri): String? {
        val segments = uri.pathSegments
        if (segments.size != 3 || segments[0] != PATH) return null
        return verify(key(context), segments[1], segments[2])
    }

    /** True for the kinds of address the provider can read: web, file and content addresses. */
    fun servable(source: String): Boolean =
        source.startsWith("https://") || source.startsWith("http://") ||
            source.startsWith("file://") || source.startsWith("/") || source.startsWith("content://")

    /** The URL-safe Base64 form of [source] without padding. */
    fun encode(source: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(source.toByteArray(Charsets.UTF_8))

    /** The tag of [encoded] under [key]: the first 16 bytes of its HMAC-SHA256, URL-safe Base64. */
    fun tag(key: ByteArray, encoded: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        val full = mac.doFinal(encoded.toByteArray(Charsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(full.copyOf(TAG_BYTES))
    }

    /** The decoded source of [encoded] when [tag] matches it under [key], otherwise null. */
    fun verify(key: ByteArray, encoded: String, tag: String): String? {
        val expected = tag(key, encoded)
        if (!MessageDigest.isEqual(expected.toByteArray(Charsets.US_ASCII), tag.toByteArray(Charsets.US_ASCII))) return null
        val source = runCatching { String(Base64.getUrlDecoder().decode(encoded), Charsets.UTF_8) }.getOrNull()
        return source?.takeIf { servable(it) }
    }

    /** The installation's key, created on first use and kept in the app's private preferences. */
    private fun key(context: Context): ByteArray {
        secret?.let { return it }
        synchronized(this) {
            secret?.let { return it }
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val stored = prefs.getString(KEY_SECRET, null)
                ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
                ?.takeIf { it.size >= 32 }
            val key = stored ?: ByteArray(32).also { bytes ->
                SecureRandom().nextBytes(bytes)
                prefs.edit().putString(KEY_SECRET, Base64.getEncoder().encodeToString(bytes)).commit()
            }
            secret = key
            return key
        }
    }
}
