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

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Opens Spotify item links (open.spotify.com) in the app. */
public final class LinkActivity extends Activity {
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Opening the app from Recents replays the intent that first started its task. When that
        // was a link, the link was already handled then, so only the app is opened now.
        if ((getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0 || isRelaunchAfterUpdate()) {
            startActivity(new Intent().setClassName(this, "com.music.spotui.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            finish();
            return;
        }
        LinkPolicy link = Intent.ACTION_VIEW.equals(getIntent().getAction()) ? LinkPolicy.parse(getIntent().getDataString()) : null;
        if (link == null) { FrameworkTasks.message(this, "This link is not supported by Spowotify."); finish(); return; }
        remember();
        AppLinks.open(this, link);
    }

    /**
     * True when the system interface starts the link that this task already opened. Android 17
     * restarts the task of an app that was on screen during an update with the task's first
     * intent, and that start carries no Recents flag.
     */
    private boolean isRelaunchAfterUpdate() {
        android.net.Uri referrer = getReferrer();
        if (referrer == null || !SYSTEM_UI.equals(referrer.getHost())) return false;
        android.content.SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String data = getIntent().getDataString();
        return data != null && prefs.getInt("task", -1) == getTaskId() && data.equals(prefs.getString("link", null));
    }

    /** Records the link this task opened, for {@link #isRelaunchAfterUpdate()}. */
    private void remember() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putInt("task", getTaskId())
                .putString("link", getIntent().getDataString())
                .apply();
    }

    private static final String PREFS = "spowotify_links";
    private static final String SYSTEM_UI = "com.android.systemui";
}
