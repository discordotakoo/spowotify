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
package com.music.spotui.downloads

import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.music.spotui.stream.DownloadBatch
import com.music.spotui.stream.DownloadBatch.Status
import com.music.spotui.stream.Lang
import com.music.spotui.ui.components.ResilientArtworkImage
import com.music.spotui.ui.components.TrackDownloadMark
import com.music.spotui.update.AppNotice
import com.music.spotui.vibes.KitSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Opens the download sheet for [batch] over [activity]: a true-black sheet in the style of the
 * Settings screens (after BitChord's download manager, GPL-3.0, credited in NOTICE.md) that lists
 * every song of the list with what became of it and which extension saved it.
 *
 * The sheet lives in its own window so it covers the bottom bar, slides up from the bottom and can
 * be dragged down or dismissed with Back or a tap outside it. Hiding it does not stop the batch.
 */
internal fun showDownloadSheet(activity: ComponentActivity, batch: DownloadBatch) {
    val dialog = ComponentDialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
    val closing = mutableStateOf(false)
    val view = ComposeView(activity).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        setContent {
            DownloadSheet(
                batch = batch,
                closing = closing.value,
                onClose = { closing.value = true },
                onClosed = { runCatching { dialog.dismiss() } },
                ask = { sender, result -> DownloadDeletion.ask(activity, sender, result) },
            )
        }
    }
    dialog.setContentView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    dialog.window?.let { window ->
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        window.setWindowAnimations(0)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
    }
    dialog.show()
}

/** The sheet with its scrim; [closing] plays the exit animation, after which [onClosed] runs. */
@Composable
private fun DownloadSheet(
    batch: DownloadBatch,
    closing: Boolean,
    onClose: () -> Unit,
    onClosed: () -> Unit,
    ask: (android.content.IntentSender, (Boolean) -> Unit) -> Unit,
) {
    val shown = remember { MutableTransitionState(false) }
    shown.targetState = !closing
    LaunchedEffect(shown.currentState, shown.isIdle, closing) {
        if (closing && shown.isIdle && !shown.currentState) onClosed()
    }
    BackHandler(enabled = !closing, onBack = onClose)
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    val dismissPx = with(density) { 120.dp.toPx() }
    val dragState = rememberDraggableState { delta -> scope.launch { drag.snapTo((drag.value + delta).coerceAtLeast(0f)) } }
    val dragModifier = Modifier.draggable(
        state = dragState,
        orientation = Orientation.Vertical,
        onDragStopped = { velocity ->
            if (drag.value > dismissPx || velocity > 2400f) onClose()
            else drag.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 500f))
        },
    )
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(shown, enter = fadeIn(tween(220)), exit = fadeOut(tween(200))) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
            )
        }
        AnimatedVisibility(
            shown,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(340)) { it } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(200, delayMillis = 60)),
        ) {
            Box(Modifier.graphicsLayer { translationY = drag.value }) {
                SheetBody(batch, onClose, ask, dragModifier)
            }
        }
    }
}

/**
 * Totals for the sheet. A song waiting for a lossless copy counts as saved, and as [toCheck] or
 * [checking] rather than as waiting or running.
 */
private data class Counts(
    val total: Int,
    val saved: Int,
    val waiting: Int,
    val failed: Int,
    val stopped: Int,
    val running: Int,
    val toCheck: Int = 0,
    val checking: Int = 0,
)

