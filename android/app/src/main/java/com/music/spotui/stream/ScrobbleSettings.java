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

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.music.spotui.scrobble.LastFmService;
import com.music.spotui.scrobble.ListenBrainzService;
import com.music.spotui.scrobble.Scrobbler;

/**
 * Settings > Account > Scrobbling: signing in to Last.fm and ListenBrainz, switching each one on
 * or off, now playing updates and the listens that are waiting to be sent. The page redraws
 * itself while it is shown when a sign-in finishes or the queue changes.
 */
final class ScrobbleSettings {
    private ScrobbleSettings() { }

    static final String TITLE = "Scrobbling";

    /** The line under the Scrobbling row on the Account page. */
    static String summary(Context c) {
        String lastFm = Scrobbler.lastFmUser(), brainz = Scrobbler.listenBrainzUser();
        if (lastFm.isEmpty() && brainz.isEmpty()) return "Send what you play to Last.fm or ListenBrainz";
        StringBuilder text = new StringBuilder();
        if (!lastFm.isEmpty()) text.append("Last.fm");
        if (!brainz.isEmpty()) text.append(text.length() > 0 ? " · " : "").append("ListenBrainz");
        int waiting = Scrobbler.pending(null);
        if (waiting > 0) text.append(" · ").append(waiting == 1 ? "1 waiting" : waiting + " waiting");
        return text.toString();
    }

    static void page(Context c, SoundSettings.Host host, String parent) {
        host.open(TITLE, parent, () -> {
            LinearLayout content = host.content();
            Runnable redo = () -> TuneUi.again(host, () -> page(c, host, parent));
            watchWhileShown(content, redo);
            SoundSettings.hero(c, content, SoundIcons.WAVE, "Scrobbling", "Keep a record of what you play on Last.fm or ListenBrainz, alongside your other players.");

            SoundSettings.group(c, content, "Last.fm");
            lastFm(c, content, redo);

            SoundSettings.group(c, content, "ListenBrainz");
            listenBrainz(c, content, redo);

            SoundSettings.group(c, content, "Sending");
            SoundSettings.switchRow(c, content, SoundIcons.PLAY, "Now playing", "Show the song on your profile while it plays", Scrobbler.nowPlayingEnabled(),
                    (b, value) -> Scrobbler.setNowPlayingEnabled(value));
            int waiting = Scrobbler.pending(null);
            SoundSettings.navRow(c, content, SoundIcons.UPLOAD, "Waiting to be sent",
                    waiting == 0 ? "Nothing waiting" : (waiting == 1 ? "1 listen" : waiting + " listens") + " · tap to send now", () -> {
                        if (Scrobbler.pending(null) == 0) return;
                        Scrobbler.sendNow();
                        SoundSettings.toast(c, "Sending now");
                    });
            SoundSettings.hint(c, content, "A song is sent once half of it, or four minutes, has played. Songs of 30 seconds or less are not sent. Listens made without a connection wait on this phone and are sent when the connection is back.");
        });
    }

    private static void lastFm(Context c, LinearLayout content, Runnable redo) {
        if (!Scrobbler.lastFmAvailable()) {
            SoundSettings.hint(c, content, "This build has no Last.fm application key, so Last.fm is not available. Builds made with a key in local.properties or a Gradle property show it here.");
            return;
        }
        String user = Scrobbler.lastFmUser();
        if (user.isEmpty()) {
            if (Scrobbler.getLastFmSignInPending()) {
                SoundSettings.navRow(c, content, SoundIcons.TIMER, "Waiting for last.fm", "Allow Spowotify in your browser, then come back. Tap to stop waiting.", () -> {
                    Scrobbler.cancelLastFmSignIn();
                    redo.run();
                });
            } else {
                SoundSettings.navRow(c, content, SoundIcons.PLUS, "Sign in to Last.fm", "Opens last.fm in your browser, where you allow Spowotify", () -> Scrobbler.signInToLastFm(c));
            }
            return;
        }
        boolean signedOut = Scrobbler.STATUS_SIGNED_OUT.equals(Scrobbler.status(LastFmService.LASTFM));
        SoundSettings.switchRow(c, content, SoundIcons.HEART, "Scrobble to Last.fm", detail(user, LastFmService.LASTFM),
                Scrobbler.enabled(LastFmService.LASTFM), (b, value) -> { Scrobbler.setEnabled(LastFmService.LASTFM, value); b.post(redo); });
        if (signedOut) {
            SoundSettings.navRow(c, content, SoundIcons.RESET, "Sign in again", "Last.fm no longer accepts this sign-in. Waiting listens are kept.", () -> Scrobbler.signInToLastFm(c));
        }
        SoundSettings.navRow(c, content, SoundIcons.CLOSE, "Sign out of Last.fm", "Listens that were not sent yet are removed", () ->
                SoundSettings.confirm(c, "Sign out of Last.fm?", "Spowotify stops sending your listens to Last.fm, and listens that were not sent yet are removed.", "Sign out", () -> {
                    Scrobbler.signOutOfLastFm();
                    redo.run();
                }));
    }

