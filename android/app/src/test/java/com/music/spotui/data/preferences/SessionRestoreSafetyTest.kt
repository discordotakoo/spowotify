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
import com.music.spotui.data.entity.SongsModel
import java.io.File
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Checks that a restore that cannot read its queue file restores nothing without losing the
 * saved session, as earlier builds did with an unreadable record: the record and the queue file
 * are kept, and the next start restores the whole queue and the resume position. A session the
 * listener starts afterwards replaces it normally.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SessionRestoreSafetyTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val queueDir get() = File(context.filesDir, "playback-session")

    @Before
    fun clean() {
        context.getSharedPreferences("PlaybackState", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("PlaybackPosition", Context.MODE_PRIVATE).edit().clear().commit()
        queueDir.deleteRecursively()
        resetSessionMemoryForTest()
    }

    @Test
    fun passingQueueReadFailureKeepsTheQueueFileAndTheFullQueue() {
        val queue = songs(50)
        assertTrue(saveLastPlayback(context, queue[10], queue, 10, "playlist", "abc"))
        assertTrue(saveLastPosition(context, queue[10].url, 42_000L))
        val file = queueFile()

        // A new process whose first read of the queue file fails.
        resetSessionMemoryForTest()
        val hidden = File(file.path + ".unreadable")
        assertTrue(file.renameTo(hidden))
        assertNull(loadLastPlaybackSession(context))

        // The failed load leaves the record and the queue file in place.
        assertTrue("queue file kept", hidden.isFile)
        assertNotNull(context.getSharedPreferences("PlaybackState", Context.MODE_PRIVATE).getString("session", null))

        // The next start reads the file again and gets everything back.
        assertTrue(hidden.renameTo(file))
        resetSessionMemoryForTest()
        val restored = loadLastPlaybackSession(context)!!
        assertEquals(50, restored.queue.size)
        assertEquals(10, restored.songIndex)
        assertEquals("abc", restored.spotifyContextId)
        assertEquals(42_000L, restored.positionMs)
    }

    /**
     * The file holds fewer songs than the record names, the selected song among them: the length
     * check alone refuses it.
     */
    @Test
    fun queueFileOfAnotherLengthIsNotTrusted() {
        val queue = songs(20)
        saveLastPlayback(context, queue[3], queue, 3)
        val file = queueFile()
        resetSessionMemoryForTest()
        file.writeText(encode(queue.dropLast(1)))
        assertTrue(queue[3] in queue.dropLast(1))

        assertNull(loadLastPlaybackSession(context))
    }

    /** A file of the recorded length that no longer holds the selected song is refused too. */
    @Test
    fun queueFileWithoutTheSelectedSongIsNotTrusted() {
        val queue = songs(20)
        saveLastPlayback(context, queue[3], queue, 3)
        val file = queueFile()
        resetSessionMemoryForTest()
        val swapped = queue.toMutableList().apply { this[3] = songs(1, first = 500)[0] }
        file.writeText(encode(swapped))

        assertNull(loadLastPlaybackSession(context))
    }

    private fun encode(songs: List<SongsModel>): String =
        Json { encodeDefaults = true }.encodeToString(ListSerializer(SongsModel.serializer()), songs)

    @Test
    fun newSessionAfterAFailedRestoreReplacesIt() {
        val queue = songs(30)
        saveLastPlayback(context, queue[5], queue, 5)
        val file = queueFile()
        resetSessionMemoryForTest()
        assertTrue(file.delete())
        assertNull(loadLastPlaybackSession(context))

        val other = songs(4, first = 100)
        assertTrue(saveLastPlayback(context, other[2], other, 2))
        resetSessionMemoryForTest()
        val restored = loadLastPlaybackSession(context)!!
        assertEquals(other, restored.queue)
        assertEquals(2, restored.songIndex)
    }

    private fun queueFile(): File = queueDir.listFiles()!!.single { it.name.endsWith(".json") }

    private fun songs(count: Int, first: Int = 0): List<SongsModel> = List(count) { n ->
        val i = first + n
        SongsModel(
            id = 900 + i,
            title = "Restore test $i",
            album = "Album",
            singer = "Artist",
            coverUri = "",
            url = "spotify:track:restore$i",
            durationMs = 200_000,
        )
    }
}