@Composable
private fun SheetBody(
    batch: DownloadBatch,
    onClose: () -> Unit,
    ask: (android.content.IntentSender, (Boolean) -> Unit) -> Unit,
    dragModifier: Modifier,
) {
    val counts by remember(batch) {
        derivedStateOf {
            var saved = 0; var waiting = 0; var failed = 0; var stopped = 0; var running = 0
            var toCheck = 0; var checking = 0
            for (item in batch.items) when {
                item.upgrading && item.status == Status.RUNNING -> { saved++; checking++ }
                item.upgrading -> { saved++; toCheck++ }
                item.waitingRetry -> waiting++
                else -> when (item.status) {
                    Status.DONE, Status.SKIPPED -> saved++
                    Status.QUEUED -> waiting++
                    Status.RUNNING -> { waiting++; running++ }
                    Status.FAILED -> failed++
                    Status.CANCELLED -> stopped++
                }
            }
            Counts(batch.items.size, saved, waiting, failed, stopped, running, toCheck, checking)
        }
    }
    val fraction by remember(batch) {
        derivedStateOf {
            // During a lossless copy run the bar follows that run's songs.
            val run = batch.upgradeItems
            if (run.isNotEmpty()) {
                var done = 0f
                for (item in run) done += when {
                    !item.upgrading -> 1f
                    item.status == Status.RUNNING -> (DownloadActivity.row(item.url).value?.progress ?: 0f).coerceAtLeast(0f)
                    else -> 0f
                }
                return@derivedStateOf done / run.size
            }
            val total = batch.items.size
            if (total == 0) return@derivedStateOf 0f
            var done = 0f
            for (item in batch.items) when (item.status) {
                Status.DONE, Status.SKIPPED -> done += 1f
                Status.RUNNING -> done += (DownloadActivity.row(item.url).value?.progress ?: 0f).coerceAtLeast(0f)
                else -> Unit
            }
            done / total
        }
    }
    val sourcesRevision = DownloadSources.revision.intValue
    val sources by produceState(emptyMap<String, DownloadSources.Source>(), sourcesRevision) {
        value = withContext(Dispatchers.IO) { DownloadSources.all(batch.app) }
    }
    val active = batch.active
    val finished = batch.finished
    val c = counts
    val run = batch.upgradeItems
    val runLeft = c.toCheck + c.checking
    // The first song whose lossless source asked to sign in again names that source.
    val signInNote = run.firstNotNullOfOrNull { item ->
        item.note?.substringBefore(" · ")?.takeIf { it.endsWith("sign in again") }
    }
    val status = when {
        run.isNotEmpty() && batch.cancelled && batch.flying > 0 -> Lang.t("Stopping…")
        run.isNotEmpty() && active -> Lang.t("Lossless copies") + " · ${run.size - runLeft}/${run.size}"
        run.isNotEmpty() && signInNote != null && batch.upgradedCount == 0 -> signInNote
        run.isNotEmpty() && batch.upgradedCount == 0 -> Lang.t("No lossless copies")
        run.isNotEmpty() -> Lang.t("${batch.upgradedCount} now lossless")
        batch.scanFailed -> Lang.t("Couldn't check")
        !batch.scanned -> Lang.t("Checking…")
        batch.removing -> Lang.t("Removing…")
        !batch.started && c.saved == c.total -> Lang.t("All saved")
        !batch.started -> Lang.t("${c.waiting + c.stopped} to download")
        batch.cancelled && batch.flying > 0 -> Lang.t("Stopping…")
        active -> "${c.saved} / ${c.total}"
        c.stopped > 0 -> Lang.t("Stopped")
        c.failed > 0 -> Lang.t("${c.failed} failed")
        else -> Lang.t("All saved")
    }
    val tally = remember(sources, c.saved) {
        SourceTally.of(batch.items.filter { it.status == Status.DONE || it.status == Status.SKIPPED }.map { it.url }, sources)
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .background(DownloadColors.Group)
            .navigationBarsPadding(),
    ) {
        Column(dragModifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 5.dp).clip(RoundedCornerShape(50)).background(DownloadColors.Faint))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                ResilientArtworkImage(
                    modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(DownloadColors.Raised),
                    url = batch.cover,
                    compact = true,
                )
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    DownloadText(batch.title.ifBlank { Lang.t("Download") }, 19.sp, weight = FontWeight.Bold)
                    DownloadText(
                        status,
                        13.5.sp,
                        color = if (finished && batch.started && c.failed > 0) DownloadColors.Danger else DownloadColors.Muted,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                ProgressRing(
                    fraction = fraction,
                    done = finished && batch.scanned && c.saved == c.total && c.total > 0,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
            ThinBar(fraction, Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp))
            Row(
                Modifier.padding(start = 20.dp, end = 20.dp, top = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatChip(StatKind.SAVED, c.saved, Lang.t("saved"))
                if (c.running + c.checking > 0) StatChip(StatKind.SAVING, c.running + c.checking, Lang.t("saving"))
                if (c.waiting - c.running + c.toCheck > 0) StatChip(StatKind.WAITING, c.waiting - c.running + c.toCheck, Lang.t("waiting"))
                if (c.stopped > 0) StatChip(StatKind.STOPPED, c.stopped, Lang.t("stopped"))
                if (c.failed > 0) StatChip(StatKind.FAILED, c.failed, Lang.t("failed"))
                if (tally.lossless > 0) StatChip(StatKind.LOSSLESS, tally.lossless, Lang.t("lossless"))
            }
        }

        SongList(batch, sources)

        val toDownload = c.waiting + c.stopped + c.failed
        val losslessReady = remember(batch.scanned) {
            runCatching { com.music.spotui.extensions.LosslessSources.anyActive(com.music.spotui.extensions.LosslessSources.Use.DOWNLOAD) }
                .getOrDefault(false)
        }
        val showKeep = batch.keepKind != null
        val showBest = losslessReady && run.isEmpty() && !batch.removing && (toDownload > 0 || !batch.started) && c.saved < c.total
        val showUpgrade = !active && batch.scanned && !batch.removing && c.waiting + c.stopped == 0 &&
            batch.losslessSource != null && batch.upgradeOffer > 0
        if (showKeep || showBest || showUpgrade) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(DownloadColors.Raised),
            ) {
                var first = true
                if (showKeep) { KeepRow(batch); first = false }
                if (showBest) { if (!first) GroupDivider(inset = 48.dp); BestQualityRow(batch.app); first = false }
                if (showUpgrade) { if (!first) GroupDivider(inset = 48.dp); UpgradeRow(batch) }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val canRemove = (!active && c.saved > 0 && batch.scanned) || batch.removing
            if (canRemove) RemoveButton(batch, ask)
            // When nothing is left to do the main button reads Done, so a second Close button would
            // only repeat it; it is shown only next to another action.
            val onlyDone = !batch.scanFailed && batch.scanned && !batch.removing && !active &&
                c.waiting + c.stopped + c.failed == 0
            if (!onlyDone) {
                DownloadButton(if (active) "Hide" else "Close", ButtonStyle.SECONDARY, Modifier.weight(1f), onClick = onClose)
            }
            when {
                batch.scanFailed -> DownloadButton("Try again", ButtonStyle.PRIMARY, Modifier.weight(1.4f)) { batch.scan() }
                !batch.scanned || batch.removing -> DownloadButton("Checking…", ButtonStyle.PRIMARY, Modifier.weight(1.4f), enabled = false) {}
                !batch.started && c.waiting + c.stopped > 0 -> {
                    val count = c.waiting + c.stopped
                    DownloadButton(if (count == 1) "Download 1 song" else "Download $count songs", ButtonStyle.PRIMARY, Modifier.weight(1.4f)) { batch.start() }
                }
                !batch.started -> DownloadButton("Done", ButtonStyle.PRIMARY, Modifier.weight(1.4f)) { batch.applyKeep(); onClose() }
                batch.cancelled && batch.flying > 0 -> DownloadButton("Stopping…", ButtonStyle.DANGER, Modifier.weight(1.4f), enabled = false) {}
                active -> DownloadButton("Stop", ButtonStyle.DANGER, Modifier.weight(1.4f)) { batch.stop() }
                c.stopped > 0 -> DownloadButton("Resume", ButtonStyle.PRIMARY, Modifier.weight(1.4f)) { batch.resume(false) }
                c.failed > 0 -> DownloadButton(if (c.failed == 1) "Retry 1 song" else "Retry ${c.failed} songs", ButtonStyle.PRIMARY, Modifier.weight(1.4f)) { batch.resume(true) }
                else -> DownloadButton("Done", ButtonStyle.PRIMARY, Modifier.weight(1.4f)) { batch.applyKeep(); onClose() }
            }
        }
    }
}

