package com.audiostream.ai.ui.feeds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.audiostream.ai.data.AudioStreamRepository
import com.audiostream.ai.data.local.DownloadDeletePolicy
import com.audiostream.ai.data.local.entity.FeedSourceEntity
import com.audiostream.ai.data.remote.SearchScope
import com.audiostream.ai.data.remote.SourceSearchResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.InputStream

data class FeedsUiState(
    val feeds: List<FeedSourceEntity> = emptyList(),
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val searchQuery: String = "",
    val searchScope: SearchScope = SearchScope.ALL,
    val isSearching: Boolean = false,
    val hasSearched: Boolean = false,
    val searchResults: List<SourceSearchResult> = emptyList(),
    val subscribingUrls: Set<String> = emptySet(),
    val subscribedUrls: Set<String> = emptySet()
)

class FeedsViewModel(
    private val repository: AudioStreamRepository
) : ViewModel() {

    private val isBusy = MutableStateFlow(false)
    private val statusMessage = MutableStateFlow<String?>(null)
    private val searchQuery = MutableStateFlow("")
    private val searchScope = MutableStateFlow(SearchScope.ALL)
    private val isSearching = MutableStateFlow(false)
    private val hasSearched = MutableStateFlow(false)
    private val searchResults = MutableStateFlow<List<SourceSearchResult>>(emptyList())
    private val subscribingUrls = MutableStateFlow<Set<String>>(emptySet())
    private var searchJob: Job? = null

    private val searchStateFlow = combine(
        searchQuery,
        searchScope,
        isSearching,
        hasSearched,
        searchResults
    ) { query, scope, searching, searched, results ->
        SearchBundle(query, scope, searching, searched, results)
    }

    val uiState: StateFlow<FeedsUiState> = combine(
        repository.observeFeeds(),
        isBusy,
        statusMessage,
        searchStateFlow,
        subscribingUrls
    ) { feeds, busy, message, search, subscribing ->
        FeedsUiState(
            feeds = feeds,
            isBusy = busy,
            statusMessage = message,
            searchQuery = search.query,
            searchScope = search.scope,
            isSearching = search.isSearching,
            hasSearched = search.hasSearched,
            searchResults = search.results,
            subscribingUrls = subscribing,
            subscribedUrls = feeds.map { it.url }.toSet()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FeedsUiState()
    )

    fun onSearchQueryChanged(query: String) {
        searchQuery.value = query
        if (query.isBlank()) {
            searchJob?.cancel()
            isSearching.value = false
            hasSearched.value = false
            searchResults.value = emptyList()
        }
    }

    fun onSearchScopeSelected(scope: SearchScope) {
        searchScope.value = scope
        if (searchQuery.value.isNotBlank()) {
            executeSearch()
        }
    }

    fun executeSearch() {
        val query = searchQuery.value.trim()
        if (query.isEmpty()) return

        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            isSearching.value = true
            hasSearched.value = true
            val result = repository.searchSources(query, searchScope.value)
            result.fold(
                onSuccess = { results ->
                    searchResults.value = results
                },
                onFailure = { error ->
                    searchResults.value = emptyList()
                    statusMessage.value = "Search error: ${error.message ?: "Unable to search"}"
                }
            )
            isSearching.value = false
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        searchQuery.value = ""
        isSearching.value = false
        hasSearched.value = false
        searchResults.value = emptyList()
    }

    fun subscribeSearchResult(result: SourceSearchResult) {
        if (result.url in subscribingUrls.value) return
        viewModelScope.launch {
            subscribingUrls.update { it + result.url }
            val addResult = repository.addSourceFromUrl(result.url)
            statusMessage.value = addResult.fold(
                onSuccess = { "Added: ${it.title}" },
                onFailure = { "Error: ${it.message ?: "Failed to add source"}" }
            )
            subscribingUrls.update { it - result.url }
        }
    }

    fun addSource(url: String) {
        if (url.isBlank() || isBusy.value) return
        viewModelScope.launch {
            isBusy.value = true
            statusMessage.value = "Adding source..."
            val result = repository.addSourceFromUrl(url)
            statusMessage.value = result.fold(
                onSuccess = { "Added: ${it.title}" },
                onFailure = { "Error: ${it.message ?: "Failed to add source"}" }
            )
            isBusy.value = false
        }
    }

    fun importOpml(inputStream: InputStream) {
        if (isBusy.value) return
        viewModelScope.launch {
            isBusy.value = true
            statusMessage.value = "Importing OPML..."
            val result = repository.importOpml(inputStream)
            statusMessage.value = result.fold(
                onSuccess = { "Imported $it podcast feeds" },
                onFailure = { "OPML error: ${it.message}" }
            )
            isBusy.value = false
        }
    }

    fun refreshAll() {
        if (isBusy.value) return
        viewModelScope.launch {
            isBusy.value = true
            statusMessage.value = "Syncing feeds..."
            val count = repository.refreshAllFeeds()
            statusMessage.value = "Synced $count feeds"
            isBusy.value = false
        }
    }

    fun deleteFeed(source: FeedSourceEntity) {
        viewModelScope.launch {
            repository.deleteFeed(source)
        }
    }

    fun updateShowDefaults(
        sourceId: String,
        playbackSpeed: Float?,
        introSkipSec: Int,
        outroSkipSec: Int,
        autoDownloadEnabled: Boolean,
        autoDownloadCount: Int,
        deletePolicy: DownloadDeletePolicy
    ) {
        viewModelScope.launch {
            repository.updateShowDefaults(
                sourceId = sourceId,
                playbackSpeed = playbackSpeed,
                introSkipSec = introSkipSec,
                outroSkipSec = outroSkipSec,
                autoDownloadEnabled = autoDownloadEnabled,
                autoDownloadCount = autoDownloadCount,
                deletePolicy = deletePolicy
            )
            statusMessage.value = "Updated channel settings"
        }
    }

    fun clearMessage() {
        statusMessage.value = null
    }

    private data class SearchBundle(
        val query: String,
        val scope: SearchScope,
        val isSearching: Boolean,
        val hasSearched: Boolean,
        val results: List<SourceSearchResult>
    )
}
