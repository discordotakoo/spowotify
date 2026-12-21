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

import android.content.Context;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.music.spotui.downloads.KeptDownloadSync;
import com.music.spotui.downloads.KeptDownloads;
import com.music.spotui.downloads.KeptList;
import com.music.spotui.downloads.KeptSyncReport;
import com.music.spotui.update.AppNotice;
import com.music.spotui.update.AppNoticeKind;

import java.util.List;

/**
 * Settings > Data and storage > Downloaded playlists: whether new songs in kept lists download on
 * their own, whether that may use mobile data, the kept lists with their state, and a manual pass.
 */
final class KeptDownloadsSettings {
    private KeptDownloadsSettings() { }

    static final String TITLE = "Downloaded playlists";

    /** The line under the Downloaded playlists row on the Data and storage page. */
    static String summary(Context c) {
        int count = KeptDownloads.all(c).size();
        if (count == 0) return "None";
        return KeptDownloads.enabled(c) ? String.valueOf(count) : Lang.t("Off");
    }

    static void page(Context c, SoundSettings.Host host, String parent) {
        host.open(TITLE, parent, () -> {
            LinearLayout content = host.content();
            Runnable redo = () -> TuneUi.again(host, () -> page(c, host, parent));
            boolean on = KeptDownloads.enabled(c);
            SoundSettings.switchRow(c, content, SoundIcons.DOWNLOAD, "Download new songs automatically",
                    "", on, (b, value) -> {
                        KeptDownloads.setEnabled(c, value);
                        b.post(redo);
                    });
            android.widget.Switch wifi = SoundSettings.switchRow(c, content, SoundIcons.WIFI, "Only on Wi-Fi",
                    "",
                    KeptDownloads.wifiOnly(c), (b, value) -> {
                        KeptDownloads.setWifiOnly(c, value);
                        b.post(redo);
                    });
            wifi.setEnabled(on);

            List<KeptList> lists = KeptDownloads.all(c);
            SoundSettings.group(c, content, "Kept downloaded");
            if (lists.isEmpty()) {
                SoundSettings.status(c, content, SoundIcons.DOWNLOAD, "Nothing kept yet", "Tap download on a playlist to keep it");
            } else {
                for (KeptList list : lists) listRow(c, content, list, redo);
                boolean busy = KeptDownloadSync.getSyncing();
                SoundSettings.navRow(c, SettingsKit.group(content), SoundIcons.RESET, "Sync now",
                        busy ? "Syncing…" : "", () -> {
                            if (KeptDownloadSync.getSyncing()) return;
                            if (!KeptDownloadSync.allowedNow(c)) {
                                AppNotice.show(c, Lang.t(KeptDownloads.wifiOnly(c) && KeptDownloads.enabled(c)
                                        ? "Connect to Wi-Fi to sync, or allow mobile data above"
                                        : KeptDownloads.enabled(c) ? "You're offline" : "Switch on automatic downloads first"), AppNoticeKind.WARNING);
                                return;
                            }
                            AppNotice.show(c, Lang.t("Looking for new songs…"));
                            KeptDownloadSync.syncNow(c, report -> {
                                report(c, report);
                                redo.run();
                            });
                            content.postDelayed(redo, 300L);
                        });
            }
            SoundSettings.hint(c, content, "Checked every six hours. Songs removed from a playlist stay on this phone.");
        });
    }

