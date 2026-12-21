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
package com.music.spotui.cast

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import java.lang.ref.WeakReference

/**
 * A small panel at the top of the screen that shows the Cast speaker's volume while the volume
 * keys change it. The system volume panel shows the phone's own volume, which the keys do not
 * change while a speaker is the output.
 */
object CastVolumeNotice {

    private const val SHOW_MS = 1_600L

    private val main = Handler(Looper.getMainLooper())
    private var popup: WeakReference<PopupWindow>? = null
    private var label: WeakReference<TextView>? = null
    private var bar: WeakReference<ProgressBar>? = null
    private val hide = Runnable { popup?.get()?.let { runCatching { it.dismiss() } } }

    /** Shows or refreshes the panel over [activity]. */
    fun show(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val name = SpeakerCast.activeName.value ?: return
        val percent = Math.round(SpeakerCast.volume.value * 100f)
        val text = "$name · $percent%"
        val existing = popup?.get()
        if (existing != null && existing.isShowing) {
            label?.get()?.text = text
            bar?.get()?.progress = percent
        } else {
            val density = activity.resources.displayMetrics.density
            val panel = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * density).toInt(), (12 * density).toInt(), (18 * density).toInt(), (14 * density).toInt())
                background = GradientDrawable().apply {
                    setColor(0xF0202B2F.toInt())
                    cornerRadius = 22 * density
                }
            }
            val title = TextView(activity).apply {
                this.text = text
                setTextColor(Color.WHITE)
                textSize = 14f
                maxLines = 1
            }
            val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                this.progress = percent
                progressTintList = android.content.res.ColorStateList.valueOf(0xFF1ED760.toInt())
            }
            panel.addView(title)
            panel.addView(progress, LinearLayout.LayoutParams((220 * density).toInt(), (10 * density).toInt()).apply {
                topMargin = (8 * density).toInt()
            })
            val window = PopupWindow(panel, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false)
            window.isTouchable = false
            runCatching {
                window.showAtLocation(activity.window.decorView, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, (56 * density).toInt())
            }
            popup = WeakReference(window)
            label = WeakReference(title)
            bar = WeakReference(progress)
        }
        main.removeCallbacks(hide)
        main.postDelayed(hide, SHOW_MS)
    }
}
