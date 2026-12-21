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

package com.music.spotui.connect.protocol

import com.music.spotui.connect.ConnectCommandType
import com.music.spotui.connect.ConnectDeviceName
import com.music.spotui.connect.core.RemoteCommandParser
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GitHub issue 4: a desktop Spotify client hands its playback over as a protobuf `TransferState`
 * in the transfer command's `data`. The receiving player must start that track at that position.
 */
class TransferStateTest {

    private val trackId = "4Do4JWdvKWwIAuR0e931Zb"

    private fun state(paused: Boolean, timestamp: Long, position: Long, byGid: Boolean = false): String {
        val track = if (byGid) {
            ProtoWriter().bytes(3, gidOf(trackId))
        } else {
            ProtoWriter().string(1, "spotify:track:$trackId")
        }
        val playback = ProtoWriter()
            .varint(1, timestamp)
            .varint(2, position)
            .double(3, 1.0)
            .bool(4, paused)
            .message(5, track)
        val session = ProtoWriter().message(2, ProtoWriter().string(1, "spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"))
        val options = ProtoWriter().bool(1, true).bool(2, false).bool(3, true)
        val bytes = ProtoWriter().message(1, options).message(2, playback).message(3, session).toByteArray()
        return Base64.getEncoder().encodeToString(bytes)
    }

    @Test
    fun playingStateMovesOnByTheTimeSinceItWasTaken() {
        val decoded = TransferState.decode(state(paused = false, timestamp = 1_000_000L, position = 30_000L), 1_004_000L)!!
        assertEquals(trackId, decoded.trackId)
        assertEquals(34_000L, decoded.positionMs)
        assertFalse(decoded.paused)
        assertEquals("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M", decoded.contextUri)
        assertTrue(decoded.shuffle)
        assertTrue(decoded.repeatTrack)
        assertFalse(decoded.repeatContext)
    }

    @Test
    fun pausedStateKeepsItsPositionAndTrackIdComesFromGid() {
        val decoded = TransferState.decode(state(paused = true, timestamp = 1_000L, position = 12_345L, byGid = true), 999_999L)!!
        assertEquals(trackId, decoded.trackId)
        assertEquals(12_345L, decoded.positionMs)
        assertTrue(decoded.paused)
    }

    @Test
    fun transferCommandCarriesTheHandedOverTrack() {
        val command = RemoteCommandParser.mapEndpoint(
            "transfer",
            JsonCodec.obj(
                "data" to state(paused = true, timestamp = System.currentTimeMillis(), position = 61_000L),
                "options" to JsonCodec.obj("restore_paused" to "restore"),
            ),
        )!!
        assertEquals(ConnectCommandType.TRANSFER, command.commandType)
        assertEquals("spotify:track:$trackId", command.trackUri)
        assertEquals(trackId, command.spotifyTrackId)
        assertEquals(61_000L, command.positionMs)
        assertTrue(command.boolValue)
    }

    @Test
    fun emptyOrBrokenDataIsIgnored() {
        assertNull(TransferState.decode(null, 0L))
        assertNull(TransferState.decode("!!!", 0L))
        val command = RemoteCommandParser.mapEndpoint("transfer", JsonCodec.obj("options" to JsonCodec.obj()))!!
        assertNull(command.trackUri)
    }

    @Test
    fun deviceNameUsesMakerAndModel() {
        assertEquals("Samsung SM-A175F", ConnectDeviceName.modelName("samsung", "SM-A175F"))
        assertEquals("Google Pixel 7a", ConnectDeviceName.modelName("Google", "Pixel 7a"))
        assertEquals("OnePlus 12", ConnectDeviceName.modelName("OnePlus", "OnePlus 12"))
        assertNull(ConnectDeviceName.clean("  "))
    }

    private fun gidOf(id: String): ByteArray {
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        var value = java.math.BigInteger.ZERO
        for (c in id) value = value.multiply(java.math.BigInteger.valueOf(62)).add(java.math.BigInteger.valueOf(alphabet.indexOf(c).toLong()))
        val raw = value.toByteArray()
        val out = ByteArray(16)
        val copy = raw.takeLast(16).toByteArray()
        System.arraycopy(copy, 0, out, 16 - copy.size, copy.size)
        return out
    }
}
