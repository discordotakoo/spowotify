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

package com.music.spotui.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks which resume positions [ResumeThrottle] lets through and the end-of-track rule. */
class ResumeThrottleTest {

    @Test
    fun periodicSavesOfOneTrackAreSpacedByTheInterval() {
        val throttle = ResumeThrottle(10_000L)
        assertTrue(throttle.shouldSave("a", 5_000L, nowMs = 0L, force = false))
        assertFalse(throttle.shouldSave("a", 10_000L, nowMs = 5_000L, force = false))
        assertTrue(throttle.shouldSave("a", 15_000L, nowMs = 10_000L, force = false))
    }

    @Test
    fun forcedSaveIsWrittenAtOnceUnlessThePositionIsUnchanged() {
        val throttle = ResumeThrottle(10_000L)
        assertTrue(throttle.shouldSave("a", 5_000L, nowMs = 0L, force = false))
        assertTrue(throttle.shouldSave("a", 7_000L, nowMs = 2_000L, force = true))
        // The pause is reported twice (the pause itself and the sampler noticing it).
        assertFalse(throttle.shouldSave("a", 7_000L, nowMs = 4_000L, force = true))
    }

    @Test
    fun newTrackIsSavedAtOnce() {
        val throttle = ResumeThrottle(10_000L)
        assertTrue(throttle.shouldSave("a", 5_000L, nowMs = 0L, force = false))
        assertTrue(throttle.shouldSave("b", 1_000L, nowMs = 1_000L, force = false))
    }

    @Test
    fun emptyQueryAndNonPositivePositionsAreSkipped() {
        val throttle = ResumeThrottle(10_000L)
        assertFalse(throttle.shouldSave("", 5_000L, nowMs = 0L, force = true))
        assertFalse(throttle.shouldSave("a", 0L, nowMs = 0L, force = true))
        assertFalse(throttle.shouldSave("a", -5L, nowMs = 0L, force = true))
    }

    @Test
    fun positionAtTheEndOfTheTrackIsStoredAsItsStart() {
        assertEquals(1L, ResumePoint.storedPosition(178_000L, 180_000L))
        assertEquals(176_000L, ResumePoint.storedPosition(176_000L, 180_000L))
        assertEquals(176_000L, ResumePoint.storedPosition(176_000L, 0L))
        // An unconfirmed 0 of a track shorter than the end margin is not turned into a start.
        assertEquals(0L, ResumePoint.storedPosition(0L, 2_000L))
        assertEquals(1L, ResumePoint.storedPosition(0L, 2_000L, confirmedStart = true))
    }

    @Test
    fun confirmedStartIsStoredAsOneMillisecond() {
        // A seek to 0 on a loaded, ready player replaces the older stored position.
        assertEquals(1L, ResumePoint.storedPosition(0L, 180_000L, confirmedStart = true))
        // An unconfirmed 0 (a track that is still preparing) stays 0 and is never written.
        assertEquals(0L, ResumePoint.storedPosition(0L, 180_000L))
        assertEquals(42_000L, ResumePoint.storedPosition(42_000L, 180_000L, confirmedStart = true))
    }
}
