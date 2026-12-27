package com.teatime.music.ui.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.teatime.music.domain.model.Playlist
import com.teatime.music.domain.model.SearchCategory
import com.teatime.music.domain.model.Track
import com.teatime.music.source.SourceRegistry
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class SearchState(
    val query: String = "",
    val sourceId: String? = null,
    val category: SearchCategory = SearchCategory.TRACKS,
    val hasSearched: Boolean = false,
    val loading: Boolean = false,
    val tracks: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val errors: Map<String, String> = emptyMap(),
)

internal class SearchViewModel(private val registry: SourceRegistry) : ViewModel() {
    private val mutable = MutableStateFlow(SearchState())
    val state = mutable.asStateFlow()
    private var job: Job? = null

    fun edit(text: String) {
        if (text.isBlank()) {
            job?.cancel()
            mutable.update { SearchState(query = text, sourceId = it.sourceId, category = it.category) }
        } else mutable.update { it.copy(query = text) }
    }

    fun filter(sourceId: String?, category: SearchCategory) {
        if (state.value.sourceId == sourceId && state.value.category == category) return
        mutable.update { it.copy(sourceId = sourceId, category = category) }
        search(state.value.query)
    }

    fun search(text: String) {
        job?.cancel()
        edit(text)
        val query = text.trim().ifEmpty { return }
        val request = state.value.copy(loading = true, hasSearched = true, errors = emptyMap())
        mutable.value = request
        job = viewModelScope.launch {
            if (request.category == SearchCategory.TRACKS) {
                val result = registry.searchAllTracksWithErrors(query, request.sourceId)
                ensureActive()
                mutable.update { it.copy(tracks = result.tracks, errors = result.errors, loading = false) }
            } else {
                val result = registry.searchAllPlaylistsWithErrors(query, request.sourceId)
                ensureActive()
                mutable.update { it.copy(playlists = result.playlists, errors = result.errors, loading = false) }
            }
        }
    }
}
