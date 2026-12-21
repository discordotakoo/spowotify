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

package com.music.spotui.playlistedit.cover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks the cover design model, its undo history, presets and colour rules. */
class CoverDesignTest {
    private val dark = CoverBackground(BackgroundKind.SOLID, listOf(0xFF101010.toInt()))
    private val light = CoverBackground(BackgroundKind.SOLID, listOf(0xFFF4EFE6.toInt()))

    private fun design() = CoverDesign(
        dark,
        listOf(
            TextLayer(id = 1, text = "Title"),
            StickerLayer(id = 2, emoji = "🔥"),
            LabelLayer(id = 3, text = "Chill"),
        ),
    )

    @Test fun layersAreAddedReplacedAndRemoved() {
        val d = design()
        assertEquals(4L, d.nextId())
        val added = d.add(StickerLayer(id = 4, shape = StickerShape.STAR))
        assertEquals(listOf(1L, 2L, 3L, 4L), added.layers.map { it.id })
        val moved = added.replace(added.layer(2)!!.moved(LayerTransform(0.2f, 0.3f)))
        assertEquals(0.2f, moved.layer(2)!!.transform.x, 1e-6f)
        assertEquals(listOf(1L, 2L, 3L, 4L), moved.layers.map { it.id })
        assertEquals(listOf(1L, 3L, 4L), moved.remove(2).layers.map { it.id })
        assertNull(d.layer(null))
        assertNull(d.layer(99))
        assertEquals(1L, CoverDesign(dark).nextId())
    }

    @Test fun layersChangeOrder() {
        val d = design()
        assertEquals(listOf(2L, 3L, 1L), d.toFront(1).layers.map { it.id })
        assertEquals(listOf(3L, 1L, 2L), d.toBack(3).layers.map { it.id })
        assertEquals(d, d.toFront(42))
    }

    @Test fun duplicatesGetANewIdAndAnOffset() {
        val (copy, id) = design().duplicate(1)!!
        assertEquals(4L, id)
        val original = copy.layer(1) as TextLayer
        val twin = copy.layer(4) as TextLayer
        assertEquals(original.text, twin.text)
        assertEquals(original.transform.x + CoverDesign.DUPLICATE_OFFSET, twin.transform.x, 1e-5f)
        assertEquals(4L, copy.layers.last().id)
        assertNull(design().duplicate(77))
    }

    @Test fun backgroundChangesKeepDefaultTextReadable() {
        val custom = TextLayer(id = 5, text = "Red", color = 0xFFFF5364.toInt())
        val boxed = TextLayer(id = 6, text = "Boxed", boxed = true)
        val d = design().add(custom).add(boxed)
        val onLight = d.withBackground(light)
        assertEquals(light, onLight.background)
        assertEquals(CoverPresets.INK, (onLight.layer(1) as TextLayer).color)
        assertEquals(0xFFFF5364.toInt(), (onLight.layer(5) as TextLayer).color)
        assertEquals(CoverPresets.WHITE, (onLight.layer(6) as TextLayer).color)
        val back = onLight.withBackground(dark)
        assertEquals(CoverPresets.WHITE, (back.layer(1) as TextLayer).color)
    }

    @Test fun newLayersAvoidOccupiedSpots() {
        val d = design()
        // The title, sticker and label all sit at the centre, so the centre is taken.
        assertEquals(0.5f to 0.8f, d.freeSpot(CoverPresets.TEXT_SPOTS))
        assertEquals(0.78f to 0.22f, d.freeSpot(CoverPresets.STICKER_SPOTS))
        val crowded = CoverDesign(dark, CoverPresets.TEXT_SPOTS.mapIndexed { i, (x, y) -> TextLayer(id = i + 1L, transform = LayerTransform(x, y), text = "t") })
        assertEquals(CoverPresets.TEXT_SPOTS.first(), crowded.freeSpot(CoverPresets.TEXT_SPOTS))
    }

    @Test fun historyUndoesAndRedoes() {
        val h = CoverHistory<Int>(limit = 3)
        assertFalse(h.canUndo)
        h.record(1)
        h.record(2)
        assertEquals(2, h.undo(3))
        assertTrue(h.canRedo)
        assertEquals(3, h.redo(2))
        assertFalse(h.canRedo)
        assertEquals(2, h.undo(3))
        h.record(2)
        assertFalse("a new change clears the redo steps", h.canRedo)
        h.record(4)
        h.record(5)
        assertEquals(3, h.depth)
        assertEquals(5, h.undo(6))
        assertEquals(4, h.undo(5))
        assertEquals(2, h.undo(4))
        assertNull(h.undo(2))
        assertNull(CoverHistory<Int>().redo(1))
    }

