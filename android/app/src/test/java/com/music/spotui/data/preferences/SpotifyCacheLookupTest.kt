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

package com.music.spotui.data.preferences

import android.app.Application
import android.content.Context
import android.media.MediaMetadataRetriever
import com.music.spotui.data.entity.SongsModel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaMetadataRetriever

/**
 * Checks that the text pre-filter in [findSpotifyCachedPath] still finds a playback copy stored
 * under another song id, by source url and by Spotify track id, skips unrelated entries, and does
 * not return the copy of another track that shares the local song id.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SpotifyCacheLookupTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun copy(name: String, durationMs: Int): File {
        val dir = File(context.noBackupFilesDir, "lookup-test").apply { mkdirs() }
        val file = File(dir, name)
        file.writeBytes(ByteArray(40_000))
        ShadowMediaMetadataRetriever.addMetadata(
            file.absolutePath,
            MediaMetadataRetriever.METADATA_KEY_DURATION,
            durationMs.toString(),
        )
        return file
    }

    private fun song(id: Int, url: String, spotifyId: String = "") = SongsModel(
        id = id,
        title = "Title / with slash",
        album = "Album",
        singer = "Singer",
        coverUri = "",
        url = url,
        spotifyTrackId = spotifyId,
        durationMs = 180_000,
    )

    @Test
    fun copyStoredUnderAnotherIdIsFoundByUrl() {
        val url = "https://example.org/audio/a/b?x=1&y=2"
        val file = copy("by-url.m4a", 180_000)
        addSpotifyCachedTrack(context, song(111, url), file.absolutePath, file.length())
        addSpotifyCachedTrack(context, song(112, "https://example.org/other"), copy("other.m4a", 180_000).absolutePath)

        assertEquals(file.absolutePath, findSpotifyCachedPath(context, song(222, url), 32L * 1024L))
    }

    @Test
    fun copyStoredUnderAnotherIdIsFoundByTrackIdInItsUrl() {
        val id = "4WMdoLdaXyKO8cPjt5T0D1"
        val file = copy("by-id.m4a", 180_000)
        addSpotifyCachedTrack(context, song(121, "spotify:track:$id"), file.absolutePath, file.length())

        val lookup = song(333, "https://example.org/unrelated", spotifyId = id)
        assertEquals(file.absolutePath, findSpotifyCachedPath(context, lookup, 32L * 1024L))
    }

    @Test
    fun anotherTrackWithTheSameLocalIdIsNotReturned() {
        // Two track ids whose suffixes have the same Java string hash, as two tracks sharing a
        // local id would have.
        val first = "4WMdoLdaXyKO8cPjt5T0Aa"
        val second = "4WMdoLdaXyKO8cPjt5T0BB"
        val file = copy("collision.m4a", 180_000)
        addSpotifyCachedTrack(context, song(141, "spotify:track:$first", first), file.absolutePath, file.length())

        assertNull(findSpotifyCachedPath(context, song(141, "spotify:track:$second", second), 32L * 1024L))
        assertEquals(file.absolutePath, findSpotifyCachedPath(context, song(141, "spotify:track:$first", first), 32L * 1024L))
    }

    @Test
    fun aFileNamedAfterTheIdIsNotTakenOverForAnotherTrack() {
        val first = "4WMdoLdaXyKO8cPjt5T0Aa"
        val second = "4WMdoLdaXyKO8cPjt5T0BB"
        val dir = File(context.noBackupFilesDir, "spotify_playback_cache").apply { mkdirs() }
        val file = File(dir, "151.m4a")
        file.writeBytes(ByteArray(40_000))
        ShadowMediaMetadataRetriever.addMetadata(
            file.absolutePath,
            MediaMetadataRetriever.METADATA_KEY_DURATION,
            "180000",
        )
        addSpotifyCachedTrack(context, song(151, "spotify:track:$first", first), file.absolutePath, file.length())

        assertNull(findSpotifyCachedPath(context, song(151, "spotify:track:$second", second), 32L * 1024L))
        // The record for the id still names the first track.
        assertEquals(first, getSpotifyCachedInfo(context, "151")?.song?.spotifyTrackId)
    }

    @Test
    fun unrelatedEntriesAreNotReturned() {
        addSpotifyCachedTrack(context, song(131, "https://example.org/x"), copy("x.m4a", 180_000).absolutePath)

        assertNull(findSpotifyCachedPath(context, song(444, "https://example.org/y"), 32L * 1024L))
    }

    /**
     * Astra review L8: a short compressed copy stored under another song id is found with the
     * size that playback asks for (the default), as the copy named after the id already was.
     */
    @Test
    fun aSmallM4aUnderAnotherIdIsFoundWithThePlaybackDefault() {
        val url = "https://example.org/audio/short"
        val file = copy("short-by-url.m4a", 180_000)
        addSpotifyCachedTrack(context, song(161, url), file.absolutePath, file.length())

        assertEquals(file.absolutePath, findSpotifyCachedPath(context, song(262, url)))
    }

    @Test
    fun anUndersizedM4aUnderAnotherIdIsNotUsed() {
        val url = "https://example.org/audio/truncated"
        val dir = File(context.noBackupFilesDir, "lookup-test").apply { mkdirs() }
        val file = File(dir, "truncated.m4a")
        file.writeBytes(ByteArray(20_000))
        ShadowMediaMetadataRetriever.addMetadata(
            file.absolutePath,
            MediaMetadataRetriever.METADATA_KEY_DURATION,
            "180000",
        )
        addSpotifyCachedTrack(context, song(171, url), file.absolutePath, file.length())

        assertNull(findSpotifyCachedPath(context, song(272, url)))
    }
}
