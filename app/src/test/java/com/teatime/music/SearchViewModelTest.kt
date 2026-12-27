package com.teatime.music

import com.teatime.music.domain.model.SearchCategory
import com.teatime.music.source.SourceRegistry
import com.teatime.music.ui.screens.search.SearchViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val sources = SourceRegistry().apply {
        register(FakeSource("test", search = { delay(100); listOf(song(it), song(it)) }))
    }
    private lateinit var model: SearchViewModel

    @Before fun start() {
        Dispatchers.setMain(dispatcher)
        model = SearchViewModel(sources)
    }
    @After fun stop() = Dispatchers.resetMain()

    @Test fun clearWhileLoadingCancelsResult() = runTest {
        model.search("old")
        runCurrent()
        assertTrue(model.state.value.loading)
        model.edit("")
        advanceUntilIdle()
        assertFalse(model.state.value.loading)
        assertFalse(model.state.value.hasSearched)
        assertTrue(model.state.value.tracks.isEmpty())
    }
    @Test fun newSearchWins() = runTest {
        model.search("old")
        runCurrent()
        model.search("new")
        advanceUntilIdle()
        assertEquals(listOf(song("new")), model.state.value.tracks)
    }
    @Test fun changingCategoryCancelsTrackQuery() = runTest {
        model.search("old")
        runCurrent()
        model.filter(null, SearchCategory.PLAYLISTS)
        advanceUntilIdle()
        assertTrue(model.state.value.tracks.isEmpty())
        assertEquals(SearchCategory.PLAYLISTS, model.state.value.category)
        assertFalse(model.state.value.loading)
    }
    @Test fun duplicateSongKeysCollapsed() = runTest {
        model.search("  x  ")
        advanceUntilIdle()
        assertEquals(listOf(song("x")), model.state.value.tracks)
    }
    @Test fun blankNeverCallsSource() = runTest {
        model.search("  ")
        advanceUntilIdle()
        assertFalse(model.state.value.hasSearched)
    }
    @Test fun sourceErrorShownAndCleared() = runTest {
        sources.register(FakeSource("bad", search = { error("offline") }))
        model.search("x")
        advanceUntilIdle()
        assertEquals("offline", model.state.value.errors["bad"])
        model.filter("test", SearchCategory.TRACKS)
        advanceUntilIdle()
        assertTrue(model.state.value.errors.isEmpty())
    }
}
