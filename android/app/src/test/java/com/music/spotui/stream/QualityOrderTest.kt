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
import org.robolectric.RuntimeEnvironment
import com.music.spotui.data.preferences.StreamQuality
import com.music.spotui.data.preferences.getCellularQuality
import com.music.spotui.data.preferences.getDownloadQuality
import com.music.spotui.data.preferences.getWifiQuality
import com.music.spotui.plugin.api.PluginContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Checks the quality settings behind the Settings quality pages: the defaults a listener who
 * never chose a quality gets, and the tier each stored value dispatches on, which decides the
 * source order a quality page shows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QualityOrderTest {
    private lateinit var context: Context

    @Before
    fun clear() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun neverChosenQualitiesAreHighForStreamingAndLosslessForDownloads() {
        assertEquals(StreamQuality.HIGH, getWifiQuality(context))
        assertEquals(StreamQuality.HIGH, getCellularQuality(context))
        assertEquals(StreamQuality.LOSSLESS, getDownloadQuality(context))
        assertEquals(PluginContract.Quality.LOSSLESS, PluginRoutes.downloadTier(context))
    }

    @Test
    fun explicitChoicesAreKept() {
        context.getSharedPreferences("settings_prefs", Context.MODE_PRIVATE).edit()
            .putString("stream_quality_wifi", "LOSSLESS")
            .putString("download_quality", "HIGH")
            .commit()
        assertEquals(StreamQuality.LOSSLESS, getWifiQuality(context))
        assertEquals(StreamQuality.HIGH, getDownloadQuality(context))
        assertEquals(PluginContract.Quality.HIGH, PluginRoutes.downloadTier(context))
    }

    @Test
    fun storedValuesMapToTheTierTheHostDispatchesOn() {
        assertEquals(PluginContract.Quality.LOSSLESS, QualityOrder.tierFor("LOSSLESS"))
        assertEquals(PluginContract.Quality.HIGH, QualityOrder.tierFor("HIGH"))
        // Streaming Data saver is stored as NORMAL, which the host asks at the High tier.
        assertEquals(PluginContract.Quality.HIGH, QualityOrder.tierFor("NORMAL"))
        // Download Data saver is stored as LOW, the Data saver tier.
        assertEquals(PluginContract.Quality.DATA_SAVER, QualityOrder.tierFor("LOW"))
        assertEquals(PluginContract.Quality.HIGH, QualityOrder.tierFor(null))
        assertEquals(PluginContract.Quality.HIGH, QualityOrder.tierFor("something else"))
    }

    @Test
    fun losslessTiersAndNames() {
        assertTrue(QualityOrder.losslessTier(PluginContract.Quality.LOSSLESS))
        assertFalse(QualityOrder.losslessTier(PluginContract.Quality.HIGH))
        assertEquals("Lossless", QualityOrder.tierName(PluginContract.Quality.LOSSLESS))
        assertEquals("High", QualityOrder.tierName(PluginContract.Quality.HIGH))
        assertEquals("Data saver", QualityOrder.tierName(PluginContract.Quality.DATA_SAVER))
    }

    @Test
    fun withoutAPluginHostThereIsNoOrderToShowOrChange() {
        assertTrue(QualityOrder.rows(context, false, PluginContract.Quality.HIGH).isEmpty())
        assertEquals(null, QualityOrder.first(context, true, PluginContract.Quality.LOSSLESS))
        assertFalse(QualityOrder.move(context, false, PluginContract.Quality.HIGH, 0, 1))
    }
}
