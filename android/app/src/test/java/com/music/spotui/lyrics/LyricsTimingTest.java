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

package com.music.spotui.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Tests the timing check that compares a lyrics file against other timings of the same song. */
public final class LyricsTimingTest {
    private static final String[] WORDS = {
            "morning", "river", "golden", "window", "thunder", "paper", "silver", "garden", "highway",
            "candle", "ocean", "shadow", "winter", "letter", "mirror", "engine", "forest", "velvet",
            "harbor", "cinder", "meadow", "lantern", "falcon", "marble", "pepper", "rocket", "saddle",
            "timber", "violet", "walnut", "yellow", "zephyr", "amber", "bishop", "copper", "dagger"};
    private static final String CHORUS = "cry for me tonight baby";

    /** A song of [count] lines, one every 4 s from [firstMs]; every fifth line is the chorus. */
    private static JSONObject song(int count, long firstMs, double scale, String mode) throws Exception {
        JSONArray lines = new JSONArray();
        for (int i = 0; i < count; i++) {
            String text = i % 5 == 4 ? CHORUS : WORDS[i % WORDS.length] + " " + WORDS[(i * 7 + 3) % WORDS.length] + " line " + i;
            long start = firstMs + Math.round(i * 4000 * scale);
            JSONObject line = new JSONObject().put("text", text).put("start", start).put("end", start + 3000);
            if ("Syllable".equals(mode)) {
                line.put("words", new JSONArray().put(new JSONObject().put("from", 0).put("to", text.length())
                        .put("start", start).put("end", start + 2500)));
            }
            lines.put(line);
        }
        return new JSONObject().put("mode", mode).put("lines", lines);
    }

    private static long start(JSONObject data, int line) {
        return data.optJSONArray("lines").optJSONObject(line).optLong("start");
    }

    @Test
    public void filesThatAgreeAreLeftAlone() throws Exception {
        JSONObject subject = song(30, 10_000, 1, "Syllable");
        JSONObject reference = song(30, 10_150, 1, "Line");
        LyricsTiming.Fit fit = LyricsTiming.align(subject, reference);
        assertNotNull(fit);
        assertEquals(150, fit.offsetMs);
        assertTrue(fit.usable());
        assertTrue(fit.agrees());
        LyricsTiming.Verdict verdict = LyricsTiming.verify(subject,
                Collections.singletonList(new LyricsTiming.Reference(reference, "Spotify", true)));
        assertTrue(verdict.checked);
        assertFalse(verdict.apply);
    }

    @Test
    public void aWholeSongShiftIsMeasuredAndCorrected() throws Exception {
        JSONObject subject = song(30, 2_000, 1, "Syllable");
        JSONObject reference = song(30, 9_500, 1, "Line");
        LyricsTiming.Verdict verdict = LyricsTiming.verify(subject,
                Collections.singletonList(new LyricsTiming.Reference(reference, "Spotify", true)));
        assertTrue(verdict.apply);
        assertEquals(7_500, verdict.fit.offsetMs);
        JSONObject moved = LyricsTiming.transformed(subject, verdict.fit.slope, verdict.fit.interceptMs);
        assertEquals(9_500, start(moved, 0));
        assertEquals(9_500 + 29 * 4000, start(moved, 29));
        JSONObject word = moved.getJSONArray("lines").getJSONObject(3).getJSONArray("words").getJSONObject(0);
        assertEquals(start(moved, 3), word.getLong("start"));
        assertEquals(2_000, start(subject, 0));
    }

    @Test
    public void aDifferentTempoIsFittedAsAScale() throws Exception {
        JSONObject subject = song(40, 5_000, 1, "Line");
        JSONObject reference = song(40, 4_000, 0.92, "Line");
        LyricsTiming.Fit fit = LyricsTiming.align(subject, reference);
        assertNotNull(fit);
        assertEquals(0.92, fit.slope, 0.005);
        JSONObject moved = LyricsTiming.transformed(subject, fit.slope, fit.interceptMs);
        for (int i = 0; i < 40; i += 7) assertEquals((double) start(reference, i), start(moved, i), 60);
    }

    @Test
    public void repeatedChorusLinesPairInOrder() throws Exception {
        JSONObject subject = song(25, 3_000, 1, "Line");
        JSONObject reference = song(25, 3_000, 1, "Line");
        // Drop the first chorus from the reference: the rest must still pair at the same place.
        JSONArray lines = reference.getJSONArray("lines");
        lines.remove(4);
        LyricsTiming.Fit fit = LyricsTiming.align(subject, reference);
        assertNotNull(fit);
        assertEquals(0, fit.offsetMs);
        assertEquals(24, fit.matched);
    }

