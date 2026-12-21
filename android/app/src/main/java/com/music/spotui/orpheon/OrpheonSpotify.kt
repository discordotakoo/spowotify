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

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.metrolist.spotify.Spotify
import com.metrolist.spotify.models.SpotifyAlbum
import com.metrolist.spotify.models.SpotifyArtist
import com.metrolist.spotify.models.SpotifyImage
import com.metrolist.spotify.models.SpotifyPaging
import com.metrolist.spotify.models.SpotifyPlaylist
import com.metrolist.spotify.models.SpotifySimpleAlbum
import com.metrolist.spotify.models.SpotifySimpleArtist
import com.metrolist.spotify.models.SpotifyTrack
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.SongPlayer
import com.music.spotui.stream.PlaybackQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The `myspoti.spotify.<area>.<method>(...)` calls an Orpheon extension can make, answered from
 * the account signed in to Spowotify.
 *
 * Spowotify offers the read methods extensions use for discovery and context: catalog search,
 * catalog pages, the listener's liked songs and playlists, the account, what the app's player
 * plays and its queue, and the Spotify Connect devices. Results have the field names and shapes
 * of the Orpheon extension API (section 6.2 of its reference): `Page<T>` is
 * `{ items, offset, total, nextOffset }`, a track is `{ uri, name, durationMs, artists, album,
 * explicit, playable, uid, addedAt }`, and so on. A method that is not in [METHODS] does not
 * exist for scripts. Each call needs the action the Orpheon API names for it ([rightFor]).
 */
object OrpheonSpotify {

    /** One method a script may call: its area, name and the manifest action it needs. */
    data class Method(val area: String, val name: String, val action: String)

    private const val CATALOG = "spotify.catalog"
    private const val LIBRARY = "library.read"
    private const val EVENTS = "playback.events"

    /** Every method scripts see, by area. */
    val METHODS: List<Method> = listOf(
        Method("search", "all", CATALOG),
        Method("search", "tracks", CATALOG),
        Method("search", "albums", CATALOG),
        Method("search", "artists", CATALOG),
        Method("search", "playlists", CATALOG),
        Method("catalog", "track", CATALOG),
        Method("catalog", "album", CATALOG),
        Method("catalog", "albumTracks", CATALOG),
        Method("catalog", "artist", CATALOG),
        Method("catalog", "artistTopTracks", CATALOG),
        Method("catalog", "isrc", CATALOG),
        Method("catalog", "relatedArtists", CATALOG),
        Method("playlists", "playlist", CATALOG),
        Method("playlists", "tracks", CATALOG),
        Method("playlists", "mine", LIBRARY),
        Method("library", "likedTracks", LIBRARY),
        Method("users", "me", LIBRARY),
        Method("devices", "list", LIBRARY),
        Method("player", "state", EVENTS),
        Method("player", "queue", EVENTS),
    )

    /** The areas that have at least one method. */
    val AREAS: List<String> = METHODS.map { it.area }.distinct()

    /** The action [area].[method] needs, or null when no such method exists. */
    fun rightFor(area: String, method: String): String? =
        METHODS.firstOrNull { it.area == area && it.name == method }?.action

    /** Time any single call may take. */
    private const val CALL_TIMEOUT_MS = 12_000L

    /**
     * Runs [area].[method] with the script's [args] (already converted to Kotlin values) and
     * returns the result as maps, lists and primitives. Throws [IllegalArgumentException] for a
     * wrong argument and [IllegalStateException] when Spotify or the app reports a failure.
     */
    fun call(context: Context, area: String, method: String, args: List<Any?>): Any? {
        val a = Args(args)
        return when ("$area.$method") {
            "player.state" -> playerState()
            "player.queue" -> playerQueue()
            "devices.list" -> devices()
            else -> blocking { network(area, method, a) }
        }
    }

