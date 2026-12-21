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
package com.music.spotui.audiobook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudiobookMatchTest {
    private fun book(id: String, title: String, surname: String, language: String = "English", seconds: Long = 3600, also: String? = null) =
        LibriVoxBook(id, title, listOfNotNull(LibriVoxAuthor("", surname), also?.let { LibriVoxAuthor("", it) }), "", language, seconds, "", "", "")

    @Test
    fun coreDropsArticlesEditionWordsSubtitlesAndBrackets() {
        assertEquals(listOf("pride", "and", "prejudice"), AudiobookMatch.core("Pride and Prejudice (Unabridged)"))
        assertEquals(listOf("adventures", "of", "sherlock", "holmes"), AudiobookMatch.core("The Adventures of Sherlock Holmes"))
        assertEquals(listOf("frankenstein"), AudiobookMatch.core("Frankenstein; or, The Modern Prometheus"))
        assertEquals(listOf("moby", "dick"), AudiobookMatch.core("Moby-Dick, or the Whale"))
        assertEquals(listOf("time", "machine"), AudiobookMatch.core("The Time Machine: Classic Edition"))
        assertEquals(listOf("emma"), AudiobookMatch.core("Emma Unabridged"))
        assertEquals(listOf("jane", "eyre"), AudiobookMatch.core("Jane Eyre [Annotated]"))
    }

    @Test
    fun titlesAgreeAcrossEditionsAndVersions() {
        assertEquals(1.0, AudiobookMatch.titleScore("Pride and Prejudice (Unabridged)", "Pride and Prejudice (version 3)"), 0.0)
        assertEquals(1.0, AudiobookMatch.titleScore("Alice’s Adventures in Wonderland", "Alice's Adventures in Wonderland"), 0.0)
        assertEquals(1.0, AudiobookMatch.titleScore("Strange Case of Dr Jekyll and Mr Hyde", "Strange Case of Dr. Jekyll and Mr. Hyde"), 0.0)
        assertEquals(0.0, AudiobookMatch.titleScore("Pride and Prejudice and Zombies", "Pride and Prejudice"), 0.0)
        assertEquals(0.0, AudiobookMatch.titleScore("Emma", "Emma's Secret"), 0.0)
        assertEquals(0.0, AudiobookMatch.titleScore("Dracula's Guest", "Dracula"), 0.0)
    }

    @Test
    fun authorsMatchBySurnameWithAccentsFolded() {
        assertEquals(true, AudiobookMatch.authorMatches(listOf("Charlotte Brontë"), listOf("Bronte")))
        assertEquals(true, AudiobookMatch.authorMatches(listOf("H. G. Wells"), listOf("Wells")))
        assertEquals(false, AudiobookMatch.authorMatches(listOf("Seth Grahame-Smith"), listOf("Austen")))
        assertNull(AudiobookMatch.authorMatches(emptyList(), listOf("Austen")))
    }

    @Test
    fun recordingAuthorsMatchByWholeSurnameAndFirstName() {
        // LibriVox adds the name in its original script to some authors.
        val sunTzu = listOf(LibriVoxAuthor("", "Sun Tzu 孙武"))
        val laoTzu = listOf(LibriVoxAuthor("Lao", "Tzu"))
        assertEquals(true, AudiobookMatch.recordingAuthorMatches(listOf("Sun Tzu"), sunTzu))
        assertEquals(false, AudiobookMatch.recordingAuthorMatches(listOf("Sun Tzu"), laoTzu))
        assertEquals(true, AudiobookMatch.recordingAuthorMatches(listOf("Lao Tzu"), laoTzu))
        // First names agree by a word or an initial; a catalog name with only the surname agrees.
        val doyle = listOf(LibriVoxAuthor("Arthur Conan", "Doyle"))
        assertEquals(true, AudiobookMatch.recordingAuthorMatches(listOf("Sir Arthur Conan Doyle"), doyle))
        assertEquals(true, AudiobookMatch.recordingAuthorMatches(listOf("A. C. Doyle"), doyle))
        assertEquals(false, AudiobookMatch.recordingAuthorMatches(listOf("Roddy Doyle"), doyle))
        assertEquals(true, AudiobookMatch.recordingAuthorMatches(listOf("H. G. Wells"), listOf(LibriVoxAuthor("Herbert George", "Wells"))))
        assertEquals(true, AudiobookMatch.recordingAuthorMatches(listOf("Homer"), listOf(LibriVoxAuthor("", "Homer"))))
        assertEquals(true, AudiobookMatch.recordingAuthorMatches(listOf("Charlotte Brontë"), listOf(LibriVoxAuthor("Charlotte", "Bronte"))))
        assertNull(AudiobookMatch.recordingAuthorMatches(emptyList(), laoTzu))
    }

    @Test
    fun rankFindsTheArtOfWarAndNotAnotherTzu() {
        val candidates = listOf(
            LibriVoxBook("119", "Art of War", listOf(LibriVoxAuthor("", "Sun Tzu 孙武")), "", "English", 4334, "", "", ""),
            LibriVoxBook("1184", "Tao Te Ching", listOf(LibriVoxAuthor("Lao", "Tzu")), "", "English", 3000, "", "", ""),
        )
        assertEquals(listOf("119"), AudiobookMatch.rank("The Art of War", listOf("Sun Tzu"), candidates, "English").map { it.id })
    }

    @Test
    fun rankPrefersTheListenersLanguageAndSoloReadingsAndSkipsUnfinishedOnes() {
        val candidates = listOf(
            book("253", "Pride and Prejudice", "Austen"),
            book("5349", "Pride and Prejudice (version 6, dramatic reading)", "Austen"),
            book("4023", "Pride and Prejudice (version 4)", "Austen"),
            book("22765", "Pride and Prejudice", "Austen", seconds = 0),
            // An adaptation by a second author shares the main title; it is offered after the novel.
            book("6415", "Pride and Prejudice: A Play", "Austen", also = "Mackaye"),
            book("9000", "Stolz und Vorurteil", "Austen", language = "German"),
            book("9001", "Pride and Prejudice", "Austen", language = "French"),
        )
        val ranked = AudiobookMatch.rank("Pride and Prejudice (Unabridged)", listOf("Jane Austen"), candidates, "English")
        assertEquals(listOf("4023", "253", "6415", "5349"), ranked.map { it.id })
    }

    @Test
    fun rankRejectsAnotherAuthorsBookOfTheSameName() {
        val candidates = listOf(book("1", "The Secret Garden", "Burnett"))
        assertTrue(AudiobookMatch.rank("The Secret Garden", listOf("Someone Else"), candidates, "English").isEmpty())
        // Without a catalog author only an exact title is accepted.
        assertEquals(1, AudiobookMatch.rank("The Secret Garden", emptyList(), candidates, "English").size)
        assertTrue(AudiobookMatch.rank("Secret Garden Revisited", emptyList(), candidates, "English").isEmpty())
    }

    @Test
    fun searchPrefixUsesTheFirstCoreWords() {
        assertEquals("adventures of sherlock holmes", AudiobookMatch.searchPrefix("The Adventures of Sherlock Holmes (Unabridged)"))
        assertEquals("twenty thousand leagues under", AudiobookMatch.searchPrefix("Twenty Thousand Leagues Under the Sea"))
    }

    @Test
    fun dramaticReadingsAreRecognised() {
        assertTrue(AudiobookMatch.isDramatic("Hound of the Baskervilles (version 5 dramatic reading)"))
        assertFalse(AudiobookMatch.isDramatic("Hound of the Baskervilles (version 2)"))
    }

    @Test
    fun publisherEditionsComeBeforeRepeatUploads() {
        val title = "The Adventures of Sherlock Holmes"
        assertTrue(AudiobookMatch.editionScore(title, title) > AudiobookMatch.editionScore("$title (Version 2)", title))
        assertTrue(AudiobookMatch.editionScore("Adventures of Sherlock Holmes", title) >
            AudiobookMatch.editionScore("$title (Dramatic Reading)", title))
        assertTrue(AudiobookMatch.editionScore(title, title) > AudiobookMatch.editionScore("Adventures of Sherlock Holmes", title))
    }

    @Test
    fun aboutTextLeavesOutLeadingCreditLines() {
        val text = "Author(s): Jane Austen\nNarrator(s): Kate Redding\n\nAcclaimed to be the greatest novel."
        assertEquals("Acclaimed to be the greatest novel.", AudiobookMatch.aboutText(text))
        // A sentence that names the author without a label is kept.
        val sentence = "Written by Jane Austen in 1813, the novel follows Elizabeth Bennet."
        assertEquals(sentence, AudiobookMatch.aboutText(sentence))
        assertEquals("", AudiobookMatch.aboutText("Read by: Someone"))
        // A first line that only names the reader is left out; a sentence about the reading is kept.
        assertEquals("The most widely read mystery.", AudiobookMatch.aboutText("Read by Dan Stevens\nThe most widely read mystery."))
        val reading = "Read by the author. A memoir of the war years."
        assertEquals(reading, AudiobookMatch.aboutText(reading))
        // A reader's name run into the first sentence is removed when the catalog names that reader.
        val glued = "Author(s): Agatha Christie\nNarrator(s): Dan Stevens\nRead by Dan StevensThe most widely read mystery."
        assertEquals("The most widely read mystery.", AudiobookMatch.aboutText(glued, listOf("Dan Stevens")))
        assertEquals("Read by Dan StevensThe most widely read mystery.", AudiobookMatch.aboutText(glued))
    }

    @Test
    fun languageNamesFollowTheAppLanguage() {
        assertEquals("German", AudiobookMatch.languageName("de"))
        assertEquals("Portuguese", AudiobookMatch.languageName("pt-BR"))
        assertEquals("English", AudiobookMatch.languageName("en"))
        assertEquals("English", AudiobookMatch.languageName("ko"))
    }
}
