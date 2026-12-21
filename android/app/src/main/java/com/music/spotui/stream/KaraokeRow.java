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
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import com.music.spotui.karaoke.Karaoke;

/**
 * The AI karaoke controls in the Speed and pitch card of Now Playing: a switch that takes the vocal
 * out of the song that is playing, and, while it is on, a Vocals slider that sets how much of the
 * vocal stays audible (0 to 100 % in steps of 5 %). The row follows {@link Karaoke#getState()}, so it
 * also shows the model download and the simpler reduction that is used until the model is ready.
 */
final class KaraokeRow extends LinearLayout {
    private static final int WHITE = SpeedCard.WHITE, DIM = SpeedCard.DIM, CHIP = SpeedCard.CHIP, INK = 0xff101418;

    private final Context c;
    private final TextView detail, toggle, levelText;
    private final LinearLayout levelRow;
    private final SeekBar level;
    private final ProgressBar download;
    private AutoCloseable watch;
    private boolean syncing;

    KaraokeRow(Context context) {
        super(context);
        c = context;
        setOrientation(VERTICAL);
        setTag("spowotify_karaoke_row");

        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(SpeedCard.dp(c, 48));
        ImageView mark = new ImageView(c);
        mark.setImageDrawable(new SoundIcons(SoundIcons.MIC, WHITE, SpeedCard.dp(c, 22)));
        mark.setScaleType(ImageView.ScaleType.CENTER);
        mark.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(SpeedCard.dp(c, 28), SpeedCard.dp(c, 28));
        mp.rightMargin = SpeedCard.dp(c, 12);
        head.addView(mark, mp);

        LinearLayout titles = new LinearLayout(c);
        titles.setOrientation(VERTICAL);
        titles.addView(PlaybackSettingsUi.text(c, "AI karaoke", 15, 2, WHITE));
        detail = PlaybackSettingsUi.text(c, "", 13, 0, DIM);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-1, -2);
        dp.topMargin = SpeedCard.dp(c, 2);
        titles.addView(detail, dp);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));

        toggle = PlaybackSettingsUi.text(c, "Off", 14, 1, WHITE);
        toggle.setGravity(Gravity.CENTER);
        toggle.setMinHeight(SpeedCard.dp(c, 38));
        toggle.setMinWidth(SpeedCard.dp(c, 64));
        toggle.setPadding(SpeedCard.dp(c, 14), 0, SpeedCard.dp(c, 14), 0);
        toggle.setFocusable(true);
        toggle.setClickable(true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = SpeedCard.dp(c, 12);
        head.addView(toggle, tp);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.topMargin = SpeedCard.dp(c, 14);
        addView(head, hp);

        download = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        download.setMax(1000);
        download.setProgressTintList(ColorStateList.valueOf(WHITE));
        download.setProgressBackgroundTintList(ColorStateList.valueOf(0x4dffffff));
        download.setVisibility(GONE);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, SpeedCard.dp(c, 4));
        pp.topMargin = SpeedCard.dp(c, 8);
        addView(download, pp);

        levelRow = new LinearLayout(c);
        levelRow.setGravity(Gravity.CENTER_VERTICAL);
        levelRow.addView(PlaybackSettingsUi.text(c, "Vocals", 13, 1, DIM));
        level = new SeekBar(c);
        level.setMax(20);
        Lang.describe(level, "Vocal level");
        level.setProgressTintList(ColorStateList.valueOf(WHITE));
        level.setThumbTintList(ColorStateList.valueOf(WHITE));
        level.setProgressBackgroundTintList(ColorStateList.valueOf(0x4dffffff));
        levelRow.addView(level, new LinearLayout.LayoutParams(0, SpeedCard.dp(c, 44), 1));
        levelText = PlaybackSettingsUi.text(c, "", 13, 1, WHITE);
        levelText.setMinWidth(SpeedCard.dp(c, 44));
        levelText.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        levelRow.addView(levelText);
        levelRow.setVisibility(GONE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = SpeedCard.dp(c, 4);
        addView(levelRow, lp);

        toggle.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            Karaoke.INSTANCE.toggle(c);
        });
        head.setOnClickListener(v -> toggle.performClick());
        level.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (syncing || !user) return;
                if (v == 0 || v == 20) s.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                Karaoke.INSTANCE.setLevel(v / 20f);
            }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        });
        render(Karaoke.INSTANCE.getState().getValue());
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (watch == null) watch = Karaoke.watch(this::render);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (watch != null) {
            try { watch.close(); } catch (Exception ignored) { }
            watch = null;
        }
        super.onDetachedFromWindow();
    }

    private void render(Karaoke.State state) {
        syncing = true;
        boolean on = state.getOn();
        int percent = Math.round(state.getLevel() * 100);
        String text;
        if (!on) text = "Takes the vocal out of this song, on this phone";
        else if (state.getDetail() != null) text = state.getDetail();
        else text = "Vocal separated by AI";
        Lang.setText(detail, text);

        Lang.setText(toggle, on ? "On" : "Off");
        toggle.setTextColor(on ? INK : WHITE);
        GradientDrawable pill = SpeedCard.round(on ? WHITE : CHIP, SpeedCard.dp(c, 19));
        toggle.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40ffffff), pill, null));
        Lang.describe(toggle, on ? "AI karaoke, on" : "AI karaoke, off");

        Float progress = state.getProgress();
        download.setVisibility(on && progress != null ? VISIBLE : GONE);
        if (progress != null) download.setProgress(Math.round(progress * 1000));

        levelRow.setVisibility(on ? VISIBLE : GONE);
        level.setProgress(Math.round(state.getLevel() * 20));
        Lang.setText(levelText, percent + " %");
        androidx.core.view.ViewCompat.setStateDescription(level, percent + " percent");
        syncing = false;
    }
}
