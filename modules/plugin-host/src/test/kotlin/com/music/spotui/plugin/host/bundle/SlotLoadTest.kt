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

import android.os.ParcelFileDescriptor
import com.music.spotui.plugin.api.v1.IExtensionNet
import com.music.spotui.plugin.api.v1.IExtensionSlot
import com.music.spotui.plugin.api.v1.IExtensionStorage
import com.music.spotui.plugin.api.v1.ISpotishitPlugin
import com.music.spotui.plugin.host.ExampleTonePluginFixtureBinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runs real slot loads against in-process slots and checks that a load its bind gave up on never
 * reaches another bind's instance, and that loads that do not return stay bounded and leave
 * nothing behind once they return.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SlotLoadTest {

    /** An in-process slot service; [gate] holds a load before it reaches the slot. */
    private class FakeSlot(val index: Int, var gate: CountDownLatch? = null) : IExtensionSlot.Stub() {
        val loads = AtomicInteger(0)
        val unloads = AtomicInteger(0)
        val unbinds = AtomicInteger(0)
        val released = java.util.concurrent.atomic.AtomicBoolean(false)
        @Volatile var loaded: ISpotishitPlugin? = null

        override fun loadExtension(
            extensionId: String?,
            entryClass: String?,
            dexFds: MutableList<ParcelFileDescriptor>?,
            net: IExtensionNet?,
            storage: IExtensionStorage?,
        ): ISpotishitPlugin {
            gate?.await()
            loads.incrementAndGet()
            return ExampleTonePluginFixtureBinder(pluginId = extensionId.orEmpty()).also { loaded = it }
        }

        override fun unloadExtension() {
            unloads.incrementAndGet()
            loaded = null
        }
    }

    private val tempDir = kotlin.io.path.createTempDirectory("slot-load-test").toFile()

    private fun bundle(id: String) = InstalledBundle(
        manifest = BundleManifest(
            id = id, name = id, version = "1.0.0", apiVersion = 1,
            entryClass = "test.Entry", features = emptyList(), sites = emptyList(),
        ),
        signerKeyHex = "", bundleSha256 = "", activeVersion = "1.0.0", previousVersion = null,
        activeDir = tempDir, dataDir = tempDir, iconFile = null, dexFiles = emptyList(),
    )

    private val storage = ExtensionStorageBroker(tempDir, quotaBytes = 1024L)

    /** A manager over [count] in-process slots; [gates] holds loads of chosen slots. */
    private fun manager(count: Int, slots: ConcurrentHashMap<Int, FakeSlot>, gates: Map<Int, CountDownLatch> = emptyMap()) =
        ExtensionSlotManager(
            RuntimeEnvironment.getApplication(),
            slotClassNames = (0 until count).map { "Slot$it" },
        ).apply {
            connectSlot = { component ->
                val index = component.className.removePrefix("Slot").toInt()
                val slot = FakeSlot(index, gates[index])
                slots[index] = slot
                // Like the real connection release, a connection is released once.
                ExtensionSlotManager.SlotConnection(slot, slot) {
                    if (slot.released.compareAndSet(false, true)) slot.unbinds.incrementAndGet()
                }
            }
        }

    @Test
    fun abandonedLoadHeldBeforeTheSlotCannotReplaceALaterBind() = runBlocking {
        val slots = ConcurrentHashMap<Int, FakeSlot>()
        val gateA = CountDownLatch(1)
        val manager = manager(3, slots, mapOf(0 to gateA))
        manager.unloadWaitMs = 100L
        try {
            // A's load is held before it reaches its slot, and its bind gives up.
            assertNull(withTimeoutOrNull(200L) { manager.bindBundle(bundle("x"), storage) })
            val slotA = slots.getValue(0)
            assertEquals(0, slotA.loads.get())
            assertEquals(1, slotA.unbinds.get())

            // B binds the same extension meanwhile; it gets a slot of its own and publishes.
            val handleB = manager.bindBundle(bundle("x"), storage)
            val slotB = slots.values.single { it.loaded != null }
            assertNotEquals(slotA.index, slotB.index)

            // A resumes: it loads into its own slot, is unloaded there and gives the slot back.
            gateA.countDown()
            withTimeout(2_000L) { while (manager.takenSlotCount() > 1) delay(10L) }
            assertEquals(1, slotA.loads.get())
            assertEquals(1, slotA.unloads.get())
            assertEquals(0, slotB.unloads.get())
            assertTrue(slotB.loaded === handleB.rootBinder)
            assertEquals(slotB.index, manager.slotFor("x"))
            handleB.unbind()
            assertEquals(1, slotB.unloads.get())
            withTimeout(2_000L) { while (manager.takenSlotCount() > 0) delay(10L) }
        } finally {
            gateA.countDown()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun loadsThatDoNotReturnStayBoundedAndLeaveNothingBehind() = runBlocking {
        val slots = ConcurrentHashMap<Int, FakeSlot>()
        val stall = CountDownLatch(1)
        // Slots 0 and 1 hold their loads; slot 2 answers.
        val manager = manager(3, slots, mapOf(0 to stall, 1 to stall))
        manager.unloadWaitMs = 100L
        try {
            // Two timed-out loads of the stalled extension each keep their slot until they return.
            repeat(2) { assertNull(withTimeoutOrNull(200L) { manager.bindBundle(bundle("stalled"), storage) }) }
            assertEquals(2, manager.takenSlotCount())
            // Further binds are refused at once instead of adding loads and connections.
            repeat(3) {
                try {
                    manager.bindBundle(bundle("stalled"), storage)
                    fail("A third load of the stalled extension was started")
                } catch (expected: IllegalStateException) {
                }
            }
            assertEquals(2, slots.size)

            // Another extension loads in the free slot meanwhile.
            val other = manager.bindBundle(bundle("other"), storage)
            assertEquals(2, manager.slotFor("other"))

            // When the stalled loads return, each is unloaded, its connection was dropped once,
            // and its slot is free again; the extension then loads normally.
            stall.countDown()
            withTimeout(2_000L) { while (manager.takenSlotCount() > 1) delay(10L) }
            listOf(0, 1).forEach { index ->
                val slot = slots.getValue(index)
                assertEquals(1, slot.loads.get())
                assertEquals(1, slot.unloads.get())
                assertEquals(1, slot.unbinds.get())
                assertNull(slot.loaded)
            }
            val recovered = async(Dispatchers.Default) { manager.bindBundle(bundle("stalled"), storage) }.await()
            assertTrue(recovered.rootBinder.asBinder() != null)
            recovered.unbind()
            other.unbind()
            withTimeout(2_000L) { while (manager.takenSlotCount() > 0) delay(10L) }
        } finally {
            stall.countDown()
            tempDir.deleteRecursively()
        }
    }
}
