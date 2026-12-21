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
package com.music.spotui.wear.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.items
import com.music.spotui.wear.PhoneLink
import com.music.spotui.wear.playback.WatchSpeaker
import com.music.spotui.wear.shared.WearProtocol
import kotlinx.coroutines.launch
import org.json.JSONObject

/** The phone's queue from the playing song on; a tap plays that row. */
@Composable
fun QueueScreen(onPicked: () -> Unit) {
    val context = LocalContext.current
    val now by PhoneLink.now.collectAsState()
    val speaker by WatchSpeaker.state.collectAsState()
    val current = if (now.onWatch && speaker.active && speaker.row >= 0) speaker.row else now.row
    val tone = WearColors.coverTone(now.accent)
    ListScreen("Up next") {
        if (now.queue.isEmpty()) {
            item { Message("The queue is empty", WearIcons.Queue) }
        }
        items(now.queue) { entry ->
            val playingRow = entry.row == current
            ListRow(
                title = entry.title,
                subtitle = entry.artist,
                selected = playingRow,
                accent = tone,
                trailing = if (playingRow) {
                    { PlayingBars(tone, if (now.onWatch) speaker.playing else now.playing) }
                } else {
                    null
                },
            ) {
                PhoneLink.command(context, WearProtocol.Command.ROW + entry.row)
                onPicked()
            }
        }
    }
}

/** One entry of a library list the phone sent. */
private data class LibraryEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val browsable: Boolean,
    val playable: Boolean,
)

/**
 * A folder of the phone's library, the same tree the car shows: Home, Library, Podcasts and
 * Downloads at the top, then playlists, albums, artists and their songs.
 */
@Composable
fun LibraryScreen(id: String, title: String, onOpen: (String, String) -> Unit, onPlayed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember(id) { mutableStateOf<List<LibraryEntry>?>(null) }
    var failed by remember(id) { mutableStateOf(false) }
    var attempt by remember(id) { mutableIntStateOf(0) }
    var starting by remember(id) { mutableStateOf("") }
    LaunchedEffect(id, attempt) {
        failed = false
        val reply = PhoneLink.request(context, JSONObject().put("kind", WearProtocol.Request.CHILDREN).put("parent", id))
        val list = reply?.optJSONArray("items")
        if (list == null) {
            failed = true
            return@LaunchedEffect
        }
        entries = (0 until list.length()).map { i ->
            val row = list.getJSONObject(i)
            LibraryEntry(
                id = row.optString("id"),
                title = row.optString("title"),
                subtitle = row.optString("subtitle"),
                browsable = row.optBoolean("browsable"),
                playable = row.optBoolean("playable"),
            )
        }
    }
    ListScreen(title) {
        val shown = entries
        when {
            failed -> item {
                Message("Couldn't load this from your phone", WearIcons.Phone, "Try again") { attempt++ }
            }
            shown == null -> item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { Spinner() }
            }
            shown.isEmpty() -> item { Message("Nothing here yet", WearIcons.Folder) }
            else -> items(shown) { entry ->
                ListRow(
                    title = entry.title,
                    subtitle = if (starting == entry.id) "Starting on your phone…" else entry.subtitle,
                    icon = if (entry.browsable) WearIcons.Folder else WearIcons.Note,
                ) {
                    if (entry.browsable) {
                        onOpen(entry.id, entry.title)
                    } else if (entry.playable) {
                        starting = entry.id
                        scope.launch {
                            PhoneLink.request(context, JSONObject().put("kind", WearProtocol.Request.PLAY).put("item", entry.id))
                            onPlayed()
                        }
                    }
                }
            }
        }
    }
}

/** Library, recognition, output, shuffle and repeat. */
@Composable
fun MoreScreen(onLibrary: () -> Unit, onRecognize: () -> Unit, onOutput: () -> Unit) {
    val context = LocalContext.current
    val now by PhoneLink.now.collectAsState()
    ListScreen("Spowotify") {
        item { ListRow("Your library", "Home, playlists, albums", WearIcons.Library, onClick = onLibrary) }
        item { ListRow("What's this song?", "Listen and find it", WearIcons.Mic, onClick = onRecognize) }
        item {
            ListRow(
                title = "Play on",
                subtitle = if (now.onWatch) "This watch" else "Your phone",
                icon = if (now.onWatch) WearIcons.Watch else WearIcons.Phone,
                onClick = onOutput,
            )
        }
        item {
            ListRow(
                title = "Shuffle",
                subtitle = if (now.shuffle) "On" else "Off",
                icon = WearIcons.Shuffle,
                selected = now.shuffle,
            ) { PhoneLink.command(context, WearProtocol.Command.SHUFFLE) }
        }
        item {
            ListRow(
                title = "Repeat",
                subtitle = when (now.repeat) {
                    1 -> "List"
                    2 -> "Once"
                    3 -> "Track"
                    else -> "Off"
                },
                icon = WearIcons.Repeat,
                selected = now.repeat != 0,
            ) { PhoneLink.command(context, WearProtocol.Command.REPEAT) }
        }
    }
}

/** Where the sound plays: the phone, or the watch's own speaker or Bluetooth headphones. */
@Composable
fun OutputScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val now by PhoneLink.now.collectAsState()
    val speaker by WatchSpeaker.state.collectAsState()
    ListScreen("Play on") {
        item {
            ListRow(
                title = "Your phone",
                subtitle = "Spowotify on the phone plays",
                icon = WearIcons.Phone,
                selected = !now.onWatch,
            ) {
                if (now.onWatch) {
                    if (speaker.active) {
                        WatchSpeaker.handBack(context)
                    } else {
                        PhoneLink.command(context, WearProtocol.Command.SPEAKER_PHONE + "${now.row}:${now.positionNow()}")
                    }
                }
                onDone()
            }
        }
        item {
            ListRow(
                title = "This watch",
                subtitle = "Speaker or Bluetooth headphones",
                icon = WearIcons.Watch,
                selected = now.onWatch,
            ) {
                if (!speaker.active) WatchSpeaker.begin(context)
                onDone()
            }
        }
        item {
            Message("The phone sends each song to the watch. Songs that only play through Direct stay on the phone.")
        }
    }
}
