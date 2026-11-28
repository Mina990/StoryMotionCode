package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.local.LocalBundleRepository
import com.example.data.local.StoryMotionDatabase
import com.example.data.remote.AuthRepository
import com.example.data.remote.StoryRepository
import com.example.data.remote.UserDataRepository
import com.example.ui.auth.AuthScreen
import com.example.ui.auth.AuthViewModel
import com.example.ui.auth.SplashSessionScreen
import com.example.ui.foundation.FoundationHomeScreen
import com.example.ui.foundation.FoundationHomeViewModel
import com.example.ui.theme.StoryMotionTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                    authRepository = AuthRepository(Firebase.auth),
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
    val currentUser by authViewModel.authState.collectAsStateWithLifecycle(
        initialValue = Firebase.auth.currentUser
    )

    LaunchedEffect(Unit) {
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
                            val db = FirebaseFirestore.getInstance(databaseId)
                            val roomDb = StoryMotionDatabase.getInstance(app)
                            FoundationHomeViewModel(
                                currentUserId = user.uid,
                                authRepository = AuthRepository(Firebase.auth),
                                storyRepository = StoryRepository(db, Firebase.auth),
                                userDataRepository = UserDataRepository(db, Firebase.auth),
                                localBundleRepository = LocalBundleRepository(
                                    context = app,
                                    dao = roomDb.storyBundleDao()
                                )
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
