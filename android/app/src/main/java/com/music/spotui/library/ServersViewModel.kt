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
package com.music.spotui.library

import android.content.Context
import androidx.compose.runtime.State
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.music.spotui.di.CurrentSongState
import com.music.spotui.di.SongPlayer
import com.music.spotui.extensions.BundledExtensions
import com.music.spotui.extensions.ExtensionStore
import com.music.spotui.plugin.api.v1.LibraryItem
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** State and actions of the Your servers page: connecting a server, browsing it and playing from it. */
@HiltViewModel
class ServersViewModel @Inject constructor(
    private val currentSongState: CurrentSongState,
    private val store: ExtensionStore,
) : ViewModel() {

    /** A folder on the path from the server's top folder to the one shown; the top folder has an empty id. */
    data class Folder(val id: String, val title: String, val artworkId: String = "")

    /** What the browser shows for the current folder or search. */
    sealed class Listing {
        object Loading : Listing()
        data class Failed(val message: String) : Listing()
        data class Items(val items: List<LibraryItem>) : Listing()
    }

    val currentSongId: State<Int> get() = currentSongState.songId
    val playing: State<Boolean> get() = currentSongState.playingState

    private val _sources = MutableStateFlow<List<ServerLibrary.Source>>(emptyList())
    /** The library extensions that are on, with the servers connected to each. */
    val sources: StateFlow<List<ServerLibrary.Source>> = _sources

    private val _installing = MutableStateFlow(false)
    val installing: StateFlow<Boolean> = _installing

    private val _connecting = MutableStateFlow(false)
    val connecting: StateFlow<Boolean> = _connecting

    private val _connectError = MutableStateFlow<String?>(null)
    val connectError: StateFlow<String?> = _connectError

    private val _browsing = MutableStateFlow<String?>(null)
    /** The extension whose server is being browsed, or null on the start page. */
    val browsing: StateFlow<String?> = _browsing

    private val _path = MutableStateFlow<List<Folder>>(emptyList())
    val path: StateFlow<List<Folder>> = _path

    private val _listing = MutableStateFlow<Listing>(Listing.Loading)
    val listing: StateFlow<Listing> = _listing

    private val _searchResults = MutableStateFlow<Listing?>(null)
    /** Search results over the whole server, or null while no search is typed. */
    val searchResults: StateFlow<Listing?> = _searchResults

    private var loadJob: Job? = null
    private var searchJob: Job? = null

    /** Reads the library extensions and their servers again. */
    fun refresh(context: Context) {
        _sources.value = ServerLibrary.sources(context)
    }

    /** True when the bundled Home Server extension is installed, whether it is on or off. */
    fun homeServerInstalled(): Boolean =
        store.state.value.installed.any { it.id == BundledExtensions.WEBDAV.id }

    /** Installs the Home Server (WebDAV) extension that ships with Spowotify. */
    fun installHomeServer(context: Context) {
        if (_installing.value) return
        _installing.value = true
        viewModelScope.launch {
            runCatching { store.install(BundledExtensions.WEBDAV.id) }
            _installing.value = false
            refresh(context)
        }
    }

    /** Connects [pluginId] to the server at [address]. On success the server opens. */
    fun connect(context: Context, pluginId: String, address: String, user: String, password: String) {
        if (_connecting.value) return
        _connecting.value = true
        _connectError.value = null
        viewModelScope.launch {
            val result = ServerLibrary.connect(context, pluginId, address, user, password)
            _connecting.value = false
            refresh(context)
            result
                .onSuccess { open(pluginId, ServerLibrary.sources(context).firstOrNull { it.pluginId == pluginId }?.hosts?.firstOrNull().orEmpty()) }
                .onFailure { _connectError.value = it.message ?: "The server did not answer" }
        }
    }

    /** Clears the message of a failed connection attempt. */
    fun clearConnectError() {
        _connectError.value = null
    }

    /** Removes the server of [pluginId]. */
    fun disconnect(context: Context, pluginId: String) {
        viewModelScope.launch {
            ServerLibrary.disconnect(context, pluginId)
            if (_browsing.value == pluginId) close()
            refresh(context)
        }
    }

    /** Opens the top folder of [pluginId]'s server, titled [title]. */
    fun open(pluginId: String, title: String) {
        _browsing.value = pluginId
        _path.value = listOf(Folder("", title.ifBlank { "Your server" }))
        _searchResults.value = null
        load()
    }

    /** Opens the folder [item] inside the folder shown. */
    fun openFolder(item: LibraryItem) {
        _path.value = _path.value + Folder(item.id, item.title, item.artworkId)
        _searchResults.value = null
        load()
    }

    /**
     * Goes up one folder, or back to the start page from the top folder. Returns false when the
     * start page is already shown, so the caller can leave the page.
     */
    fun back(): Boolean {
        if (_searchResults.value != null) {
            searchJob?.cancel()
            _searchResults.value = null
            return true
        }
        val path = _path.value
        return when {
            path.size > 1 -> {
                _path.value = path.dropLast(1)
                load()
                true
            }
            _browsing.value != null -> {
                close()
                true
            }
            else -> false
        }
    }

    /** Loads the folder shown again. */
    fun load() {
        val pluginId = _browsing.value ?: return
        val folder = _path.value.lastOrNull() ?: return
        loadJob?.cancel()
        _listing.value = Listing.Loading
        loadJob = viewModelScope.launch {
            val result = if (folder.id.isEmpty()) ServerLibrary.root(pluginId) else ServerLibrary.children(pluginId, folder.id)
            _listing.value = result.fold(
                onSuccess = { Listing.Items(it) },
                onFailure = { Listing.Failed(it.message ?: "The server did not answer") },
            )
        }
    }

    /** Searches the whole server after a short pause in typing; a blank query shows the folder again. */
    fun search(query: String) {
        searchJob?.cancel()
        val pluginId = _browsing.value ?: return
        val text = query.trim()
        if (text.isEmpty()) {
            _searchResults.value = null
            return
        }
        _searchResults.value = Listing.Loading
        searchJob = viewModelScope.launch {
            delay(SEARCH_PAUSE_MS)
            _searchResults.value = ServerLibrary.search(pluginId, text).fold(
                onSuccess = { Listing.Items(it) },
                onFailure = { Listing.Failed(it.message ?: "The server did not answer") },
            )
        }
    }

    /**
     * Plays [item] with the other songs of [row] after it in the queue, in the order shown. A tap
     * on the song that is playing pauses or resumes it. The folder's cover is read first, so the
     * queue, the notification and the car show it.
     */
    fun play(context: Context, row: List<LibraryItem>, item: LibraryItem, shuffle: Boolean = false) {
        val pluginId = _browsing.value ?: return
        val tracks = row.filter { it.isTrack }
        if (tracks.isEmpty()) return
        val first = ServerLibrary.songOf(context, pluginId, item)
        if (!shuffle && first.id == currentSongState.songId.value) {
            SongPlayer.togglePlayback()
            return
        }
        viewModelScope.launch {
            val covers = HashMap<String, String>()
            for (artworkId in tracks.map { it.artworkId }.filter { it.isNotBlank() }.distinct().take(MAX_COVERS)) {
                ServerLibrary.artwork(context, pluginId, artworkId)?.let { covers[artworkId] = it.absolutePath }
            }
            val ordered = if (shuffle) tracks.shuffled() else tracks
            val start = if (shuffle) 0 else ordered.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
            val queue = ordered.map { ServerLibrary.songOf(context, pluginId, it, covers[it.artworkId].orEmpty()) }
            val song = queue[start]
            SongPlayer.registerSongs(queue)
            currentSongState.replaceQueueByUser(queue)
            currentSongState.updateSongState(song.coverUri, song.title, song.singer, true, song.id, start, song.album)
            SongPlayer.playSong(song.url, context)
        }
    }

    private fun close() {
        loadJob?.cancel()
        searchJob?.cancel()
        _browsing.value = null
        _path.value = emptyList()
        _searchResults.value = null
        _listing.value = Listing.Loading
    }

    private companion object {
        const val SEARCH_PAUSE_MS = 450L
        const val MAX_COVERS = 12
    }
}
