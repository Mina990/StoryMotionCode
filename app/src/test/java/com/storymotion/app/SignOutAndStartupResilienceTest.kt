package com.storymotion.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.storymotion.app.data.local.UserPreferencesDataStore
import com.storymotion.app.data.remote.AuthSignOutPort
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.remote.UserDataSource
import com.storymotion.app.data.session.DirectoryListingResult
import com.storymotion.app.data.session.NioSessionFileOperations
import com.storymotion.app.data.session.SafeDeleteOutcome
import com.storymotion.app.data.session.SessionFileOperations
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.model.FavoriteRecord
import com.storymotion.app.model.ReadingProgress
import com.storymotion.app.model.UserProfile
import com.storymotion.app.ui.settings.SettingsViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SignOutAndStartupResilienceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeConnectivity(initial: Boolean = true) : NetworkConnectivityChecker {
        private val flow = MutableStateFlow(initial)
        override fun isOnlineNow(): Boolean = flow.value
        override fun observeConnectivity(): Flow<Boolean> = flow
    }

    private class MinimalUserData : UserDataSource {
        override fun observeUserProfile(userId: String): Flow<UserProfile?> =
            flowOf(UserProfile(displayName = "Reader", email = "reader@example.com"))
        override fun observeFavorites(userId: String): Flow<List<FavoriteRecord>> = flowOf(emptyList())
        override fun observeProgress(userId: String): Flow<List<ReadingProgress>> = flowOf(emptyList())
        override suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit> =
            Result.success(Unit)
    }

    private suspend fun awaitCondition(timeoutMs: Long = 4000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (predicate()) return
            delay(15L)
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
    }

    @Test
    fun `signOutConfirmed still calls auth signOut and resets isSigningOut when cleanup fails and clearPreferences throws`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionsDir = tempFolder.newFolder("so_cleanup_fail")
        File(sessionsDir, "locked_dir").apply {
            mkdirs()
            File(this, "stale.bin").writeBytes(ByteArray(16) { 1 })
        }
        val failingDeleteOps = object : SessionFileOperations by NioSessionFileOperations() {
            override fun deleteTreeSafely(target: File, boundaryRoot: File?): SafeDeleteOutcome =
                SafeDeleteOutcome(allCleaned = false, failedEntries = listOf("locked_dir/stale.bin"))
        }
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = FakeConnectivity(true),
            availableBytesProvider = { 128L * 1024L * 1024L },
            allowLocalHttpForTests = true,
            fileOps = failingDeleteOps
        )
        var signOutCalls = 0
        val vm = SettingsViewModel(
            currentUserId = "uid_1",
            fallbackName = "Reader",
            fallbackEmail = "reader@example.com",
            fallbackPhotoUrl = null,
            authRepository = object : AuthSignOutPort {
                override suspend fun signOut(context: Context) {
                    signOutCalls++
                }
            },
            userDataRepositoryProvider = { MinimalUserData() },
            preferencesDataStore = UserPreferencesDataStore(context),
            storySessionManager = manager,
            clearPreferences = { throw IllegalStateException("Injected DataStore clear failure") }
        )

        var latestState = vm.uiState.value
        val collector = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch {
            vm.uiState.collect { latestState = it }
        }
        try {
            vm.signOutConfirmed(context)
            awaitCondition { signOutCalls == 1 && !latestState.isSigningOut }
        } finally {
            collector.cancel()
        }

        assertEquals("Auth signOut must still execute when cleanup fails and DataStore throws", 1, signOutCalls)
        assertFalse("isSigningOut must reset to false in finally", latestState.isSigningOut)
        assertTrue("Incomplete sign-out cleanup must stay flagged for retry", manager.cleanupNeedsRetry.value)
    }

    @Test
    fun `signOutConfirmed resets isSigningOut even when authRepository signOut throws`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionsDir = tempFolder.newFolder("so_auth_throw")
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = FakeConnectivity(true),
            availableBytesProvider = { 128L * 1024L * 1024L },
            allowLocalHttpForTests = true
        )
        var authAttempted = false
        val vm = SettingsViewModel(
            currentUserId = "uid_1",
            fallbackName = "Reader",
            fallbackEmail = "reader@example.com",
            fallbackPhotoUrl = null,
            authRepository = object : AuthSignOutPort {
                override suspend fun signOut(context: Context) {
                    authAttempted = true
                    throw IllegalStateException("Injected Auth sign-out exception")
                }
            },
            userDataRepositoryProvider = { MinimalUserData() },
            preferencesDataStore = UserPreferencesDataStore(context),
            storySessionManager = manager,
            clearPreferences = {}
        )

        var latestState = vm.uiState.value
        val collector = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch {
            vm.uiState.collect { latestState = it }
        }
        try {
            vm.signOutConfirmed(context)
            awaitCondition { authAttempted && !latestState.isSigningOut }
        } finally {
            collector.cancel()
        }

        assertTrue(authAttempted)
        assertFalse("isSigningOut must NOT remain stuck after authRepository.signOut throws", latestState.isSigningOut)
    }

    @Test
    fun `startupCleanupCoordinator flags cleanupNeedsRetry when cleanup throws unexpectedly and retries next run`() = runBlocking {
        val sessionsDir = tempFolder.newFolder("startup_throw")
        var throwOnList = true
        val throwingOps = object : SessionFileOperations by NioSessionFileOperations() {
            override fun listDirectChildren(dir: File): DirectoryListingResult {
                if (throwOnList && dir.name == sessionsDir.name) {
                    throw IllegalStateException("Unexpected startup filesystem error")
                }
                return NioSessionFileOperations().listDirectChildren(dir)
            }
        }
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = FakeConnectivity(true),
            availableBytesProvider = { 128L * 1024L * 1024L },
            allowLocalHttpForTests = true,
            fileOps = throwingOps
        )
        val coordinator = StartupCleanupCoordinator()

        val first = coordinator.runIfNeeded(manager)
        assertNull(first)
        assertFalse("Coordinator must NOT mark completedCleanly when exception thrown", coordinator.isCompletedCleanly())
        assertTrue("Unexpected startup exception must flag cleanupNeedsRetry", manager.cleanupNeedsRetry.value)

        // Recovery succeeds on subsequent run
        throwOnList = false
        val second = coordinator.runIfNeeded(manager)
        assertTrue(second?.allCleaned == true)
        assertTrue(coordinator.isCompletedCleanly())
        assertFalse(manager.cleanupNeedsRetry.value)
    }
}
