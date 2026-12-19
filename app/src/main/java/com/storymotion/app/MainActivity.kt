package com.storymotion.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import com.storymotion.app.data.session.SessionClearResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.storymotion.app.data.local.UserPreferencesDataStore
import com.storymotion.app.data.remote.AndroidConnectivityObserver
import com.storymotion.app.data.remote.AuthRepository
import com.storymotion.app.data.remote.StoryRepository
import com.storymotion.app.data.remote.UserDataRepository
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.ui.auth.AuthScreen
import com.storymotion.app.ui.auth.AuthViewModel
import com.storymotion.app.ui.auth.SplashSessionScreen
import com.storymotion.app.ui.details.StoryDetailsScreen
import com.storymotion.app.ui.details.StoryDetailsViewModel
import com.storymotion.app.ui.library.LibraryScreen
import com.storymotion.app.ui.library.LibraryViewModel
import com.storymotion.app.ui.readergate.ReaderEntryGateScreen
import com.storymotion.app.ui.settings.SettingsScreen
import com.storymotion.app.ui.settings.SettingsViewModel
import com.storymotion.app.ui.theme.StoryMotionTheme
import com.storymotion.app.util.LocaleHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

object StoryMotionRoutes {
    const val LIBRARY = "library"
    const val DETAILS = "details/{storyId}"
    const val READER_GATE = "reader_gate/{sessionId}"
    const val SETTINGS = "settings"

    fun detailsRoute(storyId: String): String = "details/${Uri.encode(storyId)}"
    fun readerGateRoute(sessionId: String): String = "reader_gate/${Uri.encode(sessionId)}"
}

internal class StartupCleanupCoordinator {
    private val completedCleanly = AtomicBoolean(false)
    private val runMutex = Mutex()

    fun isCompletedCleanly(): Boolean = completedCleanly.get()

    suspend fun runIfNeeded(
        manager: StorySessionManager
    ): SessionClearResult? {
        if (completedCleanly.get() && !manager.cleanupNeedsRetry.value) {
            return null
        }
        return runMutex.withLock {
            if (completedCleanly.get() && !manager.cleanupNeedsRetry.value) {
                return@withLock null
            }
            val outcome = try {
                manager.cleanupStaleAndLegacyStorage()
            } catch (ce: CancellationException) {
                completedCleanly.set(false)
                throw ce
            } catch (_: Exception) {
                manager.markCleanupPendingRetry()
                completedCleanly.set(false)
                return@withLock null
            }
            if (outcome.allCleaned) {
                completedCleanly.set(true)
            } else {
                completedCleanly.set(false)
            }
            outcome
        }
    }
}

private object AppRuntimeServices {
    @Volatile
    private var connectivityObserver: AndroidConnectivityObserver? = null

    @Volatile
    private var sessionManager: StorySessionManager? = null

    @Volatile
    private var preferencesDataStore: UserPreferencesDataStore? = null

    private val startupCleanupCoordinator = StartupCleanupCoordinator()

    fun connectivity(context: Context): AndroidConnectivityObserver =
        connectivityObserver ?: synchronized(this) {
            connectivityObserver ?: AndroidConnectivityObserver(context.applicationContext)
                .also { connectivityObserver = it }
        }

    fun sessionManager(context: Context): StorySessionManager =
        sessionManager ?: synchronized(this) {
            sessionManager ?: StorySessionManager.createDefault(
                context = context.applicationContext,
                connectivityChecker = connectivity(context)
            ).also { sessionManager = it }
        }

    fun preferencesDataStore(context: Context): UserPreferencesDataStore =
        preferencesDataStore ?: synchronized(this) {
            preferencesDataStore ?: UserPreferencesDataStore(context.applicationContext)
                .also { preferencesDataStore = it }
        }

    suspend fun runStartupCleanupOnce(context: Context): SessionClearResult? =
        withContext(Dispatchers.IO) {
            startupCleanupCoordinator.runIfNeeded(sessionManager(context))
        }
}

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        val selected = LocaleHelper.readSelectedLanguageSync(newBase)
        super.attachBaseContext(LocaleHelper.applyLocaleToContext(newBase, selected))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            StoryMotionApp()
        }
    }
}

