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

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Matching and ranking for the search field on the Settings home. It holds no Android code so the
 * rules can be tested on the JVM.
 *
 * <p>Text is folded before it is compared: letters are lower-cased, accents are removed, a few
 * letters such as "ß" are spelled out, apostrophes are dropped and every other symbol separates
 * words. British and American spellings are treated as the same word ("colour" and "color").
 *
 * <p>Every query word must match one word of an entry's title, its keywords or its page path.
 * A word matches when it equals the entry word, starts it, appears inside it (three letters or
 * more) or differs from it by one typing mistake (four letters or more). Common filler words such
 * as "the" or "settings" are optional. Entries are ranked by how well each query word matched,
 * with extra weight for matches in the title, for a title whose every word the query names, for a
 * title that equals the query or starts with it as whole words, and for pages over single rows.
 */
public final class SettingsSearch {
    private SettingsSearch() { }

    /** One searchable setting or page. All text is the English text the app passes to Lang. */
    public static final class Entry {
        /** The row or page name, exactly as the page shows it in English. */
        public final String title;
        /** The pages that lead to the row, from the Settings home inwards; empty for a top-level page. */
        public final String[] path;
        /** The id of the page to open, handled by the Settings screen. */
        public final String target;
        /** The heading to point out on the opened page, or null when the entry is the page itself. */
        public final String row;
        /** Other words people use for this setting, separated by spaces. */
        public final String keywords;

        public Entry(String title, String[] path, String target, String row, String keywords) {
            this.title = title;
            this.path = path == null ? new String[0] : path;
            this.target = target;
            this.row = row;
            this.keywords = keywords == null ? "" : keywords;
        }

        /** The first page of the path, or the title for a top-level page. */
        public String root() { return path.length > 0 ? path[0] : title; }

        /** Whether the entry opens a whole page rather than pointing at one row on it. */
        public boolean page() { return row == null; }
    }

    /** Turns English text into the text the app shows in the current language. */
    public interface Translator { String apply(String english); }

    /** One result: the entry, its score and the text to show, with the matched parts of the title. */
    public static final class Hit {
        public final Entry entry;
        public final int score;
        /** The title in the current language. */
        public final String title;
        /** The translated page path, joined with " › ", or an empty string for a top-level page. */
        public final String path;
        /** Start and end offsets in [title] of the matched parts, in pairs, sorted and merged. */
        public final int[] ranges;

        Hit(Entry entry, int score, String title, String path, int[] ranges) {
            this.entry = entry; this.score = score; this.title = title; this.path = path; this.ranges = ranges;
        }
    }

    /** The ranked results of one query and how many entries matched in total. */
    public static final class Results {
        public final List<Hit> hits;
        public final int total;

        Results(List<Hit> hits, int total) { this.hits = hits; this.total = total; }
    }

    /** Separator between the pages of a path. */
    public static final String PATH_SEPARATOR = " › ";

    /** Words that may appear in a query without having to match anything. */
    private static final String[] OPTIONAL = {"a", "an", "the", "and", "or", "of", "to", "in", "on", "at", "for", "my", "me", "i",
            "how", "do", "can", "where", "is", "it", "with", "setting", "settings", "option", "options"};

    /** Spelling pairs folded to one form, matched at the start of a word: British first, American second. */
    private static final String[][] SPELLINGS = {{"colour", "color"}, {"centre", "center"}, {"grey", "gray"}, {"favourite", "favorite"},
            {"behaviour", "behavior"}, {"equalis", "equaliz"}, {"levell", "level"}, {"customis", "customiz"}, {"personalis", "personaliz"},
            {"organis", "organiz"}, {"optimis", "optimiz"}, {"synchronis", "synchroniz"}, {"normalis", "normaliz"}, {"visualis", "visualiz"},
            {"recognis", "recogniz"}, {"minimis", "minimiz"}, {"maximis", "maximiz"}, {"romanis", "romaniz"}, {"catalogue", "catalog"}};

