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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

/** Unit tests for the folding, matching and ranking rules of the Settings search. */
public class SettingsSearchTest {

    private static SettingsSearch.Entry page(String title, String keywords, String... path) {
        return new SettingsSearch.Entry(title, path, "target", null, keywords);
    }

    private static SettingsSearch.Entry row(String title, String keywords, String... path) {
        return new SettingsSearch.Entry(title, path, "target", title, keywords);
    }

    private static List<String> titles(SettingsSearch.Index index, String query) {
        List<String> out = new ArrayList<>();
        for (SettingsSearch.Hit hit : index.search(query, 50).hits) out.add(hit.entry.title);
        return out;
    }

    private static SettingsSearch.Index sample() {
        List<SettingsSearch.Entry> entries = Arrays.asList(
                page("Sound", "audio"),
                page("Equalizer", "eq bass treble", "Sound"),
                row("Reset equalizer", "flat", "Sound", "Equalizer"),
                page("Colours", "theme palette", "Appearance"),
                row("AMOLED black", "dark mode oled", "Appearance", "Colours"),
                row("Darken the background", "dim", "Layout", "Lyrics"),
                row("Skip silence", "trim gaps", "Sound", "Crossfade and transitions"),
                row("Wi-Fi quality", "wireless", "Playback", "Media quality"),
                page("Vibes", "snow christmas", "Appearance"),
                row("Words rise as they're sung", "lift", "Layout", "Lyrics"));
        return new SettingsSearch.Index(entries, null);
    }

    @Test
    public void foldingIgnoresCaseAccentsAndSymbols() {
        assertEquals("ecran de verrouillage", SettingsSearch.key("Écran de VERROUILLAGE"));
        assertEquals("strasse", SettingsSearch.key("Straße"));
        assertEquals("theyre sung", SettingsSearch.key("they’re   sung!"));
        assertEquals("wi fi", SettingsSearch.key("Wi-Fi"));
        assertEquals("", SettingsSearch.key("  ›  "));
    }

    @Test
    public void foldingKeepsTheOriginOfEveryCharacter() {
        SettingsSearch.Folded folded = SettingsSearch.fold("Ça · ß", false);
        assertEquals("ca ss", folded.text);
        assertArrayEquals(new int[] {0, 1, 2, 5, 5}, folded.origin);
    }

    @Test
    public void britishAndAmericanSpellingsAreOneWord() {
        assertEquals(SettingsSearch.key("Colours"), SettingsSearch.key("colors"));
        assertEquals(SettingsSearch.key("Equaliser"), SettingsSearch.key("equalizer"));
        assertEquals(SettingsSearch.key("Volume levelling"), SettingsSearch.key("volume leveling"));
        assertEquals(SettingsSearch.key("Centre"), SettingsSearch.key("center"));
    }

    @Test
    public void matchPrefersExactThenPrefixThenInsideThenTypo() {
        int exact = SettingsSearch.match("bass", "bass");
        int prefix = SettingsSearch.match("eq", "equalizer");
        int longerPrefix = SettingsSearch.match("equal", "equalizer");
        int inside = SettingsSearch.match("lizer", "equalizer");
        int typo = SettingsSearch.match("crosfade", "crossfade");
        assertEquals(SettingsSearch.EXACT, exact);
        assertTrue(prefix >= SettingsSearch.PREFIX_BASE && prefix < exact);
        assertTrue(longerPrefix > prefix);
        assertEquals(SettingsSearch.INSIDE, inside);
        assertEquals(SettingsSearch.TYPO, typo);
        assertEquals(0, SettingsSearch.match("eq", "frequency"));
        assertEquals(0, SettingsSearch.match("zzzz", "equalizer"));
    }

    @Test
    public void typosAreLimitedByWordLength() {
        assertEquals(1, SettingsSearch.edits("lyircs", "lyrics", 1));
        assertEquals(1, SettingsSearch.edits("lyric", "lyrics", 1));
        assertEquals(2, SettingsSearch.edits("abc", "xyz", 1));
        assertEquals(SettingsSearch.TYPO, SettingsSearch.match("lyircs", "lyrics"));
        assertEquals(0, SettingsSearch.match("lyx", "lyrics"));
        assertEquals(SettingsSearch.TYPO, SettingsSearch.match("equlaizer", "equalizer"));
    }

    @Test
    public void everyQueryWordMustMatch() {
        SettingsSearch.Index index = sample();
        assertEquals(Arrays.asList("Reset equalizer"), titles(index, "reset eq"));
        assertTrue(titles(index, "reset snow").isEmpty());
    }

    @Test
    public void fillerWordsAreOptional() {
        SettingsSearch.Index index = sample();
        assertEquals("Skip silence", titles(index, "how do I skip the silence").get(0));
        // A query made only of filler words still has to match.
        assertEquals("Darken the background", titles(index, "the").get(0));
    }