    private suspend fun network(area: String, method: String, a: Args): Any? = when ("$area.$method") {
        "search.all" -> {
            val r = Spotify.search(a.str(0, "query"), listOf("track", "artist", "album", "playlist"), a.int(1, "limit", 10), 0).getOrThrow()
            mapOf(
                "tracks" to page(r.tracks, ::track),
                "artists" to page(r.artists, ::artist),
                "albums" to page(r.albums, ::album),
                "playlists" to page(r.playlists, ::playlist),
            )
        }
        "search.tracks" -> searchPage(a, "track") { page(it.tracks, ::track) }
        "search.albums" -> searchPage(a, "album") { page(it.albums, ::album) }
        "search.artists" -> searchPage(a, "artist") { page(it.artists, ::artist) }
        "search.playlists" -> searchPage(a, "playlist") { page(it.playlists, ::playlist) }
        "catalog.track" -> track(Spotify.track(a.id(0, "uri", "track")).getOrThrow())
        "catalog.isrc" -> Spotify.track(a.id(0, "trackUri", "track")).getOrThrow().isrc
        "catalog.album" -> album(Spotify.album(a.id(0, "uri", "album")).getOrThrow())
        "catalog.albumTracks" -> {
            val album = Spotify.album(a.id(0, "uri", "album")).getOrThrow()
            val offset = a.int(1, "offset", 0)
            val limit = a.int(2, "limit", 50).coerceIn(1, 100)
            val all = album.tracks?.items.orEmpty().map { it.copy(album = it.album ?: simple(album)) }
            slice(all, offset, limit, ::track)
        }
        "catalog.artist" -> artist(Spotify.artist(a.id(0, "uri", "artist")).getOrThrow())
        "catalog.artistTopTracks" -> Spotify.artistTopTracks(a.id(0, "uri", "artist")).getOrThrow().tracks.map(::track)
        "catalog.relatedArtists" -> Spotify.artistRelatedArtists(a.id(0, "uri", "artist")).getOrThrow().map(::artist)
        "playlists.playlist" -> playlist(Spotify.playlist(a.id(0, "uri", "playlist")).getOrThrow())
        "playlists.tracks" -> {
            val offset = a.int(1, "offset", 0)
            val limit = a.int(2, "limit", 100).coerceIn(1, 100)
            val r = Spotify.playlistTracks(a.id(0, "uri", "playlist"), limit, offset).getOrThrow()
            pageOf(r.items.mapNotNull { row -> row.track?.let { track(it, uid = row.uid, addedAt = row.addedAt) } }, r.offset, r.total)
        }
        "playlists.mine" -> Spotify.myPlaylists().getOrThrow().items.map(::playlist)
        "library.likedTracks" -> {
            val offset = a.int(0, "offset", 0)
            val limit = a.int(1, "limit", 50).coerceIn(1, 50)
            val r = Spotify.likedSongs(limit, offset).getOrThrow()
            // Each item is the Orpheon API's SavedTrack ({ track, addedAt }). The track's own fields
            // are repeated at the top level as well, because some published extensions read a saved
            // item as a track (item.uri, item.name, item.artists).
            pageOf(r.items.map { saved ->
                val t = track(saved.track, null, saved.addedAt)
                t + mapOf("track" to t, "addedAt" to saved.addedAt)
            }, r.offset, r.total)
        }
        "users.me" -> {
            val me = Spotify.me().getOrThrow()
            mapOf(
                "uri" to "spotify:user:${me.id}",
                "username" to me.id,
                "name" to (me.displayName ?: me.id),
                "images" to images(me.images),
                "premium" to (me.product == "premium"),
                "country" to me.country,
            )
        }
        else -> throw IllegalArgumentException("no such method")
    }

    private suspend fun searchPage(a: Args, type: String, pick: (com.metrolist.spotify.models.SpotifySearchResult) -> Map<String, Any?>): Map<String, Any?> {
        val query = a.str(0, "query")
        val offset = a.int(1, "offset", 0)
        val limit = a.int(2, "limit", 30).coerceIn(1, 50)
        return pick(Spotify.search(query, listOf(type), limit, offset).getOrThrow())
    }

    private fun <T> blocking(block: suspend () -> T): T = runBlocking {
        withTimeout(CALL_TIMEOUT_MS) { withContext(Dispatchers.IO) { block() } }
    }

    // ---- The app's own player -------------------------------------------------------------

