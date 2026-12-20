package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.IptvRepository
import com.example.data.local.ChannelEntity
import com.example.data.local.PlaylistSourceEntity
import com.example.data.local.TvDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class MainTab {
    HOME,
    FAVORITES,
    PLAYLISTS
}

data class AddPlaylistState(
    val isLoading: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false
)

class TvViewModel(application: Application) : AndroidViewModel(application) {

    private val repository: IptvRepository = IptvRepository(
        context = application,
        dao = TvDatabase.getInstance(application).tvDao()
    )

    private val _currentTab = MutableStateFlow(MainTab.HOME)
    val currentTab: StateFlow<MainTab> = _currentTab.asStateFlow()

    private val _selectedCategory = MutableStateFlow(CATEGORY_ALL)
    val selectedCategory: StateFlow<String> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isSearchOpen = MutableStateFlow(false)
    val isSearchOpen: StateFlow<Boolean> = _isSearchOpen.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _activeChannelUrl = MutableStateFlow<String?>(null)
    val activeChannelUrl: StateFlow<String?> = _activeChannelUrl.asStateFlow()

    private val _isFullMode = MutableStateFlow(repository.isFullMode())
    val isFullMode: StateFlow<Boolean> = _isFullMode.asStateFlow()

    private val _addPlaylistState = MutableStateFlow(AddPlaylistState())
    val addPlaylistState: StateFlow<AddPlaylistState> = _addPlaylistState.asStateFlow()

    val allChannels: StateFlow<List<ChannelEntity>> = repository.allChannels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favoriteChannels: StateFlow<List<ChannelEntity>> = repository.favoriteChannels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentChannels: StateFlow<List<ChannelEntity>> = repository.recentChannels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlistSources: StateFlow<List<PlaylistSourceEntity>> = repository.playlistSources
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val categories: StateFlow<List<String>> = repository.categories
        .combine(_isSyncing) { cats, _ ->
            listOf(CATEGORY_ALL) + cats
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), listOf(CATEGORY_ALL))

    val filteredChannels: StateFlow<List<ChannelEntity>> = combine(
        allChannels,
        _selectedCategory,
        _searchQuery
    ) { channels, category, query ->
        val trimmed = query.trim()
        channels.filter { ch ->
            val matchCategory = category == CATEGORY_ALL || ch.category.equals(category, ignoreCase = true)
            val matchQuery = trimmed.isEmpty() ||
                ch.name.contains(trimmed, ignoreCase = true) ||
                ch.category.contains(trimmed, ignoreCase = true)
            matchCategory && matchQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeChannel: StateFlow<ChannelEntity?> = combine(
        allChannels,
        _activeChannelUrl
    ) { channels, url ->
        if (url == null) null else channels.firstOrNull { it.streamUrl == url }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    init {
        viewModelScope.launch {
            repository.ensureDefaultSources()
            if (!repository.hasCachedChannels()) {
                refreshChannels()
            }
        }
    }

    fun selectTab(tab: MainTab) {
        _currentTab.value = tab
    }

    fun selectCategory(category: String) {
        _selectedCategory.value = category
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSearchOpen(open: Boolean) {
        _isSearchOpen.value = open
        if (!open) _searchQuery.value = ""
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun clearAddPlaylistMessage() {
        _addPlaylistState.value = _addPlaylistState.value.copy(message = null, isError = false)
    }

    fun refreshChannels() {
        if (_isSyncing.value) return
        viewModelScope.launch {
            _isSyncing.value = true
            _statusMessage.value = null
            val result = repository.refreshEnabledSources()
            _isSyncing.value = false
            if (result.errorMessage != null) {
                _statusMessage.value = result.errorMessage
            } else if (result.totalLoaded > 0) {
                _statusMessage.value = "${result.totalLoaded} channel siap ditonton"
            }
        }
    }

    fun setFullMode(full: Boolean) {
        if (_isFullMode.value == full) return
        _isFullMode.value = full
        repository.setFullMode(full)
        refreshChannels()
    }

    fun playChannel(channel: ChannelEntity) {
        _activeChannelUrl.value = channel.streamUrl
        viewModelScope.launch {
            repository.markWatched(channel.streamUrl)
        }
    }

    fun closePlayer() {
        _activeChannelUrl.value = null
    }

    fun playNextChannel() {
        val list = currentQueue()
        if (list.isEmpty()) return
        val currentIdx = list.indexOfFirst { it.streamUrl == _activeChannelUrl.value }
        val nextIdx = if (currentIdx < 0 || currentIdx >= list.lastIndex) 0 else currentIdx + 1
        playChannel(list[nextIdx])
    }

    fun playPreviousChannel() {
        val list = currentQueue()
        if (list.isEmpty()) return
        val currentIdx = list.indexOfFirst { it.streamUrl == _activeChannelUrl.value }
        val prevIdx = if (currentIdx <= 0) list.lastIndex else currentIdx - 1
        playChannel(list[prevIdx])
    }

    fun toggleFavorite(channel: ChannelEntity) {
        viewModelScope.launch {
            repository.toggleFavorite(channel.streamUrl, channel.isFavorite)
        }
    }

    fun toggleSourceEnabled(source: PlaylistSourceEntity) {
        viewModelScope.launch {
            repository.toggleSourceEnabled(source)
            refreshChannels()
        }
    }

    fun addCustomPlaylist(title: String, url: String) {
        val trimmedUrl = url.trim()
        if (!trimmedUrl.startsWith("http://", true) && !trimmedUrl.startsWith("https://", true)) {
            _addPlaylistState.value = AddPlaylistState(
                isLoading = false,
                message = "Masukkan tautan http:// atau https:// yang valid",
                isError = true
            )
            return
        }
        viewModelScope.launch {
            _addPlaylistState.value = AddPlaylistState(isLoading = true)
            val res = repository.addCustomSource(title, trimmedUrl)
            res.onSuccess { count ->
                _addPlaylistState.value = AddPlaylistState(
                    isLoading = false,
                    message = "Berhasil menambahkan $count channel",
                    isError = false
                )
            }.onFailure { err ->
                _addPlaylistState.value = AddPlaylistState(
                    isLoading = false,
                    message = err.message ?: "Gagal memuat playlist",
                    isError = true
                )
            }
        }
    }

    fun deleteCustomSource(source: PlaylistSourceEntity) {
        viewModelScope.launch {
            repository.deleteCustomSource(source.id)
        }
    }

    private fun currentQueue(): List<ChannelEntity> {
        val filtered = filteredChannels.value
        val active = _activeChannelUrl.value
        return when {
            _currentTab.value == MainTab.FAVORITES && favoriteChannels.value.isNotEmpty() -> favoriteChannels.value
            active != null && filtered.any { it.streamUrl == active } -> filtered
            else -> allChannels.value
        }
    }

    companion object {
        const val CATEGORY_ALL = "Semua"
    }
}
