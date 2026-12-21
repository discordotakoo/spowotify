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
package com.music.spotui.plugin.host.registry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Checks the rule that decides which installed sources one order asks: any number, with Direct
 * and YouTube always among them, sources the listener removed kept out, and new installs joining
 * at the end.
 */
class ProviderLineupTest {
    private val direct = ProviderDefaults.DIRECT_ID
    private val youtube = ProviderDefaults.YOUTUBE_ID
    private val others = (1..7).map { "ext.$it" }

    @Test
    fun savedOrderIsKeptWithoutALimitOnTheNumberOfSources() {
        val saved = others + listOf(direct, youtube)
        val lineup = ProviderLineup.arrange(saved, emptyList(), available = saved)
        assertEquals(saved, lineup.active)
        assertTrue(lineup.spare.isEmpty())
    }

    @Test
    fun directAndYouTubeKeepTheirPlaceInTheSavedSequence() {
        val saved = listOf(youtube, "ext.1", direct, "ext.2")
        val lineup = ProviderLineup.arrange(saved, emptyList(), available = saved)
        assertEquals(saved, lineup.active)
    }

    @Test
    fun alwaysIncludedSourcesCannotBeLeftOut() {
        val saved = listOf("ext.1")
        val lineup = ProviderLineup.arrange(
            saved, emptyList(),
            available = listOf("ext.1", direct, youtube),
            leftOut = setOf(direct, youtube),
        )
        assertEquals(listOf("ext.1", direct, youtube), lineup.active)
    }

    @Test
    fun leftOutSourcesStayOutAndNewInstallsJoinWhileThereIsRoom() {
        val saved = listOf("ext.1", direct, youtube)
        val lineup = ProviderLineup.arrange(
            saved, emptyList(),
            available = listOf("ext.1", "ext.2", "ext.3", direct, youtube),
            leftOut = setOf("ext.2"),
        )
        // ext.3 was never listed or removed, so it joins at the end; ext.2 was removed.
        assertEquals(listOf("ext.1", direct, youtube, "ext.3"), lineup.active)
        assertEquals(listOf("ext.2"), lineup.spare)
    }

    @Test
    fun aNewInstallJoinsALongOrderAtTheEnd() {
        val saved = listOf("ext.1", "ext.2", "ext.3", "ext.4", direct, youtube)
        val lineup = ProviderLineup.arrange(saved, emptyList(), available = saved + "ext.5")
        assertEquals(saved + "ext.5", lineup.active)
        assertTrue(lineup.spare.isEmpty())
    }

    @Test
    fun withoutASavedOrderTheSeedLeadsAndUninstalledSourcesAreIgnored() {
        val lineup = ProviderLineup.arrange(
            saved = null,
            seed = listOf("ext.9", "ext.2", direct, youtube),
            available = listOf(direct, "ext.1", "ext.2", youtube),
            leftOut = setOf("ext.1"),
        )
        // The seed's sources that are installed lead; a removed source stays out.
        assertEquals(listOf("ext.2", direct, youtube), lineup.active)
        assertEquals(listOf("ext.1"), lineup.spare)
    }

    @Test
    fun aMissingYouTubeIsLeftOutAndTheRestIsKept() {
        val saved = others.take(6) + direct
        val lineup = ProviderLineup.arrange(saved, emptyList(), available = saved)
        assertEquals(saved, lineup.active)
        assertTrue(lineup.spare.isEmpty())
    }
}