    @Test fun starterUsesTheTitleAndAStableGradient() {
        val a = CoverPresets.starter("Road trip")
        assertEquals(a.background, CoverPresets.starter("  road TRIP ").background)
        assertEquals("road TRIP", (CoverPresets.starter("  road TRIP ").layers.single() as TextLayer).text)
        val title = a.layers.single() as TextLayer
        assertEquals("Road trip", title.text)
        assertEquals(CoverFont.HEAVY, title.font)
        assertTrue(a.background in CoverPresets.GRADIENTS)
        assertTrue(CoverPresets.starter("   ").layers.isEmpty())
    }

    @Test fun presetsAreUsable() {
        assertTrue(CoverPresets.GRADIENTS.all { it.colors.size >= 2 })
        assertEquals(CoverPresets.CAPTIONS.size, CoverPresets.CAPTIONS.distinct().size)
        assertEquals(CoverPresets.EMOJI.size, CoverPresets.EMOJI.distinct().size)
        assertTrue(CoverPresets.SWATCHES.all { (it ushr 24) == 0xFF })
        assertTrue("Workout" in CoverPresets.CAPTIONS && "Late night" in CoverPresets.CAPTIONS)
    }

    @Test fun readableTextColours() {
        assertEquals(CoverPresets.INK, CoverColor.readableOn(CoverPresets.WHITE))
        assertEquals(CoverPresets.WHITE, CoverColor.readableOn(CoverPresets.INK))
        assertEquals(CoverPresets.INK, CoverColor.readableOn(0xFFFFD23F.toInt()))
        assertEquals(CoverPresets.WHITE, CoverColor.readableOn(0xFF3D5AFE.toInt()))
        assertTrue(CoverColor.luminance(CoverPresets.WHITE) > 0.99)
        assertTrue(CoverColor.luminance(0xFF000000.toInt()) < 0.01)
    }

    @Test fun coloursMixAndThin() {
        assertEquals(CoverColor.rgb(128, 128, 128), CoverColor.mix(CoverColor.rgb(0, 0, 0), CoverColor.rgb(255, 255, 255), 0.5f))
        assertEquals(CoverColor.rgb(10, 20, 30), CoverColor.mix(CoverColor.rgb(10, 20, 30), CoverPresets.WHITE, 0f))
        val near = listOf(CoverColor.rgb(200, 30, 30), CoverColor.rgb(202, 31, 29), CoverColor.rgb(20, 30, 200))
        assertEquals(listOf(CoverColor.rgb(200, 30, 30), CoverColor.rgb(20, 30, 200)), CoverColor.distinct(near))
        assertEquals(1, CoverColor.distinct(near, limit = 1).size)
        val transparent = CoverColor.distinct(listOf(0x00112233))
        assertEquals(0xFF112233.toInt(), transparent.single())
    }

    @Test fun backgroundsFromArtwork() {
        assertTrue(CoverColor.backgroundsFrom(emptyList()).isEmpty())
        val one = CoverColor.backgroundsFrom(listOf(CoverColor.rgb(200, 40, 60)))
        assertEquals(BackgroundKind.LINEAR, one.first().kind)
        assertEquals(BackgroundKind.RADIAL, one.last().kind)
        val two = CoverColor.backgroundsFrom(listOf(CoverColor.rgb(200, 40, 60), CoverColor.rgb(30, 60, 200)))
        assertEquals(BackgroundKind.GLOW, two[1].kind)
        assertEquals(3, two[1].colors.size)
        assertEquals(two.size, two.distinct().size)
    }

    @Test fun backgroundsRestyle() {
        val solid = CoverBackground(BackgroundKind.SOLID, listOf(CoverColor.rgb(200, 40, 60)))
        val linear = CoverColor.restyle(solid, BackgroundKind.LINEAR)
        assertEquals(BackgroundKind.LINEAR, linear.kind)
        assertEquals(2, linear.colors.size)
        assertEquals(solid.colors.first(), linear.colors.first())
        assertEquals(3, CoverColor.restyle(solid, BackgroundKind.GLOW).colors.size)
        assertEquals(3, CoverColor.restyle(linear, BackgroundKind.GLOW).colors.size)
        val back = CoverColor.restyle(linear, BackgroundKind.SOLID)
        assertEquals(listOf(solid.colors.first()), back.colors)
        assertNotEquals(CoverColor.average(linear), linear.colors.first())
    }
}
