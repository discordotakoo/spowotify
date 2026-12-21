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
package com.music.spotui.plugin.host.binding

import com.music.spotui.plugin.api.v1.PluginStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SignInMemoryTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun status(signedIn: Boolean) = PluginStatus(ready = true, authenticated = signedIn)

    @Test
    fun keepsTheLastReportedStateAcrossRestarts() {
        val file = folder.root.resolve("plugin-signed-in.txt")
        val first = SignInMemory(file)
        assertNull(first.lastKnown("flac"))

        first.update(mapOf("flac" to status(true), "other" to status(false)))
        val restarted = SignInMemory(file)
        assertEquals(true, restarted.lastKnown("flac"))
        assertEquals(false, restarted.lastKnown("other"))
        assertNull(restarted.lastKnown("never"))
    }

    @Test
    fun aDroppedStatusKeepsTheRecordAndASignOutReplacesIt() {
        val file = folder.root.resolve("plugin-signed-in.txt")
        val memory = SignInMemory(file)
        memory.update(mapOf("flac" to status(true)))

        // The host drops a status to read it again; that is not a sign-out.
        memory.update(emptyMap())
        assertEquals(true, SignInMemory(file).lastKnown("flac"))

        memory.update(mapOf("flac" to status(false)))
        assertEquals(false, SignInMemory(file).lastKnown("flac"))
    }
}
