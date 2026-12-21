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

package com.music.spotui.ui.widget

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager

/**
 * Carries out a widget tap while PlaybackService is not running, then finishes without showing
 * anything.
 *
 * It is an activity rather than a broadcast receiver because Android does not deliver widget
 * broadcasts to a force-stopped app, and because a service may only be started in the foreground
 * from a visible component on recent Android versions. The activity connects to the media session
 * of PlaybackService (which starts the service and restores the last session), sends the command
 * from the tap and finishes once playback has started. Its window is transparent and does not take
 * touches, so the home screen stays usable meanwhile.
 */
class WidgetControl : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        val args = intent?.extras?.takeIf { it.containsKey(WidgetCommands.EXTRA_ACTION) } ?: legacyArgs()
        if (args == null) {
            finish()
            return
        }
        // The activity stays (invisible and untouchable) until playback has started, because a
        // foreground service may only be started while a component of the app is visible.
        WidgetCommands.viaSession(applicationContext, args, done = { finishQuietly() })
    }

    /** The command of a tap on a widget drawn by an earlier version, from the intent action. */
    private fun legacyArgs(): Bundle? = when (intent?.action) {
        ACTION_PLAY_PAUSE -> WidgetCommands.args(WidgetCommands.TOGGLE)
        ACTION_PREVIOUS -> WidgetCommands.args(WidgetCommands.PREVIOUS)
        ACTION_NEXT -> WidgetCommands.args(WidgetCommands.NEXT)
        else -> null
    }

    private fun finishQuietly() {
        if (isFinishing) return
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        /** Action of the play or pause button in widgets drawn by earlier versions. */
        const val ACTION_PLAY_PAUSE = "com.music.spotui.widget.PLAY_PAUSE"

        /** Action of the previous button in widgets drawn by earlier versions. */
        const val ACTION_PREVIOUS = "com.music.spotui.widget.PREVIOUS"

        /** Action of the next button in widgets drawn by earlier versions. */
        const val ACTION_NEXT = "com.music.spotui.widget.NEXT"
    }
}
