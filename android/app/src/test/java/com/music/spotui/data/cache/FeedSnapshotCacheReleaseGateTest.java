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

package com.music.spotui.data.cache;

import static com.music.spotui.data.cache.FeedSnapshotCacheTest.accountDir;
import static com.music.spotui.data.cache.FeedSnapshotCacheTest.songs;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.music.spotui.data.entity.AlbumsModel;
import com.music.spotui.data.entity.HomeFeedModel;
import com.music.spotui.data.entity.HomeItem;
import com.music.spotui.data.entity.HomeSection;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Release checks for the offline catalog: a rebuilt index never reads another account's part,
 * read errors at start-up leave everything in place, a partial list is never stored as fresh,
 * and damaged files set aside stay within their budget.
 */
public class FeedSnapshotCacheReleaseGateTest {
    private static final String ACCOUNT = "account-a";
    private static final String OTHER = "account-b";

    @Rule public TemporaryFolder folder = new TemporaryFolder();

    /** A catalog with Home, Liked Songs, two playlists, a header and fresh refresh times. */
    private static FeedSnapshotCache filled(File dir) {
        FeedSnapshotCache cache = new FeedSnapshotCache(dir);
        assertTrue(cache.saveLikedSongs(ACCOUNT, songs(0, 20, false)));
        assertTrue(cache.savePlaylistSongs(ACCOUNT, "pl1", songs(1_000, 30, true)));
        assertTrue(cache.savePlaylistSongs(ACCOUNT, "pl2", songs(2_000, 10, true)));
        cache.savePlaylist(ACCOUNT, "pl1", album(1, "First"));
        cache.saveHome(ACCOUNT, home("Newer home"));
        cache.saveLikedSongsMeta(ACCOUNT, 42L, "sig-liked");
        cache.savePlaylistMeta(ACCOUNT, "pl1", 77L, "sig-pl1", true);
        cache.savePlaylistMeta(ACCOUNT, "pl2", 88L, "sig-pl2", true);
        assertNull(cache.getLastSaveError());
        return cache;
    }

    @Test
    public void rebuiltIndexIgnoresAndKeepsAPartOfAnotherAccount() throws IOException {
        File dir = folder.newFolder("catalog");
        filled(dir);
        File otherDir = folder.newFolder("other");
        FeedSnapshotCache other = new FeedSnapshotCache(otherDir);
        assertTrue(other.savePlaylistSongs(OTHER, "plB", songs(8_000, 6, true)));
        File otherPlaylist = new File(accountDir(dir, ACCOUNT), "parts/" + playlistPartName("plB"));
        Files.copy(new File(accountDir(otherDir, OTHER), "parts/" + playlistPartName("plB")).toPath(), otherPlaylist.toPath());
        assertTrue(new File(accountDir(dir, ACCOUNT), "index.json").delete());

        FeedSnapshotCache reopened = new FeedSnapshotCache(dir);
        assertEquals(songs(0, 20, false), reopened.likedSongs(ACCOUNT));
        assertNull("a part written for another account is never read as this account's",
                reopened.playlistSongs(ACCOUNT, "plB"));
        assertTrue(otherPlaylist.isFile());
    }

    // ------------------------------------------------------------------------------------
    // Read errors at start-up
    // ------------------------------------------------------------------------------------

    @Test
    public void unreadableIndexKeepsEverythingUntilItCanBeReadAgain() throws IOException {
        File dir = folder.getRoot();
        filled(dir);
        File index = new File(accountDir(dir, ACCOUNT), "index.json");
        byte[] saved = Files.readAllBytes(index.toPath());
        List<String> partsBefore = names(new File(accountDir(dir, ACCOUNT), "parts"));
        // The index exists but cannot be read now.
        block(index);

        FeedSnapshotCache blocked = new FeedSnapshotCache(dir);
        assertFalse("nothing is saved while the index cannot be read",
                blocked.savePlaylistSongs(ACCOUNT, "pl1", songs(5_000, 3, true)));
        blocked.saveHome(ACCOUNT, home("Not saved"));
        assertEquals(partsBefore, names(new File(accountDir(dir, ACCOUNT), "parts")));
        assertFalse(new File(accountDir(dir, ACCOUNT), "index.json.corrupt").exists());

        deleteTree(index);
        Files.write(index.toPath(), saved);
        FeedSnapshotCache reopened = new FeedSnapshotCache(dir);
        assertEquals(songs(1_000, 30, true), reopened.playlistSongs(ACCOUNT, "pl1"));
        assertEquals(home("Newer home"), reopened.home(ACCOUNT));
        assertEquals(77L, reopened.playlistFullyRefreshedAtMs(ACCOUNT, "pl1"));
        assertEquals(42L, reopened.likedSongsUpdatedAtMs(ACCOUNT));
    }

