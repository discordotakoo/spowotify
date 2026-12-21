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
package com.music.spotui.codes

/**
 * Turns the bar heights of a Spotify Code into its 37-bit media reference, and back.
 *
 * A code has 23 bars with heights 0 to 7. The first and last bars are always 0 and the twelfth
 * is always 7; the other 20 carry three bits each as a Gray code. The 60 bits are a shuffled,
 * punctured, tail-biting convolutional code (rate 1/2, generators 1011011 and 1111001, every
 * third output bit dropped) of 45 bits: the media reference, least significant bit first,
 * followed by an 8-bit check (CRC-8, polynomial x^8 + x^2 + x + 1). The layout follows the
 * public description by Peter Boone ("Spotify Codes", 2020); this implementation is original.
 */
object SpotifyCodeDecoder {

    /** Number of bars in a code. */
    const val BARS = 23

    private const val DATA_BITS = 45
    private const val REF_BITS = 37
    private const val CODED_BITS = 60
    private const val STATES = 64

    /** Generator taps, newest input first. */
    private val G0 = intArrayOf(1, 0, 1, 1, 0, 1, 1)
    private val G1 = intArrayOf(1, 1, 1, 1, 0, 0, 1)

    /** Gray code of each bar height, most significant bit first. */
    private val GRAY = arrayOf(
        intArrayOf(0, 0, 0), intArrayOf(0, 0, 1), intArrayOf(0, 1, 1), intArrayOf(0, 1, 0),
        intArrayOf(1, 1, 0), intArrayOf(1, 1, 1), intArrayOf(1, 0, 1), intArrayOf(1, 0, 0),
    )

    /**
     * The media reference of a code with these 23 bar heights, or null when the heights break
     * the code's fixed bars or its check. A few misread bars are corrected.
     */
    fun decode(levels: IntArray): Long? {
        if (levels.size != BARS || levels.any { it !in 0..7 }) return null
        if (levels[0] != 0 || levels[22] != 0 || levels[11] != 7) return null
        val received = IntArray(CODED_BITS)
        var at = 0
        for (index in 0 until BARS) {
            if (index == 0 || index == 11 || index == 22) continue
            for (bit in GRAY[levels[index]]) received[at++] = bit
        }
        // The encoder took every seventh bit (modulo 60); 43 undoes it because 7 x 43 = 1 (mod 60).
        val punctured = IntArray(CODED_BITS) { received[(43 * it) % CODED_BITS] }
        // Put the dropped bits back as unknown (-1): every third bit of the interleaved stream.
        val coded = IntArray(DATA_BITS * 2)
        var next = 0
        for (index in coded.indices) coded[index] = if (index % 3 == 2) -1 else punctured[next++]
        val bits = viterbi(coded) ?: return null
        val reference = bits.copyOfRange(0, REF_BITS)
        val check = bits.copyOfRange(REF_BITS, DATA_BITS)
        if (!check.contentEquals(check(reference))) return null
        var value = 0L
        for (index in REF_BITS - 1 downTo 0) value = (value shl 1) or reference[index].toLong()
        return value
    }

    /** The 23 bar heights of the code for [mediaRef]; the inverse of [decode]. */
    fun encode(mediaRef: Long): IntArray {
        require(mediaRef in 0 until (1L shl REF_BITS))
        val reference = IntArray(REF_BITS) { ((mediaRef shr it) and 1L).toInt() }
        val data = reference + check(reference)
        val coded = IntArray(DATA_BITS * 2)
        var state = 0
        // Tail-biting: the register starts with the last six data bits.
        for (index in DATA_BITS - 6 until DATA_BITS) state = ((state shl 1) or data[index]) and (STATES - 1)
        for (index in 0 until DATA_BITS) {
            coded[2 * index] = output(G0, data[index], state)
            coded[2 * index + 1] = output(G1, data[index], state)
            state = ((state shl 1) or data[index]) and (STATES - 1)
        }
        val punctured = coded.filterIndexed { index, _ -> index % 3 != 2 }
        val shuffled = IntArray(CODED_BITS) { punctured[(7 * it) % CODED_BITS] }
        val levels = IntArray(BARS)
        levels[11] = 7
        var at = 0
        for (index in 0 until BARS) {
            if (index == 0 || index == 11 || index == 22) continue
            val triple = intArrayOf(shuffled[at], shuffled[at + 1], shuffled[at + 2])
            levels[index] = GRAY.indexOfFirst { it.contentEquals(triple) }
            at += 3
        }
        return levels
    }

    /**
     * The 8 check bits of a 37-bit reference: the reference padded to 40 bits, each byte
     * reversed, divided by the CRC-8 polynomial, and the remainder reversed and inverted.
     */
    internal fun check(reference: IntArray): IntArray {
        val padded = IntArray(40)
        reference.copyInto(padded)
        val message = IntArray(48)
        for (byte in 0 until 5) for (bit in 0 until 8) message[byte * 8 + bit] = padded[byte * 8 + 7 - bit]
        val poly = intArrayOf(1, 0, 0, 0, 0, 0, 1, 1, 1)
        for (index in 0 until 40) {
            if (message[index] == 1) for (tap in poly.indices) message[index + tap] = message[index + tap] xor poly[tap]
        }
        return IntArray(8) { 1 - message[47 - it] }
    }

    /** One output bit for input [bit] with the previous six inputs in [state], newest in the lowest bit. */
    private fun output(generator: IntArray, bit: Int, state: Int): Int {
        var sum = generator[0] * bit
        for (tap in 1 until 7) sum += generator[tap] * ((state shr (tap - 1)) and 1)
        return sum and 1
    }

    /**
     * Hard-decision Viterbi decoding of the tail-biting code: each of the 64 start states is
     * tried, keeping paths that end where they started. Returns the bits of the closest path,
     * or null when more than two received bits would have to be wrong. Accepting more would let
     * random patterns pass as codes too often.
     */
    private fun viterbi(coded: IntArray): IntArray? {
        var bestCost = Int.MAX_VALUE
        var bestBits: IntArray? = null
        val infinity = Int.MAX_VALUE / 2
        val back = Array(DATA_BITS) { IntArray(STATES) }
        val outputs = Array(STATES) { state -> Array(2) { bit -> intArrayOf(output(G0, bit, state), output(G1, bit, state)) } }
        for (start in 0 until STATES) {
            var cost = IntArray(STATES) { infinity }
            cost[start] = 0
            for (step in 0 until DATA_BITS) {
                val next = IntArray(STATES) { infinity }
                val r0 = coded[2 * step]
                val r1 = coded[2 * step + 1]
                for (state in 0 until STATES) {
                    val here = cost[state]
                    if (here >= infinity) continue
                    for (bit in 0..1) {
                        val out = outputs[state][bit]
                        var total = here
                        if (r0 >= 0 && out[0] != r0) total++
                        if (r1 >= 0 && out[1] != r1) total++
                        val to = ((state shl 1) or bit) and (STATES - 1)
                        if (total < next[to]) {
                            next[to] = total
                            back[step][to] = (state shl 1) or bit
                        }
                    }
                }
                cost = next
            }
            if (cost[start] < bestCost) {
                bestCost = cost[start]
                val bits = IntArray(DATA_BITS)
                var state = start
                for (step in DATA_BITS - 1 downTo 0) {
                    val entry = back[step][state]
                    bits[step] = entry and 1
                    state = entry shr 1
                }
                bestBits = bits
            }
        }
        return if (bestCost <= 2) bestBits else null
    }
}
