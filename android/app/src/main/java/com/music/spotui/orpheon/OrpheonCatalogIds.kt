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
import android.util.Log
import com.metrolist.spotify.Spotify
import com.metrolist.spotify.models.SpotifyAlbum
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.ui.create.CsvPlaylist
import com.music.spotui.ui.create.CsvTrack
import com.music.spotui.ui.create.ImportScoring
import com.music.spotui.ui.create.PlaylistImport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Items of other public catalogs that Orpheon extensions may put in their blocks.
 *
 * The Orpheon API lets an extension name a song, album, playlist or artist of a catalog provider
 * (`deezer`, `itunes`, `musicbrainz`, `ytmusic`, `tidal`), for example `deezer:album:302127`.
 * Spowotify plays from the Spotify catalog, so a tapped item is looked up there: its public record
 * (Deezer, Apple's iTunes lookup or MusicBrainz) gives the title, artists, length and, where the
 * catalog has them, the ISRC or UPC; for the other providers the item's own title and subtitle are
 * used. Songs are matched with the playlist import matcher. Items without a match are left out.
 */
object OrpheonCatalogIds {
    private const val TAG = "OrpheonCatalogIds"
    private val URI = Regex("^(deezer|itunes|musicbrainz|ytmusic|tidal):(track|album|playlist|artist):([A-Za-z0-9_-]{1,64})$")
    private const val MAX_SONGS = 50

    /** One parsed catalog item uri. */
    data class Ref(val provider: String, val kind: String, val id: String)

    /** An item as a block showed it: its uri and the title and subtitle drawn under it. */
    data class Hint(val uri: String, val title: String, val subtitle: String?)

    /** One matched song and the position of its item in the list that was asked for. */
    data class Match(val index: Int, val song: SongsModel)

    /** A Spotify album or artist found for a catalog item. */
    data class Page(val id: String, val name: String, val artist: String, val releaseDate: String)

    /** The provider, kind and id of [uri], or null when it is not a catalog item uri. */
    fun parse(uri: String): Ref? = URI.matchEntire(uri)?.groupValues?.let { Ref(it[1], it[2], it[3]) }

    /** True when [uri] names an item of a catalog provider, of [kind] when it is given. */
    fun isCatalogUri(uri: String, kind: String? = null): Boolean {
        val ref = parse(uri) ?: return false
        return kind == null || ref.kind == kind
    }

    /** True when [uri] names a song of a catalog provider, such as `deezer:track:1`. */
    fun isCatalogTrack(uri: String): Boolean = isCatalogUri(uri, "track")

    /**
     * The Spotify songs for [items] (catalog songs), in the same order, with unmatched ones left
     * out. Each song's position in [items] is kept in [Match.index].
     */
    suspend fun songs(context: Context, items: List<Hint>): List<Match> = withContext(Dispatchers.IO) {
        val rows = coroutineScope {
            items.take(MAX_SONGS).mapIndexed { index, item ->
                async { trackRecord(index, item) }
            }.awaitAll()
        }.filterNotNull()
        match(context, rows)
    }

    /** The songs of a catalog playlist matched to Spotify; only Deezer playlists can be read. */
    suspend fun playlistSongs(context: Context, item: Hint): List<SongsModel> = withContext(Dispatchers.IO) {
        val ref = parse(item.uri) ?: return@withContext emptyList()
        if (ref.provider != "deezer") return@withContext emptyList()
        val json = getJson("https://api.deezer.com/playlist/${ref.id}/tracks?limit=$MAX_SONGS") ?: return@withContext emptyList()
        val list = json.optJSONArray("data") ?: return@withContext emptyList()
        val rows = (0 until list.length()).mapNotNull { i -> list.optJSONObject(i)?.let { deezerTrackRow(i, it) } }
        match(context, rows).map { it.song }
    }

    /** The Spotify album for a catalog album item, or null. */
    suspend fun album(item: Hint): Page? = withContext(Dispatchers.IO) {
        val ref = parse(item.uri) ?: return@withContext null
        var title = item.title
        var artist = item.subtitle.orEmpty()
        var upc = ""
        when (ref.provider) {
            "deezer" -> getJson("https://api.deezer.com/album/${ref.id}")?.takeUnless { it.has("error") }?.let {
                title = it.optString("title").ifBlank { title }
                artist = it.optJSONObject("artist")?.optString("name")?.ifBlank { null } ?: artist
                upc = it.optString("upc")
            }
            "itunes" -> itunesLookup(ref.id)?.let {
                title = it.optString("collectionName").ifBlank { title }
                artist = it.optString("artistName").ifBlank { artist }
            }
        }
        val byUpc = if (upc.length in 8..14) searchAlbums("upc:$upc", 3).firstOrNull() else null
        val hit = byUpc ?: bestAlbum(searchAlbums(listOf(title, artist).filter { it.isNotBlank() }.joinToString(" "), 10), title, artist)
        hit?.let { Page(it.id, it.name, it.artists.firstOrNull()?.name.orEmpty(), it.releaseDate.orEmpty()) }
    }

    /** The Spotify artist for a catalog artist item, or null. */
    suspend fun artist(item: Hint): Page? = withContext(Dispatchers.IO) {
        val ref = parse(item.uri) ?: return@withContext null
        var name = item.title
        when (ref.provider) {
            "deezer" -> getJson("https://api.deezer.com/artist/${ref.id}")?.takeUnless { it.has("error") }
                ?.optString("name")?.takeIf { it.isNotBlank() }?.let { name = it }
            "itunes" -> itunesLookup(ref.id)?.optString("artistName")?.takeIf { it.isNotBlank() }?.let { name = it }
        }
        if (name.isBlank()) return@withContext null
        val hits = Spotify.search(name, types = listOf("artist"), limit = 10).getOrNull()?.artists?.items.orEmpty()
        val best = hits.filter { it.id.isNotBlank() }
            .maxByOrNull { ImportScoring.similarity(ImportScoring.normalise(it.name), ImportScoring.normalise(name)) }
            ?.takeIf { ImportScoring.similarity(ImportScoring.normalise(it.name), ImportScoring.normalise(name)) >= 0.6 }
        best?.let { Page(it.id, it.name, it.name, "") }
    }

    private suspend fun match(context: Context, rows: List<CsvTrack>): List<Match> {
        if (rows.isEmpty()) return emptyList()
        val matched = runCatching {
            PlaylistImport.match(context, CsvPlaylist("", rows, "Orpheon", 0)) { _, _ -> }
        }.onFailure { Log.w(TAG, "catalog match failed: ${it.message}") }.getOrNull().orEmpty()
        return matched.mapNotNull { row ->
            val song = row.match ?: return@mapNotNull null
            Match(row.source.line - 1, PlaylistImport.songsOf(listOf(song)).first())
        }
    }

    /** The song record for one item: the catalog's own record when it can be read, else the hint. */
    private fun trackRecord(index: Int, item: Hint): CsvTrack? {
        val ref = parse(item.uri)
        val record = when (ref?.provider) {
            "deezer" -> getJson("https://api.deezer.com/track/${ref.id}")
                ?.takeUnless { it.has("error") }?.let { deezerTrackRow(index, it) }
            "itunes" -> itunesLookup(ref.id)?.let { json ->
                CsvTrack(
                    line = index + 1,
                    title = json.optString("trackName").ifBlank { return@let null },
                    artist = json.optString("artistName"),
                    album = json.optString("collectionName"),
                    durationMs = json.optInt("trackTimeMillis"),
                )
            }
            "musicbrainz" -> musicBrainzRecording(index, ref.id)
            else -> null
        }
        if (record != null) return record
        val title = item.title.trim()
        if (title.isEmpty()) return null
        return CsvTrack(line = index + 1, title = title, artist = item.subtitle.orEmpty().trim())
    }

    private fun deezerTrackRow(index: Int, json: JSONObject): CsvTrack? {
        val title = json.optString("title").ifBlank { return null }
        val artists = buildList {
            json.optJSONArray("contributors")?.let { list ->
                for (i in 0 until list.length()) {
                    list.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            if (isEmpty()) json.optJSONObject("artist")?.optString("name")?.takeIf { it.isNotBlank() }?.let(::add)
        }.distinct()
        return CsvTrack(
            line = index + 1,
            title = title,
            artist = artists.joinToString(", "),
            album = json.optJSONObject("album")?.optString("title").orEmpty(),
            durationMs = json.optInt("duration") * 1000,
            isrc = json.optString("isrc").uppercase().filter { it.isLetterOrDigit() },
        )
    }

    private fun musicBrainzRecording(index: Int, id: String): CsvTrack? {
        val json = getJson("https://musicbrainz.org/ws/2/recording/$id?inc=artist-credits+isrcs&fmt=json") ?: return null
        val title = json.optString("title").ifBlank { return null }
        val credits = json.optJSONArray("artist-credit") ?: JSONArray()
        val artists = (0 until credits.length()).mapNotNull { credits.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotBlank() } }
        return CsvTrack(
            line = index + 1,
            title = title,
            artist = artists.joinToString(", "),
            durationMs = json.optInt("length"),
            isrc = json.optJSONArray("isrcs")?.optString(0).orEmpty().uppercase().filter { it.isLetterOrDigit() },
        )
    }

    private fun itunesLookup(id: String): JSONObject? {
        if (id.any { !it.isDigit() }) return null
        return getJson("https://itunes.apple.com/lookup?id=${URLEncoder.encode(id, "UTF-8")}")
            ?.optJSONArray("results")?.optJSONObject(0)
    }

    private suspend fun searchAlbums(query: String, limit: Int): List<SpotifyAlbum> {
        if (query.isBlank()) return emptyList()
        return Spotify.search(query, types = listOf("album"), limit = limit).getOrNull()?.albums?.items.orEmpty()
            .filter { it.id.isNotBlank() }
    }

    private fun bestAlbum(hits: List<SpotifyAlbum>, title: String, artist: String): SpotifyAlbum? {
        fun score(album: SpotifyAlbum): Double {
            val name = ImportScoring.titleSimilarity(album.name, title)
            val by = if (artist.isBlank()) 1.0 else album.artists.maxOfOrNull {
                ImportScoring.similarity(ImportScoring.normalise(it.name), ImportScoring.normalise(artist))
            } ?: 0.0
            return name * 0.7 + by * 0.3
        }
        return hits.maxByOrNull(::score)?.takeIf { score(it) >= 0.6 }
    }

    /** Reads a public JSON record; null on any failure. */
    private fun getJson(url: String): JSONObject? {
        val request = Request.Builder().url(url).get()
            .header("Accept", "application/json")
            .header("User-Agent", "Spowotify (music player)")
            .build()
        val client = OrpheonEngine.sharedHttpClient.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                JSONObject(response.body?.string().orEmpty())
            }
        }.onFailure { Log.w(TAG, "catalog record failed: ${it.message}") }.getOrNull()
    }
}
