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
package com.music.spotui.wear

import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.music.spotui.wear.shared.WearProtocol

/**
 * Receives the Spowotify watch app's commands, requests and audio channels, also when the phone
 * app was not running, and hands them to [WearBridge].
 */
class PhoneWearService : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        WearBridge.ensure(application)
        val text = String(event.data, Charsets.UTF_8)
        when (event.path) {
            WearProtocol.COMMAND_PATH -> WearBridge.onCommand(text)
            WearProtocol.REQUEST_PATH -> WearBridge.onRequest(event.sourceNodeId, text)
        }
    }

    override fun onChannelOpened(channel: ChannelClient.Channel) {
        WearBridge.ensure(application)
        WearBridge.onChannel(channel)
    }
}
