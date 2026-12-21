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
package com.music.spotui.connect;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.music.spotui.data.entity.SongsModel;
import com.music.spotui.di.CurrentSongState;
import com.music.spotui.di.SongPlayer;
import com.music.spotui.stream.Lang;
import java.lang.ref.WeakReference;
import java.util.List;

/**
 * Bottom sheet device picker for local audio routes and Spotify Connect devices.
 */
public final class ConnectSheet {
    private static final int SURFACE = 0xff202b2f;
    private static final int CARD = 0xff2b383d;
    private static final int CHIP = 0xff3e4d53;
    private static final int TEXT = 0xffecf4f7;
    private static final int MUTED = 0xffb3c3ca;
    private static final int GREEN = 0xff1ed760;
    private static WeakReference<Dialog> active = new WeakReference<>(null);
    private static long loadGeneration;

    private ConnectSheet() { }

    static Activity activity(Context context) {
        for (Context current = context; current != null; current = current instanceof ContextWrapper ? ((ContextWrapper) current).getBaseContext() : null) {
            if (current instanceof Activity) return (Activity) current;
            if (!(current instanceof ContextWrapper)) break;
        }
        return null;
    }

    private static int dp(Context context, float value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    private static GradientDrawable shape(int color, float radius) {
        GradientDrawable value = new GradientDrawable();
        value.setColor(color);
        value.setCornerRadius(radius);
        return value;
    }

    private static TextView text(Context context, String value, float size, int color, boolean bold) {
        TextView label = new TextView(context);
        label.setText(value);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        label.setTextColor(color);
        label.setTypeface(Typeface.create(bold ? "sans-serif" : "sans-serif-medium", bold ? Typeface.BOLD : Typeface.NORMAL));
        label.setIncludeFontPadding(false);
        return label;
    }

    static final class GlyphView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int glyph;
        final int color;
        GlyphView(Context context, int glyph, int color) {
            super(context);
            this.glyph = glyph;
            this.color = color;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            float size = Math.min(getWidth(), getHeight());
            ConnectGlyphs.draw(canvas, glyph, (getWidth() - size) / 2f, (getHeight() - size) / 2f, size, color, paint);
        }
    }

