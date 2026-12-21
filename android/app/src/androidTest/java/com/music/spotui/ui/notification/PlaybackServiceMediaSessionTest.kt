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

package com.music.spotui.ui.notification

import android.content.ComponentName
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.MediaMetadata as PlatformMediaMetadata
import android.media.session.MediaController as PlatformMediaController
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.CurrentSongState
import com.music.spotui.di.SongPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Instrumented checks verifying that [PlaybackService] keeps previous/next transport commands,
 * metadata, volume routing and custom actions intact for Media3 and platform controllers such as
 * Wear OS Media Controls.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackServiceMediaSessionTest {

    @Test
    fun singleItemExoPlayerRetainsSkipNextPreviousAndSecondaryCustomButtons() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val mainHandler = Handler(Looper.getMainLooper())
        val wavA = writeSilentWav(File(context.cacheDir, "wear-test-a.wav"))
        val wavB = writeSilentWav(File(context.cacheDir, "wear-test-b.wav"))
        val coverA = writeTestCoverPng(File(context.cacheDir, "wear-test-cover-a.png"))

        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val controllerFuture = MediaController.Builder(context, token)
            .setApplicationLooper(Looper.getMainLooper())
            .buildAsync()
        val controller = controllerFuture.get(15, TimeUnit.SECONDS)

        try {
            val songA = SongsModel(
                id = 91001,
                title = "Wear Test Track A",
                album = "Wear Test Album",
                singer = "Wear Test Artist",
                coverUri = coverA.absolutePath,
                url = "file://${wavA.absolutePath}",
                spotifyTrackId = "",
                explicit = false,
                durationMs = 180_000,
            )
            val songB = SongsModel(
                id = 91002,
                title = "Wear Test Track B",
                album = "Wear Test Album",
                singer = "Wear Test Artist",
                coverUri = "",
                url = "file://${wavB.absolutePath}",
                spotifyTrackId = "",
                explicit = false,
                durationMs = 205_000,
            )

            // Load a single item into ExoPlayer, matching normal native playback where the queue
            // lives in CurrentSongState rather than inside ExoPlayer's playlist.
            val preparedLatch = CountDownLatch(1)
            runOnMain(mainHandler) {
                val state = boundSongState()
                assertNotNull("PlaybackService must bind CurrentSongState", state)
                state!!.updateQueue(listOf(songA, songB))
                state.updateSongState(
                    coverUri = songA.coverUri,
                    title = songA.title,
                    singer = songA.singer,
                    playingState = false,
                    songId = songA.id,
                    songIndex = 0,
                    album = songA.album,
                )
                val exo = SongPlayer.exoPlayer
                assertNotNull("SongPlayer.exoPlayer must be created", exo)
                exo!!.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (playbackState == Player.STATE_READY) {
                            exo.removeListener(this)
                            preparedLatch.countDown()
                        }
                    }
                })
                exo.setMediaItem(MediaItem.fromUri(Uri.fromFile(wavA)))
                exo.prepare()
            }
            assertTrue("ExoPlayer did not reach STATE_READY", preparedLatch.await(10, TimeUnit.SECONDS))

            // Allow MediaSessionImpl to dispatch onAvailableCommandsChanged to the controller.
            Thread.sleep(400)

            var hasPlayPause = false
            var hasNext = false
            var hasNextItem = false
            var hasPrev = false
            var hasPrevItem = false
            var hasSeekBack = false
            var hasSeekForward = false
            var title = ""
            var artist = ""
            var album = ""
            var prefs: List<CommandButton> = emptyList()
            var extras: Bundle = Bundle.EMPTY
            runOnMain(mainHandler) {
                hasPlayPause = controller.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)
                hasNext = controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)
                hasNextItem = controller.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                hasPrev = controller.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS)
                hasPrevItem = controller.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                hasSeekBack = controller.isCommandAvailable(Player.COMMAND_SEEK_BACK)
                hasSeekForward = controller.isCommandAvailable(Player.COMMAND_SEEK_FORWARD)
                title = controller.mediaMetadata.title?.toString().orEmpty()
                artist = controller.mediaMetadata.artist?.toString().orEmpty()
                album = controller.mediaMetadata.albumTitle?.toString().orEmpty()
                prefs = controller.mediaButtonPreferences
                extras = controller.sessionExtras
            }

            assertTrue("COMMAND_PLAY_PAUSE must be available", hasPlayPause)
            assertTrue("COMMAND_SEEK_TO_NEXT must remain available on single-item ExoPlayer", hasNext)
            assertTrue("COMMAND_SEEK_TO_NEXT_MEDIA_ITEM must remain available on single-item ExoPlayer", hasNextItem)
            assertTrue("COMMAND_SEEK_TO_PREVIOUS must remain available on single-item ExoPlayer", hasPrev)
            assertTrue("COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM must remain available on single-item ExoPlayer", hasPrevItem)
            assertTrue("COMMAND_SEEK_BACK must be available", hasSeekBack)
            assertTrue("COMMAND_SEEK_FORWARD must be available", hasSeekForward)
            assertEquals("Wear Test Track A", title)
            assertEquals("Wear Test Artist", artist)
            assertEquals("Wear Test Album", album)

            assertTrue(
                "Session extras must reserve skip-to-previous slot",
                extras.getBoolean(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_PREV, false),
            )
            assertTrue(
                "Session extras must reserve skip-to-next slot",
                extras.getBoolean(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_NEXT, false),
            )

            assertTrue("Custom media button preferences must be populated", prefs.size >= 2)
            for (button in prefs) {
                val slots = button.slots.toArray()
                assertFalse("Custom button must not claim SLOT_CENTRAL", CommandButton.SLOT_CENTRAL in slots)
                assertFalse("Custom button must not claim SLOT_BACK", CommandButton.SLOT_BACK in slots)
                assertFalse("Custom button must not claim SLOT_FORWARD", CommandButton.SLOT_FORWARD in slots)
            }
            val customActions = prefs.mapNotNull { it.sessionCommand?.customAction }.toSet()
            assertTrue("Shuffle custom action must be exposed", "com.music.spowotify.SHUFFLE" in customActions)
            assertTrue("Like custom action must be exposed", "com.music.spowotify.LIKE" in customActions)

            // Verify platform MediaController (used by Wear OS Media Controls and Bluetooth AVRCP).
            val platformToken = extractPlatformToken()
            assertNotNull("PlaybackService must expose a platform MediaSession.Token", platformToken)
            val platformController = PlatformMediaController(context, platformToken!!)
            val playbackState = platformController.playbackState
            assertNotNull("Platform PlaybackState must be published", playbackState)
            val actions = playbackState!!.actions
            assertTrue(
                "Platform PlaybackState must include ACTION_SKIP_TO_NEXT",
                (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L,
            )
            assertTrue(
                "Platform PlaybackState must include ACTION_SKIP_TO_PREVIOUS",
                (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L,
            )
            assertTrue(
                "Platform PlaybackState must include ACTION_PLAY_PAUSE",
                (actions and PlaybackState.ACTION_PLAY_PAUSE) != 0L,
            )
            assertTrue(
                "Platform PlaybackState must include ACTION_REWIND",
                (actions and PlaybackState.ACTION_REWIND) != 0L,
            )
            assertTrue(
                "Platform PlaybackState must include ACTION_FAST_FORWARD",
                (actions and PlaybackState.ACTION_FAST_FORWARD) != 0L,
            )
            val platformCustomActions = playbackState.customActions.map { it.action }.toSet()
            assertTrue("Platform custom actions must expose Shuffle", "com.music.spowotify.SHUFFLE" in platformCustomActions)
            assertTrue("Platform custom actions must expose Like", "com.music.spowotify.LIKE" in platformCustomActions)

            val playbackInfo = platformController.playbackInfo
            assertEquals(
                "Local playback volume routing must be enabled for watch volume controls",
                PlatformMediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL,
                playbackInfo.playbackType,
            )
            assertEquals(AudioAttributes.USAGE_MEDIA, playbackInfo.audioAttributes.usage)

            // Wait briefly for embedded cover loading and check platform metadata artwork & fields.
            waitForCondition(5_000L) {
                val md = platformController.metadata
                md != null && (
                    md.getBitmap(PlatformMediaMetadata.METADATA_KEY_ALBUM_ART) != null ||
                        md.getBitmap(PlatformMediaMetadata.METADATA_KEY_ART) != null ||
                        md.getBitmap(PlatformMediaMetadata.METADATA_KEY_DISPLAY_ICON) != null
                    )
            }
            val platformMetadata = platformController.metadata
            assertNotNull("Platform MediaMetadata must be published", platformMetadata)
            assertEquals("Wear Test Track A", platformMetadata!!.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals("Wear Test Artist", platformMetadata.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals("Wear Test Album", platformMetadata.getString(PlatformMediaMetadata.METADATA_KEY_ALBUM))
            assertTrue(
                "Platform metadata must expose artwork bitmap for watch display",
                platformMetadata.getBitmap(PlatformMediaMetadata.METADATA_KEY_ALBUM_ART) != null ||
                    platformMetadata.getBitmap(PlatformMediaMetadata.METADATA_KEY_ART) != null ||
                    platformMetadata.getBitmap(PlatformMediaMetadata.METADATA_KEY_DISPLAY_ICON) != null,
            )

            // Dispatch seekToNextMediaItem via Media3 MediaController and verify A -> B.
            runOnMain(mainHandler) {
                controller.seekToNextMediaItem()
            }
            waitForCondition(5_000L) { boundSongState()?.songId?.value == songB.id }
            assertEquals("seekToNextMediaItem must advance to track B", songB.id, boundSongState()?.songId?.value)

            // Dispatch seekToPreviousMediaItem via Media3 MediaController and verify B -> A.
            runOnMain(mainHandler) {
                controller.seekToPreviousMediaItem()
            }
            waitForCondition(5_000L) { boundSongState()?.songId?.value == songA.id }
            assertEquals("seekToPreviousMediaItem must return to track A", songA.id, boundSongState()?.songId?.value)

            // Dispatch skipToNext and skipToPrevious via platform TransportControls (Wear OS path).
            platformController.transportControls.skipToNext()
            waitForCondition(5_000L) { boundSongState()?.songId?.value == songB.id }
            assertEquals("Platform skipToNext must advance to track B", songB.id, boundSongState()?.songId?.value)

            platformController.transportControls.skipToPrevious()
            waitForCondition(5_000L) { boundSongState()?.songId?.value == songA.id }
            assertEquals("Platform skipToPrevious must return to track A", songA.id, boundSongState()?.songId?.value)

            // Dispatch Shuffle custom action and verify it completes with RESULT_SUCCESS.
            val shuffleResult = runOnMainBlocking(mainHandler) {
                controller.sendCustomCommand(SessionCommand("com.music.spowotify.SHUFFLE", Bundle.EMPTY), Bundle.EMPTY)
            }.get(5, TimeUnit.SECONDS)
            assertEquals(0, shuffleResult.resultCode)
        } finally {
            runOnMain(mainHandler) {
                SongPlayer.pause()
                controller.release()
            }
            wavA.delete()
            wavB.delete()
            coverA.delete()
        }
    }

    private fun boundSongState(): CurrentSongState? =
        SongPlayer::class.java.getDeclaredField("boundState").apply { isAccessible = true }.get(SongPlayer) as? CurrentSongState

    private fun extractPlatformToken(): android.media.session.MediaSession.Token? {
        val serviceField = com.music.spotui.stream.Tune::class.java.getDeclaredField("service")
        serviceField.isAccessible = true
        val service = serviceField.get(null) as? PlaybackService ?: return null
        val sessionField = PlaybackService::class.java.getDeclaredField("mediaSession")
        sessionField.isAccessible = true
        val session = sessionField.get(service) as? androidx.media3.session.MediaSession ?: return null
        return session.platformToken
    }

    private fun runOnMain(handler: Handler, block: () -> Unit) {
        val latch = CountDownLatch(1)
        var failure: Throwable? = null
        handler.post {
            try {
                block()
            } catch (t: Throwable) {
                failure = t
            } finally {
                latch.countDown()
            }
        }
        assertTrue("Main-thread task timed out", latch.await(10, TimeUnit.SECONDS))
        failure?.let { throw it }
    }

    private fun <T> runOnMainBlocking(handler: Handler, block: () -> T): T {
        val latch = CountDownLatch(1)
        var result: T? = null
        var failure: Throwable? = null
        handler.post {
            try {
                result = block()
            } catch (t: Throwable) {
                failure = t
            } finally {
                latch.countDown()
            }
        }
        assertTrue("Main-thread task timed out", latch.await(10, TimeUnit.SECONDS))
        failure?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun waitForCondition(timeoutMs: Long, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(50)
        }
    }

    /** Writes a tiny valid PNG cover file for artwork verification. */
    private fun writeTestCoverPng(file: File): File {
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xFF1DB954.toInt())
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        bitmap.recycle()
        return file
    }

    /** Writes a 2-second 16-bit mono 8 kHz silent PCM WAV file for local ExoPlayer playback. */
    private fun writeSilentWav(file: File): File {
        val sampleRate = 8_000
        val numSamples = sampleRate * 2
        val dataSize = numSamples * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }
        FileOutputStream(file).use { out ->
            out.write(header.array())
            out.write(ByteArray(dataSize))
        }
        return file
    }
}
