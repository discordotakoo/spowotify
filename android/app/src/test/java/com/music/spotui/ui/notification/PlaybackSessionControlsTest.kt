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

package com.music.spotui.ui.notification

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unit tests for media session transport command rules, button slots and duration fallback. */
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackSessionControlsTest {

    @Test
    fun forcedTransportCommandsAlwaysIncludeNextAndPreviousVariants() {
        assertTrue(isForcedSessionTransportCommand(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(isForcedSessionTransportCommand(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
        assertTrue(isForcedSessionTransportCommand(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertTrue(isForcedSessionTransportCommand(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
        assertFalse(isForcedSessionTransportCommand(Player.COMMAND_PLAY_PAUSE))
        assertFalse(isForcedSessionTransportCommand(Player.COMMAND_SEEK_BACK))
        assertFalse(isForcedSessionTransportCommand(Player.COMMAND_SEEK_FORWARD))
    }

    @Test
    fun customButtonSlotsNeverOccupyPrimaryTransportSlots() {
        assertArrayEquals(
            intArrayOf(CommandButton.SLOT_OVERFLOW),
            sanitizeSecondaryButtonSlots(intArrayOf(CommandButton.SLOT_BACK, CommandButton.SLOT_FORWARD)),
        )
        assertArrayEquals(
            intArrayOf(CommandButton.SLOT_OVERFLOW),
            sanitizeSecondaryButtonSlots(intArrayOf(CommandButton.SLOT_CENTRAL)),
        )
        assertArrayEquals(
            intArrayOf(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW),
            sanitizeSecondaryButtonSlots(
                intArrayOf(CommandButton.SLOT_BACK, CommandButton.SLOT_BACK_SECONDARY),
            ),
        )
        assertArrayEquals(
            intArrayOf(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW),
            sanitizeSecondaryButtonSlots(
                intArrayOf(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW),
            ),
        )
        assertArrayEquals(
            intArrayOf(CommandButton.SLOT_OVERFLOW),
            sanitizeSecondaryButtonSlots(intArrayOf()),
        )
    }

    @Test
    fun durationFallsBackToCatalogLengthUntilPlayerReportsLength() {
        assertEquals(214_000L, resolveSessionDurationMs(C.TIME_UNSET, 214_000))
        assertEquals(214_000L, resolveSessionDurationMs(0L, 214_000))
        assertEquals(198_500L, resolveSessionDurationMs(198_500L, 214_000))
        assertEquals(C.TIME_UNSET, resolveSessionDurationMs(C.TIME_UNSET, 0))
    }
}
