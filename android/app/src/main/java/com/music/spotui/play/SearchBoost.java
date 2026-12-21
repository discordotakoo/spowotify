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

package com.music.spotui.play;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Framework component for search boost. */
public final class SearchBoost {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, Object[]> JOBS = new HashMap<String, Object[]>();
    private static Runnable pending;

    private SearchBoost() {
    }

    public static void start(final String query) {
        if (query == null || query.trim().length() == 0) {
            return;
        }
        synchronized (JOBS) {
            if (pending != null) {
                MAIN.removeCallbacks(pending);
            }
            pending = new Runnable() {
                public void run() {
                    launch(query);
                }
            };
            MAIN.postDelayed(pending, 30);
        }
    }

    private static void launch(final String query) {
        final Object[] job;
        synchronized (JOBS) {
            if (JOBS.containsKey(query)) {
                return;
            }
            if (JOBS.size() > 24) {
                JOBS.clear();
            }
            job = new Object[] {new CountDownLatch(1), null};
            JOBS.put(query, job);
        }
        Thread thread = new Thread(new Runnable() {
            public void run() {
                try {
                    Object spotify = Refl.staticField("com.metrolist.spotify.Spotify", "INSTANCE");
                    if (spotify != null) {
                        job[1] = Refl.suspendN(spotify, "searchPodcastsForHost", new Object[] {query, Integer.valueOf(12)}, 15000);
                    }
                } finally {
                    ((CountDownLatch) job[0]).countDown();
                }
            }
        }, "NbPlay-search");
        thread.setDaemon(true);
        thread.start();
    }

    public static Object[] take(String query, int limit) {
        if (query == null || limit != 12) {
            return null;
        }
        Object[] job;
        synchronized (JOBS) {
            job = JOBS.get(query);
        }
        if (job == null) {
            return null;
        }
        try {
            if (!((CountDownLatch) job[0]).await(15, TimeUnit.SECONDS)) {
                return null;
            }
        } catch (InterruptedException interrupted) {
            return null;
        }
        return new Object[] {job[1]};
    }

    /**
     * Prepares Search when the app opens: the search overlay, and the Browse all tiles and category
     * pages, which {@link com.music.spotui.data.api.BrowseTileImages#warm} refreshes on unmetered
     * networks only.
     */
    public static void warm(final Context context) {
        SearchOverlay.prepare();
        com.music.spotui.data.api.BrowseTileImages.warm(context);
    }
}
