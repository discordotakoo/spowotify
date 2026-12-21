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

package com.music.spotui.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Neon review N5: a Canvas that has not shown its first frame is not mounted while full-screen
 * lyrics cover Now Playing (after a track change, or after the activity was recreated with the
 * lyrics open), so no video decodes behind them. It is mounted again when the lyrics close.
 */
class CanvasMountTest {
    @Test
    fun aCanvasWaitingForItsFirstFrameIsNotMountedUnderFullScreenLyrics() {
        assertFalse(canvasMountedFor(renderCanvas = true, parked = false, lyricsCover = true, showCanvas = null))
    }

    @Test
    fun theSameCanvasIsMountedWhenTheLyricsClose() {
        assertTrue(canvasMountedFor(renderCanvas = true, parked = false, lyricsCover = false, showCanvas = null))
    }

    @Test
    fun aShowingCanvasStaysMountedUnderTheLyricsUntilItIsParked() {
        assertTrue(canvasMountedFor(renderCanvas = true, parked = false, lyricsCover = true, showCanvas = true))
        assertFalse(canvasMountedFor(renderCanvas = true, parked = true, lyricsCover = true, showCanvas = true))
    }

    @Test
    fun nothingIsMountedWithoutACanvasToRender() {
        assertFalse(canvasMountedFor(renderCanvas = false, parked = false, lyricsCover = false, showCanvas = null))
    }
}
