package com.storymotion.app.ui.library

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestoreException
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.remote.StoryCatalogSource
import com.storymotion.app.data.remote.UserDataRepository
import com.storymotion.app.data.remote.UserDataSource
import com.storymotion.app.model.CatalogRecord
import com.storymotion.app.model.FavoriteRecord
import com.storymotion.app.model.ReadingProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

@OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LibraryViewModel(
    private val currentUserId: String,
    private val storyRepositoryProvider: () -> StoryCatalogSource,
    private val userDataRepositoryProvider: () -> UserDataSource,
    private val connectivityChecker: NetworkConnectivityChecker,
    private val pageSize: Int = PAGE_SIZE,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val cleanupNeedsRetryFlow: StateFlow<Boolean> = MutableStateFlow(false)
) : ViewModel() {

    private data class PagedCatalogState(
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        val isLoadingMore: Boolean = false,
        val recordsById: LinkedHashMap<String, CatalogRecord> = linkedMapOf(),
        val nextCursor: Any? = null,
        val hasMoreServerPages: Boolean = false,
        val error: LibraryError? = null,
        val refreshError: LibraryError? = null,
        val loadMoreError: LibraryError? = null
    )

    private data class ProgressSnapshotHolder(
        val itemsByStoryId: Map<String, ReadingProgress> = emptyMap(),
        val isComplete: Boolean = true,
        val hasFailed: Boolean = false
    )

    private data class FavoritesSnapshotHolder(
        val byStoryId: Map<String, FavoriteRecord> = emptyMap(),
        val isCapped: Boolean = false,
        val hasFailed: Boolean = false
    )

    private data class UserMetadataSnapshot(
        val favorites: FavoritesSnapshotHolder,
        val progress: ProgressSnapshotHolder
    )

    private data class FilterInputs(
        val search: String,
        val category: String?,
        val favOnly: Boolean,
        val sort: SortOption
    )

    private val pagingMutex = Mutex()
    private val catalogEpoch = AtomicInteger(0)
    private var initialOrRefreshJob: Job? = null
    private var loadMoreJob: Job? = null
    private var progressJob: Job? = null

    private val catalogState = MutableStateFlow(PagedCatalogState())
    private val progressSnapshotState = MutableStateFlow(ProgressSnapshotHolder())
    private val offlineInterruptedNotice = MutableStateFlow(false)
    private val cleanupPendingNotice = MutableStateFlow(false)
    private val favoritesRetryTrigger = MutableStateFlow(0)

    private val _telemetrySnapshot = MutableStateFlow(LibraryTelemetrySnapshot())
    val telemetrySnapshot: StateFlow<LibraryTelemetrySnapshot> = _telemetrySnapshot.asStateFlow()

    private val rawSearchQuery = MutableStateFlow("")
    private val debouncedSearchQuery = rawSearchQuery
        .debounce(200L)
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")
    private val selectedCategory = MutableStateFlow<String?>(null)
    private val favoritesOnly = MutableStateFlow(false)
    private val sortOption = MutableStateFlow(SortOption.NEWEST)

    init {
        loadCatalogFromStart(preserveExistingOnFailure = false)
        loadProgressSnapshotOnce(forceRefresh = false)
    }

    private val favoritesFlow = favoritesRetryTrigger.flatMapLatest {
        flow {
            emitAll(
                userDataRepositoryProvider().observeFavorites(currentUserId)
                    .map { list ->
                        FavoritesSnapshotHolder(
                            byStoryId = list.associateBy(FavoriteRecord::storyId),
                            isCapped = list.size >= UserDataRepository.MAX_USER_SUBCOLLECTION_DOCS_INT,
                            hasFailed = false
                        )
                    }
            )
        }
            .flowOn(ioDispatcher)
            .catch { error ->
                if (error is CancellationException) throw error
                logWarning("Favorites listener degraded", error)
                emit(FavoritesSnapshotHolder(hasFailed = true))
            }
    }

    private fun loadProgressSnapshotOnce(forceRefresh: Boolean) {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            _telemetrySnapshot.update {
                it.copy(progressSnapshotFetches = it.progressSnapshotFetches + 1)
            }
            val result = withContext(ioDispatcher) {
                userDataRepositoryProvider().fetchProgressSnapshotResult(
                    userId = currentUserId,
                    forceRefresh = forceRefresh
                )
            }
            result.onSuccess { snapshot ->
                progressSnapshotState.value = ProgressSnapshotHolder(
                    itemsByStoryId = snapshot.itemsByStoryId,
                    isComplete = snapshot.isComplete,
                    hasFailed = false
                )
            }.onFailure { error ->
                if (error is CancellationException) throw error
                logWarning("One-time progress snapshot failed", error)
                _telemetrySnapshot.update {
                    it.copy(progressSnapshotFailures = it.progressSnapshotFailures + 1)
                }
                progressSnapshotState.update { prev ->
                    prev.copy(hasFailed = true)
                }
            }
        }
    }

    private val userMetadataFlow = combine(favoritesFlow, progressSnapshotState) { favs, prog ->
        UserMetadataSnapshot(favorites = favs, progress = prog)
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
        offlineInterruptedNotice,
        cleanupNeedsRetryFlow,
        cleanupPendingNotice
    ) { isOnline, offlineNotice, managerNeedsRetry, localPending ->
        Triple(isOnline, offlineNotice, managerNeedsRetry || localPending)
    }

    val liveSearchText: StateFlow<String> = rawSearchQuery

    val uiState: StateFlow<LibraryUiState> = combine(
        catalogState,
        userMetadataFlow,
        statusInputsFlow,
        filterInputsFlow
    ) { paged, userMeta, statusTriple, filters ->
        val (isOnline, offlineNotice, cleanupPending) = statusTriple
        val favorites = userMeta.favorites.byStoryId
        val progressMap = userMeta.progress.itemsByStoryId
        when {
            paged.isLoading && paged.recordsById.isEmpty() -> LibraryUiState(
                isLoading = true,
                isRefreshing = false,
                isOnline = isOnline,
                progressSnapshotFailed = userMeta.progress.hasFailed,
                favoritesLoadFailed = userMeta.favorites.hasFailed,
                offlineInterruptedNotice = offlineNotice,
                cleanupPendingNotice = cleanupPending,
                searchQuery = filters.search,
                selectedCategory = filters.category,
                favoritesOnly = filters.favOnly,
                sortOption = filters.sort
            )

            paged.error != null && paged.recordsById.isEmpty() -> LibraryUiState(
                isLoading = false,
                isRefreshing = false,
                isOnline = isOnline,
                error = paged.error,
                progressSnapshotFailed = userMeta.progress.hasFailed,
                favoritesLoadFailed = userMeta.favorites.hasFailed,
                offlineInterruptedNotice = offlineNotice,
                cleanupPendingNotice = cleanupPending,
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
                    isRefreshing = paged.isRefreshing,
                    isLoadingMore = paged.isLoadingMore,
                    isOnline = isOnline,
                    error = null,
                    refreshError = paged.refreshError,
                    loadMoreError = paged.loadMoreError,
                    progressSnapshotFailed = userMeta.progress.hasFailed,
                    isProgressCapped = !userMeta.progress.isComplete,
                    isFavoritesCapped = userMeta.favorites.isCapped,
                    favoritesLoadFailed = userMeta.favorites.hasFailed,
                    offlineInterruptedNotice = offlineNotice,
                    cleanupPendingNotice = cleanupPending,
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

    private fun loadCatalogFromStart(preserveExistingOnFailure: Boolean) {
        var cancelledCount = 0
        if (initialOrRefreshJob?.isActive == true) {
            initialOrRefreshJob?.cancel()
            cancelledCount++
        }
        if (loadMoreJob?.isActive == true) {
            loadMoreJob?.cancel()
            cancelledCount++
        }

        val epoch = catalogEpoch.incrementAndGet()
        _telemetrySnapshot.update {
            it.copy(
                initialRequests = if (preserveExistingOnFailure) it.initialRequests else it.initialRequests + 1,
                refreshRequests = if (preserveExistingOnFailure) it.refreshRequests + 1 else it.refreshRequests,
                cancelledRequests = it.cancelledRequests + cancelledCount
            )
        }

        initialOrRefreshJob = viewModelScope.launch {
            pagingMutex.withLock {
                if (epoch != catalogEpoch.get()) return@withLock
                val cur = catalogState.value
                catalogState.value = if (preserveExistingOnFailure && cur.recordsById.isNotEmpty()) {
                    cur.copy(
                        isLoading = false,
                        isRefreshing = true,
                        isLoadingMore = false,
                        error = null,
                        refreshError = null,
                        loadMoreError = null
                    )
                } else {
                    PagedCatalogState(isLoading = true)
                }
            }

            val startNs = System.nanoTime()
            val result = withContext(ioDispatcher) {
                storyRepositoryProvider().fetchPublishedCatalogPage(pageSize = pageSize, startAfterCursor = null)
            }
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            _telemetrySnapshot.update { it.copy(lastCatalogLatencyMs = elapsedMs) }

            pagingMutex.withLock {
                if (epoch != catalogEpoch.get()) return@withLock
                val cur = catalogState.value
                result.onSuccess { page ->
                    val map = LinkedHashMap<String, CatalogRecord>()
                    page.records.forEach { rec ->
                        map[rec.storyId] = rec
                    }
                    val hasMore = page.hasMoreServerPages && page.records.isNotEmpty()
                    catalogState.value = PagedCatalogState(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        recordsById = map,
                        nextCursor = page.cursor,
                        hasMoreServerPages = hasMore,
                        error = null,
                        refreshError = null,
                        loadMoreError = null
                    )
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    _telemetrySnapshot.update { it.copy(failedRequests = it.failedRequests + 1) }
                    val mapped = mapLibraryError(error)
                    catalogState.value = if (preserveExistingOnFailure && cur.recordsById.isNotEmpty()) {
                        cur.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            refreshError = mapped
                        )
                    } else {
                        PagedCatalogState(
                            isLoading = false,
                            isRefreshing = false,
                            error = mapped
                        )
                    }
                }
            }
        }
    }

    fun loadMore() {
        if (!connectivityChecker.isOnlineNow()) return
        loadMoreJob = viewModelScope.launch {
            val requestParams = pagingMutex.withLock {
                val cur = catalogState.value
                if (cur.isLoading || cur.isRefreshing || cur.isLoadingMore || !cur.hasMoreServerPages) {
                    if (cur.isLoadingMore) {
                        _telemetrySnapshot.update {
                            it.copy(deduplicatedLoadMoreCalls = it.deduplicatedLoadMoreCalls + 1)
                        }
                    }
                    return@withLock null
                }
                catalogState.value = cur.copy(isLoadingMore = true, loadMoreError = null)
                Triple(catalogEpoch.get(), cur.nextCursor, cur.recordsById.size)
            } ?: return@launch

            _telemetrySnapshot.update { it.copy(loadMoreRequests = it.loadMoreRequests + 1) }
            val (epoch, cursor, previousSize) = requestParams
            val startNs = System.nanoTime()
            val result = withContext(ioDispatcher) {
                storyRepositoryProvider().fetchPublishedCatalogPage(
                    pageSize = pageSize,
                    startAfterCursor = cursor
                )
            }
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            _telemetrySnapshot.update { it.copy(lastCatalogLatencyMs = elapsedMs) }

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
                    _telemetrySnapshot.update { it.copy(failedRequests = it.failedRequests + 1) }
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
                loadCatalogFromStart(preserveExistingOnFailure = false)
            }
        }
    }

    fun retryLoadMore() {
        loadMore()
    }

    fun retryCatalog() {
        if (!connectivityChecker.isOnlineNow()) return
        loadCatalogFromStart(preserveExistingOnFailure = false)
        loadProgressSnapshotOnce(forceRefresh = true)
        if (uiState.value.favoritesLoadFailed) {
            favoritesRetryTrigger.update { it + 1 }
        }
    }

    fun refreshCatalog() {
        if (!connectivityChecker.isOnlineNow()) return
        loadCatalogFromStart(preserveExistingOnFailure = true)
        loadProgressSnapshotOnce(forceRefresh = true)
        favoritesRetryTrigger.update { it + 1 }
    }

    fun retryProgressSnapshot() {
        if (!connectivityChecker.isOnlineNow()) return
        loadProgressSnapshotOnce(forceRefresh = true)
    }

    fun notifyOfflineSessionInterrupted() {
        offlineInterruptedNotice.value = true
    }

    fun dismissOfflineInterruptedNotice() {
        offlineInterruptedNotice.value = false
    }

    fun notifyCleanupPending() {
        cleanupPendingNotice.value = true
    }

    fun clearLocalCleanupPendingNotice() {
        cleanupPendingNotice.value = false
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
