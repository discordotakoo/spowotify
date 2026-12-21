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

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * The daily job scheduled by {@link AutoBackup#schedule}. It writes the settings backup to the
 * chosen file when the settings changed, and asks to run again later when the write failed.
 */
public final class AutoBackupJob extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        if (!AutoBackup.enabled(this)) return false;
        new Thread(() -> {
            AutoBackup.Result result = AutoBackup.write(this, false);
            jobFinished(params, result == AutoBackup.Result.FAILED);
        }, "spowotify-backup-job").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}
