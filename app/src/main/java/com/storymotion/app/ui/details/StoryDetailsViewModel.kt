package com.storymotion.app.ui.details

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestoreException
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.remote.StoryCatalogSource
import com.storymotion.app.data.remote.StoryProgressResult
import com.storymotion.app.data.remote.UserDataSource
import com.storymotion.app.data.session.SessionPreparationState
import com.storymotion.app.data.session.SessionVerificationState
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.model.CatalogRecord
import com.storymotion.app.model.ReadingProgress
import com.storymotion.app.model.StorySummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface StoryDetailsProgressState {
    data object Loading : StoryDetailsProgressState
    data object NotStarted : StoryDetailsProgressState
    data class Loaded(val progress: ReadingProgress) : StoryDetailsProgressState
    data class Error(val message: String) : StoryDetailsProgressState
}

sealed interface StoryDetailsLoadState {
    data object Loading : StoryDetailsLoadState
    data class Available(
        val summary: StorySummary,
        val isFavorite: Boolean,
        val progressState: StoryDetailsProgressState = StoryDetailsProgressState.NotStarted,
        val isFavoriteLoadError: Boolean = false
    ) : StoryDetailsLoadState {
        val progress: ReadingProgress?
            get() = (progressState as? StoryDetailsProgressState.Loaded)?.progress
    }
    data class Unavailable(val reason: String) : StoryDetailsLoadState
    data class Error(val message: String) : StoryDetailsLoadState
}

data class StoryDetailsUiState(
    val loadState: StoryDetailsLoadState = StoryDetailsLoadState.Loading,
    val isOnline: Boolean = true,
    val isFavoriteUpdating: Boolean = false,
    val favoriteErrorMessage: String? = null,
    val offlineActionBlocked: Boolean = false,
    val preparationState: SessionPreparationState = SessionPreparationState.Idle
)