/** Every song of the batch in a rounded group, scrolled so the first song being saved stays in view. */
@Composable
private fun SongList(batch: DownloadBatch, sources: Map<String, DownloadSources.Source>) {
    val listState = rememberLazyListState()
    val firstRunning by remember(batch) { derivedStateOf { batch.items.indexOfFirst { it.status == Status.RUNNING } } }
    LaunchedEffect(firstRunning) {
        if (firstRunning >= 0 && !listState.isScrollInProgress) {
            listState.animateScrollToItem((firstRunning - 1).coerceAtLeast(0))
        }
    }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.42f).dp
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 14.dp)
            .heightIn(max = maxHeight)
            .clip(RoundedCornerShape(12.dp))
            .background(DownloadColors.Raised),
    ) {
        itemsIndexed(batch.items, key = { _, item -> item.url }) { index, item ->
            if (index > 0) GroupDivider(inset = 68.dp)
            SheetRow(item, sources[item.url]) { batch.retry(item) }
        }
    }
}

/**
 * One song: its cover, its title, and one line under it: the artist while it waits, a progress
 * bar while it saves, the source and format once saved, or the reason it failed.
 */
@Composable
private fun SheetRow(item: DownloadBatch.Item, source: DownloadSources.Source?, onRetry: () -> Unit) {
    val row = DownloadActivity.row(item.url).value
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ResilientArtworkImage(
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)).background(DownloadColors.Line),
            url = item.song.coverUri,
            compact = true,
        )
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 10.dp)) {
            DownloadText(item.song.title, 15.sp, color = if (item.status == Status.CANCELLED) DownloadColors.Muted else DownloadColors.Text)
            Spacer(Modifier.height(3.dp))
            when (item.status) {
                Status.QUEUED, Status.CANCELLED -> DownloadText(item.song.singer, 12.5.sp, color = DownloadColors.Muted)
                Status.RUNNING -> {
                    val progress = row?.progress ?: -1f
                    if (progress > 0f) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ThinBar(progress, Modifier.weight(1f), height = 3.dp)
                            DownloadText("${(progress * 100).toInt()}%", 12.sp, color = DownloadColors.Muted, modifier = Modifier.padding(start = 8.dp))
                        }
                    } else {
                        DownloadText(Lang.t(if (item.upgrading) "Finding lossless…" else "Finding…"), 12.5.sp, color = DownloadColors.Accent)
                    }
                }
                Status.SKIPPED, Status.DONE -> when {
                    item.status == Status.SKIPPED && item.note != null ->
                        DownloadText(Lang.t(item.note!!), 12.5.sp, color = DownloadColors.Muted)
                    source != null -> DownloadText(sourceLine(source), 12.5.sp)
                    else -> DownloadText(item.song.singer, 12.5.sp, color = DownloadColors.Muted)
                }
                Status.FAILED -> if (item.waitingRetry) {
                    DownloadText(Lang.t(item.error ?: ""), 12.5.sp, color = DownloadColors.Muted)
                } else {
                    DownloadText(item.error ?: Lang.t("Failed"), 12.5.sp, color = DownloadColors.Danger)
                }
            }
        }
        if (item.status == Status.FAILED) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onRetry)
                    .semantics { contentDescription = Lang.t("Retry") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, tint = DownloadColors.Accent, modifier = Modifier.size(20.dp))
            }
        } else {
            Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                TrackDownloadMark(item.url, item.status == Status.SKIPPED || item.status == Status.DONE, size = 20.dp)
            }
        }
    }
}

