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
package com.music.spotui.plugin.host.dispatch

import com.music.spotui.plugin.api.PluginContract
import com.music.spotui.plugin.api.v1.PluginError
import com.music.spotui.plugin.host.PluginHostError
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies when repeated network failures of one provider for one track count as a miss for
 * that track in [PluginDispatcher].
 */
class NetworkTrackMissTest {

    private fun reported(code: Int, message: String) =
        PluginHostError.PluginReported("ext", PluginError(code = code, message = message))

    @Test
    fun onlyPlainNetworkFailuresAreCounted() {
        assertTrue(PluginDispatcher.isNetworkFailure(reported(PluginContract.ErrorCode.ERROR_NETWORK, "could not reach the service")))
        assertFalse(PluginDispatcher.isNetworkFailure(reported(PluginContract.ErrorCode.ERROR_NETWORK, "request timed out")))
        assertFalse(PluginDispatcher.isNetworkFailure(reported(PluginContract.ErrorCode.ERROR_NETWORK, "device is offline")))
        assertFalse(PluginDispatcher.isNetworkFailure(reported(PluginContract.ErrorCode.ERROR_NOT_FOUND, "no match")))
    }

    @Test
    fun aSecondFailureWhileTheProviderServesOtherTracksIsAMiss() {
        val now = 10_000_000L
        assertTrue(PluginDispatcher.isRepeatedNetworkFailure(now - 120_000L, now - 600_000L, now))
    }

    @Test
    fun aFirstFailureIsNotAMiss() {
        val now = 10_000_000L
        assertFalse(PluginDispatcher.isRepeatedNetworkFailure(null, now - 60_000L, now))
    }

    @Test
    fun anOldFailureOrNoRecentSuccessIsNotAMiss() {
        val now = 100_000_000L
        assertFalse(PluginDispatcher.isRepeatedNetworkFailure(now - 31 * 60_000L, now - 60_000L, now))
        assertFalse(PluginDispatcher.isRepeatedNetworkFailure(now - 60_000L, null, now))
        assertFalse(PluginDispatcher.isRepeatedNetworkFailure(now - 60_000L, now - 7 * 60 * 60_000L, now))
    }
}
