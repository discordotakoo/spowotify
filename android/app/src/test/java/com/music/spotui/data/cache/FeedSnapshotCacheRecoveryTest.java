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

import com.music.spotui.data.entity.AccountModel;
import com.music.spotui.data.entity.AlbumsModel;
import com.music.spotui.data.entity.HomeFeedModel;
import com.music.spotui.data.entity.HomeItem;
import com.music.spotui.data.entity.HomeSection;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Checks that the offline catalog keeps its lists when the layout on disk is not what the
 * current build wrote: an older build's single file that cannot be read or names another
 * account, a missing or damaged index, saves for an account that is no longer signed in, and
 * list writes that fail or stop part-way.
 */
public class FeedSnapshotCacheRecoveryTest {
    private static final String ACCOUNT = "account-a";
    private static final String OTHER = "account-b";

    @Rule public TemporaryFolder folder = new TemporaryFolder();

    /** A catalog with Home, Liked Songs, two playlists, a header and fresh refresh times. */
    private FeedSnapshotCache filled(File dir) {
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

    /** Dates every stored part of [account] back, so a file written now counts as newer. */
    private static void ageParts(File dir, String account) {
        File parts = new File(accountDir(dir, account), "parts");
        long then = System.currentTimeMillis() - 120_000L;
        for (String name : names(parts)) assertTrue(new File(parts, name).setLastModified(then));
    }

    // ------------------------------------------------------------------------------------
    // An older build installed in between
    // ------------------------------------------------------------------------------------

    @Test
    public void unreadableNewerOldFileKeepsTheIndex() throws IOException {
        File dir = folder.getRoot();
        filled(dir);
        ageParts(dir, ACCOUNT);
        Files.write(new File(dir, "feeds.json").toPath(), "{\"format\":3,\"acc".getBytes(StandardCharsets.UTF_8));

        FeedSnapshotCache reopened = new FeedSnapshotCache(dir);
        assertEquals(songs(0, 20, false), reopened.likedSongs(ACCOUNT));
        assertEquals(songs(1_000, 30, true), reopened.playlistSongs(ACCOUNT, "pl1"));
        assertEquals(77L, reopened.playlistFullyRefreshedAtMs(ACCOUNT, "pl1"));
        assertTrue("a damaged file is left as it is", new File(dir, "feeds.json").isFile());
    }

    @Test
    public void oldFileOfAnotherAccountGetsItsOwnFolderWhoeverIsSignedIn() {
        File dir = folder.getRoot();
        filled(dir);
        new FeedSnapshotCacheV3(dir).saveLikedSongs(OTHER, songs(9_000, 4, false));
        File legacy = new File(dir, "feeds.json");

        // Nobody is signed in: the file is still added, to the folder of the account it names.
        AtomicReference<String> signedIn = new AtomicReference<>("");
        FeedSnapshotCache signedOut = new FeedSnapshotCache(dir, signedIn::get);
        assertTrue(legacy.isFile());
        assertTrue(accountDir(dir, OTHER).isDirectory());
        assertEquals(songs(1_000, 30, true), signedOut.playlistSongs(ACCOUNT, "pl1"));

        // Either account signing in finds its own lists; neither replaces the other's.
        signedIn.set(ACCOUNT);
        FeedSnapshotCache first = new FeedSnapshotCache(dir, signedIn::get);
        assertEquals(songs(0, 20, false), first.likedSongs(ACCOUNT));
        assertEquals(songs(1_000, 30, true), first.playlistSongs(ACCOUNT, "pl1"));
        signedIn.set(OTHER);
        FeedSnapshotCache reopened = new FeedSnapshotCache(dir, signedIn::get);
        assertEquals(songs(9_000, 4, false), reopened.likedSongs(OTHER));
        assertNull(reopened.playlistSongs(OTHER, "pl1"));
        assertEquals(songs(1_000, 30, true), reopened.playlistSongs(ACCOUNT, "pl1"));
        assertTrue(legacy.isFile());
    }

    @Test
    public void oldFileThatCannotBeReadNowIsKeptForTheNextStart() throws IOException {
        File dir = folder.getRoot();
        filled(dir);
        File legacy = new File(dir, "feeds.json");
        block(legacy);

        FeedSnapshotCache reopened = new FeedSnapshotCache(dir, () -> ACCOUNT);
        assertEquals(songs(0, 20, false), reopened.likedSongs(ACCOUNT));
        assertTrue("the older build's file is left in place", new File(legacy, "blocker").isFile());
        // The read error concerns only that file, so the layout stays writable.
        assertTrue(reopened.saveLikedSongs(ACCOUNT, songs(0, 21, false)));
    }

    // ------------------------------------------------------------------------------------
    // Nothing of the signed-out account is removed at start-up
    // ------------------------------------------------------------------------------------

    @Test
    public void signedOutStartWithADamagedIndexKeepsThePartsAndTheOldFile() throws IOException {
        File dir = folder.getRoot();
        filled(dir);
        new FeedSnapshotCacheV3(dir).savePlaylistSongs(ACCOUNT, "pl9", songs(7_000, 9, true));
        File legacy = new File(dir, "feeds.json");
        File parts = new File(accountDir(dir, ACCOUNT), "parts");
        Files.write(new File(accountDir(dir, ACCOUNT), "index.json").toPath(), "{\"format\":4,\"acc".getBytes(StandardCharsets.UTF_8));
        java.util.Set<String> partsBefore = new java.util.TreeSet<>(List.of(names(parts)));

        AtomicReference<String> signedIn = new AtomicReference<>("");
        new FeedSnapshotCache(dir, signedIn::get);
        assertTrue("the older build's file is kept", legacy.isFile());
        assertTrue("every part is kept", new java.util.TreeSet<>(List.of(names(parts))).containsAll(partsBefore));

        // The account signs in again and finds its stored lists. The older build's file is not
        // merged into the existing folder.
        signedIn.set(ACCOUNT);
        FeedSnapshotCache reopened = new FeedSnapshotCache(dir, signedIn::get);
        assertEquals(songs(0, 20, false), reopened.likedSongs(ACCOUNT));
        assertEquals(songs(1_000, 30, true), reopened.playlistSongs(ACCOUNT, "pl1"));
        assertNull(reopened.playlistSongs(ACCOUNT, "pl9"));
        assertTrue(legacy.isFile());
    }

    // ------------------------------------------------------------------------------------
    // Read errors
    // ------------------------------------------------------------------------------------

    @Test
    public void readOnlyCatalogIsReadAgainOnceTheRetryTimePassed() throws IOException {
        File dir = folder.getRoot();
        filled(dir);
        File index = new File(accountDir(dir, ACCOUNT), "index.json");
        byte[] stored = Files.readAllBytes(index.toPath());
        block(index);
        long retry = FeedSnapshotCache.readOnlyRetryMs;
        try {
            FeedSnapshotCache cache = new FeedSnapshotCache(dir);
            assertNull(cache.likedSongs(ACCOUNT));
            assertFalse("saves wait while the catalog cannot be read", cache.saveLikedSongs(ACCOUNT, songs(0, 21, false)));

            // The storage error passes; the same instance reads the catalog again.
            deleteTree(index);
            Files.write(index.toPath(), stored);
            FeedSnapshotCache.readOnlyRetryMs = 0L;
            assertEquals(songs(0, 20, false), cache.likedSongs(ACCOUNT));
            assertEquals(77L, cache.playlistFullyRefreshedAtMs(ACCOUNT, "pl1"));
            assertTrue(cache.saveLikedSongs(ACCOUNT, songs(0, 21, false)));
        } finally {
            FeedSnapshotCache.readOnlyRetryMs = retry;
        }
    }

    // ------------------------------------------------------------------------------------
    // A missing or damaged index
    // ------------------------------------------------------------------------------------

    @Test
    public void missingIndexIsRebuiltFromThePartsAndMarkedStale() {
        File dir = folder.getRoot();
        filled(dir);
        assertTrue(new File(accountDir(dir, ACCOUNT), "index.json").delete());

        FeedSnapshotCache reopened = new FeedSnapshotCache(dir);
        assertEquals(songs(0, 20, false), reopened.likedSongs(ACCOUNT));
        assertEquals(songs(1_000, 30, true), reopened.playlistSongs(ACCOUNT, "pl1"));
        assertEquals(songs(2_000, 10, true), reopened.playlistSongs(ACCOUNT, "pl2"));
        assertEquals(album(1, "First"), reopened.playlist(ACCOUNT, "pl1"));
        assertEquals(home("Newer home"), reopened.home(ACCOUNT));
        // The refresh times were in the lost index, so every list is checked again.
        assertEquals(0L, reopened.likedSongsUpdatedAtMs(ACCOUNT));
        assertEquals(0L, reopened.playlistUpdatedAtMs(ACCOUNT, "pl1"));
        assertEquals(0L, reopened.playlistFullyRefreshedAtMs(ACCOUNT, "pl1"));
        assertTrue(new File(accountDir(dir, ACCOUNT), "index.json").isFile());
        // Saving works again and survives another start.
        reopened.savePlaylistMeta(ACCOUNT, "pl1", 99L, "sig", true);
        assertEquals(99L, new FeedSnapshotCache(dir).playlistFullyRefreshedAtMs(ACCOUNT, "pl1"));
    }

    @Test
    public void truncatedIndexIsSetAsideAndRebuilt() throws IOException {
        File dir = folder.getRoot();
        filled(dir);
        Files.write(new File(accountDir(dir, ACCOUNT), "index.json").toPath(), "{\"format\":4,\"accountKey\":\"acc".getBytes(StandardCharsets.UTF_8));

        FeedSnapshotCache reopened = new FeedSnapshotCache(dir);
        assertEquals(songs(0, 20, false), reopened.likedSongs(ACCOUNT));
        assertEquals(songs(2_000, 10, true), reopened.playlistSongs(ACCOUNT, "pl2"));
        assertEquals(0L, reopened.playlistFullyRefreshedAtMs(ACCOUNT, "pl2"));
        assertTrue(new File(accountDir(dir, ACCOUNT), "index.json.corrupt").isFile());
    }

    @Test
    public void rebuiltIndexKeepsIntactPartsWhenOneIsDamaged() throws IOException {
        File dir = folder.getRoot();
        filled(dir);
        assertTrue(new File(accountDir(dir, ACCOUNT), "index.json").delete());
        Files.write(new File(accountDir(dir, ACCOUNT), "parts/c-likedSongs.json").toPath(), "{\"format\":4,\"acc".getBytes(StandardCharsets.UTF_8));

        FeedSnapshotCache reopened = new FeedSnapshotCache(dir);
        assertNull(reopened.likedSongs(ACCOUNT));
        assertEquals(songs(1_000, 30, true), reopened.playlistSongs(ACCOUNT, "pl1"));
        assertTrue(new File(accountDir(dir, ACCOUNT), "parts/c-likedSongs.json.corrupt").isFile());
    }

    // ------------------------------------------------------------------------------------
    // Account switches
    // ------------------------------------------------------------------------------------

    @Test
    public void lateSaveForAPreviousAccountIsRefused() {
        File dir = folder.getRoot();
        AtomicReference<String> signedIn = new AtomicReference<>(ACCOUNT);
        FeedSnapshotCache cache = new FeedSnapshotCache(dir, signedIn::get);
        assertTrue(cache.saveLikedSongs(ACCOUNT, songs(0, 5, false)));

        // Another account signs in while a playlist of the first one is still loading.
        signedIn.set(OTHER);
        assertTrue(cache.saveLikedSongs(OTHER, songs(100, 3, false)));
        assertFalse("a page of the previous account's playlist is not saved",
                cache.savePlaylistSongs(ACCOUNT, "pl1", songs(1_000, 30, true)));
        assertFalse(cache.savePartialPlaylistSongs(ACCOUNT, "pl1", songs(1_000, 10, true)));
        cache.savePlaylistMeta(ACCOUNT, "pl1", 77L, "sig", true);
        cache.saveHome(ACCOUNT, home("Previous account"));

        FeedSnapshotCache reopened = new FeedSnapshotCache(dir, signedIn::get);
        assertEquals("the current account's catalog is untouched", songs(100, 3, false), reopened.likedSongs(OTHER));
        assertEquals("the previous account's folder is kept as it was", songs(0, 5, false), reopened.likedSongs(ACCOUNT));
        assertNull(reopened.playlistSongs(ACCOUNT, "pl1"));
        assertNull(reopened.playlistSongs(OTHER, "pl1"));
        assertNull(reopened.home(OTHER));
        assertEquals(0L, reopened.playlistUpdatedAtMs(OTHER, "pl1"));
    }

    @Test
    public void lateSaveBeforeTheNewAccountSavedKeepsThePreviousCatalog() {
        File dir = folder.getRoot();
        AtomicReference<String> signedIn = new AtomicReference<>(ACCOUNT);
        FeedSnapshotCache cache = new FeedSnapshotCache(dir, signedIn::get);
        assertTrue(cache.saveLikedSongs(ACCOUNT, songs(0, 5, false)));
        // Signed out: nothing may be saved, and a late response must not empty the catalog.
        signedIn.set("");
        assertFalse(cache.saveLikedSongs(ACCOUNT, songs(0, 2, false)));
        signedIn.set(ACCOUNT);
        assertEquals(songs(0, 5, false), new FeedSnapshotCache(dir, signedIn::get).likedSongs(ACCOUNT));
    }

    // ------------------------------------------------------------------------------------
    // Freshness follows the list writes
    // ------------------------------------------------------------------------------------

    @Test
    public void failedListWriteKeepsTheListStaleForALaterMetadataWrite() throws IOException {
        File dir = folder.getRoot();
        FeedSnapshotCache cache = filled(dir);
        File part = onlyPlaylistPart(dir, cache);
        // The part's path is taken by a non-empty folder, so the next write of the list fails.
        assertTrue(part.delete());
        assertTrue(part.mkdirs());
        Files.write(new File(part, "blocker").toPath(), new byte[]{1});

        assertFalse(cache.savePlaylistSongs(ACCOUNT, "solo", songs(3_000, 40, true)));
        cache.savePlaylistMeta(ACCOUNT, "solo", 500L, "sig-new", true);
        assertEquals(0L, cache.playlistUpdatedAtMs(ACCOUNT, "solo"));
        assertEquals(0L, cache.playlistFullyRefreshedAtMs(ACCOUNT, "solo"));
        FeedSnapshotCache reopened = new FeedSnapshotCache(dir);
        assertEquals(0L, reopened.playlistFullyRefreshedAtMs(ACCOUNT, "solo"));
        assertEquals(77L, reopened.playlistFullyRefreshedAtMs(ACCOUNT, "pl1"));

        // Once a write succeeds, the next metadata write counts again.
        deleteTree(part);
        assertTrue(cache.savePlaylistSongs(ACCOUNT, "solo", songs(3_000, 40, true)));
        cache.savePlaylistMeta(ACCOUNT, "solo", 600L, "sig-new", true);
        assertEquals(600L, new FeedSnapshotCache(dir).playlistFullyRefreshedAtMs(ACCOUNT, "solo"));
    }

    @Test
    public void failedLikedSongsWriteKeepsLikedSongsStale() throws IOException {
        File dir = folder.getRoot();
        FeedSnapshotCache cache = filled(dir);
        File part = new File(accountDir(dir, ACCOUNT), "parts/c-likedSongs.json");
        assertTrue(part.delete());
        assertTrue(part.mkdirs());
        Files.write(new File(part, "blocker").toPath(), new byte[]{1});

        assertFalse(cache.saveLikedSongs(ACCOUNT, songs(0, 25, false)));
        cache.saveLikedSongsMeta(ACCOUNT, 900L, "sig-new");
        assertEquals(0L, cache.likedSongsUpdatedAtMs(ACCOUNT));
        assertEquals(0L, new FeedSnapshotCache(dir).likedSongsUpdatedAtMs(ACCOUNT));
    }

    @Test
    public void partialListIsStoredAsStale() {
        File dir = folder.getRoot();
        FeedSnapshotCache cache = filled(dir);
        assertTrue(cache.savePartialPlaylistSongs(ACCOUNT, "pl5", songs(5_000, 10, true)));
        cache.savePlaylistMeta(ACCOUNT, "pl5", 99L, "sig", true);
        assertEquals(songs(5_000, 10, true), cache.playlistSongs(ACCOUNT, "pl5"));
        assertEquals(0L, cache.playlistUpdatedAtMs(ACCOUNT, "pl5"));
        assertEquals(0L, cache.playlistFullyRefreshedAtMs(ACCOUNT, "pl5"));
        assertEquals(0L, new FeedSnapshotCache(dir).playlistFullyRefreshedAtMs(ACCOUNT, "pl5"));

        // A longer page of the same load extends it; a shorter one does not replace it.
        assertTrue(cache.savePartialPlaylistSongs(ACCOUNT, "pl5", songs(5_000, 20, true)));
        assertFalse(cache.savePartialPlaylistSongs(ACCOUNT, "pl5", songs(5_000, 5, true)));
        assertEquals(songs(5_000, 20, true), new FeedSnapshotCache(dir).playlistSongs(ACCOUNT, "pl5"));

        // The complete list and its time make it fresh again.
        assertTrue(cache.savePlaylistSongs(ACCOUNT, "pl5", songs(5_000, 30, true)));
        cache.savePlaylistMeta(ACCOUNT, "pl5", 123L, "sig", true);
        assertEquals(123L, new FeedSnapshotCache(dir).playlistFullyRefreshedAtMs(ACCOUNT, "pl5"));
    }

    @Test
    public void partialListNeverReplacesACompleteList() {
        File dir = folder.getRoot();
        FeedSnapshotCache cache = filled(dir);
        assertFalse("the first page of another load keeps the complete list",
                cache.savePartialPlaylistSongs(ACCOUNT, "pl1", songs(1_000, 10, true)));
        assertFalse(cache.savePartialLikedSongs(ACCOUNT, songs(0, 7, false)));
        FeedSnapshotCache reopened = new FeedSnapshotCache(dir);
        assertEquals(songs(1_000, 30, true), reopened.playlistSongs(ACCOUNT, "pl1"));
        assertEquals(77L, reopened.playlistFullyRefreshedAtMs(ACCOUNT, "pl1"));
        assertEquals(songs(0, 20, false), reopened.likedSongs(ACCOUNT));
        assertEquals(42L, reopened.likedSongsUpdatedAtMs(ACCOUNT));
    }

    @Test
    public void completedListIsKeptWhenAnOlderIndexStillCallsItPartial() throws IOException {
        // A 50-row checkpoint is followed by the complete 400-row list, and the index written
        // before the completion is put back, as when the process stopped before the incomplete
        // mark was cleared. The list file itself says it is complete, so another 50-row
        // checkpoint does not replace it.
        File dir = folder.getRoot();
        FeedSnapshotCache cache = new FeedSnapshotCache(dir);
        assertTrue(cache.savePartialLikedSongs(ACCOUNT, songs(0, 50, false)));
        File index = new File(accountDir(dir, ACCOUNT), "index.json");
        byte[] checkpointIndex = Files.readAllBytes(index.toPath());
        assertTrue(cache.saveLikedSongs(ACCOUNT, songs(0, 400, false)));
        Files.write(index.toPath(), checkpointIndex);

        FeedSnapshotCache reopened = new FeedSnapshotCache(dir);
        assertFalse(reopened.savePartialLikedSongs(ACCOUNT, songs(0, 50, false)));
        assertFalse(reopened.savePartialLikedSongs(ACCOUNT, songs(0, 60, false)));
        assertEquals(songs(0, 400, false), new FeedSnapshotCache(dir).likedSongs(ACCOUNT));
    }

    @Test
    public void partialListReplacesOnlyAShorterPartialList() {
        File dir = folder.getRoot();
        FeedSnapshotCache cache = new FeedSnapshotCache(dir);
        assertTrue(cache.savePartialPlaylistSongs(ACCOUNT, "pl", songs(0, 50, true)));
        assertTrue("a longer checkpoint of the same load replaces it",
                cache.savePartialPlaylistSongs(ACCOUNT, "pl", songs(0, 60, true)));
        assertFalse("a shorter one does not", cache.savePartialPlaylistSongs(ACCOUNT, "pl", songs(0, 59, true)));
        assertTrue(new FeedSnapshotCache(dir).savePartialPlaylistSongs(ACCOUNT, "pl", songs(0, 60, true)));
        assertEquals(songs(0, 60, true), new FeedSnapshotCache(dir).playlistSongs(ACCOUNT, "pl"));
    }

    @Test
    public void listWhosePartialCountCannotBeReadIsKept() throws IOException {
        // A list file of an earlier build records no partial count, and a damaged one cannot be
        // read; both are treated as complete, so a partial list does not replace them.
        File dir = folder.getRoot();
        FeedSnapshotCache cache = new FeedSnapshotCache(dir);
        assertTrue(cache.savePartialLikedSongs(ACCOUNT, songs(0, 50, false)));
        File liked = new File(new File(accountDir(dir, ACCOUNT), "parts"), "c-likedSongs.json");
        String text = new String(Files.readAllBytes(liked.toPath()), StandardCharsets.UTF_8);
        assertTrue(text.contains("\"partial\":50,"));
        Files.write(liked.toPath(), text.replace("\"partial\":50,", "").getBytes(StandardCharsets.UTF_8));
        assertFalse(new FeedSnapshotCache(dir).savePartialLikedSongs(ACCOUNT, songs(0, 60, false)));
        assertEquals(songs(0, 50, false), new FeedSnapshotCache(dir).likedSongs(ACCOUNT));
    }

    // ------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------

    /** Saves a playlist "solo" and returns its part file, found as the one new playlist part. */
    private static File onlyPlaylistPart(File dir, FeedSnapshotCache cache) {
        File parts = new File(accountDir(dir, ACCOUNT), "parts");
        java.util.Set<String> before = new java.util.HashSet<>(List.of(names(parts)));
        assertTrue(cache.savePlaylistSongs(ACCOUNT, "solo", songs(3_000, 5, true)));
        cache.savePlaylistMeta(ACCOUNT, "solo", 400L, "sig", true);
        for (String name : names(parts)) {
            if (!before.contains(name) && name.startsWith("s-") && name.endsWith(".json")) return new File(parts, name);
        }
        throw new AssertionError("no new playlist part");
    }

    /** Replaces [file] with a folder, so reading it fails with an I/O error. */
    private static void block(File file) throws IOException {
        if (file.isFile()) assertTrue(file.delete());
        assertTrue(file.mkdirs());
        Files.write(new File(file, "blocker").toPath(), new byte[]{1});
    }

    private static String[] names(File dir) {
        String[] names = dir.list();
        assertNotNull(names);
        return names;
    }

    private static HomeFeedModel home(String greeting) {
        return new HomeFeedModel(greeting, List.of(new HomeSection("Made for you",
                List.of(new HomeItem.Playlist("Mix", "https://img/1", "Daily", "pl1")))));
    }

    private static AlbumsModel album(int id, String name) {
        return new AlbumsModel(id, "Artist", "https://img/" + id, name, "", "playlist", "", 10, false, "");
    }

    static void copyTree(File from, File to) throws IOException {
        if (!from.exists()) return;
        if (from.isDirectory()) {
            if (!to.isDirectory() && !to.mkdirs()) throw new IOException("mkdirs " + to);
            String[] children = from.list();
            if (children != null) for (String child : children) copyTree(new File(from, child), new File(to, child));
        } else {
            Files.copy(from.toPath(), to.toPath());
        }
    }

    static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        file.delete();
    }
}
