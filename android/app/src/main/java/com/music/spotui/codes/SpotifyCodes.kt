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
package com.music.spotui.codes

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.metrolist.spotify.Spotify
import com.music.spotui.data.api.SpotifyTokenProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** What a scanned code turned out to be. */
sealed class CodeLookup {
    /** The code points at [uri], for example `spotify:track:<id>`. */
    data class Found(val uri: String) : CodeLookup()

    /** The code was read but the catalogue does not know it. */
    data object Unknown : CodeLookup()

    /** The lookup could not be made; [message] says why. */
    data class Failed(val message: String) : CodeLookup()
}

/**
 * Spotify Codes: the picture of a code for a Spotify item, the lookup of a scanned code's media
 * reference, and opening the item it points at.
 *
 * Code pictures are requested from Spotify's public code image service (scannables.scdn.co).
 * A media reference is turned into an item through the catalogue's scannable lookup, which needs
 * the signed-in session.
 */
object SpotifyCodes {

    private const val TAG = "SpotifyCodes"

    /** Item kinds that have codes and that Spowotify can open. */
    private val OPENABLE = setOf("track", "album", "artist", "playlist", "show")

    /**
     * The address of the code picture for [uri] (a `spotify:` URI), [size] pixels wide, on a
     * [background] colour (RGB) with white bars when [lightBars] is true and black bars otherwise.
     */
    @JvmStatic
    fun imageUrl(uri: String, background: Int, lightBars: Boolean, size: Int = 640): String =
        String.format(
            Locale.ROOT,
            "https://scannables.scdn.co/uri/plain/png/%06X/%s/%d/%s",
            background and 0xffffff,
            if (lightBars) "white" else "black",
            size,
            uri,
        )

    /** Whether white bars read better than black ones on [background] (RGB). */
    @JvmStatic
    fun lightBarsOn(background: Int): Boolean {
        val r = (background shr 16) and 0xff
        val g = (background shr 8) and 0xff
        val b = background and 0xff
        return (0.299 * r + 0.587 * g + 0.114 * b) < 150
    }

    /** Looks up the item that a scanned media reference points at. */
    suspend fun lookup(context: Context, mediaRef: Long): CodeLookup = withContext(Dispatchers.IO) {
        if (!SpotifyTokenProvider.ensureToken(context.applicationContext)) {
            return@withContext CodeLookup.Failed("Sign in to Spotify to scan codes")
        }
        val token = Spotify.accessToken ?: return@withContext CodeLookup.Failed("Sign in to Spotify to scan codes")
        runCatching {
            val connection = URL("https://spclient.wg.spotify.com/scannable-id/id/$mediaRef?format=json").openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("App-Platform", "WebPlayer")
            try {
                val status = connection.responseCode
                Log.i(TAG, "lookup status=$status")
                when (status) {
                    in 200..299 -> {
                        val body = connection.inputStream.bufferedReader().use { it.readText() }
                        parseTarget(body)?.let { CodeLookup.Found(it) } ?: CodeLookup.Unknown
                    }
                    404 -> CodeLookup.Unknown
                    401, 403 -> CodeLookup.Failed("Spotify didn't accept the request. Try again later.")
                    else -> CodeLookup.Failed("Couldn't reach Spotify. Try again later.")
                }
            } finally {
                connection.disconnect()
            }
        }.getOrElse {
            Log.w(TAG, "lookup failed: ${it.message}")
            CodeLookup.Failed("Couldn't reach Spotify. Check your connection.")
        }
    }

    /** The `target` URI of a lookup answer, when it is a `spotify:` URI. */
    internal fun parseTarget(body: String): String? =
        runCatching { JSONObject(body).optString("target") }.getOrNull()
            ?.takeIf { it.startsWith("spotify:") }

    /** The open.spotify.com address of [uri] when Spowotify can open its kind, otherwise null. */
    @JvmStatic
    fun webLink(uri: String): String? {
        val parts = uri.split(':')
        if (parts.size != 3 || parts[0] != "spotify" || parts[1] !in OPENABLE) return null
        if (!parts[2].matches(Regex("[A-Za-z0-9]{22}"))) return null
        return "https://open.spotify.com/${parts[1]}/${parts[2]}"
    }

    /** Opens the item at [uri] in Spowotify. Returns false when its kind cannot be opened. */
    @JvmStatic
    fun open(context: Context, uri: String): Boolean {
        val link = webLink(uri) ?: return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
            .setClassName(context, "com.music.spotui.stream.LinkActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
