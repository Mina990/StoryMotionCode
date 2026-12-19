package com.storymotion.app.ui.library

import com.storymotion.app.model.ReadingProgress
import com.storymotion.app.model.StorySummary

enum class SortOption {
    NEWEST,
    OLDEST,
    HIGHEST_RATED,
    PAGE_COUNT,
    TITLE
}

sealed interface LibraryError {
    data object PermissionDenied : LibraryError
    data class Network(val message: String) : LibraryError
}

data class LibraryStoryItem(
    val summary: StorySummary,
    val isFavorite: Boolean,
    val progress: ReadingProgress?
)

data class LibraryTelemetrySnapshot(
    val initialRequests: Int = 0,
    val refreshRequests: Int = 0,
    val loadMoreRequests: Int = 0,
    val deduplicatedLoadMoreCalls: Int = 0,
    val cancelledRequests: Int = 0,
    val failedRequests: Int = 0,
    val lastCatalogLatencyMs: Long = 0L,
    val progressSnapshotFetches: Int = 0,
    val progressSnapshotFailures: Int = 0
)

data class LibraryUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isOnline: Boolean = true,
    val error: LibraryError? = null,
    val refreshError: LibraryError? = null,
    val loadMoreError: LibraryError? = null,
    val progressSnapshotFailed: Boolean = false,
    val isProgressCapped: Boolean = false,
    val isFavoritesCapped: Boolean = false,
    val favoritesLoadFailed: Boolean = false,
    val offlineInterruptedNotice: Boolean = false,
    val cleanupPendingNotice: Boolean = false,
    val searchQuery: String = "",
    val selectedCategory: String? = null,
    val favoritesOnly: Boolean = false,
    val sortOption: SortOption = SortOption.NEWEST,
    val categories: List<String> = emptyList(),
    val featuredStory: LibraryStoryItem? = null,
    val topRatedStories: List<LibraryStoryItem> = emptyList(),
    val recentlyAddedStories: List<LibraryStoryItem> = emptyList(),
    val visibleCatalogStories: List<LibraryStoryItem> = emptyList(),
    val totalFilteredCount: Int = 0,
    val totalCatalogCount: Int = 0,
    val quarantinedInvalidCount: Int = 0,
    val hasMoreServerPages: Boolean = false,
    val hasMoreStories: Boolean = false
) {
    val isFilteringActive: Boolean
        get() = searchQuery.isNotBlank() || selectedCategory != null || favoritesOnly || sortOption != SortOption.NEWEST
}

/**
 * Pure deterministic processor for loaded published catalog pages.
 *
 * Discovery shelves ([recentlyAddedStories], [topRatedStories]) and local sorting/filtering
 * operate honestly over the currently loaded cursor slice (which is ordered deterministically
 * on Firestore by FieldPath.documentId() without requiring custom composite indexes).
 */
object LibraryCatalogProcessor {
    private const val DISCOVERY_LIMIT = 10

    fun deriveCategories(stories: List<StorySummary>): List<String> {
        val seen = LinkedHashMap<String, String>()
        stories.forEach { story ->
            val trimmed = story.category.trim()
            if (trimmed.isNotEmpty()) {
                val key = trimmed.lowercase()
                seen.putIfAbsent(key, trimmed)
            }
        }
        return seen.values.sortedBy { it.lowercase() }
    }

    fun topRatedStories(
        items: List<LibraryStoryItem>,
        limit: Int = DISCOVERY_LIMIT
    ): List<LibraryStoryItem> =
        items.asSequence()
            .filter { it.summary.ratingCount > 0L }
            .sortedWith(
                compareByDescending<LibraryStoryItem> { it.summary.averageRating }
                    .thenByDescending { it.summary.ratingCount }
                    .thenByDescending { timestampMillisOrMin(it.summary.updatedAt) }
                    .thenBy { it.summary.id }
            )
            .take(limit)
            .toList()

    fun recentlyAddedStories(
        items: List<LibraryStoryItem>,
        limit: Int = DISCOVERY_LIMIT
    ): List<LibraryStoryItem> =
        items.asSequence()
            .sortedWith(
                compareByDescending<LibraryStoryItem> { timestampMillisOrMin(it.summary.createdAt) }
                    .thenByDescending { timestampMillisOrMin(it.summary.updatedAt) }
                    .thenBy { it.summary.id }
            )
            .take(limit)
            .toList()

    fun filterAndSort(
        items: List<LibraryStoryItem>,
        query: String,
        selectedCategory: String?,
        favoritesOnly: Boolean,
        sortOption: SortOption
    ): List<LibraryStoryItem> {
        val trimmedQuery = query.trim().lowercase()
        val normalizedCat = selectedCategory?.trim()?.lowercase()

        val filtered = items.asSequence().filter { item ->
            val matchesFav = !favoritesOnly || item.isFavorite
            val matchesCat = normalizedCat == null ||
                item.summary.category.trim().lowercase() == normalizedCat
            val matchesQuery = trimmedQuery.isEmpty() ||
                item.summary.title.lowercase().contains(trimmedQuery) ||
                item.summary.category.lowercase().contains(trimmedQuery) ||
                (!item.summary.author.isNullOrBlank() && item.summary.author.lowercase().contains(trimmedQuery))
            matchesFav && matchesCat && matchesQuery
        }

        val comparator: Comparator<LibraryStoryItem> = when (sortOption) {
            SortOption.NEWEST ->
                compareByDescending<LibraryStoryItem> { timestampMillisOrMin(it.summary.createdAt) }
                    .thenByDescending { timestampMillisOrMin(it.summary.updatedAt) }
                    .thenBy { it.summary.id }
            SortOption.OLDEST ->
                compareBy<LibraryStoryItem> { timestampMillisOrMax(it.summary.createdAt) }
                    .thenBy { timestampMillisOrMax(it.summary.updatedAt) }
                    .thenBy { it.summary.id }
            SortOption.HIGHEST_RATED ->
                compareByDescending<LibraryStoryItem> { if (it.summary.ratingCount > 0L) 1 else 0 }
                    .thenByDescending { if (it.summary.ratingCount > 0L) it.summary.averageRating else -1.0 }
                    .thenByDescending { it.summary.ratingCount }
                    .thenBy { it.summary.id }
            SortOption.PAGE_COUNT ->
                compareByDescending<LibraryStoryItem> { it.summary.pageCount }
                    .thenBy { it.summary.title.lowercase() }
                    .thenBy { it.summary.id }
            SortOption.TITLE ->
                compareBy<LibraryStoryItem> { it.summary.title.lowercase() }
                    .thenBy { it.summary.id }
        }

        return filtered.sortedWith(comparator).toList()
    }

    private fun timestampMillisOrMin(ts: com.google.firebase.Timestamp?): Long =
        ts?.toDate()?.time ?: Long.MIN_VALUE

    private fun timestampMillisOrMax(ts: com.google.firebase.Timestamp?): Long =
        ts?.toDate()?.time ?: Long.MAX_VALUE
}