    static final class BarsView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boolean animate;
        BarsView(Context context) {
            super(context);
            paint.setColor(GREEN);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float bar = w / 4.6f;
            double t = SystemClock.uptimeMillis() / 1000.0;
            float[] phase = {0f, 1.7f, 0.9f};
            for (int i = 0; i < 3; i++) {
                float level = animate
                    ? (float) (0.35 + 0.65 * Math.abs(Math.sin(t * (3.1 + i * 0.7) + phase[i])))
                    : new float[]{0.55f, 0.9f, 0.4f}[i];
                float left = i * bar * 1.8f;
                canvas.drawRect(left, h * (1 - level), left + bar, h, paint);
            }
            if (animate && isShown()) postInvalidateDelayed(48);
        }
    }

    public static void show(Context context) {
        Activity owner = activity(context);
        if (owner == null || owner.isFinishing() || owner.isDestroyed()) return;
        ConnectState.init(owner);
        ConnectState.refresh();
        Dialog previous = active.get();
        if (previous != null && previous.isShowing()) previous.dismiss();

        Dialog dialog = new Dialog(owner);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout panel = new LinearLayout(owner);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable fill = shape(SURFACE, 0);
        float radius = dp(owner, 26);
        fill.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        panel.setBackground(fill);

        View handle = new View(owner);
        handle.setBackground(shape(0xff71848c, dp(owner, 2)));
        handle.setContentDescription(Lang.t("Close"));
        LinearLayout.LayoutParams handleSize = new LinearLayout.LayoutParams(dp(owner, 40), dp(owner, 5));
        handleSize.gravity = Gravity.CENTER_HORIZONTAL;
        handleSize.topMargin = dp(owner, 10);
        handleSize.bottomMargin = dp(owner, 18);
        panel.addView(handle, handleSize);

        ScrollView scroll = new ScrollView(owner);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(owner);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(owner, 18), 0, dp(owner, 18), dp(owner, 8));
        scroll.addView(body);
        panel.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        TextView bluetooth = bluetoothButton(owner, dialog);
        LinearLayout.LayoutParams bluetoothSize = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(owner, 76));
        bluetoothSize.setMargins(dp(owner, 18), dp(owner, 8), dp(owner, 18), dp(owner, 16));
        panel.addView(bluetooth, bluetoothSize);

        LinearLayout local = new LinearLayout(owner);
        local.setOrientation(LinearLayout.VERTICAL);
        body.addView(local);

        LinearLayout tvList = new LinearLayout(owner);
        tvList.setOrientation(LinearLayout.VERTICAL);
        body.addView(tvList);
        populateTvs(owner, dialog, tvList);

        // Cast speakers and displays found on this Wi-Fi (see SpeakerCast and CastDiscovery).
        LinearLayout speakerList = new LinearLayout(owner);
        speakerList.setOrientation(LinearLayout.VERTICAL);
        body.addView(speakerList);
        Runnable speakers = () -> { if (dialog.isShowing()) populateSpeakers(owner, dialog, speakerList); };
        com.music.spotui.cast.CastDiscovery.INSTANCE.addWatcher(speakers);
        com.music.spotui.cast.CastDiscovery.INSTANCE.start(owner);
        populateSpeakers(owner, dialog, speakerList);

        TextView header = text(owner, Lang.t("Spotify Connect"), 16, MUTED, true);
        header.setPadding(dp(owner, 4), dp(owner, 22), 0, dp(owner, 6));
        body.addView(header);

        LinearLayout remoteList = new LinearLayout(owner);
        remoteList.setOrientation(LinearLayout.VERTICAL);
        body.addView(remoteList);

        Runnable listener = () -> { if (dialog.isShowing()) populate(owner, dialog, local); };
        ConnectState.listen(listener);
        dialog.setOnDismissListener(ignored -> {
            ConnectState.unlisten(listener);
            com.music.spotui.cast.CastDiscovery.INSTANCE.removeWatcher(speakers);
            com.music.spotui.cast.CastDiscovery.INSTANCE.stop();
            loadGeneration++;
            if (active.get() == dialog) active = new WeakReference<>(null);
        });

        dialog.setContentView(panel);
        populate(owner, dialog, local);
        loadRemote(owner, dialog, remoteList);
        dialog.show();
        active = new WeakReference<>(dialog);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            int height = Math.round(owner.getResources().getDisplayMetrics().heightPixels * 0.72f);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, height);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.dimAmount = 0.6f;
            if (Build.VERSION.SDK_INT >= 31) {
                params.flags |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
                params.setBlurBehindRadius(dp(owner, 16));
            }
            window.setAttributes(params);
            window.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 29) window.setNavigationBarContrastEnforced(false);
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false);
                WindowManager.LayoutParams edge = window.getAttributes();
                edge.setFitInsetsTypes(0);
                edge.setFitInsetsSides(0);
                window.setAttributes(edge);
            }
            panel.setOnApplyWindowInsetsListener((view, insets) -> {
                int bottom = Build.VERSION.SDK_INT >= 30
                    ? insets.getInsets(android.view.WindowInsets.Type.systemBars()).bottom
                    : insets.getSystemWindowInsetBottom();
                panel.setPadding(0, 0, 0, bottom);
                return insets;
            });
            panel.requestApplyInsets();
        }

        float[] start = {0};
        handle.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) start[0] = event.getRawY();
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                if (event.getRawY() - start[0] > dp(owner, 50)) dialog.dismiss();
                else view.performClick();
            }
            return true;
        });
        handle.setOnClickListener(view -> dialog.dismiss());
    }

    private static TextView bluetoothButton(Activity owner, Dialog dialog) {
        TextView button = text(owner, Lang.t("Bluetooth"), 16, GREEN, false);
        button.setGravity(Gravity.CENTER);
        button.setBackground(shape(CARD, dp(owner, 14)));
        GlyphDrawable icon = new GlyphDrawable(ConnectGlyphs.BLUETOOTH, GREEN, dp(owner, 26));
        button.setCompoundDrawablesWithIntrinsicBounds(null, icon, null, null);
        button.setCompoundDrawablePadding(dp(owner, 6));
        button.setPadding(0, dp(owner, 12), 0, dp(owner, 10));
        button.setContentDescription(Lang.t("Bluetooth"));
        button.setOnClickListener(view -> {
            dialog.dismiss();
            openBluetooth(owner);
        });
        return button;
    }

    static final class GlyphDrawable extends android.graphics.drawable.Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int glyph;
        private final int color;
        private final int size;
        GlyphDrawable(int glyph, int color, int size) {
            this.glyph = glyph;
            this.color = color;
            this.size = size;
            setBounds(0, 0, size, size);
        }
        @Override public void draw(Canvas canvas) {
            ConnectGlyphs.draw(canvas, glyph, getBounds().left, getBounds().top, size, color, paint);
        }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private static void populate(Activity owner, Dialog dialog, LinearLayout body) {
        body.removeAllViews();
        TextView title = text(owner, Lang.t("Connect"), 26, TEXT, true);
        title.setPadding(dp(owner, 4), 0, 0, dp(owner, 18));
        body.addView(title);

        ConnectState.Output output = ConnectState.output();
        ConnectState.Output local = ConnectState.local();
        body.addView(card(owner, output));
        if (com.music.spotui.cast.SpeakerCast.INSTANCE.getActive()) body.addView(speakerVolume(owner));

        if (output.kind != ConnectState.PHONE) {
            body.addView(row(
                owner,
                ConnectGlyphs.PHONE,
                Lang.t("This phone"),
                output.kind == ConnectState.REMOTE ? Lang.t("Play on this phone") : Lang.t("Switch in Android's output picker"),
                view -> {
                    if (ConnectState.remote() != null) {
                        returnToPhone(owner);
                        dialog.dismiss();
                    } else {
                        dialog.dismiss();
                        openOutputSwitcher(owner);
                    }
                }
            ));
        }

        for (ConnectState.Device device : ConnectState.devices()) {
            if (output.kind != ConnectState.REMOTE && device.kind == local.kind) continue;
            int glyph = device.kind == ConnectState.BLUETOOTH ? ConnectGlyphs.HEADPHONES
                : device.kind == ConnectState.USB ? ConnectGlyphs.USB
                : ConnectGlyphs.HEADPHONES;
            String sub = device.kind == ConnectState.BLUETOOTH ? Lang.t("Bluetooth")
                : device.kind == ConnectState.USB ? "USB"
                : Lang.t("Wired");
            body.addView(row(
                owner,
                glyph,
                device.kind == local.kind && local.kind != ConnectState.PHONE ? local.name : device.name,
                sub,
                view -> {
                    dialog.dismiss();
                    openOutputSwitcher(owner);
                }
            ));
        }
    }

    private static View card(Activity owner, ConnectState.Output output) {
        LinearLayout card = new LinearLayout(owner);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(shape(CARD, dp(owner, 18)));
        card.setPadding(dp(owner, 20), dp(owner, 18), dp(owner, 16), dp(owner, 18));

        LinearLayout words = new LinearLayout(owner);
        words.setOrientation(LinearLayout.VERTICAL);

        LinearLayout heading = new LinearLayout(owner);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(owner, output.name, 24, TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        heading.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String quality = SongPlayer.INSTANCE.getCurrentQuality();
        if (quality != null && !quality.isBlank() && output.kind != ConnectState.REMOTE) {
            TextView chip = text(owner, quality, 12, TEXT, false);
            chip.setSingleLine(true);
            chip.setBackground(shape(CHIP, dp(owner, 5)));
            chip.setPadding(dp(owner, 7), dp(owner, 4), dp(owner, 7), dp(owner, 4));
            LinearLayout.LayoutParams chipSize = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipSize.leftMargin = dp(owner, 10);
            heading.addView(chip, chipSize);
        }
        words.addView(heading);

        if (output.kind != ConnectState.PHONE) {
            LinearLayout via = new LinearLayout(owner);
            via.setGravity(Gravity.CENTER_VERTICAL);
            via.setPadding(0, dp(owner, 6), 0, 0);
            via.addView(text(owner, "└", 16, MUTED, false));
            if (output.kind == ConnectState.REMOTE) {
                String route = com.music.spotui.tvsync.TvCast.OUTPUT_TYPE.equals(output.detail)
                    ? com.music.spotui.tvsync.TvCast.OUTPUT_TYPE
                    : output.detail != null && output.detail.startsWith(com.music.spotui.cast.SpeakerCast.OUTPUT_TYPE)
                    ? com.music.spotui.cast.SpeakerCast.OUTPUT_TYPE : Lang.t("Spotify Connect");
                via.addView(text(owner, "  " + route, 15, MUTED, false));
            } else {
                GlyphView small = new GlyphView(owner, ConnectGlyphs.forSmall(output), MUTED);
                LinearLayout.LayoutParams smallSize = new LinearLayout.LayoutParams(dp(owner, 16), dp(owner, 16));
                smallSize.setMargins(dp(owner, 8), 0, dp(owner, 8), 0);
                via.addView(small, smallSize);
                via.addView(text(owner, Lang.t("This phone"), 15, MUTED, false));
            }
            words.addView(via);
        }

        CurrentSongState state = SongPlayer.INSTANCE.currentState();
        String nowTitle = state != null ? state.getTitle().getValue() : ConnectState.title;
        String nowSinger = state != null ? state.getSinger().getValue() : ConnectState.singer;
        if (!nowTitle.isEmpty()) {
            LinearLayout playing = new LinearLayout(owner);
            playing.setGravity(Gravity.CENTER_VERTICAL);
            playing.setPadding(0, dp(owner, 12), 0, 0);
            BarsView bars = new BarsView(owner);
            bars.animate = output.kind == ConnectState.REMOTE || SongPlayer.INSTANCE.isPlaying();
            playing.addView(bars, new LinearLayout.LayoutParams(dp(owner, 14), dp(owner, 14)));
            TextView line = text(owner, nowSinger.isEmpty() ? nowTitle : nowTitle + " — " + nowSinger, 15, GREEN, false);
            line.setSingleLine(true);
            line.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            line.setMarqueeRepeatLimit(-1);
            line.setSelected(true);
            LinearLayout.LayoutParams lineSize = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lineSize.leftMargin = dp(owner, 8);
            playing.addView(line, lineSize);
            words.addView(playing);
        }

        card.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        GlyphView big = new GlyphView(owner, ConnectGlyphs.forOutput(output), GREEN);
        LinearLayout.LayoutParams bigSize = new LinearLayout.LayoutParams(dp(owner, 54), dp(owner, 54));
        bigSize.leftMargin = dp(owner, 12);
        card.addView(big, bigSize);
        card.setContentDescription(output.name);
        LinearLayout.LayoutParams spacing = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spacing.bottomMargin = dp(owner, 10);
        card.setLayoutParams(spacing);
        return card;
    }

    private static LinearLayout row(Activity owner, int glyph, String name, String sub, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(owner);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(owner, 64));
        row.setPadding(dp(owner, 8), dp(owner, 8), dp(owner, 8), dp(owner, 8));
        row.setBackground(owner.getDrawable(android.R.drawable.list_selector_background));
        GlyphView icon = new GlyphView(owner, glyph, TEXT);
        row.addView(icon, new LinearLayout.LayoutParams(dp(owner, 30), dp(owner, 30)));

        LinearLayout words = new LinearLayout(owner);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView label = text(owner, name, 18, TEXT, false);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(label);
        TextView detail = text(owner, sub, 13, MUTED, false);
        detail.setSingleLine(true);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        detail.setPadding(0, dp(owner, 4), 0, 0);
        detail.setVisibility(sub == null || sub.isEmpty() ? View.GONE : View.VISIBLE);
        words.addView(detail);

        LinearLayout.LayoutParams wordSize = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wordSize.leftMargin = dp(owner, 18);
        row.addView(words, wordSize);
        row.setContentDescription(name + (sub == null || sub.isEmpty() ? "" : ", " + sub));
        if (click != null) row.setOnClickListener(click); else row.setEnabled(false);
        row.setTag(detail);
        return row;
    }

    private static void loadRemote(Activity owner, Dialog dialog, LinearLayout list) {
        long generation = ++loadGeneration;
        list.removeAllViews();
        TextView loading = text(owner, Lang.t("Looking for devices…"), 15, MUTED, false);
        loading.setPadding(dp(owner, 4), dp(owner, 14), 0, dp(owner, 14));
        list.addView(loading);

        ConnectState.WORK.execute(() -> {
            List<ConnectDevice> devices = ConnectManager.getRemoteDevices();
            ConnectState.MAIN.post(() -> {
                if (!dialog.isShowing() || generation != loadGeneration || owner.isDestroyed()) return;
                list.removeAllViews();
                ConnectState.Remote remote = ConnectState.remote();
                int shown = 0;
                for (ConnectDevice device : devices) {
                    if (remote != null && remote.id.equals(device.getDeviceId())) continue;
                    String sub = device.getRestricted() ? Lang.t("Can't be controlled from here")
                        : device.getActive() ? Lang.t("Playing now")
                        : type(device.getDeviceType());
                    LinearLayout row = row(
                        owner,
                        ConnectGlyphs.forType(device.getDeviceType()),
                        device.getName(),
                        sub,
                        device.getRestricted() ? null : view -> connect(owner, dialog, (LinearLayout) view, device)
                    );
                    list.addView(row);
                    shown++;
                }
                if (shown == 0) {
                    TextView empty = text(owner, Lang.t("No other devices found. Tap to refresh."), 15, MUTED, false);
                    empty.setPadding(dp(owner, 4), dp(owner, 14), dp(owner, 4), dp(owner, 14));
                    empty.setOnClickListener(view -> loadRemote(owner, dialog, list));
                    list.addView(empty);
                }
            });
        });
    }

    private static String type(String value) {
        if (value == null || value.isEmpty()) return Lang.t("Spotify Connect");
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        if (lower.equals("computer")) return "Computer";
        if (lower.equals("smartphone")) return "Phone";
        if (lower.equals("castaudio") || lower.equals("castvideo")) return "Google Cast";
        return value.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + value.substring(1).toLowerCase(java.util.Locale.ROOT);
    }

    private static void connect(Activity owner, Dialog dialog, LinearLayout row, ConnectDevice device) {
        TextView detail = (TextView) row.getTag();
        detail.setVisibility(View.VISIBLE);
        detail.setTextColor(GREEN);
        String trackId = currentTrackId();
        if (trackId == null) {
            detail.setText(Lang.t("Pick a track to start"));
            detail.setTextColor(0xffff8a80);
            return;
        }
        detail.setText(Lang.t("Connecting…"));
        row.setEnabled(false);
        long position = SongPlayer.INSTANCE.getCurrentPosition();
        boolean wasPlaying = SongPlayer.INSTANCE.isPlaying();
        if (wasPlaying) SongPlayer.INSTANCE.pause();
        long mark = ConnectState.accountMark();

        ConnectState.WORK.execute(() -> {
            ConnectResult result = ConnectManager.transferToRemote(device.getDeviceId(), trackId, position);
            ConnectState.MAIN.post(() -> {
                // A transfer answered after an account change chose a device of the previous
                // account; it does not become the output (M45).
                if (ConnectState.accountChanged(mark)) {
                    if (dialog.isShowing()) dialog.dismiss();
                    return;
                }
                if (!result.isSuccess()) {
                    if (wasPlaying) SongPlayer.INSTANCE.play();
                    if (dialog.isShowing()) {
                        row.setEnabled(true);
                        detail.setText(Lang.t("Couldn't connect yet"));
                        detail.setTextColor(0xffff8a80);
                    }
                    com.music.spotui.update.AppNotice.error(Lang.t("Couldn't connect yet"));
                    return;
                }
                ConnectState.setRemote(device.getDeviceId(), device.getName(), device.getDeviceType());
                if (dialog.isShowing()) dialog.dismiss();
                com.music.spotui.update.AppNotice.success(Lang.t("Playing on") + " " + device.getName());
            });
        });
    }

    /**
     * Lists the paired Spowotify TVs. Choosing one moves the current queue and position to it,
     * and the phone's controls then control the TV (see TvCast).
     */
    private static void populateTvs(Activity owner, Dialog dialog, LinearLayout list) {
        List<com.music.spotui.tvsync.PairedTv> tvs = com.music.spotui.tvsync.TvSyncStore.INSTANCE.pairedTvs(owner);
        if (tvs.isEmpty()) return;
        TextView header = text(owner, com.music.spotui.tvsync.TvCast.OUTPUT_TYPE, 16, MUTED, true);
        header.setPadding(dp(owner, 4), dp(owner, 22), 0, dp(owner, 6));
        list.addView(header);
        ConnectState.Remote remote = ConnectState.remote();
        for (com.music.spotui.tvsync.PairedTv tv : tvs) {
            String id = com.music.spotui.tvsync.TvCast.OUTPUT_PREFIX + tv.getPairId();
            if (remote != null && remote.id.equals(id)) continue;
            LinearLayout row = row(owner, ConnectGlyphs.TV, com.music.spotui.tvsync.TvCastKt.getLabel(tv), com.music.spotui.tvsync.TvCast.OUTPUT_TYPE, null);
            row.setEnabled(true);
            row.setOnClickListener(view -> {
                TextView detail = (TextView) row.getTag();
                detail.setVisibility(View.VISIBLE);
                detail.setTextColor(GREEN);
                detail.setText(Lang.t("Connecting…"));
                row.setEnabled(false);
                if (com.music.spotui.cast.SpeakerCast.INSTANCE.getActive()) {
                    // The speaker's position carries over to the TV through the phone's player.
                    Long position = com.music.spotui.cast.SpeakerCast.INSTANCE.positionMs();
                    com.music.spotui.cast.SpeakerCast.INSTANCE.returnToPhone(false);
                    if (position != null) SongPlayer.INSTANCE.seekTo(position);
                }
                com.music.spotui.tvsync.TvCast.INSTANCE.start(owner, tv, (ok, message) -> {
                    if (ok) {
                        if (dialog.isShowing()) dialog.dismiss();
                    } else if (dialog.isShowing()) {
                        row.setEnabled(true);
                        detail.setText(message);
                        detail.setTextColor(0xffff8a80);
                    }
                    com.music.spotui.update.AppNotice.show(owner, message);
                    return kotlin.Unit.INSTANCE;
                });
            });
            list.addView(row);
        }
    }

    /**
     * Lists the Cast speakers and displays on this Wi-Fi, and offers adding one by its address.
     * Choosing one plays the current song there, and the phone's controls then control it.
     */
    private static void populateSpeakers(Activity owner, Dialog dialog, LinearLayout list) {
        list.removeAllViews();
        TextView header = text(owner, Lang.t("Speakers and displays"), 16, MUTED, true);
        header.setPadding(dp(owner, 4), dp(owner, 22), 0, dp(owner, 6));
        list.addView(header);
        ConnectState.Remote remote = ConnectState.remote();
        List<com.music.spotui.cast.CastDevice> devices = com.music.spotui.cast.CastDiscovery.INSTANCE.getDevices().getValue();
        int shown = 0;
        for (com.music.spotui.cast.CastDevice device : devices) {
            if (remote != null && remote.id.equals(device.getOutputId())) continue;
            String sub = device.getManual() ? Lang.t("Added by address")
                : device.getModel().isEmpty() ? com.music.spotui.cast.SpeakerCast.OUTPUT_TYPE
                : device.getModel();
            LinearLayout row = row(owner, device.getVideo() ? ConnectGlyphs.TV : ConnectGlyphs.SPEAKER, device.getName(), sub, null);
            row.setEnabled(true);
            row.setOnClickListener(view -> startSpeaker(owner, dialog, row, device));
            if (device.getManual()) {
                row.setOnLongClickListener(view -> {
                    new android.app.AlertDialog.Builder(owner)
                        .setTitle(Lang.t("Remove this speaker?"))
                        .setMessage(device.getName() + " · " + device.getHost())
                        .setNegativeButton(Lang.t("Cancel"), null)
                        .setPositiveButton(Lang.t("Remove"), (d, w) ->
                            com.music.spotui.cast.CastDiscovery.INSTANCE.removeManual(owner, device.getId()))
                        .show();
                    return true;
                });
            }
            list.addView(row);
            shown++;
        }
        if (shown == 0) {
            boolean searching = com.music.spotui.cast.CastDiscovery.INSTANCE.getSearching().getValue();
            TextView empty = text(
                owner,
                searching ? Lang.t("Looking for speakers on this Wi-Fi…")
                    : Lang.t("No speakers found. Your phone and the speaker need to be on the same Wi-Fi."),
                15,
                MUTED,
                false
            );
            empty.setPadding(dp(owner, 4), dp(owner, 10), dp(owner, 4), dp(owner, 6));
            list.addView(empty);
        }
        list.addView(row(owner, ConnectGlyphs.DEVICES, Lang.t("Add a speaker by address"),
            Lang.t("For networks that don't show speakers"), view -> addSpeakerByAddress(owner)));
    }

    private static void startSpeaker(Activity owner, Dialog dialog, LinearLayout row, com.music.spotui.cast.CastDevice device) {
        TextView detail = (TextView) row.getTag();
        detail.setVisibility(View.VISIBLE);
        detail.setTextColor(GREEN);
        detail.setText(Lang.t("Connecting…"));
        row.setEnabled(false);
        ConnectState.Remote remote = ConnectState.remote();
        if (remote != null && !remote.id.startsWith(com.music.spotui.cast.SpeakerCast.OUTPUT_PREFIX)) {
            ConnectState.clearRemote(true);
        }
        com.music.spotui.cast.SpeakerCast.INSTANCE.start(owner, device, (ok, message) -> {
            if (ok) {
                if (dialog.isShowing()) dialog.dismiss();
                com.music.spotui.update.AppNotice.success(message);
            } else {
                if (dialog.isShowing()) {
                    row.setEnabled(true);
                    detail.setText(message);
                    detail.setTextColor(0xffff8a80);
                }
                com.music.spotui.update.AppNotice.error(message);
            }
            return kotlin.Unit.INSTANCE;
        });
    }

    /** Asks for a speaker's name and network address, for networks where speakers are not announced. */
    private static void addSpeakerByAddress(Activity owner) {
        LinearLayout form = new LinearLayout(owner);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(owner, 22), dp(owner, 8), dp(owner, 22), 0);
        android.widget.EditText name = new android.widget.EditText(owner);
        name.setHint(Lang.t("Name, for example Kitchen"));
        name.setSingleLine(true);
        form.addView(name);
        android.widget.EditText address = new android.widget.EditText(owner);
        address.setHint(Lang.t("Address, for example 192.168.1.20"));
        address.setSingleLine(true);
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        form.addView(address);
        TextView hint = text(owner, Lang.t("The address is in the speaker's settings in the Google Home app."), 13, 0xff8a9aa0, false);
        hint.setPadding(0, dp(owner, 8), 0, 0);
        form.addView(hint);
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(owner)
            .setTitle(Lang.t("Add a speaker"))
            .setView(form)
            .setNegativeButton(Lang.t("Cancel"), null)
            .setPositiveButton(Lang.t("Add"), null)
            .create();
        dialog.setOnShowListener(shown -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String raw = address.getText().toString().trim();
            String host = raw;
            int port = com.music.spotui.cast.CastChannel.DEFAULT_PORT;
            int colon = raw.lastIndexOf(':');
            if (colon > 0 && raw.indexOf(':') == colon) {
                host = raw.substring(0, colon);
                try { port = Integer.parseInt(raw.substring(colon + 1)); } catch (NumberFormatException ignored) { port = -1; }
            }
            if (host.isEmpty() || port <= 0 || port > 65535 || !host.matches("[A-Za-z0-9._-]+")) {
                address.setError(Lang.t("Enter the speaker's address"));
                return;
            }
            com.music.spotui.cast.CastDiscovery.INSTANCE.addManual(owner, name.getText().toString(), host, port);
            dialog.dismiss();
        }));
        dialog.show();
    }

    /** A volume slider for the Cast speaker that is the output. */
    private static View speakerVolume(Activity owner) {
        LinearLayout row = new LinearLayout(owner);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(shape(CARD, dp(owner, 18)));
        row.setPadding(dp(owner, 18), dp(owner, 10), dp(owner, 12), dp(owner, 10));
        GlyphView icon = new GlyphView(owner, ConnectGlyphs.SPEAKER, MUTED);
        row.addView(icon, new LinearLayout.LayoutParams(dp(owner, 24), dp(owner, 24)));
        android.widget.SeekBar bar = new android.widget.SeekBar(owner);
        bar.setMax(100);
        bar.setProgress(Math.round(com.music.spotui.cast.SpeakerCast.INSTANCE.getVolume().getValue() * 100f));
        bar.setContentDescription(Lang.t("Speaker volume"));
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(GREEN));
        bar.setThumbTintList(android.content.res.ColorStateList.valueOf(TEXT));
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) com.music.spotui.cast.SpeakerCast.INSTANCE.setVolume(progress / 100f);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar seekBar) { }
        });
        LinearLayout.LayoutParams barSize = new LinearLayout.LayoutParams(0, dp(owner, 40), 1f);
        barSize.leftMargin = dp(owner, 8);
        row.addView(bar, barSize);
        LinearLayout.LayoutParams spacing = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spacing.bottomMargin = dp(owner, 10);
        row.setLayoutParams(spacing);
        return row;
    }

    private static void returnToPhone(Activity owner) {
        ConnectState.Remote remote = ConnectState.remote();
        if (remote == null) return;
        if (remote.id.startsWith(com.music.spotui.tvsync.TvCast.OUTPUT_PREFIX)) {
            com.music.spotui.tvsync.TvCast.INSTANCE.returnToPhone(true);
            com.music.spotui.update.AppNotice.success(Lang.t("This phone"));
            return;
        }
        if (remote.id.startsWith(com.music.spotui.cast.SpeakerCast.OUTPUT_PREFIX)) {
            com.music.spotui.cast.SpeakerCast.INSTANCE.returnToPhone(true);
            com.music.spotui.update.AppNotice.success(Lang.t("This phone"));
            return;
        }
        String trackId = currentTrackId();
        ConnectState.WORK.execute(() -> {
            long position = trackId == null ? 0L : ConnectManager.queryRemoteTrackPosition(trackId);
            ConnectState.clearRemote(true);
            ConnectState.MAIN.post(() -> {
                if (position > 1500L) SongPlayer.INSTANCE.seekTo(position);
                if (!SongPlayer.INSTANCE.isPlaying()) SongPlayer.INSTANCE.play();
                com.music.spotui.update.AppNotice.success(Lang.t("This phone"));
            });
        });
    }

    static void openOutputSwitcher(Activity owner) {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                Class<?> routerClass = Class.forName("android.media.MediaRouter2");
                Object router = routerClass.getMethod("getInstance", Context.class).invoke(null, owner);
                if (router != null) {
                    Boolean shown = (Boolean) routerClass.getMethod("showSystemOutputSwitcher").invoke(router);
                    if (Boolean.TRUE.equals(shown)) return;
                }
            } catch (Throwable error) {
                Log.w(ConnectState.TAG, "output switcher unavailable " + error.getClass().getSimpleName());
            }
        }
        openBluetooth(owner);
    }

    static void openBluetooth(Activity owner) {
        try {
            owner.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        } catch (Throwable error) {
            com.music.spotui.update.AppNotice.error(Lang.t("Bluetooth settings unavailable"));
        }
    }

    static String currentTrackId() {
        CurrentSongState state = SongPlayer.INSTANCE.currentState();
        if (state == null) return null;
        int id = state.getSongId().getValue();
        List<SongsModel> queue = state.getQueue().getValue();
        for (SongsModel song : queue) {
            if (song.getId() == id) {
                String value = song.getSpotifyTrackId();
                return value.matches("[A-Za-z0-9]{22}") ? value : null;
            }
        }
        return null;
    }
}
