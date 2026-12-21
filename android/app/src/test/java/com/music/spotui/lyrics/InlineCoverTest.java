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
package com.music.spotui.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Host tests for {@link SpicyLyrics#coverChildren}, which hides the inline lyrics view's children
 * while the full-screen lyrics cover them and shows them again afterwards.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class InlineCoverTest {

    private final Context context = RuntimeEnvironment.getApplication();

    @Test
    public void coveringHidesVisibleChildrenAndKeepsSurfacesAndHiddenChildren() {
        FrameLayout parent = new FrameLayout(context);
        View backdrop = add(parent, new View(context), View.VISIBLE);
        View lyrics = add(parent, new View(context), View.VISIBLE);
        View gone = add(parent, new View(context), View.GONE);
        View invisible = add(parent, new View(context), View.INVISIBLE);
        SurfaceView surface = add(parent, new SurfaceView(context), View.VISIBLE);
        List<View> hidden = new ArrayList<>();

        SpicyLyrics.coverChildren(parent, true, hidden);

        assertEquals(View.INVISIBLE, backdrop.getVisibility());
        assertEquals(View.INVISIBLE, lyrics.getVisibility());
        assertEquals(View.GONE, gone.getVisibility());
        assertEquals(View.INVISIBLE, invisible.getVisibility());
        assertEquals(View.VISIBLE, surface.getVisibility());
        assertEquals(2, hidden.size());

        SpicyLyrics.coverChildren(parent, false, hidden);

        assertEquals(View.VISIBLE, backdrop.getVisibility());
        assertEquals(View.VISIBLE, lyrics.getVisibility());
        assertEquals(View.GONE, gone.getVisibility());
        assertEquals(View.INVISIBLE, invisible.getVisibility());
        assertEquals(View.VISIBLE, surface.getVisibility());
        assertTrue(hidden.isEmpty());
    }

    @Test
    public void uncoveringKeepsChangesMadeWhileCovered() {
        FrameLayout parent = new FrameLayout(context);
        View backdrop = add(parent, new View(context), View.VISIBLE);
        View removed = add(parent, new View(context), View.VISIBLE);
        View shown = add(parent, new View(context), View.VISIBLE);
        List<View> hidden = new ArrayList<>();
        SpicyLyrics.coverChildren(parent, true, hidden);

        // While covered, other code hides the backdrop for good, removes one child and shows
        // another again; uncovering must not undo those changes or touch the removed child.
        backdrop.setVisibility(View.GONE);
        parent.removeView(removed);
        shown.setVisibility(View.VISIBLE);
        SpicyLyrics.coverChildren(parent, false, hidden);

        assertEquals(View.GONE, backdrop.getVisibility());
        assertEquals(View.INVISIBLE, removed.getVisibility());
        assertEquals(View.VISIBLE, shown.getVisibility());
        assertTrue(hidden.isEmpty());
    }

    private static <T extends View> T add(FrameLayout parent, T child, int visibility) {
        child.setVisibility(visibility);
        parent.addView(child);
        return child;
    }
}
