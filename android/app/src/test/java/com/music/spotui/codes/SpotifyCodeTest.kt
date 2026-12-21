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

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class SpotifyCodeTest {

    /** Bar heights of a code picture served for a track, measured from its drawing. */
    private val served = intArrayOf(0, 6, 4, 2, 7, 7, 2, 6, 2, 2, 7, 7, 3, 0, 2, 6, 5, 0, 4, 4, 6, 3, 0)

    @Test
    fun decodesAServedCode() {
        assertEquals(33676578542L, SpotifyCodeDecoder.decode(served))
        assertArrayEquals(served, SpotifyCodeDecoder.encode(33676578542L))
    }

    @Test
    fun matchesThePublishedExample() {
        // Media reference 57639171874 from Peter Boone's description; its 60 coded bits are
        // published, and the heights below are those bits read as Gray codes.
        val levels = intArrayOf(0, 5, 7, 4, 1, 4, 6, 6, 0, 2, 4, 7, 3, 4, 6, 7, 5, 5, 6, 0, 5, 0, 0)
        assertArrayEquals(levels, SpotifyCodeDecoder.encode(57639171874L))
        assertEquals(57639171874L, SpotifyCodeDecoder.decode(levels))
    }

    @Test
    fun roundTripsAndCorrectsAMisreadBar() {
        val random = Random(7)
        repeat(50) {
            val ref = random.nextLong(0L, 1L shl 37)
            val levels = SpotifyCodeDecoder.encode(ref)
            assertEquals(ref, SpotifyCodeDecoder.decode(levels))
            val bar = listOf(1, 5, 9, 14, 20)[it % 5]
            val misread = levels.copyOf().also { l -> l[bar] = if (l[bar] == 7) 6 else l[bar] + 1 }
            assertEquals(ref, SpotifyCodeDecoder.decode(misread))
        }
    }

    @Test
    fun rejectsWrongReferenceBarsAndNoise() {
        assertNull(SpotifyCodeDecoder.decode(served.copyOf().also { it[11] = 5 }))
        assertNull(SpotifyCodeDecoder.decode(IntArray(23) { if (it == 11) 7 else 0 }.also { it[3] = 7; it[4] = 7; it[15] = 5; it[16] = 3 }))
        assertNull(SpotifyCodeDecoder.decode(IntArray(22)))
    }

    @Test
    fun readsADrawnCodeInEveryOrientation() {
        val levels = SpotifyCodeDecoder.encode(33676578542L)
        for (light in listOf(true, false)) {
            val (pixels, w, h) = draw(levels, light)
            assertEquals(33676578542L, SpotifyCodeReader.readGray(pixels, w, h))
            assertEquals(33676578542L, SpotifyCodeReader.readGray(pixels.reversedArray(), w, h))
            val turned = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) turned[x * h + (h - 1 - y)] = pixels[y * w + x]
            assertEquals(33676578542L, SpotifyCodeReader.readGray(turned, h, w))
        }
    }

    @Test
    fun findsNothingInAPlainPicture() {
        val w = 300
        val h = 120
        val random = Random(3)
        assertNull(SpotifyCodeReader.readGray(IntArray(w * h) { random.nextInt(90, 140) }, w, h))
    }

    @Test
    fun parsesTheLookupAnswerAndBuildsLinks() {
        assertEquals("spotify:track:3fiQnCM4NNgSyee4WLkwgR", SpotifyCodes.parseTarget("""{"target":"spotify:track:3fiQnCM4NNgSyee4WLkwgR"}"""))
        assertNull(SpotifyCodes.parseTarget("""{"target":"https://example.com"}"""))
        assertNull(SpotifyCodes.parseTarget("not json"))
        assertEquals("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M", SpotifyCodes.webLink("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"))
        assertNull(SpotifyCodes.webLink("spotify:user:someone"))
        assertEquals(
            "https://scannables.scdn.co/uri/plain/png/1A2B3C/white/640/spotify:track:3fiQnCM4NNgSyee4WLkwgR",
            SpotifyCodes.imageUrl("spotify:track:3fiQnCM4NNgSyee4WLkwgR", 0xff1a2b3c.toInt(), true),
        )
    }

    /**
     * Draws a code the way the code image service lays it out (400 x 100 units, bars 6.71 wide
     * every 12.42 from x = 100, heights 11 + 7 x level, centred on y = 50, round logo at the
     * left), at two pixels per unit with a little noise.
     */
    private fun draw(levels: IntArray, lightBars: Boolean): Triple<IntArray, Int, Int> {
        val scale = 2
        val w = 400 * scale
        val h = 100 * scale
        val random = Random(11)
        val bar = if (lightBars) 235 else 25
        val ground = if (lightBars) 30 else 225
        val pixels = IntArray(w * h) { ground + random.nextInt(-12, 12) }
        fun fill(x0: Double, y0: Double, x1: Double, y1: Double) {
            for (y in (y0 * scale).toInt() until (y1 * scale).toInt()) for (x in (x0 * scale).toInt() until (x1 * scale).toInt()) {
                pixels[y * w + x] = bar + random.nextInt(-12, 12)
            }
        }
        for (y in 0 until h) for (x in 0 until w) {
            val dx = x / scale.toDouble() - 50.0
            val dy = y / scale.toDouble() - 50.0
            if (dx * dx + dy * dy <= 30.0 * 30.0) pixels[y * w + x] = bar
        }
        for (index in levels.indices) {
            val height = 11.0 + 7.0 * levels[index]
            val x = 100.0 + index * 12.42
            fill(x, 50.0 - height / 2, x + 6.71, 50.0 + height / 2)
        }
        return Triple(pixels, w, h)
    }
}