/** What a [StatChip] counts; each kind has its own small mark and colour. */
private enum class StatKind { SAVED, SAVING, WAITING, STOPPED, FAILED, LOSSLESS }

/** A count with a small mark in front of it: a tick for saved, an arrow for saving, and so on. */
@Composable
private fun StatChip(kind: StatKind, count: Int, spoken: String) {
    val color = when (kind) {
        StatKind.SAVED, StatKind.SAVING, StatKind.LOSSLESS -> DownloadColors.Accent
        StatKind.FAILED -> DownloadColors.Danger
        else -> DownloadColors.Muted
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "$count $spoken" },
    ) {
        Canvas(Modifier.size(13.dp)) {
            val w = size.width
            val stroke = Stroke(width = w * 0.15f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (kind) {
                StatKind.SAVED -> drawPath(
                    Path().apply { moveTo(w * 0.15f, w * 0.52f); lineTo(w * 0.42f, w * 0.78f); lineTo(w * 0.88f, w * 0.24f) },
                    color, style = stroke,
                )
                StatKind.SAVING -> drawPath(
                    Path().apply {
                        moveTo(w * 0.5f, w * 0.1f); lineTo(w * 0.5f, w * 0.78f)
                        moveTo(w * 0.2f, w * 0.5f); lineTo(w * 0.5f, w * 0.8f); lineTo(w * 0.8f, w * 0.5f)
                    },
                    color, style = stroke,
                )
                StatKind.WAITING -> drawCircle(color, radius = w * 0.36f, style = Stroke(width = w * 0.13f))
                StatKind.STOPPED -> {
                    drawRoundRect(color, topLeft = Offset(w * 0.22f, w * 0.18f), size = Size(w * 0.18f, w * 0.64f), cornerRadius = CornerRadius(w * 0.06f))
                    drawRoundRect(color, topLeft = Offset(w * 0.6f, w * 0.18f), size = Size(w * 0.18f, w * 0.64f), cornerRadius = CornerRadius(w * 0.06f))
                }
                StatKind.FAILED -> {
                    drawCircle(color, radius = w * 0.42f, style = Stroke(width = w * 0.13f))
                    drawLine(color, Offset(w * 0.5f, w * 0.28f), Offset(w * 0.5f, w * 0.56f), strokeWidth = w * 0.14f, cap = StrokeCap.Round)
                    drawCircle(color, radius = w * 0.07f, center = Offset(w * 0.5f, w * 0.72f))
                }
                // The green dot also marks lossless files in the song rows.
                StatKind.LOSSLESS -> drawCircle(color, radius = w * 0.3f)
            }
        }
        DownloadText(count.toString(), 13.sp, color = if (kind == StatKind.WAITING || kind == StatKind.STOPPED) DownloadColors.Muted else DownloadColors.Text,
            weight = FontWeight.SemiBold, modifier = Modifier.padding(start = 5.dp))
    }
}

