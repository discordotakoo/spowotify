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
package com.music.spotui.plugin.host.bundle

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Checks how long a bind waits for a slot whose extension is still being unloaded, as after an
 * idle close followed at once by a skip to a song that only that extension serves. The unbind
 * that started the unload has already waited for it, so the bind waits only for what is left of
 * the same limit.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SlotAllocationTest {
    private fun manager() = ExtensionSlotManager(
        RuntimeEnvironment.getApplication(),
        slotClassNames = listOf("SlotA", "SlotB"),
    )

    private fun nowMs() = System.nanoTime() / 1_000_000L

    private fun msSince(startNanos: Long) = (System.nanoTime() - startNanos) / 1_000_000L

    @Test
    fun unloadThatUsedItsTimeLeavesTheSpareSlotFreeAtOnce() = runBlocking {
        val slots = manager()
        slots.beginUnloadForTest(0, "x", nowMs() - ExtensionSlotManager.UNLOAD_WAIT_MS)
        val started = System.nanoTime()
        assertEquals(1, slots.allocateSlot("x", Any()))
        assertTrue(msSince(started) < 300L)
    }

    @Test
    fun bindWaitsOnlyForWhatIsLeftOfTheUnloadTime() = runBlocking {
        val slots = manager()
        // The unload started 2.5 s ago and does not end.
        slots.beginUnloadForTest(0, "x", nowMs() - 2_500L)
        val started = System.nanoTime()
        assertEquals(1, slots.allocateSlot("x", Any()))
        val waited = msSince(started)
        assertTrue("waited $waited ms", waited in 300L..1_500L)
    }

    @Test
    fun bindContinuesAsSoonAsTheUnloadEnds() = runBlocking {
        val slots = manager()
        val unload = slots.beginUnloadForTest(0, "x", nowMs())
        val started = System.nanoTime()
        val slot = async(Dispatchers.Default) { slots.allocateSlot("x", Any()) }
        delay(200L)
        // The bind waits for the unload although slot 1 is free.
        assertFalse(slot.isCompleted)
        unload.complete(Unit)
        // The unloaded slot is free again and is the first free slot.
        assertEquals(0, slot.await())
        assertTrue(msSince(started) < 1_500L)
    }

    @Test
    fun bindFailsAtOnceWhenNoSlotIsFree() = runBlocking {
        val slots = manager()
        slots.beginUnloadForTest(0, "x", nowMs() - ExtensionSlotManager.UNLOAD_WAIT_MS)
        slots.beginUnloadForTest(1, "y", nowMs())
        val started = System.nanoTime()
        try {
            slots.allocateSlot("x", Any())
            fail("A slot was allocated although both are in use")
        } catch (expected: IllegalStateException) {
            assertTrue(msSince(started) < 300L)
        }
    }
}
