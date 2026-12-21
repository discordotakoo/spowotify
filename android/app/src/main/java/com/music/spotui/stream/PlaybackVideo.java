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

package com.music.spotui.stream;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Map;

/** Framework component for playback video. */
public final class PlaybackVideo {
    private static final Map<Object, Watch> PLAYERS = new IdentityHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /**
     * How long a video that has rendered a frame may keep buffering before it counts as stalled.
     * Loop seams and brief network waits are much shorter.
     */
    static final long STALL_MS = 5000L;
    private PlaybackVideo() { }
    public static void bind(View view, Object value) {
        if (!(value instanceof Player)) { return; }
        unbind(value); Player player = (Player) value; Watch watch = new Watch(view, player);
        PLAYERS.put(player, watch); view.setAlpha(0f);
        try { player.addListener(watch); watch.onPlaybackStateChanged(player.getPlaybackState()); } catch (Throwable ignored) { }
    }
    public static void unbind(Object value) {
        Watch watch = PLAYERS.remove(value); if (watch == null) { return; }
        watch.state.detach(); MAIN.removeCallbacks(watch.retry); MAIN.removeCallbacks(watch.stall);
        View target = watch.view.get(); if (target != null) { target.setAlpha(0f); }
        try { ((Player) value).removeListener(watch); } catch (Throwable ignored) { }
        PlaybackOfflineSignal.changedImmediate();
    }
    public static boolean visible(String url, Object composer) {
        PlaybackOfflineSignal.read(); if (url == null || url.isEmpty()) { return false; }
        for (Watch watch : PLAYERS.values()) { if (watch.url.equals(url) && watch.state.visible(PlaybackOfflineNetwork.offline())) { return true; } }
        return false;
    }
    static void networkChanged() { MAIN.post(() -> { for (Watch watch : new java.util.ArrayList<>(PLAYERS.values())) { if (watch.state.failed) { watch.retry.run(); } } }); }
    private static final class Watch implements Player.Listener {
        final WeakReference<View> view;
        final Player player;
        final String url;
        final PlaybackVideoState state = new PlaybackVideoState();
        final Runnable retry;
        /** Marks the video as stalled when it is still buffering {@link PlaybackVideo#STALL_MS} after it started to. */
        final Runnable stall;
        int retries;
        Boolean lastVisible;
        Watch(View view, Player player) {
            // The first-frame deadline belongs to Now Playing, which waits only while it is in
            // front and falls back to the cover when no frame arrives; the watch reports state.
            this.view = new WeakReference<>(view); this.player = player;
            MediaItem item = player.getCurrentMediaItem(); url = item == null || item.localConfiguration == null ? "" : item.localConfiguration.uri.toString();
            retry = () -> {
                View target = this.view.get();
                if (PLAYERS.get(player) != this || retries >= 2 || !state.failed || PlaybackOfflineNetwork.offline() || target == null || !target.isAttachedToWindow() || !target.isShown()) { return; }
                retries++; state.failed = false; state.frame = false; state.ready = false;
                try { player.prepare(); } catch (Throwable ignored) { state.error(); }
                update(); report("Canvas retry; album cover retained until first frame");
            };
            stall = () -> {
                if (PLAYERS.get(player) != this) { return; }
                try { if (player.getPlaybackState() != Player.STATE_BUFFERING) { return; } } catch (Throwable ignored) { return; }
                state.stall(); update(); report("Canvas still buffering; album cover may replace it");
            };
        }
        public void onRenderedFirstFrame() {
            if (PLAYERS.get(player) != this || state.failed) { return; }
            boolean wasFrame = state.frame;
            state.firstFrame(); update();
            if (!wasFrame) {
                report("Canvas first frame rendered; video visible");
            }
        }
        public void onPlaybackStateChanged(int next) {
            if (PLAYERS.get(player) != this) { return; }
            state.state(next);
            MAIN.removeCallbacks(stall);
            if (next == Player.STATE_BUFFERING && state.frame) { MAIN.postDelayed(stall, STALL_MS); }
            update();
        }
        /**
         * A size of 0x0 means the player lost its video output, for example when the surface was
         * destroyed while the player stayed ready. The frame shown before is gone with it, so the
         * video counts as not visible until the next first-frame callback on a new surface. The
         * screen shows its stand-in picture meanwhile and bounds the wait.
         */
        public void onSurfaceSizeChanged(int width, int height) {
            if (PLAYERS.get(player) != this || width != 0 || height != 0 || !state.frame) { return; }
            state.outputLost(); update();
        }
        public void onPlayerError(PlaybackException error) { if (PLAYERS.get(player) != this) { return; } state.error(); MAIN.removeCallbacks(retry); MAIN.postDelayed(retry, 30000); update(); report("Canvas unavailable; album cover retained; code=" + error.errorCode); }
        private void update() {
            View target = view.get(); if (target == null) { unbind(player); return; }
            boolean visibleNow = state.visible(PlaybackOfflineNetwork.offline());
            if (lastVisible != null && lastVisible.booleanValue() == visibleNow) { return; }
            lastVisible = visibleNow;
            target.setAlpha(visibleNow ? 1f : 0f);
            PlaybackOfflineSignal.changedImmediate();
        }
    }
    private static void report(String event) { try { android.content.Context context = PlaybackAccounts.context(); if (context != null) { ProtectedDiagnostics.record(context, event); } } catch (Throwable ignored) { } }
}