    @Test
    public void keywordsFindSynonyms() {
        SettingsSearch.Index index = sample();
        assertEquals("AMOLED black", titles(index, "dark").get(0));
        assertEquals("Equalizer", titles(index, "eq").get(0));
        assertEquals("Vibes", titles(index, "Christmas").get(0));
        assertEquals("Colours", titles(index, "colors").get(0));
        assertEquals("Colours", titles(index, "theme").get(0));
    }

    @Test
    public void exactTitleRanksFirstAndPagesBeatTheirRows() {
        SettingsSearch.Index index = sample();
        List<String> found = titles(index, "equalizer");
        assertEquals("Equalizer", found.get(0));
        assertTrue(found.contains("Reset equalizer"));
        assertEquals("Sound", titles(index, "sound").get(0));
    }

    @Test
    public void hyphenatedWordsMatchJoinedAndSplit() {
        SettingsSearch.Index index = sample();
        assertEquals("Wi-Fi quality", titles(index, "wifi").get(0));
        assertEquals("Wi-Fi quality", titles(index, "wi fi").get(0));
        assertEquals("Words rise as they're sung", titles(index, "theyre").get(0));
    }

    @Test
    public void pathWordsNarrowResults() {
        SettingsSearch.Index index = sample();
        List<String> found = titles(index, "sound skip");
        assertEquals(Arrays.asList("Skip silence"), found);
    }

    @Test
    public void emptyOrSymbolQueriesFindNothing() {
        SettingsSearch.Index index = sample();
        assertTrue(index.search("", 10).hits.isEmpty());
        assertTrue(index.search("   ", 10).hits.isEmpty());
        assertTrue(index.search("!?·", 10).hits.isEmpty());
        assertEquals(0, index.search("", 10).total);
    }

    @Test
    public void limitKeepsTheTotal() {
        SettingsSearch.Index index = sample();
        SettingsSearch.Results all = index.search("s", 50);
        SettingsSearch.Results few = index.search("s", 2);
        assertEquals(2, few.hits.size());
        assertEquals(all.total, few.total);
        assertTrue(all.total > 2);
    }

    @Test
    public void translatedAndEnglishTextBothMatch() {
        Map<String, String> spanish = new HashMap<>();
        spanish.put("Equalizer", "Ecualizador");
        spanish.put("Sound", "Sonido");
        SettingsSearch.Index index = new SettingsSearch.Index(Arrays.asList(page("Equalizer", "eq", "Sound")), spanish::get);
        SettingsSearch.Results byTranslation = index.search("ecualiz", 5);
        assertEquals(1, byTranslation.hits.size());
        assertEquals("Ecualizador", byTranslation.hits.get(0).title);
        assertEquals("Sonido", byTranslation.hits.get(0).path);
        assertEquals(1, index.search("equalizer", 5).hits.size());
        assertEquals(1, index.search("sonido", 5).hits.size());
    }

    @Test
    public void pathIsJoinedWithArrows() {
        SettingsSearch.Index index = sample();
        SettingsSearch.Hit hit = index.search("reset equalizer", 1).hits.get(0);
        assertEquals("Sound › Equalizer", hit.path);
        assertEquals("", index.search("sound", 1).hits.get(0).path);
    }

    @Test
    public void rangesMarkTheMatchedLettersInTheShownTitle() {
        SettingsSearch.Index index = sample();
        SettingsSearch.Hit reset = index.search("res equ", 1).hits.get(0);
        assertEquals("Reset equalizer", reset.title);
        assertArrayEquals(new int[] {0, 3, 6, 9}, reset.ranges);
        SettingsSearch.Hit whole = index.search("skip silence", 1).hits.get(0);
        assertArrayEquals(new int[] {0, 4, 5, 12}, whole.ranges);
    }

    @Test
    public void rangesFollowAccentedLetters() {
        SettingsSearch.Index index = new SettingsSearch.Index(Arrays.asList(page("Écran verrouillé", "")), null);
        SettingsSearch.Hit hit = index.search("ecran verrouille", 1).hits.get(0);
        assertArrayEquals(new int[] {0, 5, 6, 16}, hit.ranges);
    }

    @Test
    public void scriptsWithoutSpacesMatchInsideWords() {
        Map<String, String> chinese = new HashMap<>();
        chinese.put("Equalizer", "均衡器设置");
        SettingsSearch.Index index = new SettingsSearch.Index(Arrays.asList(page("Equalizer", "")), chinese::get);
        assertEquals(1, index.search("均衡", 5).hits.size());
        assertEquals(1, index.search("器设", 5).hits.size());
        assertTrue(SettingsSearch.dense("均衡"));
        assertTrue(!SettingsSearch.dense("eq"));
    }

    @Test
    public void translatorFailuresFallBackToEnglish() {
        SettingsSearch.Translator broken = english -> { throw new IllegalStateException("no table"); };
        SettingsSearch.Index index = new SettingsSearch.Index(Arrays.asList(page("Equalizer", "")), broken);
        assertEquals("Equalizer", index.search("eq", 1).hits.get(0).title);
    }
}
