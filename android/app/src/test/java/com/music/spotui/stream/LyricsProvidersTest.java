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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Tests recording selection and timing for public lyrics sources. */
public final class LyricsProvidersTest {
    @Test
    public void searchMatchesTheRecordingAndPrefersItsAlbum() throws Exception {
        LyricsProviders.Meta track = new LyricsProviders.Meta("Example", "Artist", "Original Album", 200000);
        JSONArray hits = new JSONArray("""
                [
                  {"isrc":"USAAA0000001","title":"Example - Live","artist":"Artist","album":"Original Album","duration":200},
                  {"isrc":"USAAA0000002","title":"Example","artist":"Other Artist","album":"Original Album","duration":200},
                  {"isrc":"USAAA0000003","title":"Example","artist":"Artist","album":"Original Album","duration":208},
                  {"isrc":"USAAA0000004","title":"Example","artist":"Artist","album":"Collection","duration":200},
                  {"isrc":"USAAA0000005","title":"Example","artist":"Artist","album":"Original Album","duration":201}
                ]
                """);
        assertEquals("USAAA0000005", LyricsProviders.lrcRedMatch(track, hits));
        assertNull(LyricsProviders.lrcRedMatch(new LyricsProviders.Meta("Example", "Artist", "", 0), hits));
    }

    @Test
    public void lrcRedPreservesLineAndWordTimingAndCredits() throws Exception {
        LyricsProviders.Http previous = LyricsProviders.http;
        try {
            JSONObject song = new JSONObject().put("id", "USAAA0000001").put("duration", 10);
            LyricsProviders.http = url -> song.toString();
            song.put("source", "<tt><body><div><p begin=\"1.25s\" end=\"3s\">First line</p></div></body></tt>");
            JSONObject line = LyricsProviders.lrcRed("USAAA0000001", 10000);
            assertEquals("Line", line.getString("mode"));
            assertEquals(1250, line.getJSONArray("lines").getJSONObject(0).getLong("start"));
            assertEquals("https://lrc.red/s/USAAA0000001", line.getString("sourceUrl"));
            assertTrue(LyricsProviders.exact(line));
            assertNull(LyricsProviders.lrcRed("USAAA0000001", 20000));
            assertNull(LyricsProviders.lrcRed("USAAA0000002", 10000));

            song.put("source", "<tt><body><div><p begin=\"1s\" end=\"3s\">"
                    + "<span begin=\"1s\" end=\"1.25s\">First</span> line</p></div></body></tt>");
            JSONObject word = LyricsProviders.lrcRed("USAAA0000001", 10000);
            assertEquals("Syllable", word.getString("mode"));
            assertEquals(1250, word.getJSONArray("lines").getJSONObject(0)
                    .getJSONArray("words").getJSONObject(0).getLong("end"));
            assertTrue(LyricsProviders.better(word, line));
            assertFalse(LyricsProviders.better(line, word));
            JSONObject metadataMatch = new JSONObject(line.toString()).put("exactMatch", false);
            assertTrue(LyricsProviders.better(line, metadataMatch));
        } finally {
            LyricsProviders.http = previous;
        }
    }
}