    @Test
    public void unrelatedLyricsAreNotUsed() throws Exception {
        JSONObject subject = song(20, 0, 1, "Line");
        JSONArray other = new JSONArray();
        for (int i = 0; i < 20; i++) other.put(new JSONObject().put("text", "completely different words " + i).put("start", i * 1000));
        LyricsTiming.Fit fit = LyricsTiming.align(subject, new JSONObject().put("lines", other));
        assertTrue(fit == null || !fit.usable());
        LyricsTiming.Verdict verdict = LyricsTiming.verify(subject,
                Collections.singletonList(new LyricsTiming.Reference(new JSONObject().put("lines", other), "x", true)));
        assertFalse(verdict.apply);
    }

    @Test
    public void votesNeedTwoAgreeingSources() throws Exception {
        JSONObject subject = song(30, 0, 1, "Syllable");
        JSONObject late = song(30, 6_000, 1, "Line");
        LyricsTiming.Verdict one = LyricsTiming.verify(subject,
                Collections.singletonList(new LyricsTiming.Reference(late, "A", false)));
        assertFalse(one.apply);
        LyricsTiming.Verdict two = LyricsTiming.verify(subject, Arrays.asList(
                new LyricsTiming.Reference(late, "A", false),
                new LyricsTiming.Reference(song(30, 6_200, 1, "Line"), "B", false)));
        assertTrue(two.apply);
        assertEquals(6_000, two.fit.offsetMs);
    }

    @Test
    public void lyricsOfTheRecordingKeepTheirTempo() throws Exception {
        // A remix sung about 9 % faster than the original song: the catalog line sync was timed
        // against the original, while the subject was found by the remix's own identifier.
        JSONObject subject = song(40, 3_000, 0.92, "Syllable");
        JSONObject original = song(40, 12_000, 1, "Line");
        java.util.List<LyricsTiming.Reference> references =
                Collections.singletonList(new LyricsTiming.Reference(original, "Spotify", true));
        LyricsTiming.Verdict stretched = LyricsTiming.verify(subject, references);
        assertTrue(stretched.apply);
        assertTrue(stretched.fit.scaled());
        LyricsTiming.Verdict kept = LyricsTiming.verify(subject, references, true);
        assertTrue(kept.checked);
        assertFalse(kept.apply);
        // Votes that would change the speed do not count either.
        LyricsTiming.Verdict voted = LyricsTiming.verify(subject, Arrays.asList(
                new LyricsTiming.Reference(original, "A", false),
                new LyricsTiming.Reference(song(40, 12_100, 1, "Line"), "B", false)), true);
        assertFalse(voted.apply);
    }

    @Test
    public void aShiftStillMovesLyricsOfTheRecording() throws Exception {
        JSONObject subject = song(30, 2_000, 1, "Syllable");
        JSONObject reference = song(30, 9_500, 1, "Line");
        LyricsTiming.Verdict verdict = LyricsTiming.verify(subject,
                Collections.singletonList(new LyricsTiming.Reference(reference, "Spotify", true)), true);
        assertTrue(verdict.apply);
        assertEquals(7_500, verdict.fit.offsetMs);
    }

    @Test
    public void transformedKeepsUnknownTimesAndStaysAtZero() throws Exception {
        JSONObject data = new JSONObject().put("lines", new JSONArray()
                .put(new JSONObject().put("text", "a").put("start", 500).put("end", -1)));
        JSONObject moved = LyricsTiming.shifted(data, -2_000);
        assertEquals(0, start(moved, 0));
        assertEquals(-1, moved.getJSONArray("lines").getJSONObject(0).getLong("end"));
    }

    @Test
    public void versionWordsTellRecordingsApart() {
        assertTrue(LyricsMatch.sameVersion("Cry For Me", "Cry for Me"));
        assertFalse(LyricsMatch.sameVersion("Cry For Me - Sped Up", "Cry For Me"));
        assertFalse(LyricsMatch.sameVersion("Song (Live at Wembley)", "Song"));
        assertTrue(LyricsMatch.sameVersion("Song (feat. Someone)", "Song"));
        assertFalse(LyricsMatch.sameVersion("Undress Rehearsal - Hardtekk - Slowed", "Undress Rehearsal"));
        assertTrue(LyricsMatch.tempoVersion("Song - Super Slowed"));
        assertTrue(LyricsMatch.sameLength(200_000, 202_500));
        assertFalse(LyricsMatch.sameLength(200_000, 204_000));
        assertFalse(LyricsMatch.sameLength(0, 200_000));
    }
}
