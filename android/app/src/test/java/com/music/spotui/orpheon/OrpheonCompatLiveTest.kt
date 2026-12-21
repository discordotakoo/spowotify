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
import android.os.Looper
import java.io.File
import java.io.OutputStream
import java.io.PrintStream
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Live compatibility check of Orpheon extension packages: each package is loaded through the app's
 * [OrpheonEngine] and every hook its manifest declares is called once with a typical argument
 * (status, home, search, menu, player, trackinfo, lyrics, lyrics-romanize, page, audio-source,
 * download-source). Block answers are read with [OrpheonBlocks], lyrics with [OrpheonLyrics] and
 * pages with [OrpheonPages], so an answer the app would refuse shows up here. The `track` and
 * `playback` events are delivered to the listeners too.
 *
 * Extensions send real requests to their services, so the test runs only when
 * `SPOWOTIFY_ORPHEON_COMPAT` is `1`. `SPOWOTIFY_ORPHEON_COMPAT_DIR` names a folder whose
 * sub-folders each hold one package (the manifest may sit one level deeper, as in a source
 * archive); `SPOWOTIFY_ORPHEON_ONLY` limits the run to some sub-folders; the report goes to
 * `SPOWOTIFY_ORPHEON_REPORT` (default `build/orpheon-live/compat.txt`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OrpheonCompatLiveTest {

    private lateinit var report: PrintStream

    private fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

    private fun line(text: String = "") {
        report.println(text)
        report.flush()
    }

    @Test
    fun callsEveryDeclaredHookOfEachPackage() {
        assumeTrue("set SPOWOTIFY_ORPHEON_COMPAT=1 to run", env("SPOWOTIFY_ORPHEON_COMPAT") == "1")
        val reportFile = File(env("SPOWOTIFY_ORPHEON_REPORT") ?: "build/orpheon-live/compat.txt")
        reportFile.parentFile?.mkdirs()
        val fileOut = reportFile.outputStream()
        report = PrintStream(Tee(fileOut, System.out), true, "UTF-8")
        ShadowLog.stream = report
        try {
            run()
        } finally {
            ShadowLog.stream = null
            report.flush()
            fileOut.close()
        }
    }

    private fun manifestFolder(folder: File): File? {
        if (File(folder, "manifest.json").isFile) return folder
        return folder.listFiles()?.filter { it.isDirectory }?.firstOrNull { File(it, "manifest.json").isFile }
    }

    private fun run() {
        val app: Application = RuntimeEnvironment.getApplication()
        val root = File(env("SPOWOTIFY_ORPHEON_COMPAT_DIR") ?: error("SPOWOTIFY_ORPHEON_COMPAT_DIR"))
        val only = env("SPOWOTIFY_ORPHEON_ONLY")?.split(',')?.map { it.trim() }?.toSet()
        val settings = OrpheonSettingsStore(app)
        val track = OrpheonLyrics.track("0VjIjW4GlUZAMYd2vXMi3b", "Blinding Lights", "The Weeknd", "After Hours", 200_040L) +
            mapOf("isrc" to "USUG11904206")
        val folders = root.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
            .filter { only == null || it.name in only }
        line("Orpheon compatibility check, ${java.time.Instant.now()}, ${folders.size} packages")
        for (folder in folders) {
            val dir = manifestFolder(folder)
            if (dir == null) {
                line("== ${folder.name}: no manifest.json")
                continue
            }
            val manifest = OrpheonManifest.parse(File(dir, "manifest.json").readText())
            if (manifest == null) {
                line("== ${folder.name}: manifest.json does not parse")
                continue
            }
            line()
            line("== ${manifest.name} ${manifest.version} (${manifest.id}) from ${folder.name}")
            line("   actions: ${manifest.actions.joinToString { it.name }}")
            val engine = OrpheonEngine(app, OrpheonPackage(manifest, dir), settings)
            try {
                val loaded = engine.ensureLoadedBlocking(30_000L)
                line("   loaded=$loaded error=${engine.loadError()}")
                if (!loaded) continue
                val hooks = HOOKS.filter { engine.hasHook(it) }
                val events = EVENTS.filter { engine.hasListener(it) }
                line("   hooks: $hooks  listeners: $events")
                for (hook in hooks) callHook(engine, hook, track)
                if (events.isNotEmpty()) {
                    engine.emit("track", track + mapOf("origin" to "spotify", "providerId" to null))
                    engine.emit("playback", playback("start", track, 0L))
                    engine.emit("playback", playback("progress", track, 10_000L))
                    engine.emit("playback", playback("end", track, 199_000L))
                    engine.emit("queue", mapOf("next" to listOf(track)))
                    if ("online" in events) engine.emit("online", emptyMap())
                    // Waits for the event calls queued behind them.
                    engine.callHookValue("status", emptyMap<String, Any?>(), 15_000L)
                    line("   events delivered")
                    // Extensions that fill their blocks from an event answer on a second ask.
                    val again = hooks.filter { it in setOf("home", "search", "trackinfo") }
                    if (again.isNotEmpty()) {
                        line("   after the events:")
                        for (hook in again) callHook(engine, hook, track)
                    }
                }
                shadowOf(Looper.getMainLooper()).idle()
            } catch (error: Throwable) {
                line("   FAILED: ${error.javaClass.simpleName}: ${error.message}")
            } finally {
                engine.close()
            }
        }
    }

    private fun callHook(engine: OrpheonEngine, hook: String, track: Map<String, Any?>) {
        val argument: Any? = when (hook) {
            "home", "page", "status" -> emptyMap<String, Any?>()
            "search" -> mapOf("query" to "Daft Punk")
            "menu" -> mapOf("kind" to "track", "uri" to track["uri"], "title" to track["title"], "subtitle" to "The Weeknd")
            "lyrics-romanize" -> mapOf(
                "track" to track,
                "lines" to listOf(mapOf("index" to 0, "text" to "夜に駆ける"), mapOf("index" to 1, "text" to "사랑해요")),
            )
            "message" -> mapOf("type" to "ping")
            "tap" -> return
            else -> track
        }
        val timeout = if (hook == "audio-source" || hook == "download-source") 25_000L else 15_000L
        val started = System.currentTimeMillis()
        val answer = engine.callHookValue(hook, argument, timeout)
        val ms = System.currentTimeMillis() - started
        val summary = runCatching { summarize(hook, answer, engine.pkg.manifest.name) }
            .getOrElse { "REFUSED (${it.message})" }
        line("   $hook (${ms} ms): $summary")
    }

    private fun summarize(hook: String, answer: Any?, name: String): String {
        if (answer == null) return "no answer"
        val surface = when (hook) {
            "home" -> OrpheonSurface.HOME
            "search" -> OrpheonSurface.SEARCH
            "menu" -> OrpheonSurface.TRACK_MENU
            "player" -> OrpheonSurface.PLAYER
            "trackinfo" -> OrpheonSurface.TRACK_INFO
            else -> null
        }
        if (surface != null) {
            val blocks = OrpheonBlocks.parse(answer, surface)
            return "${blocks.size} blocks: " + blocks.joinToString { describe(it) }.take(400)
        }
        return when (hook) {
            "lyrics" -> OrpheonLyrics.convert(answer, name)?.let {
                "${it.optString("mode")} ${it.optJSONArray("lines")?.length()} lines, first: " +
                    it.optJSONArray("lines")?.optJSONObject(0)?.optString("text")?.take(60)
            } ?: "not lyrics: ${answer.toString().take(200)}"
            "page" -> OrpheonPages.parse(answer, name)?.let { "page '${it.title}', ${it.html.length} chars" } ?: "not a page: ${answer.toString().take(200)}"
            "audio-source", "download-source" -> source(answer)
            else -> answer.toString().take(300)
        }
    }

    private fun source(answer: Any?): String {
        val map = answer as? Map<*, *> ?: return answer.toString().take(200)
        val url = map["url"] as? String
        val files = map["files"] as? List<*>
        val outcome = map["outcome"]
        val host = url?.let { runCatching { java.net.URI(it).host }.getOrNull() }
        return buildString {
            if (url != null) append("url host=$host ")
            if (map["manifest"] != null) append("manifest ")
            if (files != null) append("${files.size} files ")
            if (outcome != null) append("outcome=$outcome ")
            map["format"]?.let { append("format=$it ") }
            map["quality"]?.let { append("quality=$it ") }
            map["bitDepth"]?.let { append("${it}bit ") }
            map["sampleRate"]?.let { append("${it}Hz ") }
            map["error"]?.let { append("error=$it ") }
            map["message"]?.let { append("message=${it.toString().take(120)} ") }
            if (isEmpty()) append(map.keys.joinToString())
        }
    }

    private fun describe(block: OrpheonBlock): String = when (block) {
        is OrpheonBlock.Section -> "section '${block.title}' [${block.blocks.joinToString { describe(it) }}]"
        is OrpheonBlock.Card -> "card '${block.title}'"
        is OrpheonBlock.Items -> "${block.kind.key}(${block.items.size})"
        is OrpheonBlock.Button -> "button '${block.label}'"
        is OrpheonBlock.MenuEntry -> "menu '${block.label}'"
        is OrpheonBlock.Text -> "text"
        is OrpheonBlock.Image -> "image"
    }

    private fun playback(type: String, track: Map<String, Any?>, position: Long): Map<String, Any?> = mapOf(
        "type" to type,
        "track" to track,
        "positionMs" to position,
        "durationMs" to 200_040L,
        "timestamp" to System.currentTimeMillis(),
        "source" to "local",
        "contextUri" to "",
        "shuffle" to false,
        "reason" to if (type == "end") "finished" else if (type == "start") "play" else null,
        "playedMs" to position,
        "origin" to "spotify",
        "providerId" to null,
    )

    private class Tee(private val a: OutputStream, private val b: OutputStream) : OutputStream() {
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
        val HOOKS = listOf(
            "status", "home", "search", "menu", "player", "trackinfo", "lyrics", "lyrics-romanize", "page",
            "message", "audio-source", "download-source",
        )
        val EVENTS = listOf("track", "playback", "queue", "online", "auth", "setting")
    }
}