    static final int EXACT = 100, PREFIX_BASE = 60, PREFIX_SPAN = 30, INSIDE = 45, TYPO = 30;
    static final int TITLE_ALL = 10, TITLE_COVER = 30, TITLE_EXACT = 200, TITLE_START = 40, PAGE = 8, DEPTH = 2;

    /** Folded text and, for each folded character, the index of the character it came from. */
    static final class Folded {
        final String text;
        final int[] origin;

        Folded(String text, int[] origin) { this.text = text; this.origin = origin; }
    }

    /** A folded word: its comparison form and where it sits in the folded text. */
    static final class Word {
        final String text;
        final int start, end;

        Word(String text, int start, int end) { this.text = text; this.start = start; this.end = end; }
    }

    /**
     * Folds [value] for comparison. Hyphens separate words when [joinHyphens] is false and are
     * dropped when it is true, so "Wi-Fi" can be found as "wi fi" and as "wifi".
     */
    static Folded fold(String value, boolean joinHyphens) {
        if (value == null) value = "";
        StringBuilder out = new StringBuilder(value.length());
        List<Integer> origin = new ArrayList<>(value.length());
        boolean space = true;
        for (int i = 0; i < value.length(); ) {
            int point = value.codePointAt(i);
            int width = Character.charCount(point);
            String piece = foldPoint(point, joinHyphens);
            if (piece == null) {
                // A separator: at most one space in a row, and none at the start.
                if (!space) { out.append(' '); origin.add(i); space = true; }
            } else {
                for (int k = 0; k < piece.length(); k++) { out.append(piece.charAt(k)); origin.add(i); }
                if (!piece.isEmpty()) space = false;
            }
            i += width;
        }
        int length = out.length();
        if (length > 0 && out.charAt(length - 1) == ' ') { out.setLength(length - 1); origin.remove(length - 1); }
        int[] map = new int[origin.size()];
        for (int i = 0; i < map.length; i++) map[i] = origin.get(i);
        return new Folded(out.toString(), map);
    }

    /** The folded form of one character: letters and digits, an empty string to drop it, or null for a separator. */
    private static String foldPoint(int point, boolean joinHyphens) {
        switch (point) {
            case '\'': case '’': case 'ʼ': case '‘': return "";
            case '-': case '‐': case '‑': return joinHyphens ? "" : null;
            case 'ß': return "ss";
            case 'æ': case 'Æ': return "ae";
            case 'œ': case 'Œ': return "oe";
            case 'ø': case 'Ø': return "o";
            case 'đ': case 'Đ': return "d";
            case 'ł': case 'Ł': return "l";
            case 'þ': case 'Þ': return "th";
            case 'ı': return "i";
            default: break;
        }
        if (!Character.isLetterOrDigit(point)) {
            int type = Character.getType(point);
            boolean mark = type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK;
            return mark ? "" : null;
        }
        String decomposed = Normalizer.normalize(new String(Character.toChars(point)), Normalizer.Form.NFD);
        StringBuilder kept = new StringBuilder(decomposed.length());
        for (int i = 0; i < decomposed.length(); ) {
            int part = decomposed.codePointAt(i);
            int type = Character.getType(part);
            if (type != Character.NON_SPACING_MARK && type != Character.COMBINING_SPACING_MARK && type != Character.ENCLOSING_MARK) {
                kept.appendCodePoint(Character.toLowerCase(part));
            }
            i += Character.charCount(part);
        }
        return kept.toString();
    }

    /** The folded words of [value] joined by single spaces, for whole-text comparisons. */
    static String key(String value) { return key(value, false); }

    /** Like {@link #key(String)}; with [joinHyphens], "Wi-Fi" becomes "wifi" instead of "wi fi". */
    static String key(String value, boolean joinHyphens) {
        StringBuilder out = new StringBuilder();
        for (Word word : words(fold(value, joinHyphens))) {
            if (out.length() > 0) out.append(' ');
            out.append(word.text);
        }
        return out.toString();
    }

