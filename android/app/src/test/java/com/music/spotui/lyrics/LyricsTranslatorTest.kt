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

package com.music.spotui.lyrics

import com.music.spotui.lyrics.studio.parseStudioLines
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks lyric translation: batching, row alignment, file translations and the stored cache. */
class LyricsTranslatorTest {

    private fun lyrics(vararg lines: String, translations: Map<Int, String> = emptyMap(), lang: String = ""): JSONObject {
        val array = JSONArray()
        lines.forEachIndexed { index, text ->
            val line = JSONObject().put("text", text).put("start", index * 1000L).put("end", index * 1000L + 900)
            translations[index]?.let { line.put("translation", it) }
            array.put(line)
        }
        val data = JSONObject().put("mode", "Line").put("lines", array)
        if (lang.isNotEmpty()) data.put("translationLang", lang)
        return data
    }

    @Test
    fun appLanguagesMapToTranslatorTags() {
        assertEquals("en", LyricsTranslator.translatorTag("en-US"))
        assertEquals("pt", LyricsTranslator.translatorTag("pt-BR"))
        assertEquals("pt-PT", LyricsTranslator.translatorTag("pt_PT"))
        assertEquals("zh-TW", LyricsTranslator.translatorTag("zh-TW"))
        assertEquals("zh-CN", LyricsTranslator.translatorTag("zh"))
        assertEquals("id", LyricsTranslator.translatorTag("in"))
        assertEquals("he", LyricsTranslator.translatorTag("iw"))
        assertEquals("en", LyricsTranslator.translatorTag(""))
    }

    @Test
    fun sameLanguageIgnoresRegionsButNotChineseScripts() {
        assertTrue(LyricsTranslator.sameLanguage("en-GB", "en"))
        assertTrue(LyricsTranslator.sameLanguage("pt-BR", "pt"))
        assertFalse(LyricsTranslator.sameLanguage("zh-CN", "zh-TW"))
        assertFalse(LyricsTranslator.sameLanguage("es", "en"))
        assertFalse(LyricsTranslator.sameLanguage("", "en"))
    }

    @Test
    fun wholeSongGoesInOneRequestAndRowsStayAligned() {
        val requests = ArrayList<String>()
        val result = LyricsTranslator.translateLines(listOf("Hola", "", "♪", "Adiós"), "en") { text, _ ->
            requests += text
            LyricsTranslator.Response(text.split("\n").joinToString("\n") { "EN:$it" }, "es")
        }
        assertNotNull(result)
        assertEquals(1, requests.size)
        assertEquals("Hola\nAdiós", requests[0])
        assertEquals(listOf("EN:Hola", "", "", "EN:Adiós"), result!!.lines)
        assertEquals("es", result.sourceLanguage)
    }

    @Test
    fun lostRowBoundariesAreRejected() {
        val result = LyricsTranslator.translateLines(listOf("one", "two", "three"), "de") { _, _ ->
            LyricsTranslator.Response("eins zwei\ndrei", "en")
        }
        assertNull(result)
    }

    @Test
    fun longSongsAreSplitAtLineEnds() {
        val line = "x".repeat(1000)
        val lines = List(10) { "$line$it" }
        var calls = 0
        val result = LyricsTranslator.translateLines(lines, "fr") { text, _ ->
            calls++
            assertTrue(text.length <= LyricsTranslator.MAX_REQUEST_CHARS)
            LyricsTranslator.Response(text, "en")
        }
        assertTrue(calls > 1)
        assertEquals(lines, result!!.lines)
    }

    @Test
    fun responseIsParsedFromTheEndpointFormat() {
        val body = """[[["Hello my love\n","Hola mi amor\n",null,null,3],["Where are you?","¿Dónde estás?",null,null,3]],null,"es"]"""
        val response = LyricsTranslator.parseResponse(body)
        assertEquals("Hello my love\nWhere are you?", response!!.text)
        assertEquals("es", response.sourceLanguage)
        assertNull(LyricsTranslator.parseResponse("not json"))
    }

