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

import com.music.spotui.data.entity.SongsModel;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes and reads one saved song list of the offline catalog as a stream.
 *
 * <p>A song list file has the shape
 * {@code {"format":4,"account":"…","key":"…","value":[{song},…]}}, where each song uses the
 * same keys as {@link FeedSnapshotJson#SONG}. A list saved while it was still loading also has
 * {@code "partial":N} before {@code "value"}. Writing goes straight to the output and reading
 * builds the {@link SongsModel} objects directly, so neither direction holds an intermediate
 * JSON tree of the whole list in memory.
 */
final class SongListJson {
    private SongListJson() { }

    /** Thrown when a stored list is not valid JSON or lacks a required song field. */
    static final class Malformed extends IOException {
        Malformed(String message) { super(message); }
    }

    /** A song list read back from storage together with the account and key it was saved for. */
    static final class Part {
        final String account;
        final String key;
        final List<SongsModel> songs;

        Part(String account, String key, List<SongsModel> songs) {
            this.account = account;
            this.key = key;
            this.songs = songs;
        }
    }

    // ------------------------------------------------------------------------------------
    // Writing
    // ------------------------------------------------------------------------------------

    static void write(Writer out, int format, String account, String key, List<SongsModel> songs) throws IOException {
        write(out, format, account, key, songs, false);
    }

    /**
     * Writes a song list. When [partial] is true, the file records that it holds only the first
     * {@code songs.size()} rows of a list that was still loading ({@code "partial":N}, written
     * before the rows so it can be read without reading them; see {@link #partialRows}).
     */
    static void write(Writer out, int format, String account, String key, List<SongsModel> songs, boolean partial)
            throws IOException {
        out.write("{\"format\":");
        out.write(Integer.toString(format));
        out.write(",\"account\":");
        string(out, account);
        out.write(",\"key\":");
        string(out, key);
        if (partial) {
            out.write(",\"partial\":");
            out.write(Integer.toString(songs.size()));
        }
        out.write(",\"value\":[");
        boolean first = true;
        for (SongsModel song : songs) {
            if (!first) out.write(',');
            first = false;
            song(out, song);
        }
        out.write("]}");
    }

    private static void song(Writer out, SongsModel song) throws IOException {
        out.write("{\"id\":");
        out.write(Integer.toString(song.getId()));
        out.write(",\"title\":");
        string(out, song.getTitle());
        out.write(",\"album\":");
        string(out, song.getAlbum());
        out.write(",\"singer\":");
        string(out, song.getSinger());
        out.write(",\"coverUri\":");
        string(out, song.getCoverUri());
        out.write(",\"url\":");
        string(out, song.getUrl());
        out.write(",\"spotifyTrackId\":");
        string(out, song.getSpotifyTrackId());
        out.write(",\"explicit\":");
        out.write(song.getExplicit() ? "true" : "false");
        out.write(",\"durationMs\":");
        out.write(Integer.toString(song.getDurationMs()));
        Long addedAt = song.getAddedAt();
        // The date is written only when it is known, as FeedSnapshotJson.SONG does.
        if (addedAt != null) {
            out.write(",\"addedAt\":");
            out.write(Long.toString(addedAt));
        }
        Boolean playable = song.getSpotifyPlayable();
        // The playability answer is written only when the catalog stated it; a missing key reads
        // back as unknown (null), which is also how files written before this field read.
        if (playable != null) {
            out.write(",\"spotifyPlayable\":");
            out.write(playable ? "true" : "false");
        }
        out.write('}');
    }

    /** Writes [value] as a JSON string; a null value is written as an empty string. */
    static void string(Writer out, String value) throws IOException {
        out.write('"');
        if (value != null) {
            int runStart = 0;
            int length = value.length();
            for (int i = 0; i < length; i++) {
                char c = value.charAt(i);
                String escape;
                if (c == '"') escape = "\\\"";
                else if (c == '\\') escape = "\\\\";
                else if (c == '\n') escape = "\\n";
                else if (c == '\r') escape = "\\r";
                else if (c == '\t') escape = "\\t";
                else if (c == '\b') escape = "\\b";
                else if (c == '\f') escape = "\\f";
                else if (c < 0x20 || c == ' ' || c == ' ') escape = String.format("\\u%04x", (int) c);
                else continue;
                if (i > runStart) out.write(value, runStart, i - runStart);
                out.write(escape);
                runStart = i + 1;
            }
            if (length > runStart) out.write(value, runStart, length - runStart);
        }
        out.write('"');
    }

    // ------------------------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------------------------

    /** Reads a song list file. Fields other than the known ones are skipped. */
    static Part read(Reader reader) throws IOException {
        Pull in = new Pull(reader);
        String account = null;
        String key = null;
        List<SongsModel> songs = null;
        int format = -1;
        in.expect('{');
        if (!in.endsObject()) {
            do {
                String name = in.string();
                in.expect(':');
                switch (name) {
                    case "format" -> format = (int) in.number();
                    case "account" -> account = in.string();
                    case "key" -> key = in.string();
                    case "value" -> songs = songs(in);
                    default -> in.skipValue();
                }
            } while (in.nextInObject());
        }
        in.end();
        if (format != FeedSnapshotCache.FORMAT || account == null || key == null || songs == null) {
            throw new Malformed("Incomplete song list");
        }
        return new Part(account, key, songs);
    }

    private static List<SongsModel> songs(Pull in) throws IOException {
        in.expect('[');
        List<SongsModel> result = new ArrayList<>();
        if (in.endsArray()) return result;
        do {
            result.add(song(in));
        } while (in.nextInArray());
        return result;
    }

    private static SongsModel song(Pull in) throws IOException {
        Integer id = null;
        String title = null, album = null, singer = null, cover = null, url = null;
        String trackId = "";
        boolean explicit = false;
        int durationMs = 0;
        Long addedAt = null;
        Boolean playable = null;
        in.expect('{');
        if (!in.endsObject()) {
            do {
                String name = in.string();
                in.expect(':');
                switch (name) {
                    case "id" -> id = (int) in.number();
                    case "title" -> title = in.string();
                    case "album" -> album = in.string();
                    case "singer" -> singer = in.string();
                    case "coverUri" -> cover = in.string();
                    case "url" -> url = in.string();
                    case "spotifyTrackId" -> trackId = in.stringOrNull("");
                    case "explicit" -> explicit = in.bool();
                    case "durationMs" -> durationMs = (int) in.number();
                    case "addedAt" -> addedAt = in.peekNull() ? null : Long.valueOf(in.number());
                    case "spotifyPlayable" -> playable = in.peekNull() ? null : Boolean.valueOf(in.bool());
                    default -> in.skipValue();
                }
            } while (in.nextInObject());
        }
        if (id == null || title == null || album == null || singer == null || cover == null || url == null) {
            throw new Malformed("Song without a required field");
        }
        return new SongsModel(id, title, album, singer, cover, url, trackId, explicit, durationMs, addedAt, playable);
    }

    /** A minimal JSON pull parser over a character stream. */
    /**
     * The row count a song list file recorded as partial ({@code "partial":N}), or -1 when the
     * file records no such count before its rows, which means it holds a complete list. Only the
     * fields before the rows are read. Throws when the file cannot be read or is not a song list.
     */
    static int partialRows(Reader reader) throws IOException {
        Pull in = new Pull(reader);
        in.expect('{');
        if (in.endsObject()) return -1;
        do {
            String name = in.string();
            in.expect(':');
            if (name.equals("partial")) return (int) in.number();
            if (name.equals("value")) return -1;
            in.skipValue();
        } while (in.nextInObject());
        return -1;
    }

    /**
     * The string value of the top-level field [name] of the JSON object read from [reader], or
     * null when the object has no such string field. Other values are skipped without being
     * kept, so a large file is read with little memory. Throws when the text is not valid JSON
     * up to that field.
     */
    static String topLevelString(Reader reader, String name) throws IOException {
        Pull in = new Pull(reader);
        in.expect('{');
        if (in.endsObject()) return null;
        do {
            String field = in.string();
            in.expect(':');
            if (field.equals(name)) return in.peekNull() ? null : in.string();
            in.skipValue();
        } while (in.nextInObject());
        return null;
    }

    private static final class Pull {
        private final Reader in;
        private final char[] buffer = new char[16 * 1024];
        private final StringBuilder text = new StringBuilder(64);
        private int pos;
        private int limit;

        Pull(Reader in) { this.in = in; }

        private int peekRaw() throws IOException {
            if (pos >= limit) {
                limit = in.read(buffer, 0, buffer.length);
                pos = 0;
                if (limit <= 0) {
                    limit = 0;
                    return -1;
                }
            }
            return buffer[pos];
        }

        private int peek() throws IOException {
            while (true) {
                int c = peekRaw();
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++;
                else return c;
            }
        }

        private char next() throws IOException {
            int c = peekRaw();
            if (c < 0) throw new Malformed("Unexpected end of list");
            pos++;
            return (char) c;
        }

        void expect(char wanted) throws IOException {
            int c = peek();
            if (c != wanted) throw new Malformed("Expected " + wanted);
            pos++;
        }

        boolean endsObject() throws IOException {
            if (peek() == '}') {
                pos++;
                return true;
            }
            return false;
        }

        boolean endsArray() throws IOException {
            if (peek() == ']') {
                pos++;
                return true;
            }
            return false;
        }

        boolean nextInObject() throws IOException {
            int c = peek();
            pos++;
            if (c == ',') return true;
            if (c == '}') return false;
            throw new Malformed("Expected , or }");
        }

        boolean nextInArray() throws IOException {
            int c = peek();
            pos++;
            if (c == ',') return true;
            if (c == ']') return false;
            throw new Malformed("Expected , or ]");
        }

        void end() throws IOException {
            if (peek() != -1) throw new Malformed("Text after the list");
        }

        boolean peekNull() throws IOException {
            if (peek() != 'n') return false;
            literal("null");
            return true;
        }

        String string() throws IOException {
            expect('"');
            text.setLength(0);
            while (true) {
                char c = next();
                if (c == '"') return text.toString();
                if (c != '\\') {
                    text.append(c);
                    continue;
                }
                char escaped = next();
                switch (escaped) {
                    case '"', '\\', '/' -> text.append(escaped);
                    case 'b' -> text.append('\b');
                    case 'f' -> text.append('\f');
                    case 'n' -> text.append('\n');
                    case 'r' -> text.append('\r');
                    case 't' -> text.append('\t');
                    case 'u' -> {
                        int value = 0;
                        for (int i = 0; i < 4; i++) {
                            int digit = Character.digit(next(), 16);
                            if (digit < 0) throw new Malformed("Bad escape");
                            value = (value << 4) | digit;
                        }
                        text.append((char) value);
                    }
                    default -> throw new Malformed("Bad escape");
                }
            }
        }

        String stringOrNull(String fallback) throws IOException {
            return peekNull() ? fallback : string();
        }

        long number() throws IOException {
            text.setLength(0);
            int c = peek();
            while (c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E' || (c >= '0' && c <= '9')) {
                text.append((char) c);
                pos++;
                c = peekRaw();
            }
            if (text.length() == 0) throw new Malformed("Expected a number");
            String token = text.toString();
            try {
                return Long.parseLong(token);
            } catch (NumberFormatException notInteger) {
                try {
                    return (long) Double.parseDouble(token);
                } catch (NumberFormatException error) {
                    throw new Malformed("Bad number");
                }
            }
        }

        boolean bool() throws IOException {
            int c = peek();
            if (c == 't') {
                literal("true");
                return true;
            }
            if (c == 'f') {
                literal("false");
                return false;
            }
            throw new Malformed("Expected a boolean");
        }

        private void literal(String word) throws IOException {
            peek();
            for (int i = 0; i < word.length(); i++) {
                if (next() != word.charAt(i)) throw new Malformed("Expected " + word);
            }
        }

        void skipValue() throws IOException {
            int c = peek();
            switch (c) {
                case '"' -> string();
                case '{' -> {
                    pos++;
                    if (endsObject()) return;
                    do {
                        string();
                        expect(':');
                        skipValue();
                    } while (nextInObject());
                }
                case '[' -> {
                    pos++;
                    if (endsArray()) return;
                    do {
                        skipValue();
                    } while (nextInArray());
                }
                case 't', 'f' -> bool();
                case 'n' -> literal("null");
                default -> number();
            }
        }
    }
}
