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
package com.music.spotui.ui.extensions

import android.app.Activity
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.navigation.NavController
import com.music.spotui.orpheon.OrpheonSurface
import com.music.spotui.orpheon.OrpheonSurfaces
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The part of the search overlay's result list that shows what Orpheon extensions find
 * (`search.provide`). The overlay sets the submitted search with [setQuery]; typing clears it, so
 * extensions are asked once per submitted search, not for every letter.
 */
object OrpheonSearchFooter {
    private val query = MutableStateFlow("")
    private var view: ComposeView? = null

    /** Sets the submitted search, or an empty text while the listener types. */
    @JvmStatic
    fun setQuery(text: String?) {
        query.value = text?.trim().orEmpty()
    }

    /**
     * A view for the overlay's list footer, or null when no enabled extension adds search results
     * or the screen cannot host it.
     */
    @JvmStatic
    fun create(activity: Activity, nav: Any?): View? {
        if (activity !is ComponentActivity) return null
        val navController = nav as? NavController ?: return null
        if (!OrpheonSurfaces.anyFor(OrpheonSurface.SEARCH)) return null
        release()
        val created = ComposeView(activity).apply {
            // The list detaches its footer while it is scrolled out of sight; the content is kept
            // until the overlay closes and calls [release].
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val text by query.collectAsState()
                OrpheonSearchBlocks(text, navController)
            }
        }
        view = created
        return created
    }

    /** Ends the footer's content when the overlay closes. */
    @JvmStatic
    fun release() {
        view?.disposeComposition()
        view = null
        query.value = ""
    }
}
