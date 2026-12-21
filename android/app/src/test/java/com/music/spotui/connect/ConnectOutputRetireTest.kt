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

package com.music.spotui.connect

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Review M45: at an account change the Spotify Connect output chosen by the previous account is
 * forgotten without a command to the device, a paired Spowotify TV stays the output, and a
 * transfer answered after the change is recognised as stale by its account mark.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConnectOutputRetireTest {

    @After
    fun tearDown() {
        ConnectState.clearExternalRemote()
    }

    @Test
    fun accountChangeForgetsTheConnectOutputAndMarksOlderTransfersStale() {
        ConnectState.setExternalRemote("speaker-a", "Kitchen speaker", "Speaker")
        val mark = ConnectState.accountMark()
        assertFalse(ConnectState.accountChanged(mark))

        ConnectState.forgetAccountRemote()
        assertNull("the previous account's device is no longer the output", ConnectState.remote())
        assertTrue("a transfer started before the change is stale", ConnectState.accountChanged(mark))
    }

    @Test
    fun pairedTvStaysTheOutputAcrossAnAccountChange() {
        val id = com.music.spotui.tvsync.TvCast.OUTPUT_PREFIX + "tv-1"
        ConnectState.setExternalRemote(id, "Living room TV", com.music.spotui.tvsync.TvCast.OUTPUT_TYPE)
        ConnectState.forgetAccountRemote()
        assertEquals(id, ConnectState.remote()?.id)
    }
}
