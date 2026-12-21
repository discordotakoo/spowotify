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

package com.music.spotui.audio;

import android.util.Log;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Sets the volume of the app's players and remembers the volume each one was given, so a version
 * switch can keep a new player silent while the outgoing one plays ([holdAllBut]).
 *
 * Every volume change of a player goes through [exo]: crossfades, Direct sessions, standby
 * players and the calls that {@link com.music.spotui.stream.PlaybackReflect} forwards. The system
 * volume is never changed here.
 */
public final class PlayerVolume {
    private static final String TAG = "SpowotifyVolume";
    private static final Map<Object, Float> BASE = new WeakHashMap<Object, Float>();
    private static Method setVolume;
    private static Class<?> exoType;
    /** While true, every player other than [holdKeep] is kept silent; see [holdAllBut]. */
    private static boolean holding;
    private static Object holdKeep;

    private PlayerVolume() {
    }

    /** Gives [player] the volume [volume] (0 to 1), or 0 while a hold keeps it silent. */
    public static void exo(Object player, float volume) {
        if (player == null) {
            return;
        }
        boolean held;
        synchronized (BASE) {
            BASE.put(player, Float.valueOf(volume));
            held = holding && player != holdKeep;
        }
        apply(player, held ? 0f : volume);
    }

    /**
     * Keeps every player other than [keep] silent until [releaseHold]. Used while a version switch
     * starts the other version of a song in a new player and the outgoing sound keeps playing:
     * the new player must stay silent until the two are blended. The volume each player is given
     * meanwhile is remembered as its base volume; the caller sets the volumes after [releaseHold].
     */
    public static void holdAllBut(Object keep) {
        synchronized (BASE) {
            holding = true;
            holdKeep = keep;
        }
    }

    /** Whether [player] is kept silent by [holdAllBut]. */
    public static boolean held(Object player) {
        synchronized (BASE) {
            return holding && player != null && player != holdKeep;
        }
    }

    /** Ends [holdAllBut] without applying the remembered volumes; the caller sets them. */
    public static void releaseHold() {
        synchronized (BASE) {
            holding = false;
            holdKeep = null;
        }
    }

    /**
     * Routes a reflective `setVolume` call on an ExoPlayer through [exo], so a hold also covers
     * players whose volume is set by reflection. Returns whether the call was handled.
     */
    public static boolean intercept(Object target, String name, Object[] args) {
        if (target == null || !"setVolume".equals(name) || args == null || args.length != 1 || !(args[0] instanceof Float)) {
            return false;
        }
        if (!isExo(target)) {
            return false;
        }
        exo(target, ((Float) args[0]).floatValue());
        return true;
    }

    private static boolean isExo(Object target) {
        try {
            if (exoType == null) {
                exoType = Class.forName("androidx.media3.exoplayer.ExoPlayer");
            }
            return exoType.isInstance(target);
        } catch (Throwable error) {
            return false;
        }
    }

    private static void apply(Object player, float value) {
        try {
            if (setVolume == null) {
                setVolume = Class.forName("androidx.media3.common.Player").getMethod("setVolume", float.class);
            }
            setVolume.invoke(player, Float.valueOf(Math.max(0f, Math.min(1f, value))));
        } catch (Throwable error) {
            Log.w(TAG, "volume apply failed: " + error);
        }
    }
}
