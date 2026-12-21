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
import android.view.View;
import android.view.ViewGroup;

/**
 * Lays its children out in rows from left to right, starting a new row when the next child does
 * not fit, with [gap] pixels between children and rows. The Now Playing layout and speed card
 * use it for rows of chips.
 */
final class FlowRow extends ViewGroup {
    final int gap;

    FlowRow(Context c, int gap) { super(c); this.gap = gap; }

    @Override protected void onMeasure(int ws, int hs) {
        int max = MeasureSpec.getSize(ws), x = 0, y = 0, line = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i); v.measure(MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED);
            if (x > 0 && x + v.getMeasuredWidth() > max) { x = 0; y += line + gap; line = 0; }
            x += v.getMeasuredWidth() + gap; line = Math.max(line, v.getMeasuredHeight());
        }
        setMeasuredDimension(max, y + line);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int max = r - l, x = 0, y = 0, line = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (x > 0 && x + v.getMeasuredWidth() > max) { x = 0; y += line + gap; line = 0; }
            v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
            x += v.getMeasuredWidth() + gap; line = Math.max(line, v.getMeasuredHeight());
        }
    }
}
