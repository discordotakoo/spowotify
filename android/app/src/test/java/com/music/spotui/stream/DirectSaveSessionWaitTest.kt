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

package com.music.spotui.stream

import android.app.Application
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Astra review M12: a Direct save starts while the separate playback account's token has expired
 * and its refresh is only starting. The save worker waits for the refreshed session instead of
 * reading the empty token and failing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DirectSaveSessionWaitTest {

    private val context: Context = RuntimeEnvironment.getApplication()
    private val stateField = PlaybackAccounts::class.java.getDeclaredField("state").apply { isAccessible = true }

    @Before
    fun setUp() {
        PlaybackAccounts.prefs(context).edit().putBoolean("enabled", true).putString("epoch", "account-1").commit()
        PlaybackAccounts.install(context)
        stateField.set(null, null)
    }

    @After
    fun tearDown() {
        stateField.set(null, null)
        PlaybackAccounts.prefs(context).edit().clear().commit()
    }

    @Test
    fun saveWaitsForTheRefreshThatIsStarting() {
        assertEquals("", PlaybackAccounts.bearer())
        val worker = Executors.newSingleThreadExecutor()
        try {
            val save = worker.submit<Boolean> { PlaybackDownloadAuth.awaitSession(context, 1L) }
            // The refresh request reaches the main thread; the save is still waiting.
            idleUntil { warming() != null }
            assertFalse(save.isDone)

            // The refresh completes with a session for the same account.
            val type = Class.forName("com.music.spotui.stream.PlaybackAccounts\$State")
            val constructor = type.getDeclaredConstructor(String::class.java, String::class.java, Long::class.javaPrimitiveType)
                .apply { isAccessible = true }
            stateField.set(null, constructor.newInstance("account-1", "refreshed-token", SystemClock.elapsedRealtime()))
            PlaybackAccounts::class.java.getDeclaredMethod("completeWarm", Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(null, true)

            assertTrue(save.get(5, TimeUnit.SECONDS))
            assertEquals("refreshed-token", PlaybackAccounts.bearer())
        } finally {
            worker.shutdownNow()
        }
    }

    private fun warming(): String? =
        PlaybackAccounts::class.java.getDeclaredField("warmingRequest").apply { isAccessible = true }.get(null) as String?

    private fun idleUntil(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < until && !done()) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(done())
    }
}