    private static void listenBrainz(Context c, LinearLayout content, Runnable redo) {
        String user = Scrobbler.listenBrainzUser();
        if (user.isEmpty()) {
            SoundSettings.navRow(c, content, SoundIcons.PLUS, "Add your ListenBrainz token", "Copy it from your settings on listenbrainz.org", () -> askToken(c));
            SoundSettings.navRow(c, content, SoundIcons.SEARCH, "Find your token", "listenbrainz.org/settings", () -> {
                try {
                    c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://listenbrainz.org/settings/")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception e) {
                    SoundSettings.toast(c, "No browser is available");
                }
            });
            return;
        }
        boolean signedOut = Scrobbler.STATUS_SIGNED_OUT.equals(Scrobbler.status(ListenBrainzService.LISTENBRAINZ));
        SoundSettings.switchRow(c, content, SoundIcons.STAR, "Submit to ListenBrainz", detail(user, ListenBrainzService.LISTENBRAINZ),
                Scrobbler.enabled(ListenBrainzService.LISTENBRAINZ), (b, value) -> { Scrobbler.setEnabled(ListenBrainzService.LISTENBRAINZ, value); b.post(redo); });
        if (signedOut) {
            SoundSettings.navRow(c, content, SoundIcons.RESET, "Add a new token", "ListenBrainz no longer accepts the saved token. Waiting listens are kept.", () -> askToken(c));
        }
        SoundSettings.navRow(c, content, SoundIcons.CLOSE, "Remove ListenBrainz token", "Listens that were not sent yet are removed", () ->
                SoundSettings.confirm(c, "Remove ListenBrainz token?", "Spowotify stops sending your listens to ListenBrainz, and listens that were not sent yet are removed.", "Remove", () -> {
                    Scrobbler.disconnectListenBrainz();
                    redo.run();
                }));
    }

    /** "Signed in as name", followed by the last send or the last problem. */
    private static String detail(String user, String service) {
        StringBuilder text = new StringBuilder(Lang.t("Signed in as") + " " + user);
        String status = Scrobbler.status(service);
        long sent = Scrobbler.lastSent(service);
        int waiting = Scrobbler.pending(service);
        if (Scrobbler.STATUS_SIGNED_OUT.equals(status)) {
            text.append(" · ").append(Lang.t("needs a new sign-in"));
        } else if (!status.isEmpty() && waiting > 0) {
            text.append(" · ").append(Lang.t(status));
        } else if (sent > 0) {
            text.append(" · ").append(Lang.t("last sent")).append(" ")
                    .append(DateUtils.getRelativeTimeSpanString(sent, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS));
        }
        return text.toString();
    }

    private static void askToken(Context c) {
        EditText field = new EditText(c);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        field.setHint(Lang.t("User token"));
        FrameLayout box = new FrameLayout(c);
        int pad = SoundSettings.dp(c, 20);
        box.setPadding(pad, SoundSettings.dp(c, 8), pad, 0);
        box.addView(field);
        AlertDialog.Builder builder = Lang.message(Lang.title(new AlertDialog.Builder(c), "ListenBrainz token"),
                "Paste the user token from listenbrainz.org/settings. Spowotify keeps it encrypted on this phone.");
        builder.setView(box);
        Lang.positive(Lang.negative(builder, "Cancel", null), "Connect", (d, w) -> {
            String token = field.getText().toString().trim();
            if (!token.isEmpty()) Scrobbler.connectListenBrainz(token);
        }).show();
    }

    /** Redraws the page when the scrobbler reports a change, for as long as the page is shown. */
    private static void watchWhileShown(LinearLayout content, Runnable redo) {
        View marker = new View(content.getContext());
        content.addView(marker, new LinearLayout.LayoutParams(0, 0));
        Scrobbler.Watcher watcher = () -> { if (marker.isAttachedToWindow()) redo.run(); };
        marker.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) { Scrobbler.watch(watcher); }
            public void onViewDetachedFromWindow(View v) { Scrobbler.unwatch(watcher); }
        });
    }
}