    /**
     * Whether [token] is written in a script that does not put spaces between words, such as
     * Chinese, Japanese, Korean or Thai. Such a token is looked for anywhere inside a word.
     */
    static boolean dense(String token) {
        for (int i = 0; i < token.length(); ) {
            int point = token.codePointAt(i);
            Character.UnicodeScript script = Character.UnicodeScript.of(point);
            if (script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA || script == Character.UnicodeScript.KATAKANA
                    || script == Character.UnicodeScript.HANGUL || script == Character.UnicodeScript.THAI || script == Character.UnicodeScript.LAO
                    || script == Character.UnicodeScript.KHMER || script == Character.UnicodeScript.MYANMAR) return true;
            i += Character.charCount(point);
        }
        return false;
    }

    /** Rewrites a folded word to its American spelling when it starts with a known British spelling. */
    static String spelling(String word) {
        for (String[] pair : SPELLINGS) if (word.startsWith(pair[0])) return pair[1] + word.substring(pair[0].length());
        return word;
    }

    /** Splits folded text into its words, with their positions. */
    static List<Word> words(Folded folded) {
        List<Word> out = new ArrayList<>();
        String text = folded.text;
        int start = 0;
        for (int i = 0; i <= text.length(); i++) {
            if (i == text.length() || text.charAt(i) == ' ') {
                if (i > start) out.add(new Word(spelling(text.substring(start, i)), start, i));
                start = i + 1;
            }
        }
        return out;
    }

    /** The words of [value] with hyphens as separators, plus the joined form of hyphenated words. */
    static List<Word> searchWords(String value) {
        List<Word> out = words(fold(value, false));
        for (Word joined : words(fold(value, true))) {
            boolean known = false;
            for (Word word : out) if (word.text.equals(joined.text)) { known = true; break; }
            // Joined words carry no position; they are matched but never highlighted.
            if (!known) out.add(new Word(joined.text, -1, -1));
        }
        return out;
    }

    /** Whether [word] is one of the optional filler words. */
    static boolean optional(String word) {
        for (String filler : OPTIONAL) if (filler.equals(word)) return true;
        return false;
    }

    /**
     * How well query word [token] matches the folded word [word]: EXACT for the same word, between
     * PREFIX_BASE and PREFIX_BASE + PREFIX_SPAN when it starts the word (more when it covers more of
     * it), INSIDE when it appears later in the word (three letters or more, or any length in a script
     * without spaces), TYPO for one typing mistake (two for words of eight letters or more), and 0
     * otherwise.
     */
    static int match(String token, String word) {
        if (token.isEmpty() || word.isEmpty()) return 0;
        if (word.equals(token)) return EXACT;
        if (word.startsWith(token)) return PREFIX_BASE + PREFIX_SPAN * token.length() / word.length();
        if ((token.length() >= 3 || dense(token)) && word.contains(token)) return INSIDE;
        if (token.length() >= 4 && word.length() >= 3) {
            int allowed = token.length() >= 8 ? 2 : 1;
            if (edits(token, word, allowed) <= allowed) return TYPO;
            if (word.length() > token.length() && edits(token, word.substring(0, token.length()), allowed) <= allowed) return TYPO;
        }
        return 0;
    }

