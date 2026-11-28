package com.storymotion.app.ui.auth

import android.app.Activity
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.auth.FirebaseUser
import com.storymotion.app.data.remote.AuthRepository
import com.storymotion.app.data.remote.GoogleSignInResult
import com.storymotion.app.data.remote.UserDataRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AuthUiState(
    val isCheckingSession: Boolean = true,
    val isSigningIn: Boolean = false,
    val errorMessage: String? = null
)

class AuthViewModel(
    private val authRepository: AuthRepository,
    userDataRepositoryProvider: () -> UserDataRepository
) : ViewModel() {

    private val userDataRepository: UserDataRepository by lazy(userDataRepositoryProvider)

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    val authState = authRepository.authStateFlow()

    private var autoSignInAttempted = false

    fun checkInitialSession(context: Context) {
        if (autoSignInAttempted) return
        autoSignInAttempted = true
        val appContext = context.applicationContext
        viewModelScope.launch {
            val existing = withContext(Dispatchers.IO) {
                authRepository.currentUser()
            }
            if (existing != null) {
                _uiState.update { it.copy(isCheckingSession = false) }
                return@launch
            }
            authRepository.attemptAutoSignIn(appContext)
            _uiState.update { it.copy(isCheckingSession = false) }
        }
    }

    fun onGoogleSignInClick(activity: Activity) {
        if (_uiState.value.isSigningIn) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSigningIn = true, errorMessage = null) }
            when (val result = authRepository.signInWithGoogle(activity)) {
                is GoogleSignInResult.Success -> {
                    _uiState.update { it.copy(isSigningIn = false, errorMessage = null) }
                }
                GoogleSignInResult.Cancelled -> {
                    _uiState.update {
                        it.copy(
                            isSigningIn = false,
                            errorMessage = null
                        )
                    }
                }
                is GoogleSignInResult.Error -> {
                    _uiState.update {
                        it.copy(
                            isSigningIn = false,
                            errorMessage = result.message
                        )
                    }
                }
            }
        }
    }

    fun ensureProfileForUser(user: FirebaseUser) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                userDataRepository.ensureUserProfileInitialized(user)
            }
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }
}
