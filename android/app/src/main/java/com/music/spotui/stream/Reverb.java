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

import java.util.Arrays;
import java.util.Locale;

/**
 * The stereo reverb of the Sound effects page: eight comb filters and four all-pass filters per
 * side, in the public-domain Freeverb layout, fed through a pre-delay line.
 *
 * <p>Five values shape it. Mix sets how much reverb is added to the dry sound. Decay sets the
 * comb feedback, which sets how long the tail lasts. Pre-delay holds the reverb back after the
 * dry sound, as in a large room where the first reflections arrive later. Damping removes high
 * frequencies from the tail on each pass, so a damped tail sounds darker. Width sets how far
 * apart the left and right tails are.
 *
 * <p>A stored damping or width of 0 means "automatic": damping then follows the decay and width
 * is 70 %, which is how the reverb sounded before these controls existed, so effects saved by
 * earlier versions keep their sound.
 */
final class Reverb {
    /** Comb and all-pass lengths in samples at 44.1 kHz; the right side adds {@link #SPREAD}. */
    static final int[] COMBS = {1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617}, PASSES = {556, 441, 341, 225};
    static final int SPREAD = 23;
    /** The longest pre-delay, in milliseconds. */
    static final float MAX_PREDELAY_MS = 200f;
    /** The width used when the stored width is 0. */
    static final float AUTO_WIDTH = 0.7f;

    /** The reverb presets on the Sound effects page, with their values in the order of {@link #VALUES}. */
    static final String[] PRESETS = {"Room", "Hall", "Plate", "Cathedral"};
    /** Mix, decay, pre-delay in ms, damping, width for each preset. */
    static final float[][] VALUES = {
        {0.2f, 0.35f, 8f, 0.5f, 0.55f},
        {0.3f, 0.72f, 28f, 0.32f, 0.9f},
        {0.26f, 0.6f, 4f, 0.08f, 1f},
        {0.42f, 0.96f, 65f, 0.25f, 1f},
    };

    private float[][] comb, pass;
    private int[] combAt, passAt;
    private float[] store;
    private float[] pre;
    private int preAt, preLength;
    private int rate;
    private float feedback, damp, dry = 1, wet, wet1, wet2;
    /** The output of the last {@link #run} call. */
    float outL, outR;

    /**
     * Sets the reverb for a sample rate and the five values. Returns whether the reverb is on
     * (mix above 0); while it is off its buffers are released.
     */
    boolean configure(int rate, float mix, float decay, float preDelayMs, float damping, float width) {
        float amount = clamp(mix, 0f, 1f), room = clamp(decay, 0f, 1f);
        if (amount <= 0f || rate <= 0) {
            comb = null; pass = null; combAt = null; passAt = null; store = null; pre = null;
            wet = 0; dry = 1;
            return false;
        }
        wet = amount * 1.5f;
        dry = 1f - amount * 0.3f;
        feedback = feedback(room);
        damp = damping(room, damping);
        float w = width <= 0f ? AUTO_WIDTH : clamp(width, 0f, 1f);
        wet1 = w / 2f + 0.5f;
        wet2 = (1f - w) / 2f;
        if (comb == null || this.rate != rate) {
            this.rate = rate;
            double scale = rate / 44100.0;
            comb = new float[16][]; pass = new float[8][]; combAt = new int[16]; passAt = new int[8]; store = new float[16];
            for (int side = 0; side < 2; side++) {
                for (int i = 0; i < 8; i++) comb[side * 8 + i] = new float[(int) Math.round((COMBS[i] + side * SPREAD) * scale)];
                for (int i = 0; i < 4; i++) pass[side * 4 + i] = new float[(int) Math.round((PASSES[i] + side * SPREAD) * scale)];
            }
            pre = new float[(int) Math.ceil(MAX_PREDELAY_MS / 1000f * rate) + 1];
            preAt = 0;
        }
        preLength = Math.min(pre.length - 1, Math.round(clamp(preDelayMs, 0f, MAX_PREDELAY_MS) / 1000f * rate));
        return true;
    }