    private fun <T> onMain(block: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return runCatching(block).getOrNull()
        var result: T? = null
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            result = runCatching(block).getOrNull()
            latch.countDown()
        }
        latch.await(2, TimeUnit.SECONDS)
        return result
    }

    private fun playerState(): Map<String, Any?>? = onMain {
        val state = SongPlayer.currentState() ?: return@onMain null
        val queue = state.queue.value
        val index = state.songIndex.value
        val current = queue.getOrNull(index)
        mapOf(
            "item" to current?.let(::nowPlaying),
            "contextUri" to null,
            "contextName" to null,
            "previous" to queue.getOrNull(index - 1)?.let(::nowPlaying),
            "next" to queue.getOrNull(index + 1)?.let(::nowPlaying),
            "isPaused" to !SongPlayer.isPlaying(),
            "isBuffering" to false,
            "positionMs" to SongPlayer.getCurrentPosition().coerceAtLeast(0),
            "timestampMs" to System.currentTimeMillis(),
            "speed" to 1.0,
            "shuffle" to false,
            "repeat" to "OFF",
            "restrictions" to mapOf(
                "canPause" to true,
                "canResume" to true,
                "canSeek" to true,
                "canSkipNext" to (index + 1 < queue.size),
                "canSkipPrevious" to true,
            ),
        )
    }

    private fun playerQueue(): Map<String, Any?>? = onMain {
        val state = SongPlayer.currentState() ?: return@onMain null
        val queue = state.queue.value
        val index = state.songIndex.value
        val queued = PlaybackQueue.snapshot(null).pending.mapNotNull { (it.song as? SongsModel)?.let(::nowPlaying) }
        mapOf(
            "current" to queue.getOrNull(index)?.let(::nowPlaying),
            "queued" to queued,
            "nextUp" to queue.drop(index + 1).take(50).map(::nowPlaying),
        )
    }

    /** A queued song as the Orpheon API's `NowPlaying`. */
    fun nowPlaying(song: SongsModel): Map<String, Any?> = mapOf(
        "kind" to "TRACK",
        "uri" to (song.spotifyTrackId.takeIf { it.isNotBlank() }?.let { "spotify:track:$it" } ?: song.url),
        "uid" to null,
        "name" to song.title,
        "artists" to artistNames(song.singer).map { mapOf("uri" to "", "name" to it) },
        "album" to if (song.album.isBlank()) null else mapOf("uri" to "", "name" to song.album, "images" to coverImages(song.coverUri)),
        "imageUrl" to song.coverUri.takeIf { it.startsWith("https://") },
        "durationMs" to song.durationMs.coerceAtLeast(0).toLong(),
        "explicit" to song.explicit,
        "provider" to null,
        "mediaType" to "AUDIO",
    )

    private fun devices(): List<Map<String, Any?>> {
        val remote = runCatching { com.music.spotui.connect.ConnectManager.getRemoteDevices() }.getOrDefault(emptyList())
        val local = mapOf(
            "id" to "local",
            "name" to "This phone",
            "type" to "Smartphone",
            "active" to remote.none { it.active },
            "volume" to null,
            "local" to true,
        )
        return listOf(local) + remote.map { device ->
            mapOf(
                "id" to device.deviceId,
                "name" to device.name,
                "type" to device.deviceType,
                "active" to device.active,
                "volume" to device.volumePercent.takeIf { it >= 0 }?.let { it / 100.0 },
                "local" to false,
            )
        }
    }

    // ---- Result shapes ----------------------------------------------------------------------

    private fun <T> page(paging: SpotifyPaging<T>?, map: (T) -> Map<String, Any?>): Map<String, Any?> =
        if (paging == null) pageOf(emptyList(), 0, 0) else pageOf(paging.items.map(map), paging.offset, paging.total)

    private fun <T> slice(all: List<T>, offset: Int, limit: Int, map: (T) -> Map<String, Any?>): Map<String, Any?> {
        val from = offset.coerceIn(0, all.size)
        return pageOf(all.subList(from, (from + limit).coerceAtMost(all.size)).map(map), from, all.size)
    }

    /** `{ items, offset, total, nextOffset }`; `nextOffset` is null on the last page. */
    fun pageOf(items: List<Any?>, offset: Int, total: Int): Map<String, Any?> {
        val next = offset + items.size
        return mapOf(
            "items" to items,
            "offset" to offset,
            "total" to total,
            "nextOffset" to if (items.isNotEmpty() && next < total) next else null,
        )
    }

    fun track(t: SpotifyTrack): Map<String, Any?> = track(t, null, null)

    private fun track(t: SpotifyTrack, uid: String?, addedAt: String?): Map<String, Any?> = mapOf(
        "uri" to (t.uri ?: "spotify:track:${t.id}"),
        "name" to t.name,
        "durationMs" to t.durationMs.toLong(),
        "artists" to t.artists.map(::artistRef),
        "album" to t.album?.let { albumRef(it) },
        "explicit" to t.explicit,
        "playable" to (t.isPlayable ?: true),
        "uid" to uid,
        "addedAt" to addedAt,
    )

    private fun artistRef(a: SpotifySimpleArtist): Map<String, Any?> =
        mapOf("uri" to (a.uri ?: a.id?.let { "spotify:artist:$it" }.orEmpty()), "name" to a.name)

    private fun albumRef(a: SpotifySimpleAlbum): Map<String, Any?> =
        mapOf("uri" to (a.uri ?: "spotify:album:${a.id}"), "name" to a.name, "images" to images(a.images))

    private fun simple(a: SpotifyAlbum): SpotifySimpleAlbum =
        SpotifySimpleAlbum(id = a.id, name = a.name, images = a.images, releaseDate = a.releaseDate, albumType = a.albumType, artists = a.artists, uri = a.uri)

    fun album(a: SpotifyAlbum): Map<String, Any?> = mapOf(
        "uri" to (a.uri ?: "spotify:album:${a.id}"),
        "name" to a.name,
        "artists" to a.artists.map(::artistRef),
        "images" to images(a.images),
        "type" to (a.albumType ?: "album").uppercase(),
        "releaseDate" to a.releaseDate,
        "trackCount" to (if (a.totalTracks > 0) a.totalTracks else a.tracks?.total ?: 0),
        "label" to a.label,
    )

    fun artist(a: SpotifyArtist): Map<String, Any?> = mapOf(
        "uri" to (a.uri ?: "spotify:artist:${a.id}"),
        "name" to a.name,
        "images" to images(a.images),
        "followers" to null,
        "monthlyListeners" to null,
        "verified" to false,
    )

    fun playlist(p: SpotifyPlaylist): Map<String, Any?> = mapOf(
        "uri" to (p.uri ?: "spotify:playlist:${p.id}"),
        "name" to p.name,
        "description" to p.description,
        "owner" to (p.owner?.displayName ?: p.owner?.id),
        "images" to images(p.images),
        "trackCount" to (p.tracks?.total ?: 0),
        "editable" to false,
        "ownerUri" to p.owner?.id?.let { "spotify:user:$it" },
        "ownerImages" to emptyList<Any?>(),
        "followers" to null,
        "isBlend" to false,
    )

    private fun images(list: List<SpotifyImage>): List<Map<String, Any?>> =
        list.filter { it.url.isNotBlank() }.map { mapOf("url" to it.url, "width" to it.width, "height" to it.height) }

    private fun coverImages(url: String): List<Map<String, Any?>> =
        if (url.startsWith("https://")) listOf(mapOf("url" to url, "width" to null, "height" to null)) else emptyList()

    /** Splits the app's joined artist line ("A, B & C") into names. */
    fun artistNames(joined: String): List<String> =
        joined.split(", ").map { it.trim() }.filter { it.isNotEmpty() }

    /** Positional arguments, checked the way the Orpheon API describes. */
    private class Args(private val values: List<Any?>) {
        fun str(index: Int, name: String): String =
            (values.getOrNull(index) as? String)?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("$name (argument ${index + 1}) must be a string")

        fun int(index: Int, name: String, default: Int): Int = when (val v = values.getOrNull(index)) {
            null -> default
            is Number -> v.toInt().coerceAtLeast(0)
            else -> throw IllegalArgumentException("$name (argument ${index + 1}) must be a number")
        }

        /** The id of a `spotify:<type>:<id>` uri, or of an open.spotify.com link, or a bare id. */
        fun id(index: Int, name: String, type: String): String {
            val raw = str(index, name).trim()
            val fromUri = Regex("^spotify:$type:([A-Za-z0-9]{1,40})$").find(raw)?.groupValues?.get(1)
            val fromLink = Regex("open\\.spotify\\.com/$type/([A-Za-z0-9]{1,40})").find(raw)?.groupValues?.get(1)
            val bare = raw.takeIf { Regex("^[A-Za-z0-9]{22}$").matches(it) }
            return fromUri ?: fromLink ?: bare
                ?: throw IllegalArgumentException("$name (argument ${index + 1}) must be a spotify:$type: uri")
        }
    }
}
