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
package com.music.spotui.cast

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/**
 * One message of the Cast V2 protocol: a sender id, a receiver id, a namespace and a JSON text
 * payload. Binary payloads are not used by the media namespaces and are skipped when read.
 */
data class CastFrame(
    val source: String,
    val destination: String,
    val namespace: String,
    val payload: String,
)

/**
 * Writes and reads [CastFrame]s in the Cast V2 wire format: each message is the protobuf encoding
 * of `CastMessage` (protocol version, source id, destination id, namespace, payload type and
 * payload) preceded by its length as a 4-byte big-endian integer.
 */
object CastWire {

    /** The largest message accepted from a receiver. Status messages are a few kilobytes. */
    const val MAX_MESSAGE_BYTES = 64 * 1024

    private const val WIRE_VARINT = 0
    private const val WIRE_LENGTH = 2

    /** The protobuf encoding of [frame], without the length prefix. */
    fun encode(frame: CastFrame): ByteArray {
        val out = ByteArrayOutputStream(64 + frame.payload.length)
        writeTag(out, 1, WIRE_VARINT); writeVarint(out, 0L) // protocol_version CASTV2_1_0
        writeString(out, 2, frame.source)
        writeString(out, 3, frame.destination)
        writeString(out, 4, frame.namespace)
        writeTag(out, 5, WIRE_VARINT); writeVarint(out, 0L) // payload_type STRING
        writeString(out, 6, frame.payload)
        return out.toByteArray()
    }

    /** Reads a protobuf `CastMessage`, or returns null when it carries no text payload. */
    fun decode(bytes: ByteArray): CastFrame? {
        var source = ""
        var destination = ""
        var namespace = ""
        var payload: String? = null
        var at = 0
        while (at < bytes.size) {
            val (key, afterKey) = readVarint(bytes, at)
            at = afterKey
            val field = (key ushr 3).toInt()
            when ((key and 7L).toInt()) {
                WIRE_VARINT -> at = readVarint(bytes, at).second
                WIRE_LENGTH -> {
                    val (length, afterLength) = readVarint(bytes, at)
                    if (length < 0 || afterLength + length > bytes.size) throw IOException("Truncated Cast message")
                    val text = String(bytes, afterLength, length.toInt(), StandardCharsets.UTF_8)
                    when (field) {
                        2 -> source = text
                        3 -> destination = text
                        4 -> namespace = text
                        6 -> payload = text
                    }
                    at = afterLength + length.toInt()
                }
                1 -> at += 8
                5 -> at += 4
                else -> throw IOException("Unknown wire type in Cast message")
            }
        }
        return payload?.let { CastFrame(source, destination, namespace, it) }
    }

    /** Writes [frame] with its length prefix. The caller serialises writes on one stream. */
    fun write(output: OutputStream, frame: CastFrame) {
        val body = encode(frame)
        val prefix = byteArrayOf(
            (body.size ushr 24).toByte(),
            (body.size ushr 16).toByte(),
            (body.size ushr 8).toByte(),
            body.size.toByte(),
        )
        output.write(prefix)
        output.write(body)
        output.flush()
    }

    /**
     * Reads the next frame. Frames without a text payload are skipped. Throws [EOFException]
     * when the receiver closes the connection.
     */
    fun read(input: DataInputStream): CastFrame {
        while (true) {
            val length = input.readInt()
            if (length < 0 || length > MAX_MESSAGE_BYTES) throw IOException("Cast message of $length bytes")
            val body = ByteArray(length)
            input.readFully(body)
            decode(body)?.let { return it }
        }
    }

    private fun writeTag(out: ByteArrayOutputStream, field: Int, wire: Int) = writeVarint(out, ((field shl 3) or wire).toLong())

    private fun writeString(out: ByteArrayOutputStream, field: Int, value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        writeTag(out, field, WIRE_LENGTH)
        writeVarint(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    private fun readVarint(bytes: ByteArray, start: Int): Pair<Long, Int> {
        var result = 0L
        var shift = 0
        var at = start
        while (true) {
            if (at >= bytes.size || shift > 63) throw IOException("Truncated varint in Cast message")
            val b = bytes[at++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result to at
            shift += 7
        }
    }
}
