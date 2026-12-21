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
import android.net.Uri;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Framework component for app links. */
public final class AppLinks {
    private static long generation;
    private static android.content.Context app;
    private AppLinks() { }

    static void open(Activity entry, LinkPolicy link) {
        app = entry.getApplicationContext();
        long request = ++generation;
        entry.startActivity(new Intent().setClassName(entry, "com.music.spotui.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        entry.finish(); waitForMain(link, request, 0);
    }
    private static void waitForMain(LinkPolicy link, long request, int attempt) {
        FrameworkTasks.MAIN.postDelayed(() -> {
            if (request != generation) return;
            try {
                Activity owner = com.music.spotui.ui.AppWindow.activity();
                Object nav = com.music.spotui.ui.AppWindow.nav();
                if (owner == null || owner.isDestroyed() || owner.isFinishing() || nav == null || PlaybackReflect.call(nav, "getCurrentDestination") == null) {
                    if (attempt < 40) waitForMain(link, request, attempt + 1);
                    else FrameworkTasks.message(app, "Open Spowotify and sign in to open this Spotify link.");
                    return;
                }
                if (link.kind.equals("artist") || link.kind.equals("playlist") || link.kind.equals("show")) {
                    String route = route(link.kind + "Route", link.kind.equals("artist") ? "Artist" : link.id,
                            link.kind.equals("artist") ? link.id : link.kind.equals("show") ? "Podcast" : "Playlist");
                    navigate(nav, route); return;
                }
                FrameworkTasks.WORK.execute(() -> resolve(owner, nav, link, request));
            } catch (Exception error) {
                if (attempt < 40) waitForMain(link, request, attempt + 1);
                else FrameworkTasks.message(app, "Could not open this Spotify link.");
            }
        }, 200);
    }
    private static void resolve(Activity owner, Object nav, LinkPolicy link, long request) {
        try {
            // Tracks are read through the catalog's GraphQL endpoint first, because the REST
            // track endpoint often answers HTTP 429 to the web session. REST is the fallback.
            String[] gql = link.kind.equals("track") ? gqlTrack(link.id) : null;
            String name, artists, albumName, cover;
            int duration;
            boolean explicit;
            if (gql != null) {
                name = gql[0]; artists = gql[1]; albumName = gql[2]; cover = gql[3];
                duration = Integer.parseInt(gql[4]); explicit = "1".equals(gql[5]);
            } else {
                Object spotify = PlaybackReflect.owner("com.metrolist.spotify.Spotify");
                Object item = PlaybackArtistsData.suspend(spotify, link.kind + "-gIAlu-s", link.id);
                if (item == null) throw new IllegalStateException();
                name = text(item, "getName"); artists = artists(item);
                if (name.isEmpty()) throw new IllegalStateException();
                if (link.kind.equals("album")) {
                    String route = route("albumRoute", Uri.encode(name), artists);
                    FrameworkTasks.MAIN.post(() -> { if (request == generation && !owner.isDestroyed()) try { navigate(nav, route); } catch (Exception error) { failed(owner); } });
                    return;
                }
                Object album = PlaybackReflect.call(item, "getAlbum");
                albumName = text(album, "getName"); cover = PlaybackArtistsData.image(album);
                duration = ((Number) PlaybackReflect.call(item, "getDurationMs")).intValue();
                explicit = Boolean.TRUE.equals(PlaybackReflect.call(item, "getExplicit"));
            }
            String query = String.valueOf(PlaybackReflect.call(PlaybackReflect.owner("com.music.spotui.di.SongPlayer"), "buildSpotifyPlayQuery", link.id, name, artists));
            Object song = PlaybackReflect.stat("com.music.spotui.play.SearchOverlay", "songModel", ("track:" + link.id).hashCode() & Integer.MAX_VALUE,
                    name, albumName, artists, cover, query, link.id, explicit, duration);
            if (song == null) throw new IllegalStateException();
            FrameworkTasks.MAIN.post(() -> {
                if (request != generation || owner.isDestroyed()) return;
                try {
                    navigate(nav, "home");
                    PlaybackSetupUi.prompt(owner, name, artists + "\n" + albumName, "Play", () -> {
                        try {
                            Object player = PlaybackReflect.owner("com.music.spotui.di.SongPlayer");
                            Object state = PlaybackReflect.field(player.getClass(), "boundState");
                            PlaybackReflect.call(state, "updateQueue", java.util.Collections.singletonList(song), null);
                            PlaybackReflect.call(state, "updateSongState", cover, name, artists, true,
                                    ("track:" + link.id).hashCode() & Integer.MAX_VALUE, 0, albumName);
                            PlaybackReflect.call(player, "playSong", query, owner);
                        } catch (Exception error) { failed(owner); }
                    }, "Close", null).show();
                } catch (Exception error) { failed(owner); }
            });
        } catch (Exception error) { FrameworkTasks.MAIN.post(() -> { if (request == generation && !owner.isDestroyed()) failed(owner); }); }
    }
    /**
     * A track's name, artists, album name, cover, length in milliseconds and explicit flag ("1"
     * or "0") from the catalog's GraphQL track query, or null when it cannot be read.
     */
    private static String[] gqlTrack(String trackId) {
        try {
            org.json.JSONObject track = PlaybackGql.track(trackId);
            String name = track.optString("name", "");
            if (name.isEmpty()) return null;
            List<String> names = new ArrayList<>();
            for (String group : new String[]{"firstArtist", "otherArtists"}) {
                org.json.JSONObject holder = track.optJSONObject(group);
                org.json.JSONArray items = holder == null ? null : holder.optJSONArray("items");
                for (int i = 0; items != null && i < items.length(); i++) {
                    org.json.JSONObject artist = items.optJSONObject(i);
                    org.json.JSONObject profile = artist == null ? null : artist.optJSONObject("profile");
                    String artistName = profile == null ? "" : profile.optString("name", "");
                    if (!artistName.isEmpty() && !names.contains(artistName)) names.add(artistName);
                }
            }
            org.json.JSONObject album = track.optJSONObject("albumOfTrack");
            String albumName = album == null ? "" : album.optString("name", "");
            String cover = PlaybackGql.image(album == null ? null : album.optJSONObject("coverArt"), 640);
            org.json.JSONObject length = track.optJSONObject("duration");
            long duration = length == null ? 0L : length.optLong("totalMilliseconds", 0L);
            org.json.JSONObject rating = track.optJSONObject("contentRating");
            boolean explicit = rating != null && "EXPLICIT".equalsIgnoreCase(rating.optString("label", ""));
            return new String[]{name, String.join(", ", names), albumName, cover, String.valueOf(duration), explicit ? "1" : "0"};
        } catch (Exception error) {
            return null;
        }
    }
    private static String text(Object value, String method) { return PlaybackArtistsData.string(value, method); }
    private static String artists(Object value) throws Exception {
        Object all = PlaybackReflect.call(value, "getArtists"); List<String> names = new ArrayList<>();
        if (all instanceof List) for (Object artist : (List<?>) all) { String name = text(artist, "getName"); if (!name.isEmpty()) names.add(name); }
        return String.join(", ", names);
    }
    private static String route(String method, String first, String second) throws Exception {
        return String.valueOf(PlaybackReflect.stat("com.music.spotui.ui.navigation.RoutesKt", method, first, second));
    }
    private static void navigate(Object nav, String route) throws Exception {
        for (Method method : Class.forName("androidx.navigation.NavController").getDeclaredMethods()) {
            if (method.getName().equals("navigate$default") && method.getParameterCount() == 6 && method.getParameterTypes()[1] == String.class) {
                method.invoke(null, nav, route, null, null, 6, null); return;
            }
        }
        throw new NoSuchMethodException("navigate");
    }
    private static void failed(Activity owner) { FrameworkTasks.message(owner, "Could not open this Spotify item. Sign in to your library account and try again."); }
}