    /**
     * The number of single-letter insertions, deletions, substitutions and swaps of neighbouring
     * letters that turn [a] into [b], or [limit] + 1 when it is more than [limit].
     */
    static int edits(String a, String b, int limit) {
        int n = a.length(), m = b.length();
        if (Math.abs(n - m) > limit) return limit + 1;
        int[][] d = new int[n + 1][m + 1];
        for (int i = 0; i <= n; i++) d[i][0] = i;
        for (int j = 0; j <= m; j++) d[0][j] = j;
        for (int i = 1; i <= n; i++) {
            int best = Integer.MAX_VALUE;
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                int value = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) value = Math.min(value, d[i - 2][j - 2] + 1);
                d[i][j] = value;
                best = Math.min(best, value);
            }
            if (best > limit) return limit + 1;
        }
        return Math.min(d[n][m], limit + 1);
    }

    /** The query split into folded words, in order, with duplicates removed. */
    static List<String> tokens(String query) {
        List<String> out = new ArrayList<>();
        for (Word word : words(fold(query, false))) if (!out.contains(word.text)) out.add(word.text);
        return out;
    }

    /** An entry with its folded words, prepared once when the index is built. */
    private static final class Item {
        final Entry entry;
        final int order;
        final String shownTitle, shownPath;
        final Folded shownFolded;
        final List<Word> shownWords, titleWords, keywordWords, pathWords;
        /** The words of the shown title and, when translated, of the English title; see TITLE_COVER. */
        final List<List<Word>> titleSets = new ArrayList<>();
        final List<String> titleKeys = new ArrayList<>();

        Item(Entry entry, int order, Translator translator) {
            this.entry = entry;
            this.order = order;
            String translated = translate(translator, entry.title);
            shownTitle = translated;
            shownFolded = fold(translated, false);
            shownWords = words(shownFolded);
            titleWords = new ArrayList<>(searchWords(translated));
            if (!translated.equals(entry.title)) titleWords.addAll(searchWords(entry.title));
            titleSets.add(shownWords);
            if (!translated.equals(entry.title)) titleSets.add(words(fold(entry.title, false)));
            for (String title : new String[] {translated, entry.title}) {
                for (boolean join : new boolean[] {false, true}) {
                    String key = key(title, join);
                    if (!titleKeys.contains(key)) titleKeys.add(key);
                }
            }
            keywordWords = searchWords(entry.keywords);
            StringBuilder shown = new StringBuilder();
            pathWords = new ArrayList<>();
            for (String step : entry.path) {
                String page = translate(translator, step);
                if (shown.length() > 0) shown.append(PATH_SEPARATOR);
                shown.append(page);
                pathWords.addAll(searchWords(page));
                if (!page.equals(step)) pathWords.addAll(searchWords(step));
            }
            shownPath = shown.toString();
        }

        private static String translate(Translator translator, String english) {
            if (translator == null) return english;
            try {
                String out = translator.apply(english);
                return out == null || out.isEmpty() ? english : out;
            } catch (RuntimeException error) {
                return english;
            }
        }
    }

    /** The best score of [token] against [words]. */
    private static int best(String token, List<Word> words) {
        int best = 0;
        for (Word word : words) best = Math.max(best, match(token, word.text));
        return best;
    }

    /** The searchable entries, folded once, and the query function. */
    public static final class Index {
        private final List<Item> items = new ArrayList<>();

        /** Prepares [entries] for searching; [translator] may be null for English only. */
        public Index(List<Entry> entries, Translator translator) {
            for (int i = 0; i < entries.size(); i++) items.add(new Item(entries.get(i), i, translator));
        }

        /** The number of entries in the index. */
        public int size() { return items.size(); }

        /** The entries that match [query], best first, at most [limit] of them. */
        public Results search(String query, int limit) {
            List<String> all = tokens(query);
            List<String> required = new ArrayList<>(), extra = new ArrayList<>();
            for (String token : all) (optional(token) ? extra : required).add(token);
            if (required.isEmpty()) { required = extra; extra = new ArrayList<>(); }
            if (required.isEmpty()) return new Results(Collections.<Hit>emptyList(), 0);
            String whole = key(query);
            List<Object[]> scored = new ArrayList<>();
            for (Item item : items) {
                int score = score(item, required, extra, whole);
                if (score > 0) scored.add(new Object[] {item, score});
            }
            Collections.sort(scored, (a, b) -> {
                int byScore = Integer.compare((Integer) b[1], (Integer) a[1]);
                return byScore != 0 ? byScore : Integer.compare(((Item) a[0]).order, ((Item) b[0]).order);
            });
            List<Hit> hits = new ArrayList<>();
            for (int i = 0; i < scored.size() && i < Math.max(0, limit); i++) {
                Item item = (Item) scored.get(i)[0];
                hits.add(new Hit(item.entry, (Integer) scored.get(i)[1], item.shownTitle, item.shownPath, ranges(item, all)));
            }
            return new Results(hits, scored.size());
        }

        /** The score of [item] for the query, or 0 when a required word matches nothing. */
        private static int score(Item item, List<String> required, List<String> extra, String whole) {
            int total = 0;
            boolean allInTitle = true;
            for (String token : required) {
                int title = best(token, item.titleWords);
                int other = Math.max(best(token, item.keywordWords), best(token, item.pathWords) / 2);
                int value = Math.max(title, other);
                if (value == 0) return 0;
                if (title < PREFIX_BASE) allInTitle = false;
                total += value;
            }
            for (String token : extra) {
                int value = Math.max(best(token, item.titleWords), best(token, item.keywordWords));
                total += value * 3 / 10;
            }
            if (allInTitle) total += TITLE_ALL;
            if (covered(item, required, extra)) total += TITLE_COVER;
            for (String title : item.titleKeys) {
                if (title.equals(whole)) { total += TITLE_EXACT; break; }
                // Only whole words count, so "dark" does not lift "Darken the background" above a synonym.
                if (!whole.isEmpty() && title.startsWith(whole + " ")) { total += TITLE_START; break; }
            }
            if (item.entry.page()) total += PAGE;
            total -= DEPTH * item.entry.path.length;
            return Math.max(1, total);
        }

        /**
         * Whether the query names every word of the title, so a short title that the query spells out
         * in full, even with a typo, comes before a longer title that only shares a word with it.
         */
        private static boolean covered(Item item, List<String> required, List<String> extra) {
            for (List<Word> words : item.titleSets) {
                boolean all = true, any = false;
                for (Word word : words) {
                    if (optional(word.text)) continue;
                    any = true;
                    boolean hit = false;
                    for (String token : required) if (match(token, word.text) > 0) { hit = true; break; }
                    if (!hit) for (String token : extra) if (match(token, word.text) > 0) { hit = true; break; }
                    if (!hit) { all = false; break; }
                }
                if (all && any) return true;
            }
            return false;
        }

        /** The parts of the shown title that the query words matched, as merged offset pairs. */
        private static int[] ranges(Item item, List<String> tokens) {
            List<int[]> found = new ArrayList<>();
            for (String token : tokens) {
                for (Word word : item.shownWords) {
                    int how = match(token, word.text);
                    if (how == 0 || word.start < 0) continue;
                    int end = how >= PREFIX_BASE && how < EXACT ? Math.min(word.end, word.start + token.length()) : word.end;
                    int start = word.start;
                    if (how == INSIDE) {
                        int at = word.text.indexOf(token);
                        // The comparison form can differ in length from the shown word; mark the whole word then.
                        if (at >= 0 && word.text.length() == word.end - word.start) { start = word.start + at; end = start + token.length(); }
                    }
                    found.add(new int[] {item.shownFolded.origin[start], item.shownFolded.origin[end - 1] + 1});
                }
            }
            Collections.sort(found, (a, b) -> Integer.compare(a[0], b[0]));
            List<int[]> merged = new ArrayList<>();
            for (int[] range : found) {
                int[] last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
                if (last != null && range[0] <= last[1]) last[1] = Math.max(last[1], range[1]);
                else merged.add(new int[] {range[0], range[1]});
            }
            int[] out = new int[merged.size() * 2];
            for (int i = 0; i < merged.size(); i++) { out[2 * i] = merged.get(i)[0]; out[2 * i + 1] = merged.get(i)[1]; }
            return out;
        }
    }
}
