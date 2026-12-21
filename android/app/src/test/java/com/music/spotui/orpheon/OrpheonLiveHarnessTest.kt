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
package com.music.spotui.orpheon

import android.app.Application
import org.robolectric.RuntimeEnvironment
import com.music.spotui.lossless.FlacReader
import com.music.spotui.lossless.LosslessAnalysis
import com.music.spotui.plugin.api.PluginContract
import com.music.spotui.plugin.api.v1.AudioMetadata
import com.music.spotui.plugin.api.v1.TrackDescriptor
import com.music.spotui.plugin.host.PluginHostError
import com.music.spotui.plugin.host.PluginHostResult
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.io.PrintStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Live check of the Orpheon extensions in `out-share/orpheon-packages/unpacked` against the
 * real network.
 *
 * Each package is loaded through the app's own [OrpheonEngine] and [OrpheonProvider] and asked
 * for a few common songs: once through the provider exactly as a tap is (the host's time limit
 * and the stream verification included), once through the raw `audio-source` hook with a long
 * limit (to see what the script would answer with more time), and once through `download-source`.
 * Every HTTP request the script sends is logged with its status and duration. Answers are checked
 * for real FLAC: the header's length and ISRC against the catalog values, the bit depth and sample
 * rate, and a spectrum check of decoded audio from the start of the file.
 *
 * The test sends real requests to third-party services, so it runs only when the environment
 * variable `SPOWOTIFY_ORPHEON_LIVE` is `1`. Optional variables:
 * - `SPOWOTIFY_ORPHEON_PACKAGES`: folder holding unpacked packages (default
 *   `../../out-share/orpheon-packages/unpacked`, relative to the module).
 * - `SPOWOTIFY_ORPHEON_ONLY`: comma-separated package folder names to run.
 * - `SPOWOTIFY_ORPHEON_SONGS`: comma-separated song indexes to run (default all).
 * - `SPOWOTIFY_ORPHEON_PHASES`: comma-separated phases among `tap`, `raw` and `download`.
 * - `SPOWOTIFY_ORPHEON_FULL`: `1` downloads and decodes one whole file per package.
 * - `SPOWOTIFY_ORPHEON_REPORT`: report path (default `build/orpheon-live/report.txt`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OrpheonLiveHarnessTest {

    /** A catalog song with the values the host would pass: Spotify id, length and ISRC. */
    private data class Song(
        val id: String,
        val title: String,
        val artists: List<String>,
        val album: String,
        val durationMs: Long,
        val isrc: String,
    )

    private val songs = listOf(
        Song("0VjIjW4GlUZAMYd2vXMi3b", "Blinding Lights", listOf("The Weeknd"), "After Hours", 200_040L, "USUG11904206"),
        Song("0pqnGHJpmpxLKifKRmU6WP", "Believer", listOf("Imagine Dragons"), "Evolve", 204_346L, "USUM71700626"),
        Song("6habFhsOp2NvshLv26DqMb", "Despacito", listOf("Luis Fonsi", "Daddy Yankee"), "VIDA", 229_360L, "USUM71607007"),
        Song("776AftMmFFAWUIEAb3lHhw", "ZITTI E BUONI", listOf("Måneskin"), "Teatro d'ira - Vol. I", 194_786L, "ITB002100112"),
    )

    private lateinit var report: PrintStream

    private fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

    private fun line(text: String = "") {
        report.println(text)
        report.flush()
    }

    @Test
    fun resolvesCommonSongsThroughEachPackage() {
        assumeTrue("set SPOWOTIFY_ORPHEON_LIVE=1 to run the live Orpheon check", env("SPOWOTIFY_ORPHEON_LIVE") == "1")
        val reportFile = File(env("SPOWOTIFY_ORPHEON_REPORT") ?: "build/orpheon-live/report.txt")
        reportFile.parentFile?.mkdirs()
        val fileOut = reportFile.outputStream()
        report = PrintStream(TeeStream(fileOut, System.out), true, "UTF-8")
        ShadowLog.stream = report
        try {
            run()
        } finally {
            ShadowLog.stream = null
            report.flush()
            fileOut.close()
        }
    }

    private fun run() {
        val app: Application = RuntimeEnvironment.getApplication()
        val root = File(env("SPOWOTIFY_ORPHEON_PACKAGES") ?: "../../out-share/orpheon-packages/unpacked")
        val only = env("SPOWOTIFY_ORPHEON_ONLY")?.split(',')?.map { it.trim() }?.toSet()
        val songIndexes = env("SPOWOTIFY_ORPHEON_SONGS")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
        val phases = env("SPOWOTIFY_ORPHEON_PHASES")?.split(',')?.map { it.trim() }?.toSet()
            ?: setOf("tap", "raw", "download")
        val full = env("SPOWOTIFY_ORPHEON_FULL") == "1"
        val folders = root.listFiles()?.filter { it.isDirectory && File(it, "manifest.json").isFile }
            ?.filter { only == null || it.name in only }
            ?.sortedBy { it.name }
            .orEmpty()
        line("Orpheon live check, ${java.time.Instant.now()}, packages in ${root.absolutePath}")
        val selectedSongs = songIndexes?.mapNotNull { songs.getOrNull(it) } ?: songs
        val settings = OrpheonSettingsStore(app)
        for (folder in folders) {
            val manifest = OrpheonManifest.parse(File(folder, "manifest.json").readText())
            if (manifest == null) {
                line("== ${folder.name}: manifest.json does not parse")
                continue
            }
            val pkg = OrpheonPackage(manifest, folder)
            line()
            line("== ${manifest.name} ${manifest.version} (${manifest.id}) from ${folder.name}")
            var fullDone = !full
            if ("tap" in phases) {
                line("-- Phase tap: OrpheonProvider.resolveStream, host limit ${OrpheonProvider.INTERACTIVE_UNPINNED_TIMEOUT_MS} ms")
                val engine = OrpheonEngine(app, pkg, settings)
                val provider = OrpheonProvider(app, pkg, engine)
                val loadStart = System.currentTimeMillis()
                val loaded = engine.ensureLoadedBlocking(20_000L)
                line("   script load: $loaded in ${System.currentTimeMillis() - loadStart} ms, error=${engine.loadError()}")
                for (song in selectedSongs) {
                    val track = descriptor(song, PluginContract.Quality.LOSSLESS)
                    val started = System.currentTimeMillis()
                    val result = runBlocking { provider.resolveStream(track, null) }
                    val elapsed = System.currentTimeMillis() - started
                    when (result) {
                        is PluginHostResult.Success -> {
                            val audio = result.value.audio
                            line(
                                "   TAP ${song.title}: OK in $elapsed ms -> ${hostOf(result.value.streamUrl)} " +
                                    "${audio?.codec} ${audio?.bitDepth}-bit/${audio?.sampleRateHz} Hz " +
                                    "${audio?.bitrateKbps} kbps label=${audio?.qualityLabel}",
                            )
                            if (!fullDone) {
                                fullDone = checkWholeFile(result.value.streamUrl.orEmpty(), result.value.headers.associate { it.name to it.value }, song)
                            } else {
                                checkStart(result.value.streamUrl.orEmpty(), result.value.headers.associate { it.name to it.value }, song)
                            }
                        }
                        is PluginHostResult.Failure -> line("   TAP ${song.title}: FAILED in $elapsed ms -> ${describe(result)}")
                    }
                }
                provider.shutdown()
                engine.close()
            }
            if ("raw" in phases) {
                line("-- Phase raw: audio-source hook with a 30 s limit")
                val engine = OrpheonEngine(app, pkg, settings)
                engine.ensureLoadedBlocking(20_000L)
                for (song in selectedSongs) {
                    val track = descriptor(song, PluginContract.Quality.LOSSLESS)
                    val started = System.currentTimeMillis()
                    val answer = engine.callHook(
                        "audio-source",
                        OrpheonTracks.map(track, OrpheonTracks.quality(track.preferredQuality)),
                        30_000L,
                    )
                    val elapsed = System.currentTimeMillis() - started
                    line("   RAW ${song.title}: ${elapsed} ms failure=${engine.lastCallFailure()} answer=${summarise(answer)}")
                    val url = answer?.get("url") as? String
                    if (!url.isNullOrBlank()) {
                        verify(url, headerMap(answer["headers"]), song, answer)
                    }
                }
                engine.close()
            }
            if ("download" in phases) {
                line("-- Phase download: download-source hook with a 35 s limit")
                val engine = OrpheonEngine(app, pkg, settings)
                engine.ensureLoadedBlocking(20_000L)
                for (song in selectedSongs) {
                    val track = descriptor(song, PluginContract.Quality.HIRES)
                    val started = System.currentTimeMillis()
                    val answer = engine.callHook(
                        "download-source",
                        OrpheonTracks.map(track, OrpheonTracks.quality(track.preferredQuality)),
                        35_000L,
                    )
                    val elapsed = System.currentTimeMillis() - started
                    line("   DL ${song.title}: ${elapsed} ms failure=${engine.lastCallFailure()} answer=${summarise(answer)}")
                    val file = firstFile(answer)
                    val url = file?.get("url") as? String
                    if (!url.isNullOrBlank()) {
                        verify(url, headerMap(file["headers"]), song, file)
                    }
                }
                engine.close()
            }
        }
        line()
        line("Done.")
    }

    private fun descriptor(song: Song, quality: String) = TrackDescriptor(
        spowotifyTrackId = "spotify:track:${song.id}",
        spotifyTrackId = song.id,
        isrc = song.isrc,
        title = song.title,
        artists = song.artists,
        album = song.album,
        durationMs = song.durationMs,
        uri = "spotify:track:${song.id}",
        preferredQuality = quality,
    )

    private fun verify(url: String, headers: Map<String, String>, song: Song, answer: Map<String, Any?>) {
        val codec = ((answer["codec"] ?: answer["format"]) as? String)?.lowercase()
        val reported = AudioMetadata(
            mimeType = if (codec == "flac") "audio/flac" else "audio/mpeg",
            codec = codec,
            bitDepth = (answer["bitDepth"] as? Number)?.toInt() ?: 0,
            sampleRateHz = (answer["sampleRate"] as? Number)?.toInt() ?: 0,
            lossless = codec == "flac",
        )
        val started = System.currentTimeMillis()
        val verdict = OrpheonTrackVerifier.verify(url, headers, descriptor(song, PluginContract.Quality.LOSSLESS), reported)
        line("      verify (${System.currentTimeMillis() - started} ms): ${verdictText(verdict)}")
        if (verdict is OrpheonTrackVerifier.Result.Verified) checkStart(url, headers, song)
    }

    /** Times the first byte and checks decoded audio from the start of the file. */
    private fun checkStart(url: String, headers: Map<String, String>, song: Song) {
        val started = System.currentTimeMillis()
        val request = Request.Builder().url(url).header("User-Agent", "Spowotify/1.3.2")
            .header("Range", "bytes=0-${START_BYTES - 1}")
        headers.forEach { (name, value) -> if (!name.equals("range", true)) request.header(name, value) }
        runCatching {
            CLIENT.newCall(request.build()).execute().use { response ->
                val input = response.body?.byteStream() ?: error("no body")
                val first = input.read()
                val firstByteMs = System.currentTimeMillis() - started
                val out = ByteArrayOutputStream()
                if (first >= 0) out.write(first)
                input.copyTo(out)
                val bytes = out.toByteArray()
                val total = System.currentTimeMillis() - started
                val info = FlacReader.streamInfo(bytes)
                val analysis = if (info != null) LosslessAnalysis.analyse(bytes, bytes.size, 2.0, 12.0) else null
                line(
                    "      start: HTTP ${response.code} first byte ${firstByteMs} ms, ${bytes.size / 1024} KB in $total ms " +
                        "(${kbps(bytes.size.toLong(), total)} kbit/s)" +
                        (info?.let { " flac ${it.bitsPerSample}-bit/${it.sampleRate} Hz ${it.totalSamples * 1000 / it.sampleRate} ms vs catalog ${song.durationMs} ms" } ?: " not FLAC: ${hex(bytes)}") +
                        (analysis?.let { " lossless check: ${it.verdict.kind} '${it.verdict.label}' cutoff=${it.verdict.cutoffHz} top=${it.verdict.topHz} usedBits=${it.verdict.usedBits}" } ?: ""),
                )
            }
        }.onFailure { line("      start: failed: ${it.message}") }
    }

    /** Downloads the whole file, decodes every frame and compares the sample count with the header. */
    private fun checkWholeFile(url: String, headers: Map<String, String>, song: Song): Boolean {
        val started = System.currentTimeMillis()
        val request = Request.Builder().url(url).header("User-Agent", "Spowotify/1.3.2")
        headers.forEach { (name, value) -> request.header(name, value) }
        return runCatching {
            CLIENT.newCall(request.build()).execute().use { response ->
                val bytes = response.body?.bytes() ?: error("no body")
                val downloadMs = System.currentTimeMillis() - started
                val info = FlacReader.streamInfo(bytes) ?: error("not FLAC: ${hex(bytes)}")
                var decodedSamples = 0L
                var frames = 0
                FlacReader.decode(bytes, 0, bytes.size, info) { frame ->
                    decodedSamples += frame.blockSize
                    frames++
                    true
                }
                val analysis = LosslessAnalysis.analyse(bytes, bytes.size, 20.0, 60.0)
                line(
                    "      whole file: HTTP ${response.code} ${bytes.size} bytes (Content-Length ${response.header("Content-Length")}) in $downloadMs ms; " +
                        "${info.bitsPerSample}-bit/${info.sampleRate} Hz ${info.channels} ch; header ${info.totalSamples} samples, decoded $decodedSamples in $frames frames " +
                        "(${decodedSamples * 1000 / info.sampleRate} ms vs catalog ${song.durationMs} ms); " +
                        "lossless check: ${analysis.verdict.kind} '${analysis.verdict.label}' cutoff=${analysis.verdict.cutoffHz} top=${analysis.verdict.topHz}",
                )
                true
            }
        }.getOrElse {
            line("      whole file: failed: ${it.message}")
            false
        }
    }

    private fun verdictText(result: OrpheonTrackVerifier.Result): String = when (result) {
        is OrpheonTrackVerifier.Result.Verified -> {
            val a = result.audio
            "VERIFIED ${a.codec} ${a.bitDepth}-bit/${a.sampleRateHz} Hz ${a.bitrateKbps} kbps ${a.contentLengthBytes} bytes label=${a.qualityLabel}"
        }
        is OrpheonTrackVerifier.Result.Rejected -> "REJECTED ${result.reason}"
    }

    private fun describe(result: PluginHostResult.Failure): String {
        val error = result.error
        return if (error is PluginHostError.PluginReported) {
            "code ${error.pluginError.code}: ${error.pluginError.message}"
        } else {
            error.toString()
        }
    }

    private fun summarise(answer: Map<String, Any?>?): String {
        if (answer == null) return "null"
        val copy = LinkedHashMap<String, Any?>()
        for ((key, value) in answer) {
            copy[key] = when {
                key == "url" && value is String -> hostOf(value)
                key == "headers" && value is Map<*, *> -> value.keys
                key == "files" && value is List<*> -> value.map { (it as? Map<*, *>)?.let { f -> f.filterKeys { k -> k != "url" && k != "headers" } + ("host" to hostOf(f["url"] as? String)) } }
                key == "manifest" && value is String -> "${value.length} chars"
                else -> value
            }
        }
        return copy.toString()
    }

    @Suppress("UNCHECKED_CAST")
    private fun firstFile(answer: Map<String, Any?>?): Map<String, Any?>? {
        if (answer == null) return null
        val files = answer["files"] as? List<*> ?: return answer.takeIf { it["url"] != null }
        return files.firstOrNull { (it as? Map<*, *>)?.get("url") != null } as? Map<String, Any?>
    }

    private fun headerMap(value: Any?): Map<String, String> =
        (value as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value.toString() }.orEmpty()

    private fun hostOf(url: String?): String = runCatching { java.net.URI(url).host }.getOrNull() ?: "?"

    private fun kbps(bytes: Long, ms: Long): Long = if (ms <= 0) 0 else bytes * 8 / ms

    private fun hex(bytes: ByteArray): String = bytes.take(12).joinToString(" ") { String.format(Locale.ROOT, "%02x", it) }

    /** Writes to two streams, used to keep the log in the report and on the console. */
    private class TeeStream(private val a: OutputStream, private val b: OutputStream) : OutputStream() {
        override fun write(byte: Int) {
            a.write(byte)
            b.write(byte)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            a.write(bytes, offset, length)
            b.write(bytes, offset, length)
        }

        override fun flush() {
            a.flush()
            b.flush()
        }
    }

    private companion object {
        const val START_BYTES = 3 * 1024 * 1024
        val CLIENT = OrpheonEngine.sharedHttpClient.newBuilder()
            .followRedirects(true)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.MINUTES)
            .build()
    }
}