    /** One kept list: its cover, name and state, and a button that stops keeping it. */
    private static void listRow(Context c, LinearLayout parent, KeptList list, Runnable redo) {
        LinearLayout row = SoundSettings.baseRow(c, -1);
        int size = SoundSettings.dp(c, 48);
        LinearLayout.LayoutParams art = new LinearLayout.LayoutParams(size, size);
        art.rightMargin = SoundSettings.dp(c, 14);
        row.addView(cover(c, list, size), art);
        boolean liked = KeptDownloads.LIKED.equals(list.getKind());
        String name = liked ? Lang.t("Liked Songs") : list.getName().isEmpty() ? Lang.t("Playlist") : list.getName();
        row.addView(SoundSettings.labels(c, name, state(list), null), new LinearLayout.LayoutParams(0, -2, 1));
        ImageView remove = SoundSettings.icon(c, SoundIcons.CLOSE, SoundSettings.muted(), 20);
        remove.setScaleType(ImageView.ScaleType.CENTER);
        remove.setBackground(SettingsKit.pressRound(c));
        remove.setClickable(true);
        remove.setFocusable(true);
        Lang.describe(remove, Lang.t("Stop keeping {} downloaded").replace("{}", name));
        remove.setOnClickListener(v -> SoundSettings.confirm(c, Lang.t("Stop keeping {} downloaded?").replace("{}", name),
                Lang.t("New songs won't download on their own. Songs already saved stay on this phone."), "Stop", () -> {
                    KeptDownloads.decline(c, list.getKind(), list.getId());
                    redo.run();
                }));
        row.addView(remove, new LinearLayout.LayoutParams(SoundSettings.dp(c, 44), SoundSettings.dp(c, 44)));
        Lang.describe(row, name + ", " + state(list));
        SettingsKit.slot(parent).add(row, false);
    }

    /** "120 of 124 songs saved · checked 2 hours ago", or a note that no check has run. */
    static String state(KeptList list) {
        if (list.getLastSync() <= 0) return Lang.t("Waiting for the first check");
        StringBuilder text = new StringBuilder();
        if (list.getTotal() > 0 && list.getSaved() >= list.getTotal()) {
            text.append(list.getTotal() == 1 ? Lang.t("1 song, all saved") : Lang.t("{} songs, all saved").replace("{}", String.valueOf(list.getTotal())));
        } else {
            text.append(Lang.t("{} of {} songs saved").replaceFirst("\\{\\}", String.valueOf(list.getSaved()))
                    .replaceFirst("\\{\\}", String.valueOf(list.getTotal())));
        }
        long now = System.currentTimeMillis();
        text.append(" · ").append(Lang.t("checked")).append(' ').append(now - list.getLastSync() < DateUtils.MINUTE_IN_MILLIS
                ? Lang.t("just now")
                : DateUtils.getRelativeTimeSpanString(list.getLastSync(), now, DateUtils.MINUTE_IN_MILLIS));
        if (list.getLastError() != null) text.append(" · ").append(Lang.t(list.getLastError()));
        return text.toString();
    }

    private static View cover(Context c, KeptList list, int size) {
        FrameLayout frame = new FrameLayout(c);
        int radius = SoundSettings.dp(c, 8);
        frame.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        frame.setClipToOutline(true);
        GradientDrawable fill = new GradientDrawable();
        fill.setColor((SoundSettings.brand() & 0xffffff) | 0x40000000);
        frame.setBackground(fill);
        if (KeptDownloads.LIKED.equals(list.getKind()) || list.getCover().isEmpty()) {
            int kind = KeptDownloads.LIKED.equals(list.getKind()) ? SoundIcons.HEART : SoundIcons.PLAYLIST;
            ImageView mark = SoundSettings.icon(c, kind, SoundSettings.brand(), 24);
            mark.setScaleType(ImageView.ScaleType.CENTER);
            frame.addView(mark, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        } else {
            ImageView art = new ImageView(c);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            frame.addView(art, new FrameLayout.LayoutParams(-1, -1));
            PlaybackArtwork.image(art, list.getCover(), size);
        }
        return frame;
    }

    private static void report(Context c, KeptSyncReport report) {
        if (report.getAdded() > 0) {
            AppNotice.show(c, report.getAdded() == 1 ? Lang.t("Downloaded 1 new song")
                    : Lang.t("Downloaded {} new songs").replace("{}", String.valueOf(report.getAdded())), AppNoticeKind.SUCCESS);
        } else if (report.getFailed() > 0) {
            AppNotice.show(c, report.getFailed() == 1 ? Lang.t("1 song couldn't be downloaded")
                    : Lang.t("{} songs couldn't be downloaded").replace("{}", String.valueOf(report.getFailed())), AppNoticeKind.WARNING);
        } else if (report.getStopped()) {
            AppNotice.show(c, Lang.t("Stopped: the connection changed"), AppNoticeKind.WARNING);
        } else {
            AppNotice.show(c, Lang.t("Everything is already downloaded"), AppNoticeKind.SUCCESS);
        }
    }
}
