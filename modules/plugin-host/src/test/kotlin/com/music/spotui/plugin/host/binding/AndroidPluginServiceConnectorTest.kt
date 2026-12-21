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

import android.content.ComponentName
import android.os.Looper
import com.music.spotui.plugin.host.ExampleTonePluginFixtureBinder
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Checks that [AndroidPluginServiceConnector] releases every service connection it made: a bind
 * that is cancelled after the connection arrived but before the caller continued must unbind,
 * because the caller never receives the handle that would unbind it later.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidPluginServiceConnectorTest {
    private val component = ComponentName(
        "com.music.spotui.plugin.example.tone",
        "com.music.spotui.plugin.example.tone.ToneService",
    )

    @Test
    fun bindCancelledAfterTheConnectionArrivedReleasesTheConnection() {
        val app = RuntimeEnvironment.getApplication()
        val shadowApp = shadowOf(app)
        // The binder records when the connector reads it, which happens when the connection
        // arrives, so the test can tell that the cancel came after the connection.
        val fixture = ExampleTonePluginFixtureBinder()
        var delivered = false
        val service = object : android.os.Binder() {
            override fun queryLocalInterface(descriptor: String): android.os.IInterface? {
                delivered = true
                return fixture.queryLocalInterface(descriptor)
            }
        }
        shadowApp.setComponentNameAndServiceForBindService(component, service)
        val scope = TestScope(StandardTestDispatcher())
        val connector = AndroidPluginServiceConnector(app)
        var handle: ServiceBindingHandle? = null
        val job = scope.launch { handle = connector.bind(component) }
        // The bind reaches bindService, and the connection is delivered on the main thread,
        // which resumes the bind. The bind has not continued yet when it is cancelled.
        scope.testScheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(delivered)
        assertEquals(0, shadowApp.unboundServiceConnections.size)
        job.cancel()
        scope.testScheduler.runCurrent()
        assertNull(handle)
        // A release that a cancellation asks for runs on a thread of its own.
        val deadline = System.nanoTime() + 2_000_000_000L
        while (shadowApp.unboundServiceConnections.isEmpty() && System.nanoTime() < deadline) Thread.sleep(5L)
        assertEquals(1, shadowApp.unboundServiceConnections.size)
    }

    @Test
    fun bindCancelledWhileBindServiceRunsUnbindsAfterTheConnectionIsRegistered() {
        val app = RuntimeEnvironment.getApplication()
        val shadowApp = shadowOf(app)
        shadowApp.setComponentNameAndServiceForBindService(component, ExampleTonePluginFixtureBinder())
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        lateinit var job: kotlinx.coroutines.Job
        // The bind is cancelled from inside bindService, before the system has registered the
        // connection. An unbind at that moment would find no connection to release.
        val context = object : android.content.ContextWrapper(app) {
            override fun getApplicationContext(): android.content.Context = this

            override fun bindService(
                service: android.content.Intent,
                conn: android.content.ServiceConnection,
                flags: Int,
            ): Boolean {
                events += "bind started"
                job.cancel()
                val bound = super.bindService(service, conn, flags)
                events += "bind returned"
                return bound
            }

            override fun unbindService(conn: android.content.ServiceConnection) {
                events += "unbind"
                super.unbindService(conn)
            }
        }
        val scope = TestScope(StandardTestDispatcher())
        val connector = AndroidPluginServiceConnector(context)
        var handle: ServiceBindingHandle? = null
        job = scope.launch { handle = connector.bind(component) }
        scope.testScheduler.runCurrent()
        assertEquals(listOf("bind started", "bind returned", "unbind"), events.toList())
        // The connection that arrives afterwards is not released a second time.
        shadowOf(Looper.getMainLooper()).idle()
        scope.testScheduler.runCurrent()
        assertNull(handle)
        assertEquals(1, shadowApp.unboundServiceConnections.size)
        assertEquals(1, events.count { it == "unbind" })
    }

    @Test
    fun completedBindKeepsTheConnectionUntilItsHandleUnbindsOnce() {
        val app = RuntimeEnvironment.getApplication()
        val shadowApp = shadowOf(app)
        shadowApp.setComponentNameAndServiceForBindService(component, ExampleTonePluginFixtureBinder())
        val scope = TestScope(StandardTestDispatcher())
        val connector = AndroidPluginServiceConnector(app)
        var handle: ServiceBindingHandle? = null
        scope.launch { handle = connector.bind(component) }
        scope.testScheduler.runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        scope.testScheduler.runCurrent()
        assertNotNull(handle)
        assertEquals(0, shadowApp.unboundServiceConnections.size)
        handle!!.unbind()
        handle!!.unbind()
        assertEquals(1, shadowApp.unboundServiceConnections.size)
    }
}
