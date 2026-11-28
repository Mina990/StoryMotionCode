package com.storymotion.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.storymotion.app.data.local.LocalBundleRepository
import com.storymotion.app.data.local.StoryMotionDatabase
import com.storymotion.app.data.remote.AuthRepository
import com.storymotion.app.data.remote.StoryRepository
import com.storymotion.app.data.remote.UserDataRepository
import com.storymotion.app.ui.auth.AuthScreen
import com.storymotion.app.ui.auth.AuthViewModel
import com.storymotion.app.ui.auth.SplashSessionScreen
import com.storymotion.app.ui.foundation.FoundationHomeScreen
import com.storymotion.app.ui.foundation.FoundationHomeViewModel
import com.storymotion.app.ui.theme.StoryMotionTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            StoryMotionTheme {
                StoryMotionApp()
            }
        }
    }
}

@Composable
fun StoryMotionApp() {
    val context = LocalContext.current
    val authViewModel: AuthViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val databaseId = app.getString(R.string.firestore_database_id)
                AuthViewModel(
                    authRepository = AuthRepository { Firebase.auth },
                    userDataRepositoryProvider = {
                        UserDataRepository(
                            db = FirebaseFirestore.getInstance(databaseId),
                            auth = Firebase.auth
                        )
                    }
                )
            }
        }
    )

    val authUiState by authViewModel.uiState.collectAsStateWithLifecycle()
    val currentUser by authViewModel.authState.collectAsStateWithLifecycle(initialValue = null)

    LaunchedEffect(Unit) {
        withFrameNanos { }
        authViewModel.checkInitialSession(context)
    }

    LaunchedEffect(currentUser?.uid) {
        currentUser?.let { user ->
            authViewModel.ensureProfileForUser(user)
        }
    }

    when {
        authUiState.isCheckingSession -> {
            SplashSessionScreen()
        }
        currentUser == null -> {
            AuthScreen(
                uiState = authUiState,
                onSignInClick = { activity -> authViewModel.onGoogleSignInClick(activity) }
            )
        }
        else -> {
            val user = currentUser!!
            key(user.uid) {
                val homeViewModel: FoundationHomeViewModel = viewModel(
                    key = user.uid,
                    factory = viewModelFactory {
                        initializer {
                            val app = checkNotNull(this[APPLICATION_KEY])
                            val databaseId = app.getString(R.string.firestore_database_id)
                            val lazyDb by lazy { FirebaseFirestore.getInstance(databaseId) }
                            val lazyRoomDb by lazy { StoryMotionDatabase.getInstance(app) }
                            FoundationHomeViewModel(
                                currentUserId = user.uid,
                                authRepository = AuthRepository { Firebase.auth },
                                storyRepositoryProvider = { StoryRepository(lazyDb, Firebase.auth) },
                                userDataRepositoryProvider = { UserDataRepository(lazyDb, Firebase.auth) },
                                localBundleRepositoryProvider = {
                                    LocalBundleRepository(
                                        context = app,
                                        dao = lazyRoomDb.storyBundleDao()
                                    )
                                }
                            )
                        }
                    }
                )
                FoundationHomeScreen(
                    viewModel = homeViewModel,
                    fallbackEmail = user.email.orEmpty(),
                    fallbackName = user.displayName.orEmpty(),
                    fallbackPhotoUrl = user.photoUrl?.toString()
                )
            }
        }
    }
}
