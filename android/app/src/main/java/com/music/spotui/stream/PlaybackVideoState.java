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

final class PlaybackVideoState {
    boolean frame;
    boolean ready;
    boolean failed;
    boolean attached = true;
    /**
     * Set when a video that had rendered a frame has been buffering for longer than a loop seam
     * takes. The frozen frame then no longer counts as visible, so the screen starts its recovery
     * and falls back to the cover if the video does not play again. Cleared when it plays again.
     */
    boolean stalled;
    void firstFrame() { frame = true; ready = true; }
    /** Marks a rendered video that is still buffering as stalled; see {@link #stalled}. */
    void stall() { if (frame) { stalled = true; } }
    void state(int state) {
        if (state == 3) {
            ready = true;
            stalled = false;
        } else if (state == 2) {
            // Keep an already-rendered video visible through brief buffering or loop seams so
            // the TextureView holds its current frame instead of flashing the cover behind it.
            if (!frame) {
                ready = false;
            }
        } else {
            ready = false;
            if (state == 1) {
                frame = false;
            }
        }
    }
    void error() { failed = true; frame = false; ready = false; }
    void detach() { attached = false; frame = false; ready = false; }
    /** The video output was removed; readiness of the player itself is unchanged. */
    void outputLost() { frame = false; }
    boolean visible(boolean offline) { return attached && frame && ready && !failed && !stalled; }
}
