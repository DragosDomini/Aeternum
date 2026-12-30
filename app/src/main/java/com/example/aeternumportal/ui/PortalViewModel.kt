package com.example.aeternumportal.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.aeternumportal.data.PortalDataProvider
import com.example.aeternumportal.data.SteamCollection
import com.example.aeternumportal.data.SteamGame
import com.example.aeternumportal.data.SteamPortalRepository
import com.example.aeternumportal.data.SteamProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

enum class ConsoleTab(val id: String, val label: String) {
    HOME("home", "PORTAL HUB"),
    LIBRARY("library", "LIBRARY"),
    COLLECTIONS("collections", "COLLECTIONS"),
    SETTINGS("settings", "SETTINGS")
}

enum class GameSortOrder(val label: String) {
    RECENT("Recently Played"),
    PLAYTIME("Most Played"),
    TITLE("Title A-Z")
}

class PortalViewModel(
    application: Application,
    private val dataProvider: PortalDataProvider
) : AndroidViewModel(application) {

    // Required for ViewModelProvider.AndroidViewModelFactory reflection via viewModel()
    constructor(application: Application) : this(application, SteamPortalRepository(application))

    private val _currentDestination = MutableStateFlow(ConsoleTab.HOME.id)
    val currentDestination: StateFlow<String> = _currentDestination.asStateFlow()

    private val _focusedGameIndex = MutableStateFlow(0)
    val focusedGameIndex: StateFlow<Int> = _focusedGameIndex.asStateFlow()

    private val _selectedGame = MutableStateFlow<SteamGame?>(null)
    val selectedGame: StateFlow<SteamGame?> = _selectedGame.asStateFlow()

    private val _launchingGame = MutableStateFlow<SteamGame?>(null)
    val launchingGame: StateFlow<SteamGame?> = _launchingGame.asStateFlow()

    private val _librarySearchQuery = MutableStateFlow("")
    val librarySearchQuery: StateFlow<String> = _librarySearchQuery.asStateFlow()

    private val _selectedCategory = MutableStateFlow("All")
    val selectedCategory: StateFlow<String> = _selectedCategory.asStateFlow()

    private val _sortOrder = MutableStateFlow(GameSortOrder.RECENT)
    val sortOrder: StateFlow<GameSortOrder> = _sortOrder.asStateFlow()

    private val _activeCollectionId = MutableStateFlow<String?>(null)
    val activeCollectionId: StateFlow<String?> = _activeCollectionId.asStateFlow()

    private val _enhancedVisuals = MutableStateFlow(dataProvider.isEnhancedVisuals())
    val enhancedVisuals: StateFlow<Boolean> = _enhancedVisuals.asStateFlow()

    private val _motionReduction = MutableStateFlow(dataProvider.isMotionReduction())
    val motionReduction: StateFlow<Boolean> = _motionReduction.asStateFlow()

    private val _customKeyMappings = MutableStateFlow(dataProvider.getCustomKeyMappings())
    val customKeyMappings: StateFlow<Map<String, Int>> = _customKeyMappings.asStateFlow()

    private val _steamProfile = MutableStateFlow<SteamProfile?>(null)
    val steamProfile: StateFlow<SteamProfile?> = _steamProfile.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _ownedGames = MutableStateFlow<List<SteamGame>>(emptyList())
    val ownedGames: StateFlow<List<SteamGame>> = _ownedGames.asStateFlow()

    private val _pinnedGames = MutableStateFlow(dataProvider.getSavedPinnedGames())
    val pinnedGames: StateFlow<List<SteamGame>> = _pinnedGames.asStateFlow()

    private val _hubGames = MutableStateFlow<List<SteamGame>>(dataProvider.getSavedPinnedGames())
    val hubGames: StateFlow<List<SteamGame>> = _hubGames.asStateFlow()

    private val _allLibraryGames = MutableStateFlow<List<SteamGame>>(dataProvider.getSavedPinnedGames())
    val allLibraryGames: StateFlow<List<SteamGame>> = _allLibraryGames.asStateFlow()

    private val _collections = MutableStateFlow<List<SteamCollection>>(emptyList())
    val collections: StateFlow<List<SteamCollection>> = _collections.asStateFlow()

    init {
        rebuildDerivedLists()
    }

    /**
     * Feeds the Steam profile and owned library already provided by Aeternum straight into the Portal.
     */
    fun applyAeternumSteamBridge(
        profile: SteamProfile?,
        hostGames: List<SteamGame>
    ) {
        if (profile != null) {
            _steamProfile.value = profile
        }
        val pinnedIds = dataProvider.getPinnedAppIds()
        _ownedGames.value = hostGames.map { game ->
            game.copy(
                isOwned = true,
                isPinned = pinnedIds.contains(game.appId),
                lastLaunchedMillis = maxOf(game.lastLaunchedMillis, dataProvider.getLastLaunchedMillis(game.appId))
            )
        }
        rebuildDerivedLists()
    }

    private fun rebuildDerivedLists() {
        val pinnedIds = dataProvider.getPinnedAppIds()
        val owned = _ownedGames.value.map { it.copy(isPinned = pinnedIds.contains(it.appId)) }
        val pinned = _pinnedGames.value.map { it.copy(isPinned = true) }

        val mergedAll = LinkedHashMap<Long, SteamGame>()
        pinned.forEach { mergedAll.putIfAbsent(it.appId, it) }
        owned.forEach { mergedAll.putIfAbsent(it.appId, it) }

        val sortedAll = mergedAll.values.sortedWith(
            compareByDescending<SteamGame> { it.isPinned }
                .thenByDescending { it.lastLaunchedMillis }
                .thenByDescending { it.isRecentlyPlayed }
                .thenByDescending { it.playtimeMinutes }
                .thenBy { it.title.lowercase(Locale.getDefault()) }
        )
        _allLibraryGames.value = sortedAll
        _hubGames.value = sortedAll

        if (sortedAll.isNotEmpty()) {
            _focusedGameIndex.update { it.coerceIn(0, sortedAll.lastIndex) }
        } else {
            _focusedGameIndex.value = 0
        }

        _collections.value = dataProvider.buildCollections(owned, pinned)
    }

    fun navigateTo(destination: String) {
        if (destination != ConsoleTab.LIBRARY.id) {
            _activeCollectionId.value = null
        }
        _currentDestination.value = destination
    }

    fun returnHome() {
        _selectedGame.value = null
        _activeCollectionId.value = null
        _currentDestination.value = ConsoleTab.HOME.id
    }

    fun cycleTab(delta: Int) {
        val tabs = ConsoleTab.entries
        val currentIdx = tabs.indexOfFirst { it.id == _currentDestination.value }.coerceAtLeast(0)
        val nextIdx = (currentIdx + delta + tabs.size) % tabs.size
        navigateTo(tabs[nextIdx].id)
    }

    fun focusGameAt(index: Int) {
        val count = _hubGames.value.size
        if (count > 0) {
            _focusedGameIndex.value = index.coerceIn(0, count - 1)
        }
    }

    fun moveGameFocus(delta: Int) {
        val count = _hubGames.value.size
        if (count > 0) {
            _focusedGameIndex.update { current -> (current + delta + count) % count }
        }
    }

    fun confirmFocusedGame() {
        val list = _hubGames.value
        val idx = _focusedGameIndex.value.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        val game = list.getOrNull(idx) ?: return
        beginPortalLaunch(game)
    }

    fun inspectFocusedGame() {
        val list = _hubGames.value
        val idx = _focusedGameIndex.value.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        list.getOrNull(idx)?.let { selectGame(it) }
    }

    fun selectGame(game: SteamGame?) {
        _selectedGame.value = game
    }

    fun beginPortalLaunch(game: SteamGame) {
        if (_launchingGame.value != null) return
        _selectedGame.value = null
        _launchingGame.value = game
    }

    fun completePortalLaunch(): SteamGame? {
        val game = _launchingGame.value ?: return null
        val timestamp = dataProvider.recordLaunch(game.appId)
        _launchingGame.value = null

        _ownedGames.update { list ->
            list.map { if (it.appId == game.appId) it.copy(lastLaunchedMillis = timestamp) else it }
        }
        _pinnedGames.update { list ->
            list.map { if (it.appId == game.appId) it.copy(lastLaunchedMillis = timestamp) else it }
        }
        rebuildDerivedLists()
        _focusedGameIndex.value = 0
        return game
    }

    fun cancelPortalLaunch() {
        _launchingGame.value = null
    }

    fun showStatusMessage(message: String) {
        _statusBanner.value = message
    }

    fun dismissStatusBanner() {
        _statusBanner.value = null
    }

    fun setLibrarySearchQuery(query: String) {
        _librarySearchQuery.value = query
    }

    fun setCategory(category: String) {
        _activeCollectionId.value = null
        _selectedCategory.value = category
    }

    fun setSortOrder(order: GameSortOrder) {
        _sortOrder.value = order
    }

    fun openCollectionInLibrary(collectionId: String) {
        _activeCollectionId.value = collectionId
        _selectedCategory.value = "All"
        _currentDestination.value = ConsoleTab.LIBRARY.id
    }

    fun clearCollectionFilter() {
        _activeCollectionId.value = null
    }

    fun togglePin(game: SteamGame) {
        val nowPinned = dataProvider.togglePinned(game)
        _pinnedGames.value = dataProvider.getSavedPinnedGames()
        _selectedGame.update { current ->
            if (current?.appId == game.appId) current.copy(isPinned = nowPinned) else current
        }
        rebuildDerivedLists()
        _statusBanner.value = if (nowPinned) "Pinned ${game.title} to Portal Hub" else "Unpinned ${game.title}"
    }

    fun updateKeyMapping(actionId: String, keyCode: Int) {
        dataProvider.setCustomKeyMapping(actionId, keyCode)
        _customKeyMappings.value = dataProvider.getCustomKeyMappings()
        showStatusMessage("Controller binding updated successfully")
    }

    fun resetKeyMappings() {
        dataProvider.resetKeyMappings()
        _customKeyMappings.value = dataProvider.getCustomKeyMappings()
        showStatusMessage("Controller bindings reset to default")
    }

    fun setEnhancedVisuals(enabled: Boolean) {
        _enhancedVisuals.value = enabled
        dataProvider.setEnhancedVisuals(enabled)
    }

    fun setMotionReduction(enabled: Boolean) {
        _motionReduction.value = enabled
        dataProvider.setMotionReduction(enabled)
    }

    class Factory(
        private val application: Application,
        private val dataProvider: PortalDataProvider
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PortalViewModel(application, dataProvider) as T
        }
    }
}
