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

package com.music.spotui.stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.os.SystemClock;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

/**
 * Checks that the playback-account warm-up finishes its own bookkeeping when the app is left
 * while the authentication runs: the in-progress flag is cleared and the retry time is set, so a
 * later tick in the foreground can start the next authentication.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class WarmupCompletionTest {
    private ProtectedWarmup warmup;

    @Before
    public void setUp() throws Exception {
        Constructor<ProtectedWarmup> constructor = ProtectedWarmup.class.getDeclaredConstructor(Context.class);
        constructor.setAccessible(true);
        warmup = constructor.newInstance((Context) RuntimeEnvironment.getApplication());
        set("recentNeeded", true);
        waiters().clear();
    }

    @After
    public void tearDown() throws Exception {
        waiters().clear();
    }

    @Test
    public void aFailureWhileAwayClearsTheFlagAndAllowsARetryAfterTheCooldown() throws Exception {
        set("resumed", 1);
        admit();
        set("resumed", 0);
        complete(false);
        assertFalse((Boolean) get("warming"));
        long retryAfter = (Long) get("retryAfter");
        assertEquals(SystemClock.elapsedRealtime() + 30_000L, retryAfter);
        set("resumed", 1);
        assertFalse("no retry inside the cooldown", tickMayStart());
        ShadowSystemClock.advanceBy(Duration.ofMillis(30_000L));
        assertTrue("a tick after the cooldown may start again", tickMayStart());
    }

    @Test
    public void aSuccessWhileAwayLeavesTheTrackWarmUpForTheNextForegroundTick() throws Exception {
        set("resumed", 1);
        admit();
        set("resumed", 0);
        complete(true);
        assertFalse((Boolean) get("warming"));
        assertTrue("recent tracks are warmed only in the foreground", (Boolean) get("recentNeeded"));
        // When the token later expires, the next foreground tick may refresh it at once.
        set("resumed", 1);
        assertTrue(tickMayStart());
        admit();
        complete(false);
        assertFalse((Boolean) get("warming"));
    }

    /** The same guard that {@code ProtectedWarmup.warm} applies before it starts a refresh. */
    private boolean tickMayStart() throws Exception {
        return !(Boolean) get("warming") && SystemClock.elapsedRealtime() >= (Long) get("retryAfter");
    }

    /** Admits the warm-up's waiter as {@code warm} does, with the same validity and callback. */
    @SuppressWarnings("unchecked")
    private void admit() throws Exception {
        set("warming", true);
        Method valid = ProtectedWarmup.class.getDeclaredMethod("m47lambda$warm$1$commusicspotuistreamProtectedWarmup");
        Method ready = ProtectedWarmup.class.getDeclaredMethod("m48lambda$warm$2$commusicspotuistreamProtectedWarmup", Boolean.class);
        valid.setAccessible(true);
        ready.setAccessible(true);
        BooleanSupplier supplier = () -> {
            try {
                return (Boolean) valid.invoke(warmup);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        };
        Consumer<Boolean> consumer = value -> {
            try {
                ready.invoke(warmup, value);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        };
        Class<?> waiter = Class.forName("com.music.spotui.stream.PlaybackAccounts$Waiter");
        Constructor<?> make = waiter.getDeclaredConstructor(BooleanSupplier.class, Consumer.class);
        make.setAccessible(true);
        ((List<Object>) (List<?>) waiters()).add(make.newInstance(supplier, consumer));
    }

    /** Runs the account warm-up's completion as the authentication service or its timeout does. */
    private void complete(boolean success) throws Exception {
        Method completeWarm = PlaybackAccounts.class.getDeclaredMethod("completeWarm", boolean.class);
        completeWarm.setAccessible(true);
        completeWarm.invoke(null, success);
    }

    private static List<?> waiters() throws Exception {
        Field field = PlaybackAccounts.class.getDeclaredField("WAITERS");
        field.setAccessible(true);
        return (List<?>) field.get(null);
    }

    private void set(String name, Object value) throws Exception {
        Field field = ProtectedWarmup.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(warmup, value);
    }

    private Object get(String name) throws Exception {
        Field field = ProtectedWarmup.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(warmup);
    }
}
