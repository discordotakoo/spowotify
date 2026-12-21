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

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle

/**
 * Shared behaviour of the three widget providers. The launcher calls [onUpdate] when a widget is
 * placed, after a reboot and when the app is updated, and [onAppWidgetOptionsChanged] after the
 * user resizes one; both redraw with the layout that fits the new size.
 */
abstract class SpowotifyWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        // The broadcast is kept open until the widgets are drawn, so the process is not
        // stopped halfway, for example right after a reboot.
        val pending = goAsync()
        SpowotifyWidgets.refresh(context) { runCatching { pending.finish() } }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        widgetId: Int,
        newOptions: Bundle,
    ) {
        SpowotifyWidgets.render(context, widgetId)
    }

    override fun onDeleted(context: Context, widgetIds: IntArray) {
        SpowotifyWidgets.removed(context, widgetIds)
    }
}

/**
 * The player widget. One row high it shows the artwork, title and the playback buttons; two rows
 * high it adds the progress bar, shuffle, repeat and the DJ; taller it lists what plays next, or
 * places to jump back into while nothing plays. Narrow and tall, it shows the cover.
 */
class CompactWidget : SpowotifyWidgetProvider()

/**
 * The For you widget: a greeting with the DJ, the current track, places to jump back into, songs
 * picked for the time of day, the account's Made For You mixes and the Library, as its size allows.
 */
class LibraryWidget : SpowotifyWidgetProvider()

/** The cover widget: the current track's artwork across the whole widget, with the controls on it. */
class CoverWidget : SpowotifyWidgetProvider()