    /** Whether {@link #configure} last turned the reverb on. */
    boolean on() { return comb != null && wet > 0; }

    /** The dry gain the caller applies to its own signal while the reverb is on. */
    float dry() { return dry; }

    /** Empties the tail, for a seek or a new song. */
    void clear() {
        if (comb != null) for (float[] line : comb) Arrays.fill(line, 0);
        if (pass != null) for (float[] line : pass) Arrays.fill(line, 0);
        if (store != null) Arrays.fill(store, 0);
        if (pre != null) Arrays.fill(pre, 0);
    }

    /**
     * Feeds one stereo frame and leaves the reverb signal (already scaled by the mix) in
     * {@link #outL} and {@link #outR}. The caller adds it to its dry signal times {@link #dry()}.
     */
    void run(float l, float r) {
        float input = (l + r) * 0.015f;
        // The pre-delay line is written on every frame, so changing the pre-delay while playing
        // reads recent input rather than an old tail.
        pre[preAt] = input;
        int read = preAt - preLength;
        if (read < 0) read += pre.length;
        input = pre[read];
        preAt = preAt + 1 == pre.length ? 0 : preAt + 1;
        float left = 0, right = 0;
        for (int side = 0; side < 2; side++) {
            float out = 0;
            for (int i = 0; i < 8; i++) {
                int n = side * 8 + i;
                float[] line = comb[n];
                int at = combAt[n];
                float value = line[at];
                store[n] = value * (1 - damp) + store[n] * damp;
                line[at] = input + store[n] * feedback;
                combAt[n] = at + 1 == line.length ? 0 : at + 1;
                out += value;
            }
            for (int i = 0; i < 4; i++) {
                int n = side * 4 + i;
                float[] line = pass[n];
                int at = passAt[n];
                float buffered = line[at], next = buffered - out;
                line[at] = out + buffered * 0.5f;
                passAt[n] = at + 1 == line.length ? 0 : at + 1;
                out = next;
            }
            if (side == 0) left = out; else right = out;
        }
        outL = (left * wet1 + right * wet2) * wet;
        outR = (right * wet1 + left * wet2) * wet;
    }

    /** The comb feedback for a decay value. */
    static float feedback(float decay) { return 0.7f + clamp(decay, 0f, 1f) * 0.28f; }

    /** The damping used for a decay and a stored damping (0 follows the decay). */
    static float damping(float decay, float damping) {
        return damping <= 0f ? 0.2f + (1f - clamp(decay, 0f, 1f)) * 0.2f : clamp(damping, 0f, 1f) * 0.9f;
    }

    /**
     * About how long the tail takes to fall by 60 dB, in seconds, from the average comb length
     * and the feedback. Damping shortens the high frequencies further; this is the low end.
     */
    static float seconds(float decay) {
        double g = feedback(decay), comb = 1367.0 / 44100.0;
        return (float) (-3.0 * comb / Math.log10(g));
    }

    /** The decay as text for the slider, for example "1.2 s". */
    static String decayText(float decay) {
        float s = seconds(decay);
        return s < 10 ? String.format(Locale.ROOT, "%.1f s", s) : Math.round(s) + " s";
    }

    /** Index of the preset whose values match, or -1. */
    static int preset(float mix, float decay, float preDelayMs, float damping, float width) {
        for (int i = 0; i < VALUES.length; i++) {
            float[] v = VALUES[i];
            if (Math.abs(v[0] - mix) < 0.01f && Math.abs(v[1] - decay) < 0.01f && Math.abs(v[2] - preDelayMs) < 0.6f
                    && Math.abs(v[3] - damping) < 0.01f && Math.abs(v[4] - width) < 0.01f) return i;
        }
        return -1;
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
}
