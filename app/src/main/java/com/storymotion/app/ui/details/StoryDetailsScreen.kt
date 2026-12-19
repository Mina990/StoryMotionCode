package com.storymotion.app.ui.details

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.storymotion.app.R
import com.storymotion.app.data.session.PreparationStep
import com.storymotion.app.data.session.SessionPreparationError
import com.storymotion.app.data.session.SessionPreparationState
import com.storymotion.app.ui.library.StoryCoverArt
import com.storymotion.app.ui.theme.CardSurface
import com.storymotion.app.ui.theme.ElevatedSurface
import com.storymotion.app.ui.theme.MidnightBottom
import com.storymotion.app.ui.theme.MidnightTop
import com.storymotion.app.ui.theme.RoyalGold
import com.storymotion.app.ui.theme.SubtleBorder
import com.storymotion.app.ui.theme.SuccessGreen

@Composable
fun StoryDetailsScreen(
    viewModel: StoryDetailsViewModel,
    onBack: () -> Unit,
    onEnterReaderGate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val handleBack = {
        viewModel.cancelOngoingPreparationOnExit()
        onBack()
    }

    BackHandler(onBack = handleBack)

    // Enter Reader Gate strictly on explicit one-shot launch events from Start Reading
    LaunchedEffect(viewModel) {
        viewModel.enterReaderGateEvents.collect { sessionId ->
            onEnterReaderGate(sessionId)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MidnightBottom,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(MidnightTop, MidnightBottom)))
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    IconButton(
                        onClick = handleBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("details_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back_to_library),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.details_screen_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                if (!uiState.isOnline) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("details_offline_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.details_offline_error),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                when (val state = uiState.loadState) {
                    StoryDetailsLoadState.Loading -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CardSurface),
                            border = BorderStroke(1.dp, SubtleBorder),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("details_loading_card")
                        ) {
                            Row(
                                modifier = Modifier.padding(24.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(color = RoyalGold, modifier = Modifier.size(24.dp))
                                Spacer(modifier = Modifier.width(14.dp))
                                Text(
                                    text = stringResource(R.string.library_loading_message),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }

                    is StoryDetailsLoadState.Unavailable -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CardSurface),
                            border = BorderStroke(1.dp, SubtleBorder),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("details_unavailable_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.details_not_found),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = state.reason,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedButton(
                                    onClick = handleBack,
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text(stringResource(R.string.cd_back_to_library))
                                }
                            }
                        }
                    }

                    is StoryDetailsLoadState.Error -> {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CardSurface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("details_error_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = state.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Button(
                                    onClick = viewModel::retryLoad,
                                    colors = ButtonDefaults.buttonColors(containerColor = RoyalGold),
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.retry))
                                }
                            }
                        }
                    }

                    is StoryDetailsLoadState.Available -> {
                        val story = state.summary
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            StoryCoverArt(
                                coverUrl = story.coverUrl,
                                title = story.title,
                                modifier = Modifier.width(136.dp)
                            )

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = story.title,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.testTag("details_story_title")
                                )

                                if (!story.author.isNullOrBlank()) {
                                    Text(
                                        text = story.author,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("details_story_author")
                                    )
                                }

                                Surface(
                                    color = ElevatedSurface,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = story.category,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = RoyalGold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }

                                if (story.ratingCount > 0L) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = Icons.Default.Star,
                                            contentDescription = null,
                                            tint = RoyalGold,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "${stringResource(R.string.rating_format, story.averageRating)} ${stringResource(R.string.rating_count_format, story.ratingCount)}",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = RoyalGold,
                                            modifier = Modifier.testTag("details_rating_text")
                                        )
                                    }
                                } else {
                                    Text(
                                        text = stringResource(R.string.rating_unrated),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("details_unrated_text")
                                    )
                                }
                            }
                        }

                        // Metadata grid card (strictly real Firestore fields)
                        Card(
                            colors = CardDefaults.cardColors(containerColor = CardSurface),
                            border = BorderStroke(1.dp, SubtleBorder),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                MetadataRow(
                                    label = stringResource(R.string.details_meta_language),
                                    value = story.language.uppercase()
                                )
                                MetadataRow(
                                    label = stringResource(R.string.details_meta_pages),
                                    value = pluralStringResource(
                                        R.plurals.pages_count_format,
                                        story.pageCount.toInt(),
                                        story.pageCount.toInt()
                                    )
                                )
                                MetadataRow(
                                    label = stringResource(R.string.details_meta_duration),
                                    value = formatDuration(story.durationMs)
                                )
                                MetadataRow(
                                    label = stringResource(R.string.details_meta_version),
                                    value = stringResource(R.string.version_format, story.version)
                                )
                                when (val pState = state.progressState) {
                                    StoryDetailsProgressState.Loading -> {
                                        MetadataRow(
                                            label = stringResource(R.string.details_progress_title),
                                            value = stringResource(R.string.details_progress_loading)
                                        )
                                    }
                                    StoryDetailsProgressState.NotStarted -> {
                                        MetadataRow(
                                            label = stringResource(R.string.details_progress_title),
                                            value = stringResource(R.string.details_progress_not_started)
                                        )
                                    }
                                    is StoryDetailsProgressState.Loaded -> {
                                        val progressText = if (pState.progress.completed) {
                                            stringResource(R.string.story_completed_badge)
                                        } else {
                                            stringResource(
                                                R.string.story_in_progress_badge,
                                                pState.progress.currentPage,
                                                story.pageCount
                                            )
                                        }
                                        MetadataRow(
                                            label = stringResource(R.string.details_progress_title),
                                            value = progressText
                                        )
                                    }
                                    is StoryDetailsProgressState.Error -> {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = stringResource(R.string.details_progress_title),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = stringResource(R.string.details_progress_error),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.testTag("details_progress_error")
                                                )
                                            }
                                            TextButton(
                                                onClick = viewModel::retryProgress,
                                                modifier = Modifier.testTag("details_progress_retry_button")
                                            ) {
                                                Text(stringResource(R.string.retry), color = RoyalGold)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        uiState.favoriteErrorMessage?.let { favErr ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = favErr,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = viewModel::dismissFavoriteError) {
                                        Text(stringResource(R.string.close))
                                    }
                                }
                            }
                        }

                        // Favorite toggle
                        OutlinedButton(
                            onClick = viewModel::toggleFavorite,
                            enabled = uiState.isOnline && !uiState.isFavoriteUpdating,
                            border = BorderStroke(1.dp, if (state.isFavorite) RoyalGold else SubtleBorder),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("details_favorite_button")
                        ) {
                            Icon(
                                imageVector = if (state.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = null,
                                tint = RoyalGold
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    if (state.isFavorite) R.string.details_remove_favorite else R.string.details_add_favorite
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        // Single Start Reading CTA (no split Resume / Start from Beginning buttons before Phase 6)
                        val isPreparing = uiState.preparationState is SessionPreparationState.Created ||
                            uiState.preparationState is SessionPreparationState.Validating ||
                            uiState.preparationState is SessionPreparationState.Downloading ||
                            uiState.preparationState is SessionPreparationState.Verifying

                        Button(
                            onClick = viewModel::startReading,
                            enabled = !isPreparing,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RoyalGold,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("start_reading_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.details_start_reading),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        if (uiState.offlineActionBlocked && uiState.preparationState == SessionPreparationState.Idle) {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
                                ),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("details_offline_action_blocked_banner")
                            ) {
                                Text(
                                    text = stringResource(R.string.prep_error_offline),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }

                        PreparationStatusCard(
                            state = uiState.preparationState,
                            onCancel = viewModel::cancelPreparation,
                            onRetry = viewModel::retryPreparation
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreparationStatusCard(
    state: SessionPreparationState,
    onCancel: () -> Unit,
    onRetry: () -> Unit
) {
    val context = LocalContext.current
    when (state) {
        SessionPreparationState.Idle,
        is SessionPreparationState.Closed -> Unit

        is SessionPreparationState.Created -> {
            PreparationProgressContainer(
                statusText = stringResource(R.string.prep_checking_storage),
                progressFraction = null,
                bytesText = null,
                onCancel = onCancel
            )
        }

        is SessionPreparationState.Validating -> {
            val stepText = when (state.step) {
                PreparationStep.CHECKING_CONNECTIVITY -> stringResource(R.string.prep_checking_connectivity)
                PreparationStep.VALIDATING_CATALOG -> stringResource(R.string.prep_validating_catalog)
                PreparationStep.FETCHING_MANIFEST -> stringResource(R.string.prep_fetching_manifest)
                PreparationStep.CHECKING_STORAGE -> stringResource(R.string.prep_checking_storage)
            }
            PreparationProgressContainer(
                statusText = stepText,
                progressFraction = null,
                bytesText = null,
                onCancel = onCancel
            )
        }

        is SessionPreparationState.Downloading -> {
            val downloadedLabel = Formatter.formatShortFileSize(context, state.bytesDownloaded)
            val (bytesText, fraction) = if (state.hasCompleteExpectedSize) {
                val total = state.totalExpectedBytes!!
                val totalLabel = Formatter.formatShortFileSize(context, total)
                val pct = (state.bytesDownloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                "$downloadedLabel / $totalLabel" to pct
            } else {
                // Honest accounting for partial/legacy manifests: never clamp or show partial sum as total
                pluralStringResource(
                    R.plurals.prep_downloaded_partial_sizes,
                    state.totalAssets,
                    downloadedLabel,
                    state.sizedAssetCount,
                    state.totalAssets
                ) to null
            }
            PreparationProgressContainer(
                statusText = pluralStringResource(
                    R.plurals.prep_downloading_assets,
                    state.totalAssets,
                    state.completedAssets,
                    state.totalAssets
                ),
                progressFraction = fraction,
                bytesText = bytesText,
                onCancel = onCancel
            )
        }

        is SessionPreparationState.Verifying -> {
            PreparationProgressContainer(
                statusText = stringResource(R.string.prep_verifying_integrity),
                progressFraction = 1f,
                bytesText = null,
                onCancel = onCancel
            )
        }

        is SessionPreparationState.Ready,
        is SessionPreparationState.Active -> {
            Card(
                colors = CardDefaults.cardColors(containerColor = SuccessGreen.copy(alpha = 0.14f)),
                border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.5f)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("prep_ready_banner")
            ) {
                Text(
                    text = stringResource(R.string.prep_ready_entering),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SuccessGreen,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        is SessionPreparationState.Closing -> Unit

        is SessionPreparationState.Cancelled -> {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardSurface),
                border = BorderStroke(1.dp, SubtleBorder),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("prep_cancelled_banner")
            ) {
                Text(
                    text = stringResource(R.string.prep_cancelled_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        is SessionPreparationState.ConnectivityLost -> {
            PreparationErrorBanner(
                message = stringResource(R.string.prep_error_offline),
                onRetry = onRetry
            )
        }

        is SessionPreparationState.Error -> {
            val message = when (val err = state.error) {
                SessionPreparationError.Offline -> stringResource(R.string.prep_error_offline)
                SessionPreparationError.Unauthenticated -> stringResource(R.string.prep_error_unauthenticated)
                is SessionPreparationError.StoryNotPublishedOrInvalid ->
                    stringResource(R.string.prep_error_story_invalid, err.reason)
                is SessionPreparationError.InvalidManifestUrl ->
                    stringResource(R.string.details_invalid_manifest_url)
                is SessionPreparationError.UnsupportedSchema ->
                    stringResource(R.string.prep_error_unsupported_schema, err.schemaVersion)
                is SessionPreparationError.ManifestValidationFailed ->
                    stringResource(R.string.prep_error_manifest_invalid, err.details.firstOrNull().orEmpty())
                is SessionPreparationError.InsufficientStorage ->
                    stringResource(
                        R.string.prep_error_storage_full,
                        Formatter.formatShortFileSize(context, err.requiredBytes),
                        Formatter.formatShortFileSize(context, err.availableBytes)
                    )
                is SessionPreparationError.NetworkFailure ->
                    stringResource(R.string.prep_error_network, err.message)
                is SessionPreparationError.IntegrityVerificationFailed ->
                    stringResource(R.string.prep_error_integrity, err.assetPath, err.reason)
                is SessionPreparationError.InvalidMediaFormat ->
                    stringResource(R.string.prep_error_format, err.assetPath, err.reason)
                is SessionPreparationError.FileSizeLimitExceeded ->
                    stringResource(
                        R.string.prep_error_size_limit,
                        err.assetPath,
                        Formatter.formatShortFileSize(context, err.sizeBytes),
                        Formatter.formatShortFileSize(context, err.limitBytes)
                    )
                is SessionPreparationError.CacheEvicted ->
                    stringResource(R.string.prep_error_cache_evicted, err.missingPaths.joinToString())
                is SessionPreparationError.StorageFailure ->
                    stringResource(R.string.prep_error_storage_failure, err.reason)
            }
            PreparationErrorBanner(message = message, onRetry = onRetry)
        }
    }
}

@Composable
private fun PreparationErrorBanner(
    message: String,
    onRetry: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.55f)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("prep_error_banner")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(
                    containerColor = RoyalGold,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("prep_retry_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.retry))
            }
        }
    }
}

@Composable
private fun PreparationProgressContainer(
    statusText: String,
    progressFraction: Float?,
    bytesText: String?,
    onCancel: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardSurface),
        border = BorderStroke(1.dp, RoyalGold.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("prep_progress_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                bytesText?.let {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelLarge,
                        color = RoyalGold,
                        modifier = Modifier.testTag("prep_bytes_text")
                    )
                }
            }

            if (progressFraction != null) {
                LinearProgressIndicator(
                    progress = { progressFraction },
                    color = RoyalGold,
                    trackColor = ElevatedSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                )
            } else {
                LinearProgressIndicator(
                    color = RoyalGold,
                    trackColor = ElevatedSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                )
            }

            OutlinedButton(
                onClick = onCancel,
                border = BorderStroke(1.dp, SubtleBorder),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("prep_cancel_button")
            ) {
                Text(
                    text = stringResource(R.string.cancel),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun MetadataRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}
