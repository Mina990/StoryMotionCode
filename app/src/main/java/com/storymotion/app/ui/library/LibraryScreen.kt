package com.storymotion.app.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storymotion.app.R
import com.storymotion.app.ui.theme.CardSurface
import com.storymotion.app.ui.theme.ElevatedSurface
import com.storymotion.app.ui.theme.MidnightBottom
import com.storymotion.app.ui.theme.MidnightTop
import com.storymotion.app.ui.theme.RoyalGold
import com.storymotion.app.ui.theme.SubtleBorder

@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    listState: LazyListState,
    onStoryClick: (String) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val liveSearchText by viewModel.liveSearchText.collectAsStateWithLifecycle()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MidnightBottom,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(MidnightTop, MidnightBottom)))
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            val columnCount = when {
                maxWidth >= 840.dp -> 4
                maxWidth >= 560.dp -> 3
                else -> 2
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxSize()
                    .testTag("library_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                item(key = "library_top_bar") {
                    LibraryTopBar(
                        favoritesOnly = uiState.favoritesOnly,
                        isRefreshing = uiState.isRefreshing,
                        isOnline = uiState.isOnline,
                        onRefresh = viewModel::refreshCatalog,
                        onToggleFavorites = viewModel::onToggleFavoritesFilter,
                        onOpenSettings = onOpenSettings
                    )
                }

                if (!uiState.isOnline) {
                    item(key = "offline_banner") {
                        OfflineNoticeCard()
                    }
                }

                if (uiState.offlineInterruptedNotice) {
                    item(key = "offline_interrupted_notice") {
                        SessionOfflineInterruptedCard(
                            onDismiss = viewModel::dismissOfflineInterruptedNotice
                        )
                    }
                }

                if (uiState.cleanupPendingNotice) {
                    item(key = "cleanup_pending_notice") {
                        CleanupPendingRetryCard(
                            onOpenSettings = onOpenSettings
                        )
                    }
                }

                if (uiState.refreshError != null) {
                    item(key = "refresh_error_banner") {
                        NonBlockingWarningRetryCard(
                            message = stringResource(R.string.library_refresh_error),
                            cardTestTag = "library_refresh_error_banner",
                            retryButtonTestTag = "library_retry_refresh_button",
                            onRetry = viewModel::refreshCatalog
                        )
                    }
                }

                if (uiState.progressSnapshotFailed) {
                    item(key = "progress_error_banner") {
                        NonBlockingWarningRetryCard(
                            message = stringResource(R.string.library_progress_error),
                            cardTestTag = "library_progress_error_banner",
                            retryButtonTestTag = "library_retry_progress_button",
                            onRetry = viewModel::retryProgressSnapshot
                        )
                    }
                }

                if (uiState.favoritesLoadFailed) {
                    item(key = "favorites_error_banner") {
                        NonBlockingWarningRetryCard(
                            message = stringResource(R.string.library_favorites_error),
                            cardTestTag = "library_favorites_error_banner",
                            retryButtonTestTag = "library_retry_favorites_button",
                            onRetry = viewModel::refreshCatalog
                        )
                    }
                }

                item(key = "search_and_sort") {
                    SearchAndSortRow(
                        query = liveSearchText,
                        sortOption = uiState.sortOption,
                        onQueryChanged = viewModel::onSearchQueryChanged,
                        onSortSelected = viewModel::onSortSelected
                    )
                }

                if (uiState.categories.isNotEmpty()) {
                    item(key = "category_chips") {
                        CategoryChipsRow(
                            categories = uiState.categories,
                            selectedCategory = uiState.selectedCategory,
                            onSelectCategory = viewModel::onCategorySelected
                        )
                    }
                }

                if (uiState.quarantinedInvalidCount > 0) {
                    item(key = "quarantined_notice") {
                        Text(
                            text = pluralStringResource(
                                R.plurals.library_quarantined_notice,
                                uiState.quarantinedInvalidCount,
                                uiState.quarantinedInvalidCount
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("quarantined_notice")
                        )
                    }
                }

                if (uiState.isProgressCapped || uiState.isFavoritesCapped) {
                    item(key = "user_data_capped_notice") {
                        Text(
                            text = stringResource(R.string.library_user_data_capped_notice),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("library_user_data_capped_notice")
                        )
                    }
                }

                if (!uiState.isLoading && uiState.error == null && uiState.hasMoreServerPages && uiState.totalCatalogCount > 0) {
                    item(key = "loaded_scope_notice") {
                        Text(
                            text = pluralStringResource(
                                R.plurals.library_loaded_scope_notice,
                                uiState.totalCatalogCount,
                                uiState.totalCatalogCount
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("library_loaded_scope_notice")
                        )
                    }
                }

                when {
                    uiState.isLoading -> {
                        item(key = "loading_state") {
                            LoadingCatalogCard()
                        }
                    }

                    uiState.error != null -> {
                        item(key = "error_state") {
                            ErrorCatalogCard(
                                error = uiState.error!!,
                                onRetry = viewModel::retryCatalog
                            )
                        }
                    }

                    uiState.totalCatalogCount == 0 -> {
                        item(key = "empty_catalog") {
                            EmptyCatalogCard()
                        }
                    }

                    else -> {
                        if (!uiState.isFilteringActive) {
                            uiState.featuredStory?.let { featured ->
                                item(key = "featured_hero_${featured.summary.id}") {
                                    FeaturedStoryHeroCard(
                                        item = featured,
                                        onClick = { onStoryClick(featured.summary.id) }
                                    )
                                }
                            }

                            if (uiState.topRatedStories.isNotEmpty()) {
                                item(key = "section_top_rated_header") {
                                    SectionHeader(
                                        title = stringResource(
                                            if (uiState.hasMoreServerPages) {
                                                R.string.library_section_top_rated_loaded
                                            } else {
                                                R.string.library_section_top_rated
                                            }
                                        )
                                    )
                                }
                                item(key = "section_top_rated_shelf") {
                                    HorizontalDiscoveryShelf(
                                        stories = uiState.topRatedStories,
                                        testTagPrefix = "top_rated_card",
                                        onStoryClick = onStoryClick
                                    )
                                }
                            }

                            if (uiState.recentlyAddedStories.isNotEmpty()) {
                                item(key = "section_recent_header") {
                                    SectionHeader(
                                        title = stringResource(
                                            if (uiState.hasMoreServerPages) {
                                                R.string.library_section_recently_added_loaded
                                            } else {
                                                R.string.library_section_recently_added
                                            }
                                        )
                                    )
                                }
                                item(key = "section_recent_shelf") {
                                    HorizontalDiscoveryShelf(
                                        stories = uiState.recentlyAddedStories,
                                        testTagPrefix = "recent_card",
                                        onStoryClick = onStoryClick
                                    )
                                }
                            }
                        }

                        item(key = "section_catalog_header") {
                            val headerTitle = when {
                                uiState.isFilteringActive && uiState.hasMoreServerPages ->
                                    stringResource(R.string.library_section_filtered_results_loaded, uiState.totalFilteredCount)
                                uiState.isFilteringActive ->
                                    "${stringResource(R.string.library_section_filtered_results)} (${uiState.totalFilteredCount})"
                                uiState.hasMoreServerPages ->
                                    stringResource(R.string.library_section_loaded_stories_more, uiState.totalCatalogCount)
                                else ->
                                    "${stringResource(R.string.library_section_all_stories)} (${uiState.totalCatalogCount})"
                            }
                            SectionHeader(title = headerTitle)
                        }

                        if (uiState.visibleCatalogStories.isEmpty()) {
                            item(key = "filtered_empty_state") {
                                FilteredEmptyCard(
                                    loadedCount = uiState.totalCatalogCount,
                                    hasMoreServerPages = uiState.hasMoreServerPages,
                                    onReset = viewModel::resetFilters,
                                    onLoadMore = viewModel::loadMore
                                )
                            }
                        } else {
                            val chunked = uiState.visibleCatalogStories.chunked(columnCount)
                            items(
                                items = chunked,
                                key = { row -> "grid_row_${row.joinToString("_") { it.summary.id }}" }
                            ) { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    rowItems.forEach { storyItem ->
                                        StoryGridCard(
                                            item = storyItem,
                                            onClick = { onStoryClick(storyItem.summary.id) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(columnCount - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                if (!uiState.isLoading && uiState.error == null) {
                    if (uiState.isLoadingMore) {
                        item(key = "load_more_loading") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp)
                                    .testTag("library_loading_more_indicator"),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    color = RoyalGold,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.library_loading_more),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else if (uiState.loadMoreError != null) {
                        item(key = "load_more_error") {
                            LoadMoreErrorCard(onRetry = viewModel::retryLoadMore)
                        }
                    } else if (uiState.hasMoreServerPages) {
                        item(key = "load_more_button") {
                            OutlinedButton(
                                onClick = viewModel::loadMore,
                                enabled = uiState.isOnline,
                                border = BorderStroke(1.dp, SubtleBorder),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("load_more_stories_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.library_load_more),
                                    color = RoyalGold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryTopBar(
    favoritesOnly: Boolean,
    isRefreshing: Boolean,
    isOnline: Boolean,
    onRefresh: () -> Unit,
    onToggleFavorites: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(id = R.drawable.storymotion_emblem),
            contentDescription = stringResource(R.string.cd_brand_emblem),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.library_title),
                style = MaterialTheme.typography.headlineMedium,
                color = RoyalGold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.library_subtitle),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(
            onClick = onRefresh,
            enabled = isOnline && !isRefreshing,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(ElevatedSurface)
                .testTag("library_refresh_button")
        ) {
            if (isRefreshing) {
                CircularProgressIndicator(
                    color = RoyalGold,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = stringResource(R.string.library_refresh_cd),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        IconButton(
            onClick = onToggleFavorites,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (favoritesOnly) RoyalGold.copy(alpha = 0.2f) else ElevatedSurface)
                .testTag("favorites_filter_button")
        ) {
            Icon(
                imageVector = if (favoritesOnly) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = stringResource(R.string.library_filter_favorites),
                tint = if (favoritesOnly) RoyalGold else MaterialTheme.colorScheme.onSurface
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        IconButton(
            onClick = onOpenSettings,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(ElevatedSurface)
                .testTag("open_settings_button")
        ) {
            Icon(
                imageVector = Icons.Default.Settings,
                contentDescription = stringResource(R.string.cd_open_settings),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun NonBlockingWarningRetryCard(
    message: String,
    cardTestTag: String,
    retryButtonTestTag: String,
    onRetry: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(cardTestTag)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onRetry,
                modifier = Modifier.testTag(retryButtonTestTag)
            ) {
                Text(stringResource(R.string.retry), color = RoyalGold)
            }
        }
    }
}

@Composable
private fun OfflineNoticeCard() {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_offline_banner")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.library_offline_banner),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun SessionOfflineInterruptedCard(onDismiss: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_session_offline_notice")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.library_session_offline_interrupted),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dismiss_offline_session_notice_button")
            ) {
                Text(stringResource(R.string.close))
            }
        }
    }
}

@Composable
private fun CleanupPendingRetryCard(onOpenSettings: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_cleanup_pending_banner")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.library_cleanup_pending),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("library_cleanup_pending_settings_button")
            ) {
                Text(stringResource(R.string.library_open_settings_action), color = RoyalGold)
            }
        }
    }
}

@Composable
private fun LoadMoreErrorCard(onRetry: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_load_more_error")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.library_load_more_error),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onRetry,
                modifier = Modifier.testTag("library_retry_load_more_button")
            ) {
                Text(stringResource(R.string.retry), color = RoyalGold)
            }
        }
    }
}

@Composable
private fun SearchAndSortRow(
    query: String,
    sortOption: SortOption,
    onQueryChanged: (String) -> Unit,
    onSortSelected: (SortOption) -> Unit
) {
    var sortExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChanged,
            singleLine = true,
            placeholder = {
                Text(
                    text = stringResource(R.string.library_search_hint),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = {
                Icon(Icons.Default.Search, contentDescription = null, tint = RoyalGold)
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { onQueryChanged("") },
                        modifier = Modifier.testTag("clear_search_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = stringResource(R.string.library_clear_search)
                        )
                    }
                }
            },
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = RoyalGold,
                unfocusedBorderColor = SubtleBorder,
                focusedContainerColor = CardSurface,
                unfocusedContainerColor = CardSurface
            ),
            modifier = Modifier
                .weight(1f)
                .testTag("library_search_input")
        )

        Box {
            OutlinedButton(
                onClick = { sortExpanded = true },
                border = BorderStroke(1.dp, SubtleBorder),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .height(54.dp)
                    .testTag("library_sort_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Sort,
                    contentDescription = null,
                    tint = RoyalGold
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = sortLabel(sortOption),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
            }

            DropdownMenu(
                expanded = sortExpanded,
                onDismissRequest = { sortExpanded = false }
            ) {
                SortOption.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(sortLabel(option)) },
                        onClick = {
                            onSortSelected(option)
                            sortExpanded = false
                        },
                        modifier = Modifier.testTag("sort_option_${option.name.lowercase()}")
                    )
                }
            }
        }
    }
}

@Composable
private fun sortLabel(option: SortOption): String = when (option) {
    SortOption.NEWEST -> stringResource(R.string.sort_newest)
    SortOption.OLDEST -> stringResource(R.string.sort_oldest)
    SortOption.HIGHEST_RATED -> stringResource(R.string.sort_highest_rated)
    SortOption.PAGE_COUNT -> stringResource(R.string.sort_page_count)
    SortOption.TITLE -> stringResource(R.string.sort_title)
}

@Composable
private fun CategoryChipsRow(
    categories: List<String>,
    selectedCategory: String?,
    onSelectCategory: (String?) -> Unit
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        item(key = "cat_all") {
            FilterChip(
                selected = selectedCategory == null,
                onClick = { onSelectCategory(null) },
                label = { Text(stringResource(R.string.library_filter_all)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = RoyalGold,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.testTag("category_chip_all")
            )
        }
        items(categories, key = { "cat_${it.lowercase()}" }) { category ->
            FilterChip(
                selected = selectedCategory.equals(category, ignoreCase = true),
                onClick = { onSelectCategory(category) },
                label = { Text(category) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = RoyalGold,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.testTag("category_chip_${category.lowercase()}")
            )
        }
    }
}

@Composable
private fun HorizontalDiscoveryShelf(
    stories: List<LibraryStoryItem>,
    testTagPrefix: String,
    onStoryClick: (String) -> Unit
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        items(stories, key = { "${testTagPrefix}_${it.summary.id}" }) { item ->
            StoryGridCard(
                item = item,
                onClick = { onStoryClick(item.summary.id) },
                testTagPrefix = testTagPrefix,
                modifier = Modifier.width(156.dp)
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun LoadingCatalogCard() {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, SubtleBorder),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_loading_card")
    ) {
        Row(
            modifier = Modifier.padding(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(
                color = RoyalGold,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = stringResource(R.string.library_loading_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ErrorCatalogCard(
    error: LibraryError,
    onRetry: () -> Unit
) {
    val message = when (error) {
        LibraryError.PermissionDenied -> stringResource(R.string.library_permission_error)
        is LibraryError.Network -> error.message.ifBlank { stringResource(R.string.library_network_error) }
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_error_card")
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RoyalGold,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("library_retry_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.retry))
            }
        }
    }
}

@Composable
private fun EmptyCatalogCard() {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, SubtleBorder),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_empty_card")
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = null,
                tint = RoyalGold,
                modifier = Modifier.size(36.dp)
            )
            Text(
                text = stringResource(R.string.library_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.catalog_empty_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun FilteredEmptyCard(
    loadedCount: Int,
    hasMoreServerPages: Boolean,
    onReset: () -> Unit,
    onLoadMore: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, SubtleBorder),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_filtered_empty_card")
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.library_filtered_empty_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (hasMoreServerPages) {
                    pluralStringResource(
                        R.plurals.library_filtered_empty_loaded_body,
                        loadedCount,
                        loadedCount
                    )
                } else {
                    stringResource(R.string.library_filtered_empty_body)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onReset,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RoyalGold,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("reset_filters_button")
                ) {
                    Text(stringResource(R.string.library_reset_filters))
                }
                if (hasMoreServerPages) {
                    OutlinedButton(
                        onClick = onLoadMore,
                        border = BorderStroke(1.dp, SubtleBorder),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("filtered_empty_load_more_button")
                    ) {
                        Text(
                            text = stringResource(R.string.library_load_more),
                            color = RoyalGold
                        )
                    }
                }
            }
        }
    }
}
