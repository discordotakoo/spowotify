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
import com.music.spotui.di.TrackRepeat
import java.io.File
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Checks that the playback session keeps its queue in a separate file, that records written by
 * older builds (queue inline in the preferences) are still restored and are moved once, and
 * measures a track change against the inline layout for large queues.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlaybackSessionStoreTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("PlaybackState", Context.MODE_PRIVATE)
    private val queueDir get() = File(context.filesDir, "playback-session")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Before
    fun clean() {
        prefs.edit().clear().commit()
        context.getSharedPreferences("PlaybackPosition", Context.MODE_PRIVATE).edit().clear().commit()
        queueDir.deleteRecursively()
    }

    @Test
    fun queueIsStoredInItsOwnFileAndRestored() {
        val queue = songs(2_000)
        saveLastPlayback(context, queue[700], queue, 700, "playlist", "abc", shuffle = true, trackRepeat = TrackRepeat.ONCE)
        val raw = prefs.getString("session", null)!!
        val file = queueDir.listFiles()!!.single { it.name.endsWith(".json") }
        // The record holds the song and names the queue file; it does not hold the queue.
        assertTrue("record stays small: ${raw.length}", raw.length < 2_000)
        // The file itself holds the whole queue (the restore below may reuse the list in memory).
        assertEquals(queue, json.decodeFromString(ListSerializer(SongsModel.serializer()), file.readText()))

        val restored = loadLastPlaybackSession(context)!!
        assertEquals(queue, restored.queue)
        assertEquals(700, restored.songIndex)
        assertEquals(queue[700], restored.song)
        assertEquals("playlist", restored.spotifyContextKind)
        assertEquals("abc", restored.spotifyContextId)
        assertTrue(restored.shuffle)
        assertEquals(TrackRepeat.ONCE, restored.trackRepeat)
    }

    @Test
    fun trackChangeInTheSameQueueRewritesOnlyTheRecord() {
        val queue = songs(500)
        saveLastPlayback(context, queue[0], queue, 0)
        val first = queueDir.listFiles()!!.single()
        PlaybackPosition.save(context, 42_000)
        assertEquals(42_000L, loadLastPlaybackSession(context)!!.positionMs)

        saveLastPlayback(context, queue[1], queue, 1)
        assertEquals(listOf(first.name), queueDir.listFiles()!!.map { it.name })
        val restored = loadLastPlaybackSession(context)!!
        assertEquals(queue[1], restored.song)
        assertEquals(1, restored.songIndex)
        assertEquals("position resets on a new track", 0L, restored.positionMs)

        // A different queue gets a new file and the old one is removed after the record is saved.
        val other = songs(300, first = 10_000)
        saveLastPlayback(context, other[5], other, 5)
        val files = queueDir.listFiles()!!.map { it.name }
        assertEquals(1, files.size)
        assertNotEquals(first.name, files.single())
        assertEquals(other, loadLastPlaybackSession(context)!!.queue)
    }

    @Test
    fun recordFromAnOlderBuildIsRestoredAndMovedOnce() {
        val queue = songs(1_200)
        val old = PlaybackSessionRecord(
            song = queue[3],
            queue = queue,
            songIndex = 3,
            spotifyContextKind = "album",
            spotifyContextId = "xyz",
            shuffle = false,
            repeat = true,
            trackRepeat = null,
        )
        prefs.edit().putString("session", json.encodeToString(PlaybackSessionRecord.serializer(), old)).commit()
        PlaybackPosition.save(context, 61_500)

        val restored = loadLastPlaybackSession(context)!!
        assertEquals(queue, restored.queue)
        assertEquals(3, restored.songIndex)
        assertEquals(TrackRepeat.ON, restored.trackRepeat)
        assertEquals(61_500L, restored.positionMs)

        // The move runs in the background; wait for the record to name its queue file.
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && prefs.getString("session", null)!!.length > 2_000) {
            Thread.sleep(20)
        }
        val moved = json.decodeFromString(PlaybackSessionRecord.serializer(), prefs.getString("session", null)!!)
        assertTrue(moved.queue.isEmpty())
        assertNotNull(moved.queueFile)
        assertEquals(1_200, moved.queueSize)
        val again = loadLastPlaybackSession(context)!!
        assertEquals(queue, again.queue)
        assertEquals(3, again.songIndex)
        assertEquals("album", again.spotifyContextKind)
        assertEquals("the move keeps the resume position", 61_500L, again.positionMs)
    }

    @Test
    fun missingQueueFileRestoresNothingAndKeepsTheRecord() {
        val song = songs(1).single()
        val record = PlaybackSessionRecord(song = song, songIndex = 40, queueFile = "queue-missing.json", queueSize = 80)
        val raw = json.encodeToString(PlaybackSessionRecord.serializer(), record)
        prefs.edit().putString("session", raw).commit()
        assertNull(loadLastPlaybackSession(context))
        assertEquals(raw, prefs.getString("session", null))
    }

    @Test
    fun measuresTrackChangesWithLargeQueues() {
        for (size in intArrayOf(2_000, 10_000)) {
            val queue = songs(size)
            clean()
            val old = sample { i -> oldSave(queue[i % size], queue, i % size) }
            val oldPrefs = prefs.getString("session", null)!!.length
            clean()
            saveLastPlayback(context, queue[0], queue, 0)
            val firstFile = queueDir.listFiles()!!.single().length()
            val new = sample { i -> saveLastPlayback(context, queue[i % size], queue, i % size) }
            val newPrefs = prefs.getString("session", null)!!.length
            val restore = sample { loadLastPlaybackSession(context) }
            println(
                "queue $size: track change old %.1f ms / %d KB allocated, new %.1f ms / %d KB allocated; ".format(
                    old.ms, old.allocated / 1024, new.ms, new.allocated / 1024,
                ) + "preference record old ${oldPrefs / 1024} KB, new $newPrefs chars plus a ${firstFile / 1024} KB queue file " +
                    "written only when the queue changes; restore in one process %.1f ms".format(restore.ms),
            )
        }
    }

    /** The save that older builds ran on every track change: decode, re-encode and commit the whole queue. */
    private fun oldSave(song: SongsModel, queue: List<SongsModel>, index: Int) {
        val previous = prefs.getString("session", null)?.let {
            runCatching { json.decodeFromString(PlaybackSessionRecord.serializer(), it) }.getOrNull()
        }?.song?.id ?: -1
        val record = PlaybackSessionRecord(song = song, queue = queue, songIndex = index)
        val editor = prefs.edit()
        editor.putString("session", json.encodeToString(PlaybackSessionRecord.serializer(), record))
        if (previous != song.id) PlaybackPosition.reset(editor)
        editor.commit()
    }

    private class Sample(val ms: Double, val allocated: Long)

    private fun sample(action: (Int) -> Unit): Sample {
        repeat(2) { action(it) }
        val runs = 6
        val before = allocatedBytes()
        val started = System.nanoTime()
        for (i in 0 until runs) action(i + 2)
        val elapsed = System.nanoTime() - started
        return Sample(elapsed / 1e6 / runs, (allocatedBytes() - before) / runs)
    }

    private fun allocatedBytes(): Long = try {
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val sun = Class.forName("com.sun.management.ThreadMXBean")
        if (sun.isInstance(bean)) {
            sun.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
                .invoke(bean, Thread.currentThread().id) as Long
        } else {
            0L
        }
    } catch (_: ReflectiveOperationException) {
        0L
    }

    private fun songs(count: Int, first: Int = 0): List<SongsModel> = List(count) { n ->
        val i = first + n
        SongsModel(
            i,
            "Song number $i \"quoted\"",
            "Album ${i / 12}",
            "Artist ${i % 97}, Guest ${i % 13}",
            "https://i.scdn.co/image/ab67616d0000b273${"%024x".format(i.toLong() * 7919)}",
            "spotify:track:${trackId(i)}",
            trackId(i),
            i % 5 == 0,
            120_000 + i % 90_000,
            1_600_000_000_000L + i * 60_000L,
        )
    }

    private fun trackId(i: Int): String {
        val chars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
        val out = StringBuilder()
        var v = i.toLong() * 2_654_435_761L + 1
        repeat(22) {
            out.append(chars[(v % 62).toInt()])
            v = v / 62 + i * 31L + 7
        }
        return out.toString()
    }
}
