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

package com.music.spotui.youtube

import android.content.Context
import android.util.Log
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.SongItem
import com.metrolist.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_ATV
import com.metrolist.innertube.models.WatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig.Companion.MUSIC_VIDEO_TYPE_OMV
import java.io.File
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Finds the YouTube uploads that carry a catalog track, through the built-in YouTube Music
 * search.
 *
 * Two kinds of upload are looked for, each with its own search and only when a feature asks:
 *  - the song upload ([Kind.SONG], YouTube Music's audio-only "song" version), whose timeline is
 *    the recording's own, so a position on it is a position on the track. Best Part reads its
 *    replay curve.
 *  - the music video ([Kind.OFFICIAL_VIDEO], or another video upload when no official one
 *    matches), which "Switch to video" plays.
 *
 * A candidate must name the track's lead artist, share the title's words and carry the same
 * version words (remix, live, sped up and the like). Song uploads must also be within
 * [SONG_LENGTH_SLACK_MS] of the track's length; videos may run longer, because many music videos
 * add an intro or an outro. Answers are kept on the phone: a match for 30 days, a miss for 3 days.
 * A failed request is not kept, so a lookup made offline is made again later.
 */
object YouTubeTrackMatch {
    private const val TAG = "SpowotifyYouTube"

    /** A song upload must be this close to the track's length. */
    const val SONG_LENGTH_SLACK_MS = 3_000L

    /** A video may be this much shorter than the track (an edit that drops an outro). */
    private const val VIDEO_SHORTER_MS = 30_000L

    /** A video may be this much longer than the track (an added intro, skit or outro). */
    private const val VIDEO_LONGER_MS = 180_000L

    /** The lowest score a candidate needs to count as the track. */
    private const val MIN_SCORE = 0.62

    private const val SEARCH_TIMEOUT_MS = 8_000L
    private const val FILE_NAME = "youtube-matches.json"
    private const val MAX_KEPT = 600
    private const val FOUND_TTL_MS = 30L * 24 * 3600 * 1000
    private const val MISS_TTL_MS = 3L * 24 * 3600 * 1000

    /** The catalog track being looked for. */
    data class Target(val trackId: String, val title: String, val artist: String, val durationMs: Long)

    enum class Kind { SONG, OFFICIAL_VIDEO, OTHER_VIDEO }

    /** One YouTube upload: its video ID, title, artist names, length and kind. */
    data class Candidate(
        val videoId: String,
        val title: String,
        val artists: List<String>,
        val durationMs: Long,
        val kind: Kind,
    )

    private class Stored(val candidate: Candidate?, val at: Long)

    private val lock = Mutex()
    private var file: File? = null
    private val stored = ConcurrentHashMap<String, Stored>()

    /** What is known about [target]'s music video without asking: null when not looked up yet. */
    fun knownVideo(target: Target): Result<Candidate?>? = known("video:" + target.trackId)

    /** What is known about [target]'s song upload without asking: null when not looked up yet. */
    fun knownSong(target: Target): Result<Candidate?>? = known("song:" + target.trackId)

    /** The song upload of [target], or null when YouTube Music has none that matches. */
    suspend fun song(context: Context, target: Target): Candidate? = find(context, target, video = false)

    /** The music video of [target], or null when YouTube Music has none that matches. */
    suspend fun video(context: Context, target: Target): Candidate? = find(context, target, video = true)

    private fun known(key: String): Result<Candidate?>? {
        val kept = stored[key] ?: return null
        val ttl = if (kept.candidate != null) FOUND_TTL_MS else MISS_TTL_MS
        if (System.currentTimeMillis() - kept.at > ttl) return null
        return Result.success(kept.candidate)
    }

    private suspend fun find(context: Context, target: Target, video: Boolean): Candidate? {
        if (target.trackId.isBlank() || target.title.isBlank()) return null
        ensureLoaded(context)
        val key = (if (video) "video:" else "song:") + target.trackId
        known(key)?.let { return it.getOrNull() }
        com.music.spotui.net.YouTubeSession.prepare()
        val query = searchText(target)
        val filter = if (video) YouTube.SearchFilter.FILTER_VIDEO else YouTube.SearchFilter.FILTER_SONG
        val items = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
            try {
                YouTube.search(query, filter).getOrThrow().items.filterIsInstance<SongItem>()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "YouTube search failed for ${target.trackId}: ${e.javaClass.simpleName}")
                null
            }
        } ?: return null
        val best = items.asSequence()
            .map { it.toCandidate(video) }
            .mapNotNull { candidate -> score(target, candidate, video)?.let { candidate to it } }
            .maxByOrNull { it.second }
            ?.first
        Log.i(TAG, "${if (video) "video" else "song"} match for ${target.trackId}: ${best?.videoId ?: "none"} of ${items.size}")
        stored[key] = Stored(best, System.currentTimeMillis())
        save()
        return best
    }

    /** The search text for [target]: its title without featured artists, and its lead artist. */
    internal fun searchText(target: Target): String {
        val title = withoutFeatures(target.title)
        return "$title ${leadArtist(target.artist)}".trim()
    }

    /** The first artist of a catalog artist line such as "A, B & C feat. D". */
    internal fun leadArtist(artist: String): String =
        artist.split(Regex(",|&| x | feat\\.? | ft\\.? | with ", RegexOption.IGNORE_CASE))
            .firstOrNull()?.trim().orEmpty().ifBlank { artist.trim() }

    /** A search result as a candidate; a result without a type takes the kind that was searched for. */
    private fun SongItem.toCandidate(video: Boolean): Candidate = Candidate(
        videoId = id,
        title = title,
        artists = artists.map { it.name },
        durationMs = (duration ?: 0) * 1000L,
        kind = when (musicVideoType) {
            MUSIC_VIDEO_TYPE_ATV -> Kind.SONG
            MUSIC_VIDEO_TYPE_OMV -> Kind.OFFICIAL_VIDEO
            null -> if (video) Kind.OTHER_VIDEO else Kind.SONG
            else -> Kind.OTHER_VIDEO
        },
    )

    /**
     * How well [candidate] matches [target], from 0 to about 1.2, or null when it is not the
     * track at all. Pure, for unit tests.
     */
    internal fun score(target: Target, candidate: Candidate, video: Boolean): Double? {
        if (video && candidate.kind == Kind.SONG) return null
        if (!video && candidate.kind != Kind.SONG) return null
        val lead = words(leadArtist(target.artist))
        val artistText = words(candidate.artists.joinToString(" ") + " " + candidate.title)
        if (lead.isEmpty() || !artistText.containsAll(lead)) return null

        val wanted = versionWords(target.title)
        val offered = versionWords(cleanTitle(candidate.title))
        if (wanted != offered) return null
        // Words that make an upload something other than the track, unless the track says them too.
        val rawCandidate = words(candidate.title)
        if (OTHER_UPLOADS.any { it in rawCandidate && it !in words(target.title) }) return null

        val targetWords = words(baseTitle(target.title))
        val candidateWords = words(baseTitle(stripArtistPrefix(cleanTitle(candidate.title), lead)))
        if (targetWords.isEmpty() || candidateWords.isEmpty()) return null
        val shared = targetWords.intersect(candidateWords).size.toDouble()
        val titleScore = shared / maxOf(targetWords.size, 1) * 0.7 + shared / maxOf(candidateWords.size, 1) * 0.3
        if (titleScore < 0.6) return null

        val lengthScore = when {
            target.durationMs <= 0 || candidate.durationMs <= 0 -> 0.5
            !video -> {
                val diff = abs(candidate.durationMs - target.durationMs)
                if (diff > SONG_LENGTH_SLACK_MS) return null
                1.0 - diff.toDouble() / (SONG_LENGTH_SLACK_MS * 2)
            }
            else -> {
                val diff = candidate.durationMs - target.durationMs
                if (diff < -VIDEO_SHORTER_MS || diff > VIDEO_LONGER_MS) return null
                1.0 - abs(diff).toDouble() / VIDEO_LONGER_MS
            }
        }
        val artistScore = if (words(candidate.artists.joinToString(" ")).containsAll(lead)) 1.0 else 0.6
        val kindBonus = when (candidate.kind) {
            Kind.OFFICIAL_VIDEO -> 0.2
            Kind.OTHER_VIDEO -> if ("official" in rawCandidate) 0.05 else -0.1
            Kind.SONG -> 0.0
        }
        val lyricPenalty = if (video && ("lyric" in rawCandidate || "lyrics" in rawCandidate)) 0.15 else 0.0
        val total = titleScore * 0.6 + lengthScore * 0.25 + artistScore * 0.15 + kindBonus - lyricPenalty
        return total.takeIf { it >= MIN_SCORE }
    }

    /** Version words a title carries: remix, live, sped up and the like. */
    internal fun versionWords(title: String): Set<String> {
        val all = words(title)
        val found = HashSet<String>()
        for (word in VERSION_WORDS) if (word in all) found += word
        // "Sped up" and "slowed" are often written as one word or with "+ reverb".
        if ("spedup" in all) found += "sped"
        return found
    }

    /** [title] without upload decorations such as "(Official Video)" or "[4K]". */
    internal fun cleanTitle(title: String): String {
        var out = title
        for (pattern in DECORATIONS) out = out.replace(pattern, " ")
        return out.replace(Regex("\\s+"), " ").trim()
    }

    /** [title] without a leading "Artist - " part. */
    private fun stripArtistPrefix(title: String, lead: Set<String>): String {
        val dash = title.indexOf(" - ")
        if (dash <= 0) return title
        val left = words(title.substring(0, dash))
        return if (left.containsAll(lead) || lead.containsAll(left)) title.substring(dash + 3) else title
    }

    /** [title] without featured artists, bracketed parts and version suffixes after " - ". */
    private fun baseTitle(title: String): String =
        withoutFeatures(title)
            .replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
            .substringBefore(" - ")
            .replace(Regex("\\s+"), " ")
            .trim()

    /** The lower-case words of [text], accents removed. */
    internal fun words(text: String): Set<String> {
        val plain = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
        return plain.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }.toSet()
    }

    /** [title] without its featured artists: "(feat. X)", "[with X]" or a trailing "feat. X". */
    internal fun withoutFeatures(title: String): String =
        title.replace(BRACKETED_FEATURE, " ")
            .replace(TRAILING_FEATURE, " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private val BRACKETED_FEATURE = Regex("[(\\[]\\s*(feat|ft|featuring|with)\\.?\\s[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    private val TRAILING_FEATURE = Regex("\\s(feat|ft|featuring)\\.?\\s.*$", RegexOption.IGNORE_CASE)

    private val VERSION_WORDS = listOf(
        "remix", "live", "acoustic", "instrumental", "karaoke", "sped", "slowed", "reverb", "nightcore",
        "extended", "demo", "unplugged", "orchestral", "piano", "cover", "mashup", "rework", "bootleg",
    )

    /** Upload types that are never the track itself unless its own title says so. */
    private val OTHER_UPLOADS = listOf("reaction", "tutorial", "lesson", "karaoke", "8d", "loop", "hour", "hours", "cover", "concert", "teaser", "trailer", "snippet")

    private val DECORATIONS = listOf(
        Regex("[(\\[]\\s*official\\s*(music\\s*)?(video|audio|visuali[sz]er|lyric video|hd video)?\\s*[)\\]]", RegexOption.IGNORE_CASE),
        Regex("[(\\[]\\s*(music\\s*video|video\\s*oficial|lyric\\s*video|lyrics?|visuali[sz]er|audio|hd|hq|4k|mv|m/v)\\s*[)\\]]", RegexOption.IGNORE_CASE),
        Regex("\\|.*$"),
    )

    // ── Disk ────────────────────────────────────────────────────────────────

    private suspend fun ensureLoaded(context: Context) = lock.withLock {
        if (file != null) return@withLock
        val target = File(context.applicationContext.filesDir, FILE_NAME)
        file = target
        withContext(Dispatchers.IO) {
            if (!target.isFile) return@withContext
            runCatching {
                val root = JSONObject(target.readText())
                for (key in root.keys()) {
                    val entry = root.optJSONObject(key) ?: continue
                    val id = entry.optString("id")
                    val candidate = if (id.isBlank()) null else Candidate(
                        videoId = id,
                        title = entry.optString("title"),
                        artists = entry.optString("artists").split('\n').filter { it.isNotBlank() },
                        durationMs = entry.optLong("duration"),
                        kind = runCatching { Kind.valueOf(entry.optString("kind")) }.getOrDefault(Kind.OTHER_VIDEO),
                    )
                    stored[key] = Stored(candidate, entry.optLong("at"))
                }
            }.onFailure {
                Log.w(TAG, "Discarding unreadable YouTube match file", it)
                target.delete()
            }
        }
    }

    private suspend fun save() = lock.withLock {
        val target = file ?: return@withLock
        withContext(Dispatchers.IO) {
            runCatching {
                val root = JSONObject()
                stored.entries.sortedByDescending { it.value.at }.take(MAX_KEPT).forEach { (key, kept) ->
                    val c = kept.candidate
                    root.put(key, JSONObject().apply {
                        put("id", c?.videoId.orEmpty())
                        put("title", c?.title.orEmpty())
                        put("artists", c?.artists?.joinToString("\n").orEmpty())
                        put("duration", c?.durationMs ?: 0L)
                        put("kind", c?.kind?.name.orEmpty())
                        put("at", kept.at)
                    })
                }
                val temp = File(target.parentFile, "$FILE_NAME.tmp")
                temp.writeText(root.toString())
                if (!temp.renameTo(target)) {
                    target.delete()
                    temp.renameTo(target)
                }
            }.onFailure { Log.w(TAG, "Could not write YouTube match file", it) }
        }
    }
}