    @Test
    fun fileTranslationInTheTargetLanguageIsShown() {
        val data = lyrics("Hola", "Adiós", translations = mapOf(0 to "Hello", 1 to "Goodbye"), lang = "en")
        val shown = LyricsTranslator.decorate(data, true, "en", null, "none")!!
        assertEquals("Hello", shown.getJSONArray("lines").getJSONObject(0).getString("translation"))
        assertEquals("file", shown.getJSONObject("translationInfo").getString("state"))
    }

    @Test
    fun fileTranslationInAnotherLanguageGivesWayToTheStoredMachineTranslation() {
        val data = lyrics("恋", "夢", translations = mapOf(0 to "爱", 1 to "梦"), lang = "zh-CN")
        val stored = JSONObject().put("digest", LyricsTranslator.digest(LyricsTranslator.leadTexts(data)))
            .put("from", "ja").put("lines", JSONArray(listOf("Love", "Dream")))
        val shown = LyricsTranslator.decorate(data, true, "en", stored, "none")!!
        val lines = shown.getJSONArray("lines")
        assertEquals("Love", lines.getJSONObject(0).getString("translation"))
        assertEquals("Dream", lines.getJSONObject(1).getString("translation"))
        assertEquals("machine", shown.getJSONObject("translationInfo").getString("state"))
    }

    @Test
    fun storedTranslationForOtherLyricsIsIgnored() {
        val data = lyrics("Hola", "Adiós")
        val stored = JSONObject().put("digest", "different").put("from", "es").put("lines", JSONArray(listOf("Hello", "Bye")))
        val shown = LyricsTranslator.decorate(data, true, "en", stored, "loading")!!
        assertFalse(shown.getJSONArray("lines").getJSONObject(0).has("translation"))
        assertEquals("loading", shown.getJSONObject("translationInfo").getString("state"))
    }

    @Test
    fun songsAlreadyInTheTargetLanguageShowNoTranslation() {
        val data = lyrics("Hello", "Goodbye")
        val stored = JSONObject().put("digest", LyricsTranslator.digest(LyricsTranslator.leadTexts(data)))
            .put("from", "en").put("same", true).put("lines", JSONArray(listOf("Hello", "Goodbye")))
        val shown = LyricsTranslator.decorate(data, true, "en", stored, "none")!!
        assertFalse(shown.getJSONArray("lines").getJSONObject(0).has("translation"))
        assertEquals("same", shown.getJSONObject("translationInfo").getString("state"))
    }

    @Test
    fun unchangedRowsOfMixedSongsAreNotRepeated() {
        val data = lyrics("사랑해", "Baby")
        val stored = JSONObject().put("digest", LyricsTranslator.digest(LyricsTranslator.leadTexts(data)))
            .put("from", "ko").put("lines", JSONArray(listOf("I love you", "baby")))
        val lines = LyricsTranslator.decorate(data, true, "en", stored, "none")!!.getJSONArray("lines")
        assertEquals("I love you", lines.getJSONObject(0).getString("translation"))
        assertFalse(lines.getJSONObject(1).has("translation"))
    }

    @Test
    fun translationOffRemovesFileTranslations() {
        val data = lyrics("Hola", translations = mapOf(0 to "Hello"))
        val shown = LyricsTranslator.decorate(data, false, "en", null, "")!!
        assertFalse(shown.getJSONArray("lines").getJSONObject(0).has("translation"))
        assertFalse(shown.has("translationInfo"))
    }

    @Test
    fun notesDescribeTheTranslation() {
        assertEquals("Translated from Spanish by Google Translate",
            LyricsTranslator.note(JSONObject().put("state", "machine").put("from", "es").put("to", "en")))
        assertEquals("These lyrics are already in English", LyricsTranslator.note(JSONObject().put("state", "same").put("to", "en")))
        assertEquals("", LyricsTranslator.note(null))
    }

    @Test
    fun studioLinesCarryTheTranslation() {
        val data = lyrics("Hola", "Adiós", translations = mapOf(0 to "Hello"))
        val lines = parseStudioLines(data, romanized = false)
        assertEquals("Hello", lines[0].translation)
        assertNull(lines[1].translation)
    }
}
