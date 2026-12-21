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
package com.music.spotui.downloads

import android.app.job.JobParameters
import android.app.job.JobService
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The periodic pass that downloads new songs in kept lists, scheduled by
 * [KeptDownloadSync.schedule]. A pass downloads up to [KeptDownloadSync.SONGS_PER_RUN] songs and
 * finishes; when the system stops it early, the remaining songs wait for the next pass.
 */
class KeptDownloadJob : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!KeptDownloads.enabled(this) || KeptDownloads.all(this).isEmpty()) return false
        work = scope.launch {
            val result = runCatching { KeptDownloadSync.sync(this@KeptDownloadJob) }
                .onFailure { Log.w("KeptDownloads", "pass failed: ${it.message}") }
            jobFinished(params, result.isFailure)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}
