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

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

/**
 * Stores the colour of the glow at the top of Home and Your Library, and works out the colour
 * stops that Home and the Customize editor's preview draw. The colour is chosen in the Customize
 * editor's Background panel.
 */
public final class HomeGlow {
    public static final String PREFS = "spowotify_home_glow", KEY = "color";
    public static final int DEFAULT = 0xff194e7a;
    /** A Home without a glow: the plain page background from top to bottom. */
    public static final int DARK = 0xff182225;
    private static final int[] COLORS = {
        DEFAULT, 0xff25659a, 0xff34648c, 0xff7d1f86, 0xff714292, 0xff3b3f9a,
        0xff185d89, 0xff2a6db0, 0xff0f6f7f, 0xff176b63, 0xff3f7a2a, 0xff876027,
        0xff8a4a22, 0xff25659a, 0xff555c70, 0xff3a3a3a, DARK,
    };

    private HomeGlow() { }

    public static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, 0); }
    public static int color(Context c) { return prefs(c).getInt(KEY, DEFAULT); }

    /** The ready-made glow colours, ending with {@link #DARK} (no glow). */
    public static int[] presets() { return COLORS.clone(); }

    /** Saves [value] as the Home glow colour. A colour that is not ready-made is also kept as the listener's own. */
    public static void set(Context c, int value) {
        SharedPreferences.Editor edit = prefs(c).edit().putInt(KEY, value);
        boolean preset = false;
        for (int color : COLORS) if (color == value) preset = true;
        if (!preset) edit.putInt("custom", value);
        edit.apply();
    }

    /**
     * The colour stops of the glow from the top of a page down, as fractions of its height and
     * colours, over [background]. Home and the Customize editor's preview draw the same stops.
     */
    public static float[] stops() { return new float[] {0f, 0.16f, 0.38f, 1f}; }

    /** The colours that go with {@link #stops()} for glow [value] over [background]. */
    public static int[] stopColors(int value, int background) {
        if (value == DARK) return new int[] {background, background, background, background};
        int middle = value == DEFAULT ? 0xff1c354a : blend(value, background, 0.48f);
        return new int[] {value, middle, background, background};
    }

    private static int blend(int from, int to, float amount) {
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * amount);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * amount);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * amount);
        return Color.rgb(r, g, b);
    }
}
