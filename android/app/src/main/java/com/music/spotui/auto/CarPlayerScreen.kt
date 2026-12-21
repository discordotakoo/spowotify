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

import androidx.annotation.OptIn
import androidx.car.app.CarContext
import androidx.car.app.ScreenManager
import androidx.car.app.annotations.ExperimentalCarApi
import androidx.car.app.media.model.MediaPlaybackStyle
import androidx.car.app.media.model.MediaPlaybackTemplate
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.StrokeCap
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.util.UnstableApi
import com.music.spotui.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The car's player. The host draws the song, the cover, the progress and the controls from the
 * playback session (including the Like, Shuffle, Repeat and Song radio buttons the session offers
 * while a car is connected); this screen adds the Lyrics and Queue buttons to its header and,
 * where the host allows it, Spowotify's accent colour on the controls and a rounded progress bar.
 */
@UnstableApi
class CarPlayerScreen(carContext: CarContext, link: CarLink) : CarScreen(carContext, link) {

    init {
        // The car reads the playback session through a token it holds only while a player page
        // is open, so the token is given again each time this page is shown, and once more a
        // moment later in case the car set up its player page after the first call.
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                scope.launch {
                    link.registerWithCar(carContext, "player shown")
                    delay(REGISTER_AGAIN_MS)
                    link.registerWithCar(carContext, "player settled")
                }
            }
        })
    }

    @OptIn(markerClass = [ExperimentalCarApi::class])
    override fun onGetTemplate(): Template {
        val header = Header.Builder()
            .setStartHeaderAction(Action.BACK)
            .addEndHeaderAction(
                Action.Builder()
                    .setIcon(CarStyle.icon(carContext, R.drawable.car_lyrics))
                    .setOnClickListener { screenManager.push(CarLyricsScreen(carContext, link)) }
                    .build(),
            )
            .addEndHeaderAction(
                Action.Builder()
                    .setIcon(CarStyle.icon(carContext, R.drawable.car_queue))
                    .setOnClickListener { screenManager.push(CarQueueScreen(carContext, link)) }
                    .build(),
            )
            .build()
        val template = MediaPlaybackTemplate.Builder().setHeader(header)
        if (api(9)) {
            template.setStyle(
                MediaPlaybackStyle.Builder()
                    .setMediaAccentColor(CarStyle.accent(carContext))
                    .setProgressBarStrokeCap(StrokeCap.ROUND)
                    .build(),
            )
        }
        return template.build()
    }

    companion object {
        private const val REGISTER_AGAIN_MS = 700L

        /**
         * Shows the player one step above the tabs. Screens opened from the tabs are closed
         * first, so a pick from a deep list never reaches the car's limit on screens; nothing
         * changes when the player is already on top.
         */
        fun show(carContext: CarContext, link: CarLink) {
            val screens = carContext.getCarService(ScreenManager::class.java)
            if (screens.top is CarPlayerScreen) return
            screens.popToRoot()
            screens.push(CarPlayerScreen(carContext, link))
        }
    }
}