/** A ring that fills with the batch and turns into a green tick once every song is saved. */
@Composable
private fun ProgressRing(fraction: Float, done: Boolean, modifier: Modifier = Modifier) {
    val shown by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(320), label = "ring")
    val tick by animateFloatAsState(if (done) 1f else 0f, tween(360), label = "tick")
    Canvas(modifier.size(34.dp)) {
        val w = size.width
        val stroke = w * 0.1f
        val inset = stroke / 2f
        drawArc(DownloadColors.Track, 0f, 360f, false, topLeft = Offset(inset, inset), size = Size(w - stroke, w - stroke), style = Stroke(stroke))
        drawArc(
            DownloadColors.Accent, -90f, 360f * maxOf(shown, tick), false,
            topLeft = Offset(inset, inset), size = Size(w - stroke, w - stroke), style = Stroke(stroke, cap = StrokeCap.Round),
        )
        if (tick > 0f) {
            val path = Path().apply { moveTo(w * 0.3f, w * 0.52f); lineTo(w * 0.45f, w * 0.66f); lineTo(w * 0.72f, w * 0.36f) }
            drawPath(path, DownloadColors.Accent.copy(alpha = tick), style = Stroke(w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** An option row of the sheet: an icon, a title, an optional short note and something at the end. */
@Composable
private fun OptionRow(
    icon: @Composable () -> Unit,
    title: String,
    note: String?,
    role: Role,
    onClick: () -> Unit,
    end: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = role, onClick = onClick)
            .padding(start = 14.dp, end = 14.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) { icon() }
        Spacer(Modifier.width(12.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            DownloadText(title, 15.5.sp, modifier = Modifier.weight(1f, fill = false))
            if (note != null) {
                DownloadText(note, 12.5.sp, color = DownloadColors.Muted, modifier = Modifier.padding(start = 8.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        end()
    }
}

/** "Keep it downloaded": new songs of the list download on their own. */
@Composable
private fun KeepRow(batch: DownloadBatch) {
    val off = !KeptDownloads.enabled(batch.app)
    OptionRow(
        icon = { Icon(Icons.Filled.Refresh, contentDescription = null, tint = DownloadColors.Text, modifier = Modifier.size(19.dp)) },
        title = Lang.t("Keep it downloaded"),
        note = if (off) Lang.t("Off in Settings") else null,
        role = Role.Switch,
        onClick = {
            batch.keepWanted = !batch.keepWanted
            if (batch.started || batch.finished) batch.applyKeep()
        },
    ) { KitSwitch(batch.keepWanted) }
}

/**
 * "Best quality": downloads ask every lossless source and keep the best file. Turning it on also
 * sets the download quality to Lossless, which the search needs.
 */
@Composable
private fun BestQualityRow(app: android.content.Context) {
    var on by remember {
        mutableStateOf(
            com.music.spotui.extensions.SourceRules.bestQuality(app) &&
                com.music.spotui.data.preferences.getDownloadQuality(app) == com.music.spotui.data.preferences.StreamQuality.LOSSLESS,
        )
    }
    OptionRow(
        icon = { Icon(Icons.Filled.Star, contentDescription = null, tint = if (on) DownloadColors.Accent else DownloadColors.Text, modifier = Modifier.size(19.dp)) },
        title = Lang.t("Best quality"),
        note = Lang.t("Slower"),
        role = Role.Switch,
        onClick = {
            on = !on
            com.music.spotui.extensions.SourceRules.setBestQuality(app, on)
            if (on) com.music.spotui.data.preferences.setDownloadQuality(app, com.music.spotui.data.preferences.StreamQuality.LOSSLESS)
        },
    ) { KitSwitch(on) }
}

/**
 * "Get lossless copies": asks the lossless sources in the Downloads order for the saved songs that
 * hold compressed audio. A song keeps its file when no lossless copy is found.
 */
@Composable
private fun UpgradeRow(batch: DownloadBatch) {
    OptionRow(
        icon = { Canvas(Modifier.size(12.dp)) { drawCircle(DownloadColors.Accent, radius = size.width * 0.42f) } },
        title = Lang.t("Get lossless copies"),
        note = batch.upgradeOffer.toString(),
        role = Role.Button,
        onClick = { batch.upgrade() },
    ) { DownloadText(Lang.t("Start"), 15.sp, color = DownloadColors.Accent, weight = FontWeight.SemiBold) }
}

/**
 * Removes the list's saved songs from the phone. The first tap turns the bin red and shows how
 * many songs go; a second tap within a few seconds removes them.
 */
@Composable
private fun RemoveButton(batch: DownloadBatch, ask: (android.content.IntentSender, (Boolean) -> Unit) -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    LaunchedEffect(confirming) {
        if (confirming) {
            delay(4_000)
            confirming = false
        }
    }
    val saved = batch.savedCount
    Row(
        Modifier
            .height(50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (confirming) DownloadColors.Danger else DownloadColors.Raised)
            .clickable(enabled = !batch.removing, role = Role.Button) {
                if (!confirming) {
                    confirming = true
                } else {
                    confirming = false
                    batch.removeSaved(ask) { removed ->
                        if (removed > 0) {
                            AppNotice.success(Lang.t(if (removed == 1) "Removed 1 download" else "Removed $removed downloads"))
                        }
                    }
                }
            }
            .semantics { contentDescription = Lang.t(if (confirming) "Tap again to remove" else "Remove downloads") }
            .animateContentSize()
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.Delete,
            contentDescription = null,
            tint = if (confirming) Color.White else DownloadColors.Danger,
            modifier = Modifier.size(21.dp),
        )
        if (confirming) {
            DownloadText(saved.toString(), 15.sp, color = Color.White, weight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp))
        }
    }
}
