package com.storymotion.app.ui.foundation

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.firestore.FirebaseFirestoreException
import com.storymotion.app.data.local.LocalBundleRepository
import com.storymotion.app.data.local.StoryBundleEntity
import com.storymotion.app.data.remote.AuthRepository
import com.storymotion.app.data.remote.StoryRepository
import com.storymotion.app.data.remote.UserDataRepository
import com.storymotion.app.model.StorySummary
import com.storymotion.app.model.UiState
import com.storymotion.app.model.UserProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class FoundationHomeViewModel(
    private val currentUserId: String,
    private val authRepository: AuthRepository,
    private val storyRepositoryProvider: () -> StoryRepository,
    private val userDataRepositoryProvider: () -> UserDataRepository,
    private val localBundleRepositoryProvider: () -> LocalBundleRepository
) : ViewModel() {

    private val retryTrigger = MutableStateFlow(0)

    val userProfile: StateFlow<UiState<UserProfile?>> =
        flow {
            emitAll(
                userDataRepositoryProvider().observeUserProfile(currentUserId)
                    .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
            )
        }
            .flowOn(Dispatchers.IO)
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing user profile", rootError)
                emit(UiState.Error(rootError.message ?: "Unable to load profile"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = UiState.Loading
            )

    val publishedStories: StateFlow<UiState<List<StorySummary>>> =
        retryTrigger.flatMapLatest {
            flow {
                emitAll(
                    storyRepositoryProvider().observePublishedStories()
                        .map<List<StorySummary>, UiState<List<StorySummary>>> { list ->
                            UiState.Success(list.sortedBy { it.title })
                        }
                )
            }
                .flowOn(Dispatchers.IO)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing published stories", rootError)
                    emit(UiState.Error(rootError.message ?: "Failed to load catalog"))
                }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val localBundles: StateFlow<List<StoryBundleEntity>> =
        flow {
            emitAll(localBundleRepositoryProvider().observeReadyBundles())
        }
            .flowOn(Dispatchers.IO)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = emptyList()
            )

    val localStorageBytes: StateFlow<Long> =
        flow {
            emitAll(localBundleRepositoryProvider().observeTotalReadyBytes())
        }
            .flowOn(Dispatchers.IO)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = 0L
            )

    fun retryCatalog() {
        retryTrigger.value += 1
    }

    fun signOut(context: Context) {
        viewModelScope.launch {
            authRepository.signOut(context)
        }
    }

    private companion object {
        const val TAG = "FoundationHomeVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