    // ------------------------------------------------------------------------------------
    // A partial list is never stored as fresh
    // ------------------------------------------------------------------------------------

    @Test
    public void partialListWrittenBeforeAStopStaysStaleAfterARestart() {
        File dir = folder.getRoot();
        FeedSnapshotCache cache = filled(dir);
        // The partial list is written, and the app stops before anything else happens.
        assertTrue(cache.savePartialPlaylistSongs(ACCOUNT, "pl5", songs(5_000, 10, true)));

        FeedSnapshotCache reopened = new FeedSnapshotCache(dir);
        assertEquals(songs(5_000, 10, true), reopened.playlistSongs(ACCOUNT, "pl5"));
        assertEquals(0L, reopened.playlistFullyRefreshedAtMs(ACCOUNT, "pl5"));
        assertEquals(0L, reopened.playlistUpdatedAtMs(ACCOUNT, "pl5"));
        // A later metadata save that reports a full refresh does not make the partial list fresh.
        reopened.savePlaylistMeta(ACCOUNT, "pl5", 500L, "sig-new", true);
        assertEquals(0L, new FeedSnapshotCache(dir).playlistFullyRefreshedAtMs(ACCOUNT, "pl5"));
        // A shorter partial list after the restart does not replace the stored one either.
        assertFalse(reopened.savePartialPlaylistSongs(ACCOUNT, "pl5", songs(5_000, 4, true)));
        assertEquals(songs(5_000, 10, true), new FeedSnapshotCache(dir).playlistSongs(ACCOUNT, "pl5"));
    }

    @Test
    public void partialLikedSongsStayStaleUntilTheCompleteListIsSaved() {
        File dir = folder.getRoot();
        FeedSnapshotCache cache = new FeedSnapshotCache(dir);
        assertTrue(cache.savePartialLikedSongs(ACCOUNT, songs(0, 7, false)));
        cache.saveLikedSongsMeta(ACCOUNT, 900L, "sig-partial");
        assertEquals(0L, new FeedSnapshotCache(dir).likedSongsUpdatedAtMs(ACCOUNT));
        assertTrue(cache.saveLikedSongs(ACCOUNT, songs(0, 25, false)));
        cache.saveLikedSongsMeta(ACCOUNT, 901L, "sig-full");
        assertEquals(901L, new FeedSnapshotCache(dir).likedSongsUpdatedAtMs(ACCOUNT));
    }

    // ------------------------------------------------------------------------------------
    // Damaged files set aside
    // ------------------------------------------------------------------------------------

    @Test
    public void damagedPartsSetAsideStayWithinTheirBudget() throws IOException {
        File dir = folder.getRoot();
        filled(dir);
        File parts = new File(accountDir(dir, ACCOUNT), "parts");
        for (int i = 0; i < 7; i++) {
            Files.write(new File(parts, playlistPartName("broken" + i)).toPath(),
                    ("{\"format\":4,\"acc" + i).getBytes(StandardCharsets.UTF_8));
        }
        assertTrue(new File(accountDir(dir, ACCOUNT), "index.json").delete());

        FeedSnapshotCache reopened = new FeedSnapshotCache(dir);
        assertEquals(songs(1_000, 30, true), reopened.playlistSongs(ACCOUNT, "pl1"));
        int corrupt = 0;
        for (File file : listed(parts)) if (file.getName().endsWith(".corrupt")) corrupt++;
        assertTrue("damaged files kept: " + corrupt, corrupt > 0 && corrupt <= 4);
    }

    // ------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------

    /** Replaces [file] with a non-empty folder, so it exists but cannot be read or replaced. */
    private static void block(File file) throws IOException {
        if (file.isFile()) assertTrue(file.delete());
        assertTrue(file.mkdirs());
        Files.write(new File(file, "blocker").toPath(), new byte[]{1});
    }

    private static List<String> names(File dir) {
        String[] names = dir.list();
        assertNotNull(names);
        java.util.Arrays.sort(names);
        return List.of(names);
    }

    private static File[] listed(File dir) {
        File[] files = dir.listFiles();
        assertNotNull(files);
        return files;
    }

    /** The part name the catalog uses for [playlistId]. */
    static String playlistPartName(String playlistId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(playlistId.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder("s-");
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.append(".json").toString();
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    private static HomeFeedModel home(String greeting) {
        return new HomeFeedModel(greeting, List.of(new HomeSection("Made for you",
                List.of(new HomeItem.Playlist("Mix", "https://img/1", "Daily", "pl1")))));
    }

    private static AlbumsModel album(int id, String name) {
        return new AlbumsModel(id, "Artist", "https://img/" + id, name, "", "playlist", "", 10, false, "");
    }

    private static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        file.delete();
    }
}
