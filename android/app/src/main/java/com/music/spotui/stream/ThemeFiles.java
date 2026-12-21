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

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;

/**
 * Saves a colour theme to a file, or opens a theme file, through the system file picker. The
 * result goes back to the Customize editor that asked for it.
 */
public final class ThemeFiles extends Activity {
    /** Receives the outcome of a file action. */
    public interface Receiver {
        /** A theme file was opened. */
        void opened(String name, int[] colors);
        /** A short message for the listener. */
        void notice(String text);
    }

    private static final int SAVE = 1, OPEN = 2;
    private static final int MAX_BYTES = 64 * 1024;
    private static WeakReference<Receiver> receiver = new WeakReference<>(null);
    private static String pendingName;
    private static int[] pendingColors;

    public static void save(Context c, String name, int[] colors, Receiver to) {
        pendingName = name;
        pendingColors = colors.clone();
        start(c, true, to);
    }

    public static void open(Context c, Receiver to) { start(c, false, to); }

    private static void start(Context c, boolean save, Receiver to) {
        receiver = new WeakReference<>(to);
        Intent intent = new Intent(c, ThemeFiles.class).putExtra("save", save);
        if (!(c instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(intent);
    }

    /** A file name made from [name]: letters, digits and dashes only. */
    static String fileName(String name) {
        String base = name == null ? "" : name.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (base.isEmpty()) base = "theme";
        if (base.length() > 40) base = base.substring(0, 40);
        return base + ".spowotify-theme.json";
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return;
        boolean save = getIntent().getBooleanExtra("save", true);
        if (save && pendingColors == null) { finish(); return; }
        Intent intent = new Intent(save ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        if (save) {
            intent.setType("application/json");
            intent.putExtra(Intent.EXTRA_TITLE, fileName(pendingName));
        } else {
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
        }
        try {
            startActivityForResult(intent, save ? SAVE : OPEN);
        } catch (Throwable error) {
            tell("No file picker is available on this phone");
            finish();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        Uri uri = data == null ? null : data.getData();
        if (result == RESULT_OK && uri != null) {
            if (request == SAVE) {
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    out.write(ThemeStore.file(pendingName, pendingColors).getBytes(StandardCharsets.UTF_8));
                    tell("Theme saved to a file");
                } catch (Throwable error) {
                    tell("Couldn't save the file");
                }
            } else {
                try {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        byte[] buffer = new byte[8192];
                        int n;
                        while ((n = in.read(buffer)) > 0) {
                            bytes.write(buffer, 0, n);
                            if (bytes.size() > MAX_BYTES) throw new IllegalArgumentException("too large");
                        }
                    }
                    String[] name = new String[1];
                    int[] colors = ThemeStore.fromFile(new String(bytes.toByteArray(), StandardCharsets.UTF_8), name);
                    Receiver to = receiver.get();
                    if (to != null) to.opened(name[0], colors);
                } catch (Throwable error) {
                    tell("That file isn't a Spowotify theme");
                }
            }
        }
        if (request == SAVE) { pendingName = null; pendingColors = null; }
        finish();
    }

    private void tell(String text) {
        Receiver to = receiver.get();
        if (to != null) to.notice(text);
        else com.music.spotui.update.AppNotice.show(text);
    }
}
