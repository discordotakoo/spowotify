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

package com.music.spotui.ui

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.music.spotui.di.SongPlayer
import com.music.spotui.lyrics.BackgroundMemory
import com.music.spotui.lyrics.ForegroundTrim
import com.music.spotui.lyrics.SpicyPerformance
import com.music.spotui.stream.CrossfadeStart
import com.music.spotui.stream.PlaybackStart
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

/**
 * Returns free native allocator pages to the system once after start-up, when the first screen
 * has stayed in front and untouched for a while.
 *
 * Start-up frees much native memory (artwork decoding, feed parsing buffers) that the allocator
 * keeps as free pages until it is asked to return them. The step runs
 * [BackgroundMemory.purgeAfterIdleCollection] on its own background-priority thread until its
 * two native steps (the allocator purge and the start-up code release) have each run once in the
 * process. Each native step starts only when all of these hold, checked on the main thread
 * immediately before it:
 *
 * - the back-stack entry that started the wait has been resumed for [SETTLE_MS] without a break,
 *   and is still resumed when the step starts;
 * - the app is in front with the screen on, and has not been hidden since the process started
 *   (memory work for the hidden app is done by `BackgroundMemory`);
 * - nothing touched the app window for [QUIET_INPUT_MS];
 * - playback is not in a time-limited step (a track start, a crossfade, rebuffering while it
 *   should play, next-track preparation or a Direct preparation).
 *
 * A settle that finds one of these conditions unmet, or a native step skipped at its own check,
 * waits for a fresh settle interval on the same screen, or on the next settled screen, and tries
 * again. A native step that has started cannot be interrupted; a touch during it is not detected.
 *
 * No Java heap collection is requested here. Measured on a Pixel 7a, a forced collection at this
 * point brought the drop in resident memory forward by a few seconds, but by 45 to 90 seconds
 * after launch the runtime's own collections had reached the same level with or without it.
 *
 * For measurements, creating the file `idle-collect-off` in the app's external files directory
 * (`Android/data/<package>/files/`) switches the step off for processes started afterwards.
 */
object IdleCollect {
    /** How long a back-stack entry must stay resumed before the step runs. */
    private const val SETTLE_MS = 12_000L

    /** How long the app window must have gone without a touch. */
    private const val QUIET_INPUT_MS = 5_000L

    /** Name of the measurement switch file in the external files directory. */
    private const val OFF_SWITCH = "idle-collect-off"

    private const val TAG = "SpicyMemory"

    /** Set once both native steps have run, the step was switched off or the app was hidden. */
    @Volatile
    private var finished = false

    private var watchingHost = false

    /**
     * Waits until [entry] has been resumed for [SETTLE_MS], then runs the step once if the
     * conditions in the class description hold. The wait restarts whenever [entry] is resumed
     * again and is cancelled when it stops being resumed. [host] is the lifecycle of the activity
     * that shows the screens; its first stop ends the policy for this process.
     */
    suspend fun afterSettle(context: Context, entry: LifecycleOwner, host: Lifecycle) {
        if (finished) return
        watchHost(host)
        entry.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (!finished) {
                delay(SETTLE_MS)
                if (finished) break
                val blocked = blockedReason()
                if (blocked != null) {
                    Log.i(TAG, "Idle allocator purge skipped at this screen: $blocked")
                    continue
                }
                if (runStep(context.applicationContext, entry)) finished = true
            }
        }
    }

    /** Ends the policy at the first stop of the activity, which means the app was hidden. */
    private fun watchHost(host: Lifecycle) {
        if (watchingHost) return
        watchingHost = true
        host.addObserver(object : LifecycleEventObserver {
            override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                if (event == Lifecycle.Event.ON_STOP) finished = true
                if (event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_DESTROY) {
                    source.lifecycle.removeObserver(this)
                    watchingHost = false
                }
            }
        })
    }

    /** Returns why the step should not start now, or null when it may. Main thread only. */
    private fun blockedReason(): String? {
        if (!SpicyPerformance.analyze()) return "app not in front"
        val sinceInput = SystemClock.uptimeMillis() - ForegroundTrim.lastInteractionAt()
        if (sinceInput < QUIET_INPUT_MS) return "recent input"
        return playbackBusy()
    }

    /**
     * The same time-limited playback steps that hold back background memory work
     * (`BackgroundMemory.playbackBusy`), read here because that check is package-private.
     */
    private fun playbackBusy(): String? = runCatching {
        val songs = SongPlayer
        if (songs.isCrossfadeActive()) return@runCatching "crossfade"
        if (songs.awaitingStart) return@runCatching "track starting"
        val player = songs.exoPlayer
        if (player != null && player.playWhenReady &&
            player.playbackState == androidx.media3.common.Player.STATE_BUFFERING
        ) return@runCatching "buffering"
        if (CrossfadeStart.busy()) return@runCatching "next track preparing"
        if (PlaybackStart.isDirectPreparing()) return@runCatching "Direct preparing"
        null
    }.getOrNull()

    /**
     * Runs the native steps on a background-priority thread and returns true when nothing is left
     * to do in this process. Each step reads the screen, foreground, input and playback conditions
     * on the main thread just before it starts.
     */
    private suspend fun runStep(app: Context, entry: LifecycleOwner): Boolean {
        val done = CompletableDeferred<Boolean>()
        Thread({
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                val off = runCatching { File(app.getExternalFilesDir(null), OFF_SWITCH).exists() }
                    .getOrDefault(false)
                if (off) {
                    Log.i(TAG, "Idle allocator purge switched off for measurement ($OFF_SWITCH present)")
                    done.complete(true)
                    return@Thread
                }
                val started = SystemClock.elapsedRealtime()
                val purge = BackgroundMemory.purgeAfterIdleCollection {
                    entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && blockedReason() == null
                }
                val pending = BackgroundMemory.idleWorkPending()
                Log.i(
                    TAG,
                    "Idle allocator purge result $purge in ${SystemClock.elapsedRealtime() - started} ms" +
                        if (pending) "; a step was skipped and waits for the next quiet interval" else "",
                )
                done.complete(!pending)
            } finally {
                done.complete(true)
            }
        }, "Spowotify-idle-purge").start()
        return done.await()
    }
}