@OptIn(ExperimentalCoroutinesApi::class)
class StoryDetailsViewModel(
    private val storyId: String,
    private val currentUserId: String,
    private val storyRepositoryProvider: () -> StoryCatalogSource,
    private val userDataRepositoryProvider: () -> UserDataSource,
    private val storySessionManager: StorySessionManager,
    private val connectivityChecker: NetworkConnectivityChecker,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val retryTrigger = MutableStateFlow(0)
    private val progressRetryTrigger = MutableStateFlow(0)
    private val favoriteMutationPending = MutableStateFlow(false)
    private val favoriteError = MutableStateFlow<String?>(null)
    private val offlineActionBlocked = MutableStateFlow(false)

    private val _enterReaderGateEvents = Channel<String>(Channel.BUFFERED)
    val enterReaderGateEvents = _enterReaderGateEvents.receiveAsFlow()

    @Volatile
    private var awaitingGateEntryForThisLaunch: Boolean = false

    private var entryVerificationJob: Job? = null

    private sealed interface StoryLookup {
        data object Loading : StoryLookup
        data class Found(val record: CatalogRecord?) : StoryLookup
        data class Failed(val message: String) : StoryLookup
    }

    private data class FavoriteLookupState(
        val isFavorite: Boolean = false,
        val hasError: Boolean = false
    )

    init {
        viewModelScope.launch {
            storySessionManager.state.collect { prep ->
                if (!awaitingGateEntryForThisLaunch) return@collect
                when (prep) {
                    is SessionPreparationState.Ready -> {
                        if (prep.session.storySummary.id == storyId &&
                            prep.session.ownerUid == currentUserId
                        ) {
                            awaitingGateEntryForThisLaunch = false
                            _enterReaderGateEvents.trySend(prep.session.sessionId)
                        }
                    }
                    is SessionPreparationState.Cancelled,
                    is SessionPreparationState.Error,
                    is SessionPreparationState.ConnectivityLost,
                    is SessionPreparationState.Closed -> {
                        awaitingGateEntryForThisLaunch = false
                    }
                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            storySessionManager.offlineBlockedEvents.collect { blockedStoryId ->
                if (blockedStoryId == storyId) {
                    awaitingGateEntryForThisLaunch = false
                    offlineActionBlocked.value = true
                }
            }
        }
    }

    private val storyFlow = retryTrigger.flatMapLatest {
        flow {
            emit(StoryLookup.Loading)
            emitAll(
                storyRepositoryProvider().observePublishedStory(storyId)
                    .map<CatalogRecord?, StoryLookup> { record ->
                        StoryLookup.Found(record)
                    }
            )
        }
            .flowOn(ioDispatcher)
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val root = firestoreError ?: error
                Log.w(TAG, "Failed loading story $storyId", root)
                emit(StoryLookup.Failed(root.message ?: "Unable to load story details."))
            }
    }

    private val favoritesFlow = retryTrigger.flatMapLatest {
        flow {
            emitAll(
                userDataRepositoryProvider().observeStoryFavorite(currentUserId, storyId)
                    .map { isFav -> FavoriteLookupState(isFavorite = isFav, hasError = false) }
            )
        }
            .flowOn(ioDispatcher)
            .catch { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Failed observing story favorite $storyId", error)
                emit(FavoriteLookupState(isFavorite = false, hasError = true))
            }
    }

    private val progressFlow = combine(retryTrigger, progressRetryTrigger) { storyRetry, progRetry ->
        storyRetry to progRetry
    }.flatMapLatest { (storyRetry, progRetry) ->
        val forceRefresh = storyRetry > 0 || progRetry > 0
        flow {
            emit(StoryDetailsProgressState.Loading)
            val result = withContext(ioDispatcher) {
                userDataRepositoryProvider().fetchStoryProgressResult(
                    userId = currentUserId,
                    storyId = storyId,
                    forceRefresh = forceRefresh
                )
            }
            when (result) {
                is StoryProgressResult.Found -> emit(StoryDetailsProgressState.Loaded(result.progress))
                StoryProgressResult.NotFound -> emit(StoryDetailsProgressState.NotStarted)
                is StoryProgressResult.LoadError -> emit(StoryDetailsProgressState.Error(result.message))
            }
        }
            .catch { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Failed fetching progress for $storyId", error)
                emit(StoryDetailsProgressState.Error(error.message ?: "Could not load reading progress."))
            }
    }

    private data class UserStoryMeta(
        val favoriteLookup: FavoriteLookupState,
        val progressState: StoryDetailsProgressState,
        val isFavUpdating: Boolean,
        val favError: String?
    )

    private val userStoryMetaFlow = combine(
        favoritesFlow,
        progressFlow,
        favoriteMutationPending,
        favoriteError,
        offlineActionBlocked
    ) { favLookup, progState, updating, favErr, offlineBlocked ->
        UserStoryMeta(favLookup, progState, updating, favErr) to offlineBlocked
    }

    val uiState: StateFlow<StoryDetailsUiState> = combine(
        storyFlow,
        userStoryMetaFlow,
        connectivityChecker.observeConnectivity(),
        storySessionManager.state
    ) { lookup, metaPair, isOnline, prepState ->
        val (meta, offlineBlocked) = metaPair
        if (isOnline && offlineActionBlocked.value) {
            offlineActionBlocked.value = false
        }
        val loadState = when (lookup) {
            StoryLookup.Loading -> StoryDetailsLoadState.Loading
            is StoryLookup.Failed -> StoryDetailsLoadState.Error(lookup.message)
            is StoryLookup.Found -> when (val rec = lookup.record) {
                null -> StoryDetailsLoadState.Unavailable("Story is not published or could not be found.")
                is CatalogRecord.InvalidRecord -> StoryDetailsLoadState.Unavailable(rec.reason)
                is CatalogRecord.ValidStory -> StoryDetailsLoadState.Available(
                    summary = rec.summary,
                    isFavorite = meta.favoriteLookup.isFavorite,
                    progressState = meta.progressState,
                    isFavoriteLoadError = meta.favoriteLookup.hasError
                )
            }
        }
        val relevantPrepState = when (prepState) {
            is SessionPreparationState.Created -> if (prepState.storyId == storyId) prepState else SessionPreparationState.Idle
            is SessionPreparationState.Validating -> if (prepState.storyId == storyId) prepState else SessionPreparationState.Idle
            is SessionPreparationState.Downloading -> if (prepState.storyId == storyId) prepState else SessionPreparationState.Idle
            is SessionPreparationState.Verifying -> if (prepState.storyId == storyId) prepState else SessionPreparationState.Idle
            is SessionPreparationState.Ready -> if (prepState.session.storySummary.id == storyId) prepState else SessionPreparationState.Idle
            is SessionPreparationState.Active -> if (prepState.session.storySummary.id == storyId) prepState else SessionPreparationState.Idle
            is SessionPreparationState.Closing -> if (prepState.storyId == storyId) prepState else SessionPreparationState.Idle
            is SessionPreparationState.Closed -> SessionPreparationState.Idle
            is SessionPreparationState.Cancelled -> if (prepState.storyId == storyId) prepState else SessionPreparationState.Idle
            is SessionPreparationState.ConnectivityLost -> if (prepState.storyId == storyId) prepState else SessionPreparationState.Idle
            is SessionPreparationState.Error -> if (prepState.storyId == storyId) prepState else SessionPreparationState.Idle
            SessionPreparationState.Idle -> SessionPreparationState.Idle
        }
        StoryDetailsUiState(
            loadState = loadState,
            isOnline = isOnline,
            isFavoriteUpdating = meta.isFavUpdating,
            favoriteErrorMessage = meta.favError,
            offlineActionBlocked = offlineBlocked && !isOnline,
            preparationState = relevantPrepState
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = StoryDetailsUiState()
    )

    fun retryLoad() {
        userDataRepositoryProvider().invalidateProgressCache(currentUserId)
        retryTrigger.update { it + 1 }
    }

    fun retryProgress() {
        progressRetryTrigger.update { it + 1 }
    }

    fun toggleFavorite() {
        val current = (uiState.value.loadState as? StoryDetailsLoadState.Available) ?: return
        if (!connectivityChecker.isOnlineNow()) {
            offlineActionBlocked.value = true
            return
        }
        if (favoriteMutationPending.value) return
        val makeFav = !current.isFavorite
        favoriteMutationPending.value = true
        favoriteError.value = null
        offlineActionBlocked.value = false
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                userDataRepositoryProvider().toggleFavorite(storyId, makeFav)
            }
            favoriteMutationPending.value = false
            if (result.isFailure) {
                favoriteError.value = result.exceptionOrNull()?.localizedMessage
                    ?: "Could not update favorite."
            }
        }
    }

    fun dismissFavoriteError() {
        favoriteError.value = null
        offlineActionBlocked.value = false
    }

    fun startReading() {
        val current = (uiState.value.loadState as? StoryDetailsLoadState.Available) ?: return
        if (entryVerificationJob?.isActive == true) return
        val currentPrep = storySessionManager.state.value
        val online = connectivityChecker.isOnlineNow()
        val matchingActive = currentPrep is SessionPreparationState.Active &&
            currentPrep.session.ownerUid == currentUserId &&
            currentPrep.session.storySummary.id == current.summary.id &&
            currentPrep.session.storySummary.version == current.summary.version
        val matchingReadyOnline = currentPrep is SessionPreparationState.Ready &&
            currentPrep.session.ownerUid == currentUserId &&
            currentPrep.session.storySummary.id == current.summary.id &&
            currentPrep.session.storySummary.version == current.summary.version &&
            online

        if (matchingActive || matchingReadyOnline) {
            val targetSessionId = if (currentPrep is SessionPreparationState.Active) {
                currentPrep.session.sessionId
            } else {
                (currentPrep as SessionPreparationState.Ready).session.sessionId
            }
            val wasActive = matchingActive
            entryVerificationJob = viewModelScope.launch {
                val verification = storySessionManager.verifySessionFilesOnIo(
                    sessionId = targetSessionId,
                    expectedOwnerUid = currentUserId
                )
                val latestPrep = storySessionManager.state.value
                val latestOnline = connectivityChecker.isOnlineNow()
                val stillValidOwnerAndSession = latestPrep.sessionForIdOrNull(targetSessionId)
                    ?.let { it.ownerUid == currentUserId } == true
                val onlineAllowed = (wasActive && latestPrep is SessionPreparationState.Active) || latestOnline
                if (verification is SessionVerificationState.Verified &&
                    stillValidOwnerAndSession &&
                    onlineAllowed
                ) {
                    awaitingGateEntryForThisLaunch = false
                    _enterReaderGateEvents.trySend(targetSessionId)
                } else {
                    offlineActionBlocked.value = false
                    awaitingGateEntryForThisLaunch = latestOnline
                    storySessionManager.startOrAttachPreparation(current.summary, currentUserId)
                }
            }
            return
        }
        offlineActionBlocked.value = false
        awaitingGateEntryForThisLaunch = online
        storySessionManager.startOrAttachPreparation(current.summary, currentUserId)
    }

    fun retryPreparation() {
        awaitingGateEntryForThisLaunch = true
        storySessionManager.retryLastPreparation()
    }

    fun cancelPreparation() {
        entryVerificationJob?.cancel()
        awaitingGateEntryForThisLaunch = false
        storySessionManager.cancelPreparation()
    }

    fun cancelOngoingPreparationOnExit() {
        entryVerificationJob?.cancel()
        awaitingGateEntryForThisLaunch = false
        val prep = uiState.value.preparationState
        if (prep is SessionPreparationState.Created ||
            prep is SessionPreparationState.Validating ||
            prep is SessionPreparationState.Downloading ||
            prep is SessionPreparationState.Verifying
        ) {
            storySessionManager.cancelPreparation()
        } else if (prep is SessionPreparationState.Cancelled ||
            prep is SessionPreparationState.ConnectivityLost ||
            prep is SessionPreparationState.Error
        ) {
            storySessionManager.dismissPreparationStatus()
        }
    }

    companion object {
        private const val TAG = "StoryDetailsViewModel"
    }
}
