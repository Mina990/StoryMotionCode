package com.storymotion.app.ui.settings

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.storymotion.app.data.local.AppLanguage
import com.storymotion.app.data.local.UserPreferencesDataStore
import com.storymotion.app.data.remote.AuthSignOutPort
import com.storymotion.app.data.remote.UserDataSource
import com.storymotion.app.data.session.SessionCacheStats
import com.storymotion.app.data.session.SessionCleanupStatus
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.model.UserProfile
import com.storymotion.app.util.LocaleHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class PrefSyncFeedback {
    NONE,
    CACHE_CLEARED,
    CACHE_CLEAR_ERROR
}

data class SettingsUiState(
    val displayName: String = "",
    val email: String = "",
    val photoUrl: String? = null,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val cacheStats: SessionCacheStats = SessionCacheStats(),
    val cleanupPendingRetry: Boolean = false,
    val cleanupFailedEntryCount: Int = 0,
    val isSigningOut: Boolean = false,
    val feedback: PrefSyncFeedback = PrefSyncFeedback.NONE
)

class SettingsViewModel(
    private val currentUserId: String,
    private val fallbackName: String,
    private val fallbackEmail: String,
    private val fallbackPhotoUrl: String?,
    private val authRepository: AuthSignOutPort,
    private val userDataRepositoryProvider: () -> UserDataSource,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val storySessionManager: StorySessionManager,
    private val clearPreferences: suspend () -> Unit = { preferencesDataStore.clear() }
) : ViewModel() {

    private val isSigningOut = MutableStateFlow(false)
    private val feedback = MutableStateFlow(PrefSyncFeedback.NONE)

    private val profileFlow = flow {
        emitAll(userDataRepositoryProvider().observeUserProfile(currentUserId))
    }
        .flowOn(Dispatchers.IO)
        .catch { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Profile stream error in Settings", error)
            emit(null)
        }

    init {
        viewModelScope.launch {
            storySessionManager.refreshCacheStats()
        }
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        profileFlow,
        preferencesDataStore.languageFlow,
        storySessionManager.cacheStats,
        storySessionManager.cleanupStatus,
        isSigningOut,
        feedback
    ) { values ->
        val profile = values[0] as UserProfile?
        val language = values[1] as AppLanguage
        val cacheStats = values[2] as SessionCacheStats
        val cleanupStatus = values[3] as SessionCleanupStatus
        val signingOut = values[4] as Boolean
        val fb = values[5] as PrefSyncFeedback
        SettingsUiState(
            displayName = profile?.displayName?.ifBlank { null } ?: fallbackName.ifBlank { "StoryMotion Reader" },
            email = profile?.email?.ifBlank { null } ?: fallbackEmail,
            photoUrl = profile?.photoUrl ?: fallbackPhotoUrl,
            language = language,
            cacheStats = cacheStats,
            cleanupPendingRetry = cleanupStatus.pendingRetry,
            cleanupFailedEntryCount = cleanupStatus.failedEntryCount,
            isSigningOut = signingOut,
            feedback = fb
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(
            displayName = fallbackName,
            email = fallbackEmail,
            photoUrl = fallbackPhotoUrl
        )
    )

    fun refreshCacheStats() {
        viewModelScope.launch {
            storySessionManager.refreshCacheStats()
        }
    }

    fun selectLanguage(context: Context, language: AppLanguage, onApplied: () -> Unit) {
        viewModelScope.launch {
            LocaleHelper.writeSelectedLanguageSync(context, language)
            preferencesDataStore.saveLanguage(language)
            onApplied()
        }
    }

    fun clearInactiveCache() {
        viewModelScope.launch {
            val result = storySessionManager.clearInactiveCache()
            feedback.value = if (result.allCleaned) {
                PrefSyncFeedback.CACHE_CLEARED
            } else {
                PrefSyncFeedback.CACHE_CLEAR_ERROR
            }
        }
    }

    fun retryPendingCleanup() {
        viewModelScope.launch {
            val result = storySessionManager.retryPendingCleanup()
            feedback.value = if (result.allCleaned) {
                PrefSyncFeedback.CACHE_CLEARED
            } else {
                PrefSyncFeedback.CACHE_CLEAR_ERROR
            }
        }
    }

    fun dismissFeedback() {
        feedback.value = PrefSyncFeedback.NONE
    }

    fun signOutConfirmed(context: Context) {
        if (isSigningOut.value) return
        isSigningOut.value = true
        viewModelScope.launch {
            try {
                try {
                    val clearResult = storySessionManager.onSignOutCleanup(currentUserId)
                    if (!clearResult.allCleaned) {
                        Log.w(
                            TAG,
                            "Sign-out session cleanup incomplete; retry flagged (${clearResult.failedPaths.size} entries)."
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    storySessionManager.markCleanupPendingRetry()
                    Log.w(TAG, "Sign-out session cleanup threw unexpectedly; retry flagged.", e)
                }

                try {
                    clearPreferences()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "Failed clearing local preferences during sign-out.", e)
                }

                try {
                    authRepository.signOut(context)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    Log.w(TAG, "Auth sign-out failed during sign-out flow.", e)
                }
            } finally {
                isSigningOut.value = false
            }
        }
    }

    companion object {
        private const val TAG = "SettingsViewModel"
    }
}
