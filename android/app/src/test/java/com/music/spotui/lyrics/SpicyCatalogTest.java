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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import org.json.JSONObject;
import org.junit.Test;

/** Checks the Spicy Lyrics response format and catalog cache rules. */
public final class SpicyCatalogTest {
    private static final String TRACK = "0123456789abcdefghijkl";

    @Test
    public void parsesExactWordSyncAndKeepsAttribution() throws Exception {
        JSONObject response = new JSONObject("""
                {"Status":200,"Body":{
                  "uri":"spotify:track:0123456789abcdefghijkl",
                  "Type":"Syllable","source":"spl","source_via":"lrc-red",
                  "TTMLUploadMetadata":{"name":"Example"},
                  "Content":[{"Lead":{"Syllables":[{"Text":"Hello","StartTime":1.25,"EndTime":2.5}]}}]
                }}
                """);
        JSONObject lyrics = SpicyCatalog.parseResponse(response, TRACK);

        assertTrue(lyrics.getBoolean("exactMatch"));
        assertTrue(lyrics.getBoolean("catalogRemote"));
        assertEquals(310, SpicyCatalog.quality(lyrics));
        assertEquals("Spicy Lyrics via lrc.red", lyrics.getString("source"));
        assertEquals("Example", lyrics.getJSONObject("attribution").getString("name"));
        JSONObject line = lyrics.getJSONArray("lines").getJSONObject(0);
        assertEquals("Hello", line.getString("text"));
        assertEquals(1250L, line.getLong("start"));
        assertEquals(2500L, line.getLong("end"));

        response.getJSONObject("Body").put("id", "0123456789abcdefghijkm");
        assertThrows(IOException.class, () -> SpicyCatalog.parseResponse(response, TRACK));
    }

    @Test
    public void treatsMissingLyricsAsAMissAndAppliesCooldownToBusyResponses() throws Exception {
        assertNull(SpicyCatalog.parseResponse(new JSONObject().put("Status", 404), TRACK));

        long previousRetry = SpicyCatalog.retryAt();
        SpicyCatalog.HttpError unauthorized = assertThrows(SpicyCatalog.HttpError.class,
                () -> SpicyCatalog.parseResponse(new JSONObject().put("Status", 401), TRACK));
        assertEquals("Spicy Lyrics returned HTTP 401", unauthorized.getMessage());
        assertEquals(previousRetry, SpicyCatalog.retryAt());

        long now = System.currentTimeMillis();
        assertThrows(SpicyCatalog.HttpError.class, () -> SpicyCatalog.hasLyrics(429));
        assertTrue(SpicyCatalog.retryAt() >= now + SpicyCatalog.RETRY_DELAY_MS);
        assertThrows(SpicyCatalog.HttpError.class,
                () -> SpicyCatalog.parseResponse(new JSONObject().put("Status", 503), TRACK));
    }

    @Test
    public void expiresStoredSpicyCatalogResponsesOnly() throws Exception {
        long receivedAt = 1_700_000_000_000L;
        long expiresAt = receivedAt + 30L * 24 * 60 * 60 * 1000;
        JSONObject lyrics = new JSONObject().put("savedAt", receivedAt).put("catalogRemote", true);
        assertFalse(SpicyCatalog.expired(lyrics, expiresAt - 1));
        assertTrue(SpicyCatalog.expired(lyrics, expiresAt));
        assertFalse(SpicyCatalog.expired(lyrics.put("catalogRemote", false), expiresAt));
    }
}
