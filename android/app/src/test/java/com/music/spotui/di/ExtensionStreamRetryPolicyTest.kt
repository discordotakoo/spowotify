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

package com.music.spotui.di

import androidx.media3.common.C
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Checks how often an extension stream is retried after its server answers with an error. */
class ExtensionStreamRetryPolicyTest {

    @Test
    fun anErrorStatusIsRetriedOnceThenHandedToTheNextSource() {
        assertEquals(ExtensionStreamRetryPolicy.RETRY_AFTER_SERVER_ERROR_MS, ExtensionStreamRetryPolicy.retryDelayMs(502, 1))
        assertEquals(C.TIME_UNSET, ExtensionStreamRetryPolicy.retryDelayMs(502, 2))
        assertEquals(C.TIME_UNSET, ExtensionStreamRetryPolicy.retryDelayMs(403, 3))
    }

    @Test
    fun otherFailuresKeepThePlayersOwnRetries() {
        assertNull(ExtensionStreamRetryPolicy.retryDelayMs(null, 1))
        assertNull(ExtensionStreamRetryPolicy.retryDelayMs(null, 5))
        assertNull(ExtensionStreamRetryPolicy.serverStatus(IOException("connection reset", IOException("socket closed"))))
        assertNull(ExtensionStreamRetryPolicy.serverStatus(null))
    }
}
