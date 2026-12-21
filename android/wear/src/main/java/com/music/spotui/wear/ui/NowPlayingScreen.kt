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

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TimeText
import com.music.spotui.wear.NowState
import com.music.spotui.wear.PhoneLink
import com.music.spotui.wear.playback.WatchSpeaker
import com.music.spotui.wear.shared.WearProtocol
import kotlinx.coroutines.delay

/**
 * The watch's Now Playing page: the cover behind everything, a progress ring along the edge of the
 * screen in the cover's colour, the song, the transport buttons and shortcuts to the queue, like
 * and more. While the watch is the speaker the buttons and the ring follow the watch's own player.
 */
@Composable
fun NowPlayingScreen(onQueue: () -> Unit, onMore: () -> Unit, onOutput: () -> Unit) {
    val context = LocalContext.current
    val now by PhoneLink.now.collectAsState()
    val cover by PhoneLink.cover.collectAsState()
    val reachable by PhoneLink.phoneReachable.collectAsState()
    val speaker by WatchSpeaker.state.collectAsState()
    var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            clock = System.currentTimeMillis()
            if (speaker.active) WatchSpeaker.publish()
            delay(250)
        }
    }
    val tone by animateColorAsState(WearColors.coverTone(now.accent), tween(600), label = "tone")
    val onWatch = now.onWatch && speaker.active
    val playing = if (onWatch) speaker.playing else now.playing
    val loading = if (onWatch) speaker.buffering else now.loading
    val duration = if (onWatch && speaker.durationMs > 0) speaker.durationMs else now.durationMs
    val position = if (onWatch) speaker.positionMs else now.positionNow(clock)
    val progress by animateFloatAsState(
        if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
        tween(250),
        label = "progress",
    )
    val title = if (onWatch) now.queue.firstOrNull { it.row == speaker.row }?.title ?: now.title else now.title
    val artist = if (onWatch) now.queue.firstOrNull { it.row == speaker.row }?.artist ?: now.artist else now.artist

    Box(Modifier.fillMaxSize().background(WearColors.Black)) {
        // The cover, blurred where the system can blur, under a dark fade so the text reads.
        cover?.let { bitmap ->
            val image = remember(bitmap) { bitmap.asImageBitmap() }
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.55f,
                modifier = Modifier.fillMaxSize().let { if (Build.VERSION.SDK_INT >= 31) it.blur(18.dp) else it },
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    0f to tone.copy(alpha = 0.18f),
                    0.55f to Color.Black.copy(alpha = 0.55f),
                    1f to Color.Black.copy(alpha = 0.9f),
                ),
            ),
        )
        ProgressRing(progress, tone)
        TimeText()

        if (!now.known) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Message(
                    text = if (reachable) "Waiting for Spowotify on your phone" else "Open Spowotify on your phone",
                    icon = WearIcons.Phone,
                    action = "Try again",
                    onAction = { PhoneLink.refreshPhone(context) },
                )
            }
            return@Box
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize().padding(horizontal = 22.dp),
        ) {
            Spacer(Modifier.height(18.dp))
            SpeakerChip(
                text = when {
                    !reachable && !onWatch -> "Phone not connected"
                    onWatch -> "On this watch"
                    now.onWatch -> "Paused on the watch"
                    else -> "On your phone"
                },
                onWatch = now.onWatch,
                tone = tone,
                onClick = onOutput,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = title.ifEmpty { "Nothing playing" },
                color = WearColors.Text,
                fontFamily = Montserrat,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().basicMarquee(iterations = 2),
            )
            Text(
                text = artist,
                color = WearColors.TextDim,
                fontFamily = Montserrat,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                RoundButton(WearIcons.Previous, "Previous", 42.dp, onClick = { previous(context, onWatch) })
                Box(contentAlignment = Alignment.Center) {
                    RoundButton(
                        icon = if (playing) WearIcons.Pause else WearIcons.Play,
                        label = if (playing) "Pause" else "Play",
                        size = 58.dp,
                        filled = true,
                        accent = tone,
                        onClick = { toggle(context, now, onWatch) },
                    )
                    if (loading) Spinner(64.dp, tone.copy(alpha = 0.8f))
                }
                RoundButton(WearIcons.Next, "Next", 42.dp, onClick = { PhoneLink.command(context, WearProtocol.Command.NEXT) })
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                RoundButton(
                    icon = if (now.liked) WearIcons.HeartFilled else WearIcons.Heart,
                    label = if (now.liked) "Remove from Liked Songs" else "Add to Liked Songs",
                    size = 34.dp,
                    tint = if (now.liked) WearColors.Green else WearColors.Text,
                    onClick = { PhoneLink.command(context, WearProtocol.Command.LIKE) },
                )
                RoundButton(WearIcons.Queue, "Queue", 34.dp, onClick = onQueue)
                RoundButton(WearIcons.More, "More", 34.dp, onClick = onMore)
            }
        }
    }
}

private fun toggle(context: android.content.Context, now: NowState, onWatch: Boolean) {
    when {
        onWatch -> WatchSpeaker.toggle()
        // The watch was the speaker but its player has stopped (the watch app was closed): it
        // takes the sound again.
        now.onWatch -> WatchSpeaker.begin(context)
        else -> PhoneLink.command(context, WearProtocol.Command.TOGGLE)
    }
}

private fun previous(context: android.content.Context, onWatch: Boolean) {
    val player = WatchSpeaker.player()
    if (onWatch && player != null && player.currentPosition > 3_000L) {
        WatchSpeaker.seekTo(0L)
    } else {
        PhoneLink.command(context, WearProtocol.Command.PREVIOUS)
    }
}

/** Which device plays the sound; a tap opens the output choice. */
@Composable
private fun SpeakerChip(text: String, onWatch: Boolean, tone: Color, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (onWatch) tone.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        WearIcon(if (onWatch) WearIcons.Watch else WearIcons.Phone, if (onWatch) tone else WearColors.TextDim, 12.dp)
        Spacer(Modifier.width(4.dp))
        Text(text, color = if (onWatch) tone else WearColors.TextDim, fontFamily = Montserrat, fontSize = 10.sp, maxLines = 1)
    }
}

/** The song's progress as an arc along the round screen's edge. */
@Composable
private fun ProgressRing(progress: Float, tone: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val stroke = 5.dp.toPx()
        val inset = stroke / 2 + 2.dp.toPx()
        val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
        drawArc(
            color = Color.White.copy(alpha = 0.12f),
            startAngle = -90f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arcSize,
            style = Stroke(stroke),
        )
        if (progress > 0f) {
            drawArc(
                color = tone,
                startAngle = -90f,
                sweepAngle = 360f * progress,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
    }
}