@Composable
fun StoryMotionApp() {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val connectivityObserver = remember(context) { AppRuntimeServices.connectivity(context) }
    val sessionManager = remember(context) { AppRuntimeServices.sessionManager(context) }
    val preferencesDataStore = remember(context) { AppRuntimeServices.preferencesDataStore(context) }

    val selectedLanguage by preferencesDataStore.languageFlow.collectAsStateWithLifecycle(
        initialValue = LocaleHelper.readSelectedLanguageSync(context)
    )
    val layoutDirection = remember(selectedLanguage) {
        LocaleHelper.resolvedLayoutDirection(selectedLanguage)
    }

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
    var lastSignedInUid by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        AppRuntimeServices.runStartupCleanupOnce(context)
        withFrameNanos { }
        authViewModel.checkInitialSession(context)
    }

    LaunchedEffect(currentUser?.uid) {
        val user = currentUser
        if (user != null) {
            lastSignedInUid = user.uid
            authViewModel.ensureProfileForUser(user)
        } else if (lastSignedInUid != null) {
            val signedOutUid = lastSignedInUid
            lastSignedInUid = null
            sessionManager.onSignOutCleanup(signedOutUid)
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        StoryMotionTheme {
            when {
                authUiState.isCheckingSession -> {
                    SplashSessionScreen()
                }
                currentUser == null -> {
                    AuthScreen(
                        uiState = authUiState,
                        onSignInClick = { act -> authViewModel.onGoogleSignInClick(act) }
                    )
                }
                else -> {
                    val user = currentUser!!
                    key(user.uid) {
                        val appContext = context.applicationContext
                        val sharedStoryRepository = remember(user.uid, appContext) {
                            StoryRepository(appContext)
                        }
                        val sharedUserDataRepository = remember(user.uid, appContext) {
                            UserDataRepository(appContext)
                        }
                        DisposableEffect(user.uid, sharedUserDataRepository) {
                            onDispose { sharedUserDataRepository.close() }
                        }

                        val navController = rememberNavController()
                        val libraryListState = rememberLazyListState()

                        val libraryViewModel: LibraryViewModel = viewModel(
                            key = "library_${user.uid}",
                            factory = viewModelFactory {
                                initializer {
                                    LibraryViewModel(
                                        currentUserId = user.uid,
                                        storyRepositoryProvider = { sharedStoryRepository },
                                        userDataRepositoryProvider = { sharedUserDataRepository },
                                        connectivityChecker = connectivityObserver,
                                        cleanupNeedsRetryFlow = sessionManager.cleanupNeedsRetry
                                    )
                                }
                            }
                        )
                        val cleanupNeedsRetry by sessionManager.cleanupNeedsRetry.collectAsStateWithLifecycle()
                        LaunchedEffect(cleanupNeedsRetry) {
                            if (!cleanupNeedsRetry) {
                                libraryViewModel.clearLocalCleanupPendingNotice()
                            }
                        }

                        NavHost(
                            navController = navController,
                            startDestination = StoryMotionRoutes.LIBRARY
                        ) {
                            composable(StoryMotionRoutes.LIBRARY) {
                                LibraryScreen(
                                    viewModel = libraryViewModel,
                                    listState = libraryListState,
                                    onStoryClick = { storyId ->
                                        navController.navigate(StoryMotionRoutes.detailsRoute(storyId)) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenSettings = {
                                        navController.navigate(StoryMotionRoutes.SETTINGS) {
                                            launchSingleTop = true
                                        }
                                    }
                                )
                            }

                            composable(
                                route = StoryMotionRoutes.DETAILS,
                                arguments = listOf(navArgument("storyId") { type = NavType.StringType })
                            ) { backStackEntry ->
                                val storyId = Uri.decode(backStackEntry.arguments?.getString("storyId").orEmpty())
                                val detailsViewModel: StoryDetailsViewModel = viewModel(
                                    key = "details_${user.uid}_$storyId",
                                    factory = viewModelFactory {
                                        initializer {
                                            StoryDetailsViewModel(
                                                storyId = storyId,
                                                currentUserId = user.uid,
                                                storyRepositoryProvider = { sharedStoryRepository },
                                                userDataRepositoryProvider = { sharedUserDataRepository },
                                                storySessionManager = sessionManager,
                                                connectivityChecker = connectivityObserver
                                            )
                                        }
                                    }
                                )
                                StoryDetailsScreen(
                                    viewModel = detailsViewModel,
                                    onBack = { navController.popBackStack() },
                                    onEnterReaderGate = { sessionId ->
                                        navController.navigate(StoryMotionRoutes.readerGateRoute(sessionId)) {
                                            launchSingleTop = true
                                        }
                                    }
                                )
                            }

                            composable(
                                route = StoryMotionRoutes.READER_GATE,
                                arguments = listOf(navArgument("sessionId") { type = NavType.StringType })
                            ) { backStackEntry ->
                                val sessionId = Uri.decode(backStackEntry.arguments?.getString("sessionId").orEmpty())
                                ReaderEntryGateScreen(
                                    sessionId = sessionId,
                                    currentUserId = user.uid,
                                    sessionManager = sessionManager,
                                    connectivityChecker = connectivityObserver,
                                    onCloseAndReturn = {
                                        navController.popBackStack(StoryMotionRoutes.LIBRARY, inclusive = false)
                                    },
                                    onConnectivityLostToLibrary = {
                                        libraryViewModel.notifyOfflineSessionInterrupted()
                                        navController.popBackStack(StoryMotionRoutes.LIBRARY, inclusive = false)
                                    },
                                    onCleanupPending = {
                                        libraryViewModel.notifyCleanupPending()
                                    }
                                )
                            }

                            composable(StoryMotionRoutes.SETTINGS) {
                                val settingsViewModel: SettingsViewModel = viewModel(
                                    key = "settings_${user.uid}",
                                    factory = viewModelFactory {
                                        initializer {
                                            SettingsViewModel(
                                                currentUserId = user.uid,
                                                fallbackName = user.displayName.orEmpty(),
                                                fallbackEmail = user.email.orEmpty(),
                                                fallbackPhotoUrl = user.photoUrl?.toString(),
                                                authRepository = AuthRepository { Firebase.auth },
                                                userDataRepositoryProvider = { sharedUserDataRepository },
                                                preferencesDataStore = preferencesDataStore,
                                                storySessionManager = sessionManager
                                            )
                                        }
                                    }
                                )
                                SettingsScreen(
                                    viewModel = settingsViewModel,
                                    onBack = { navController.popBackStack() },
                                    onLocaleChanged = { activity?.recreate() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
