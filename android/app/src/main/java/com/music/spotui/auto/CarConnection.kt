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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Follows whether the phone is projecting to a car through Android Auto.
 *
 * The Android Auto app publishes its connection state through the `androidx.car.app.connection`
 * content provider and announces changes with a broadcast. The state is read on a background
 * thread and [onChange] runs on the main thread whenever it changes.
 */
class CarConnection(context: Context, private val onChange: (Boolean) -> Unit) {
    private val app = context.applicationContext
    private val worker = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "SpowotifyCarState") }
    private val main = Handler(Looper.getMainLooper())
    private val connected = AtomicBoolean(false)
    private val released = AtomicBoolean(false)

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            worker.execute { refresh() }
        }
    }

    init {
        worker.execute {
            val filter = IntentFilter(BROADCAST)
            runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    app.registerReceiver(receiver, filter)
                }
            }
            refresh()
        }
    }

    /** True while the phone projects to a car. */
    val isConnected: Boolean get() = connected.get()

    /** Stops following the connection. */
    fun release() {
        if (released.getAndSet(true)) return
        worker.execute {
            runCatching { app.unregisterReceiver(receiver) }
        }
        worker.shutdown()
    }

    private fun refresh() {
        val now = query()
        val before = connected.getAndSet(now)
        if (before != now && !released.get()) main.post { if (!released.get()) onChange(now) }
    }

    private fun query(): Boolean = runCatching {
        app.contentResolver.query(QUERY_URI, arrayOf(COLUMN), null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(COLUMN)
            column >= 0 && cursor.moveToNext() && cursor.getInt(column) != 0
        } ?: false
    }.getOrDefault(false)

    private companion object {
        val QUERY_URI: Uri = Uri.parse("content://androidx.car.app.connection")
        const val COLUMN = "CarConnectionState"
        const val BROADCAST = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"
    }
}
