package com.storymotion.app.ui.settings

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.storymotion.app.data.local.AppLanguage
import com.storymotion.app.data.local.UserPreferencesDataStore
import com.storymotion.app.data.remote.AuthRepository
import com.storymotion.app.data.remote.UserDataRepository
import com.storymotion.app.data.session.SessionCacheStats
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.model.UserPreferences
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
import kotlinx.coroutines.withContext

enum class PrefSyncFeedback {
    NONE,
    SAVED,
    ERROR,
    CACHE_CLEARED
}

data class SettingsUiState(
    val displayName: String = "",
    val email: String = "",
    val photoUrl: String? = null,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val preferences: UserPreferences = UserPreferences(),
    val cacheStats: SessionCacheStats = SessionCacheStats(),
    val isSigningOut: Boolean = false,
    val isSavingPreferences: Boolean = false,
    val feedback: PrefSyncFeedback = PrefSyncFeedback.NONE
)

class SettingsViewModel(
    private val currentUserId: String,
    private val fallbackName: String,
    private val fallbackEmail: String,
    private val fallbackPhotoUrl: String?,
    private val authRepository: AuthRepository,
    private val userDataRepositoryProvider: () -> UserDataRepository,
    private val preferencesDataStore: UserPreferencesDataStore,
    private val storySessionManager: StorySessionManager
) : ViewModel() {

    private val isSigningOut = MutableStateFlow(false)
    private val isSavingPrefs = MutableStateFlow(false)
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
        preferencesDataStore.preferencesFlow,
        storySessionManager.cacheStats,
        combine(isSigningOut, isSavingPrefs, feedback) { a, b, c -> Triple(a, b, c) }
    ) { profile: UserProfile?, language, localPrefs, cacheStats, flags ->
        val syncedPrefs = profile?.preferences ?: localPrefs
        SettingsUiState(
            displayName = profile?.displayName?.ifBlank { null } ?: fallbackName.ifBlank { "StoryMotion Reader" },
            email = profile?.email?.ifBlank { null } ?: fallbackEmail,
            photoUrl = profile?.photoUrl ?: fallbackPhotoUrl,
            language = language,
            preferences = syncedPrefs,
            cacheStats = cacheStats,
            isSigningOut = flags.first,
            isSavingPreferences = flags.second,
            feedback = flags.third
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

    fun updateReaderPreferences(updated: UserPreferences) {
        val coerced = updated.copy(
            narrationVolume = updated.narrationVolume.coerceIn(0.0, 1.0),
            textScale = updated.textScale.coerceIn(0.8, 2.0)
        )
        viewModelScope.launch {
            isSavingPrefs.value = true
            feedback.value = PrefSyncFeedback.NONE
            val remoteResult = withContext(Dispatchers.IO) {
                userDataRepositoryProvider().updatePreferences(coerced)
            }
            if (remoteResult.isSuccess) {
                preferencesDataStore.savePreferences(coerced)
                feedback.value = PrefSyncFeedback.SAVED
            } else {
                feedback.value = PrefSyncFeedback.ERROR
            }
            isSavingPrefs.value = false
        }
    }

    fun clearInactiveCache() {
        viewModelScope.launch {
            storySessionManager.clearInactiveCache()
            feedback.value = PrefSyncFeedback.CACHE_CLEARED
        }
    }

    fun dismissFeedback() {
        feedback.value = PrefSyncFeedback.NONE
    }

    fun signOutConfirmed(context: Context) {
        if (isSigningOut.value) return
        isSigningOut.value = true
        viewModelScope.launch {
            storySessionManager.onSignOutCleanup()
            preferencesDataStore.clear()
            authRepository.signOut(context)
            isSigningOut.value = false
        }
    }

    companion object {
        private const val TAG = "SettingsViewModel"
    }
}
