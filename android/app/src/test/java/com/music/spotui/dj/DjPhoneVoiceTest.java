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

package com.music.spotui.dj;

import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Checks which Android voices the DJ can offer for on-device narration. */
public final class DjPhoneVoiceTest {
    @Test
    public void localVoicesCanBeSelected() {
        assertTrue(DjPhoneVoice.isInstalled(false, Set.of()));
        assertTrue(DjPhoneVoice.isInstalled(false, null));
    }

    @Test
    public void voicesThatNeedADownloadOrNetworkAreExcluded() {
        assertFalse(DjPhoneVoice.isInstalled(false, Set.of("notInstalled")));
        assertFalse(DjPhoneVoice.isInstalled(true, Set.of()));
    }
}
