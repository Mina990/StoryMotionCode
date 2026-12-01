package com.storymotion.app.ui.library

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestoreException
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.remote.StoryCatalogSource
import com.storymotion.app.data.remote.UserDataSource
import com.storymotion.app.model.CatalogRecord
import com.storymotion.app.model.FavoriteRecord
import com.storymotion.app.model.ReadingProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

@OptIn(FlowPreview::class)
class LibraryViewModel(
    private val currentUserId: String,
    private val storyRepositoryProvider: () -> StoryCatalogSource,
    private val userDataRepositoryProvider: () -> UserDataSource,
    connectivityChecker: NetworkConnectivityChecker,
    private val pageSize: Int = PAGE_SIZE,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {

    private data class PagedCatalogState(
        val isLoading: Boolean = true,
        val isLoadingMore: Boolean = false,
        val recordsById: LinkedHashMap<String, CatalogRecord> = linkedMapOf(),
        val nextCursor: Any? = null,
        val hasMoreServerPages: Boolean = false,
        val error: LibraryError? = null,
        val loadMoreError: LibraryError? = null
    )

    private data class FilterInputs(
        val search: String,
        val category: String?,
        val favOnly: Boolean,
        val sort: SortOption
    )

    private val pagingMutex = Mutex()
    private val catalogEpoch = AtomicInteger(0)
    private val catalogState = MutableStateFlow(PagedCatalogState())
    private val progressMapState = MutableStateFlow<Map<String, ReadingProgress>>(emptyMap())
    private val offlineInterruptedNotice = MutableStateFlow(false)

    private val rawSearchQuery = MutableStateFlow("")
    private val debouncedSearchQuery = rawSearchQuery
        .debounce(200L)
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")
    private val selectedCategory = MutableStateFlow<String?>(null)
    private val favoritesOnly = MutableStateFlow(false)
    private val sortOption = MutableStateFlow(SortOption.NEWEST)

    init {
        loadInitialPage()
        loadProgressSnapshotOnce()
    }

    private val favoritesFlow = flow {
        emitAll(
            userDataRepositoryProvider().observeFavorites(currentUserId)
                .map { list -> list.associateBy(FavoriteRecord::storyId) }
        )
    }
        .flowOn(ioDispatcher)
        .catch { error ->
            if (error is CancellationException) throw error
            logWarning("Favorites listener degraded", error)
            emit(emptyMap())
        }

    private fun loadProgressSnapshotOnce() {
        viewModelScope.launch {
            runCatching {
                withContext(ioDispatcher) {
                    userDataRepositoryProvider().fetchProgressSnapshot(currentUserId)
                }
            }.onSuccess { list ->
                progressMapState.value = list.associateBy(ReadingProgress::storyId)
            }.onFailure { error ->
                if (error is CancellationException) throw error
                logWarning("One-time progress snapshot degraded", error)
            }
        }
    }

    private val filterInputsFlow = combine(
        debouncedSearchQuery,
        selectedCategory,
        favoritesOnly,
        sortOption
    ) { search, category, favOnly, sort ->
        FilterInputs(search, category, favOnly, sort)
    }

    private val statusInputsFlow = combine(
        connectivityChecker.observeConnectivity(),
        offlineInterruptedNotice
    ) { isOnline, offlineNotice ->
        isOnline to offlineNotice
    }

    val liveSearchText: StateFlow<String> = rawSearchQuery

    val uiState: StateFlow<LibraryUiState> = combine(
        catalogState,
        favoritesFlow,
        progressMapState,
        statusInputsFlow,
        filterInputsFlow
    ) { paged, favorites, progressMap, statusPair, filters ->
        val (isOnline, offlineNotice) = statusPair
        when {
            paged.isLoading && paged.recordsById.isEmpty() -> LibraryUiState(
                isLoading = true,
                isOnline = isOnline,
                offlineInterruptedNotice = offlineNotice,
                searchQuery = filters.search,
                selectedCategory = filters.category,
                favoritesOnly = filters.favOnly,
                sortOption = filters.sort
            )

            paged.error != null && paged.recordsById.isEmpty() -> LibraryUiState(
                isLoading = false,
                isOnline = isOnline,
                error = paged.error,
                offlineInterruptedNotice = offlineNotice,
                searchQuery = filters.search,
                selectedCategory = filters.category,
                favoritesOnly = filters.favOnly,
                sortOption = filters.sort
            )

            else -> {
                val allRecords = paged.recordsById.values.toList()
                val validStories = allRecords
                    .filterIsInstance<CatalogRecord.ValidStory>()
                    .map { it.summary }
                val invalidCount = allRecords.count { it is CatalogRecord.InvalidRecord }
                val categories = LibraryCatalogProcessor.deriveCategories(validStories)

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

                LibraryUiState(
                    isLoading = false,
                    isLoadingMore = paged.isLoadingMore,
                    isOnline = isOnline,
                    error = null,
                    loadMoreError = paged.loadMoreError,
                    offlineInterruptedNotice = offlineNotice,
                    searchQuery = filters.search,
                    selectedCategory = effectiveCategory,
                    favoritesOnly = filters.favOnly,
                    sortOption = filters.sort,
                    categories = categories,
                    featuredStory = featured,
                    topRatedStories = topRated,
                    recentlyAddedStories = recentlyAdded,
                    visibleCatalogStories = filtered,
                    totalFilteredCount = filtered.size,
                    totalCatalogCount = items.size,
                    quarantinedInvalidCount = invalidCount,
                    hasMoreServerPages = paged.hasMoreServerPages,
                    hasMoreStories = paged.hasMoreServerPages
                )
            }
        }
    }
        .flowOn(defaultDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = LibraryUiState(isLoading = true)
        )

    private fun loadInitialPage() {
        val epoch = catalogEpoch.incrementAndGet()
        viewModelScope.launch {
            pagingMutex.withLock {
                if (epoch != catalogEpoch.get()) return@withLock
                catalogState.value = PagedCatalogState(isLoading = true)
            }

            val result = withContext(ioDispatcher) {
                storyRepositoryProvider().fetchPublishedCatalogPage(pageSize = pageSize, startAfterCursor = null)
            }

            pagingMutex.withLock {
                if (epoch != catalogEpoch.get()) return@withLock
                result.onSuccess { page ->
                    val map = LinkedHashMap<String, CatalogRecord>()
                    page.records.forEach { rec ->
                        map[rec.storyId] = rec
                    }
                    val hasMore = page.hasMoreServerPages && page.records.isNotEmpty()
                    catalogState.value = PagedCatalogState(
                        isLoading = false,
                        isLoadingMore = false,
                        recordsById = map,
                        nextCursor = page.cursor,
                        hasMoreServerPages = hasMore,
                        error = null,
                        loadMoreError = null
                    )
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    catalogState.value = PagedCatalogState(
                        isLoading = false,
                        error = mapLibraryError(error)
                    )
                }
            }
        }
    }

    fun loadMore() {
        viewModelScope.launch {
            val requestParams = pagingMutex.withLock {
                val cur = catalogState.value
                if (cur.isLoading || cur.isLoadingMore || !cur.hasMoreServerPages) {
                    return@withLock null
                }
                catalogState.value = cur.copy(isLoadingMore = true, loadMoreError = null)
                Triple(catalogEpoch.get(), cur.nextCursor, cur.recordsById.size)
            } ?: return@launch

            val (epoch, cursor, previousSize) = requestParams
            val result = withContext(ioDispatcher) {
                storyRepositoryProvider().fetchPublishedCatalogPage(
                    pageSize = pageSize,
                    startAfterCursor = cursor
                )
            }

            var shouldReloadFromStart = false
            pagingMutex.withLock {
                if (epoch != catalogEpoch.get()) return@withLock
                val cur = catalogState.value
                result.onSuccess { page ->
                    val merged = LinkedHashMap(cur.recordsById)
                    page.records.forEach { rec ->
                        merged[rec.storyId] = rec
                    }
                    val cursorUnchanged = page.cursor != null && page.cursor == cursor
                    val noNewItems = merged.size == previousSize
                    val hasMore = page.hasMoreServerPages &&
                        page.records.isNotEmpty() &&
                        !(cursorUnchanged && noNewItems)

                    catalogState.value = cur.copy(
                        isLoadingMore = false,
                        recordsById = merged,
                        nextCursor = page.cursor ?: cur.nextCursor,
                        hasMoreServerPages = hasMore,
                        loadMoreError = null
                    )
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError != null &&
                        (firestoreError.code == FirebaseFirestoreException.Code.NOT_FOUND ||
                            firestoreError.code == FirebaseFirestoreException.Code.INVALID_ARGUMENT)
                    ) {
                        // Cursor document missing/invalid: safely recover by refreshing from page 1
                        shouldReloadFromStart = true
                    } else {
                        catalogState.value = cur.copy(
                            isLoadingMore = false,
                            loadMoreError = mapLibraryError(error)
                        )
                    }
                }
            }
            if (shouldReloadFromStart) {
                loadInitialPage()
            }
        }
    }

    fun retryLoadMore() {
        loadMore()
    }

    fun retryCatalog() {
        loadInitialPage()
    }

    fun notifyOfflineSessionInterrupted() {
        offlineInterruptedNotice.value = true
    }

    fun dismissOfflineInterruptedNotice() {
        offlineInterruptedNotice.value = false
    }

    fun onSearchQueryChanged(query: String) {
        rawSearchQuery.value = query
    }

    fun onCategorySelected(category: String?) {
        selectedCategory.value = if (selectedCategory.value.equals(category, ignoreCase = true)) {
            null
        } else {
            category
        }
    }

    fun onToggleFavoritesFilter() {
        favoritesOnly.update { !it }
    }

    fun onSortSelected(option: SortOption) {
        sortOption.value = option
    }

    fun resetFilters() {
        rawSearchQuery.value = ""
        selectedCategory.value = null
        favoritesOnly.value = false
        sortOption.value = SortOption.NEWEST
    }

    private fun mapLibraryError(error: Throwable): LibraryError {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        val rootError = firestoreError ?: error
        logWarning("Failed loading catalog page", rootError)
        return if (firestoreError != null &&
            firestoreError.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        ) {
            LibraryError.PermissionDenied
        } else {
            LibraryError.Network(rootError.message ?: "Failed to load online catalog.")
        }
    }

    private fun logWarning(message: String, error: Throwable) {
        runCatching { Log.w(TAG, message, error) }
    }

    companion object {
        private const val TAG = "LibraryViewModel"
        const val PAGE_SIZE = 18
    }
}
