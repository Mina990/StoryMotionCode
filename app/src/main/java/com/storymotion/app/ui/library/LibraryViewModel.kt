package com.storymotion.app.ui.library

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestoreException
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.remote.StoryRepository
import com.storymotion.app.data.remote.UserDataRepository
import com.storymotion.app.model.CatalogRecord
import com.storymotion.app.model.FavoriteRecord
import com.storymotion.app.model.ReadingProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class LibraryViewModel(
    private val currentUserId: String,
    private val storyRepositoryProvider: () -> StoryRepository,
    private val userDataRepositoryProvider: () -> UserDataRepository,
    connectivityChecker: NetworkConnectivityChecker
) : ViewModel() {

    private val retryTrigger = MutableStateFlow(0)
    private val rawSearchQuery = MutableStateFlow("")
    private val debouncedSearchQuery = rawSearchQuery
        .debounce(200L)
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")
    private val selectedCategory = MutableStateFlow<String?>(null)
    private val favoritesOnly = MutableStateFlow(false)
    private val sortOption = MutableStateFlow(SortOption.NEWEST)
    private val visibleLimit = MutableStateFlow(PAGE_SIZE)

    private sealed interface CatalogSnapshot {
        data object Loading : CatalogSnapshot
        data class Loaded(val records: List<CatalogRecord>) : CatalogSnapshot
        data class Failed(val error: LibraryError) : CatalogSnapshot
    }

    private data class FilterInputs(
        val search: String,
        val category: String?,
        val favOnly: Boolean,
        val sort: SortOption,
        val limit: Int
    )

    private val catalogFlow = retryTrigger.flatMapLatest {
        flow {
            emit(CatalogSnapshot.Loading)
            emitAll(
                storyRepositoryProvider().observePublishedCatalog()
                    .map<List<CatalogRecord>, CatalogSnapshot> { CatalogSnapshot.Loaded(it) }
            )
        }
            .flowOn(Dispatchers.IO)
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Failed to observe catalog", rootError)
                val mapped = if (firestoreError?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    LibraryError.PermissionDenied
                } else {
                    LibraryError.Network(rootError.message ?: "Failed to load online catalog.")
                }
                emit(CatalogSnapshot.Failed(mapped))
            }
    }

    private val favoritesFlow = flow {
        emitAll(
            userDataRepositoryProvider().observeFavorites(currentUserId)
                .map { list -> list.associateBy(FavoriteRecord::storyId) }
        )
    }
        .flowOn(Dispatchers.IO)
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Favorites listener degraded", error)
            emit(emptyMap())
        }

    private val progressFlow = flow {
        emitAll(
            userDataRepositoryProvider().observeProgress(currentUserId)
                .map { list -> list.associateBy(ReadingProgress::storyId) }
        )
    }
        .flowOn(Dispatchers.IO)
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Progress listener degraded", error)
            emit(emptyMap())
        }

    private val filterInputsFlow = combine(
        debouncedSearchQuery,
        selectedCategory,
        favoritesOnly,
        sortOption,
        visibleLimit
    ) { search, category, favOnly, sort, limit ->
        FilterInputs(search, category, favOnly, sort, limit)
    }

    val liveSearchText: StateFlow<String> = rawSearchQuery

    val uiState: StateFlow<LibraryUiState> = combine(
        catalogFlow,
        favoritesFlow,
        progressFlow,
        connectivityChecker.observeConnectivity(),
        filterInputsFlow
    ) { catalog, favorites, progressMap, isOnline, filters ->
        when (catalog) {
            CatalogSnapshot.Loading -> LibraryUiState(
                isLoading = true,
                isOnline = isOnline,
                searchQuery = filters.search,
                selectedCategory = filters.category,
                favoritesOnly = filters.favOnly,
                sortOption = filters.sort
            )

            is CatalogSnapshot.Failed -> LibraryUiState(
                isLoading = false,
                isOnline = isOnline,
                error = catalog.error,
                searchQuery = filters.search,
                selectedCategory = filters.category,
                favoritesOnly = filters.favOnly,
                sortOption = filters.sort
            )

            is CatalogSnapshot.Loaded -> {
                val validStories = catalog.records
                    .filterIsInstance<CatalogRecord.ValidStory>()
                    .map { it.summary }
                val invalidCount = catalog.records.count { it is CatalogRecord.InvalidRecord }
                val categories = LibraryCatalogProcessor.deriveCategories(validStories)

                // If active category disappeared on catalog refresh, reset cleanly
                val effectiveCategory = filters.category?.takeIf { sel ->
                    categories.any { it.equals(sel, ignoreCase = true) }
                }
                if (filters.category != null && effectiveCategory == null) {
                    selectedCategory.value = null
                }

                val items = validStories.map { summary ->
                    LibraryStoryItem(
                        summary = summary,
                        isFavorite = favorites.containsKey(summary.id),
                        progress = progressMap[summary.id]
                    )
                }

                val topRated = LibraryCatalogProcessor.topRatedStories(items)
                val recentlyAdded = LibraryCatalogProcessor.recentlyAddedStories(items)
                val featured = topRated.firstOrNull() ?: recentlyAdded.firstOrNull()

                val filtered = LibraryCatalogProcessor.filterAndSort(
                    items = items,
                    query = filters.search,
                    selectedCategory = effectiveCategory,
                    favoritesOnly = filters.favOnly,
                    sortOption = filters.sort
                )

                val visible = filtered.take(filters.limit)
                LibraryUiState(
                    isLoading = false,
                    isOnline = isOnline,
                    error = null,
                    searchQuery = filters.search,
                    selectedCategory = effectiveCategory,
                    favoritesOnly = filters.favOnly,
                    sortOption = filters.sort,
                    categories = categories,
                    featuredStory = featured,
                    topRatedStories = topRated,
                    recentlyAddedStories = recentlyAdded,
                    visibleCatalogStories = visible,
                    totalFilteredCount = filtered.size,
                    totalCatalogCount = items.size,
                    quarantinedInvalidCount = invalidCount,
                    hasMoreStories = filtered.size > visible.size
                )
            }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = LibraryUiState(isLoading = true)
        )

    fun retryCatalog() {
        retryTrigger.update { it + 1 }
    }

    fun onSearchQueryChanged(query: String) {
        rawSearchQuery.value = query
        visibleLimit.value = PAGE_SIZE
    }

    fun onCategorySelected(category: String?) {
        selectedCategory.value = if (selectedCategory.value.equals(category, ignoreCase = true)) {
            null
        } else {
            category
        }
        visibleLimit.value = PAGE_SIZE
    }

    fun onToggleFavoritesFilter() {
        favoritesOnly.update { !it }
        visibleLimit.value = PAGE_SIZE
    }

    fun onSortSelected(option: SortOption) {
        sortOption.value = option
        visibleLimit.value = PAGE_SIZE
    }

    fun resetFilters() {
        rawSearchQuery.value = ""
        selectedCategory.value = null
        favoritesOnly.value = false
        sortOption.value = SortOption.NEWEST
        visibleLimit.value = PAGE_SIZE
    }

    fun loadMore() {
        visibleLimit.update { it + PAGE_SIZE }
    }

    companion object {
        private const val TAG = "LibraryViewModel"
        const val PAGE_SIZE = 18
    }
}
