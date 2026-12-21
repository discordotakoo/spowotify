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
package com.music.spotui.karaoke

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The vocal separation model karaoke uses: UVR-MDX-NET 9482 from the Ultimate Vocal Remover project's
 * public model release (MIT licence). It is not part of the APK; the first use downloads it once into
 * `no_backup/karaoke`. The file is pinned by size and SHA-256, so only the published bytes are kept.
 */
object KaraokeModel {
    const val URL = "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/UVR_MDXNET_9482.onnx"
    const val SIZE = 29_704_436L
    const val SHA256 = "f4f365207c56deb115bceedff3ad8fe98a751c745f9e370cecec6226b8b47184"
    private const val NAME = "UVR_MDXNET_9482.onnx"

    fun file(context: Context): File = File(File(context.noBackupFilesDir, "karaoke"), NAME)

    /** True when the verified model is on the device. */
    fun installed(context: Context): Boolean = file(context).let { it.isFile && it.length() == SIZE }

    /** Downloads and verifies the model. Worker thread only; a partial file is removed on failure. */
    @Synchronized
    fun download(context: Context, progress: (Long, Long) -> Unit) {
        if (installed(context)) return
        val target = file(context)
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, "$NAME.part")
        try {
            var address = URL
            var connection: HttpURLConnection
            var hops = 0
            while (true) {
                connection = (java.net.URL(address).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "Spowotify")
                }
                val code = connection.responseCode
                if (code in 300..399 && hops < 5) {
                    val next = connection.getHeaderField("Location") ?: throw IOException("Redirect without an address")
                    connection.disconnect()
                    address = java.net.URL(java.net.URL(address), next).toString()
                    require(address.startsWith("https://")) { "The model is only fetched over HTTPS" }
                    hops++
                    continue
                }
                if (code != 200) {
                    connection.disconnect()
                    throw IOException("The model download answered HTTP $code")
                }
                break
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var last = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val n = input.read(buffer)
                        if (n < 0) break
                        done += n
                        if (done > SIZE) throw IOException("The model is larger than expected")
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                        if (done - last >= 256 * 1024) {
                            last = done
                            progress(done, SIZE)
                        }
                    }
                }
            }
            connection.disconnect()
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (done != SIZE || hash != SHA256) throw IOException("The downloaded model does not match the published file")
            if (!part.renameTo(target)) throw IOException("The model could not be stored")
            progress(SIZE, SIZE)
        } finally {
            part.delete()
        }
    }

    /** Removes the model. */
    fun remove(context: Context) {
        file(context).delete()
    }
}
