package com.storymotion.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.firestore.FirebaseFirestoreException
import com.storymotion.app.data.remote.AuthRepository
import com.storymotion.app.data.remote.BoundedProgressSessionCache
import com.storymotion.app.data.remote.CachedStoryLookup
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.remote.OperationType
import com.storymotion.app.data.remote.ProgressSnapshotResult
import com.storymotion.app.data.remote.StoryCatalogSource
import com.storymotion.app.data.remote.StoryProgressResult
import com.storymotion.app.data.remote.UserDataRepository
import com.storymotion.app.data.remote.UserDataSource
import com.storymotion.app.data.remote.buildFirestoreErrorDiagnosticsJson
import com.storymotion.app.data.remote.sanitizeDiagnosticsMessage
import com.storymotion.app.data.remote.sanitizeDiagnosticsPath
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.model.CatalogRecord
import com.storymotion.app.model.FavoriteRecord
import com.storymotion.app.model.ReadingProgress
import com.storymotion.app.model.StorySummary
import com.storymotion.app.model.UserProfile
import com.storymotion.app.ui.details.StoryDetailsLoadState
import com.storymotion.app.ui.details.StoryDetailsProgressState
import com.storymotion.app.ui.details.StoryDetailsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UserDataRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeConnectivity(initial: Boolean = true) : NetworkConnectivityChecker {
        val flow = MutableStateFlow(initial)
        override fun isOnlineNow(): Boolean = flow.value
        override fun observeConnectivity(): Flow<Boolean> = flow
    }

    @Test
    fun `boundedProgressSessionCache serves complete misses locally below cap and requires remote lookup at cap`() {
        val cache = BoundedProgressSessionCache(maxSubcollectionDocs = 200)

        assertNull(cache.getSnapshotIfPresent("uid_1"))
        assertEquals(CachedStoryLookup.RequiresRemoteLookup, cache.lookupStory("uid_1", "story_missing"))

        val completeSnap = cache.putSnapshot(
            userId = "uid_1",
            items = listOf(
                ReadingProgress(storyId = "story_1", currentPage = 2L, positionMs = 2000L, durationMs = 5000L, completed = false)
            ),
            rawDocumentCount = 1
        )
        assertTrue(completeSnap.isComplete)
        assertFalse(completeSnap.fromCache)

        val hitSnap = cache.getSnapshotIfPresent("uid_1")
        assertNotNull(hitSnap)
        assertTrue(hitSnap!!.fromCache)
        assertEquals(CachedStoryLookup.Hit(ReadingProgress(storyId = "story_1", currentPage = 2L, positionMs = 2000L, durationMs = 5000L, completed = false)), cache.lookupStory("uid_1", "story_1"))
        assertEquals(CachedStoryLookup.CompleteMiss, cache.lookupStory("uid_1", "never_read"))

        // At 200 docs (capped): unknown story ID must require remote single-doc lookup
        val twoHundred = (1..200).map { idx ->
            ReadingProgress(storyId = "story_$idx", currentPage = 1L, durationMs = 1000L)
        }
        val cappedSnap = cache.putSnapshot(
            userId = "uid_200",
            items = twoHundred,
            rawDocumentCount = 200
        )
        assertFalse(cappedSnap.isComplete)
        assertTrue(cache.lookupStory("uid_200", "story_10") is CachedStoryLookup.Hit)
        assertEquals(CachedStoryLookup.RequiresRemoteLookup, cache.lookupStory("uid_200", "story_205"))

        // Upsert & evict mutate only the targeted story for the targeted user
        val updated205 = ReadingProgress(storyId = "story_205", currentPage = 3L, positionMs = 1200L, durationMs = 4000L, completed = false)
        cache.upsertIfUserCached("uid_200", updated205)
        assertEquals(CachedStoryLookup.Hit(updated205), cache.lookupStory("uid_200", "story_205"))
        cache.evictStoryIfUserCached("uid_200", "story_205")
        assertEquals(CachedStoryLookup.RequiresRemoteLookup, cache.lookupStory("uid_200", "story_205"))

        // Account isolation & selective vs global invalidation
        cache.invalidate("uid_1")
        assertNull(cache.getSnapshotIfPresent("uid_1"))
        assertNotNull(cache.getSnapshotIfPresent("uid_200"))

        cache.invalidate(null)
        assertNull(cache.getSnapshotIfPresent("uid_200"))

        val metrics = cache.metricsSnapshot()
        assertEquals(2, metrics.progressSnapshotFetches)
        assertEquals(2, metrics.progressSnapshotCacheHits)
        assertEquals(3, metrics.storyProgressCacheHits)
        assertEquals(1, metrics.storyProgressCacheCompleteMisses)
    }

    @Test
    fun `storyDetailsViewModel handles Error, NotStarted, Loaded, retryProgress forceRefresh, and favorites beyond 200`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val sessionsDir = tempFolder.newFolder("details_vm_sessions")
            val manager = StorySessionManager(
                sessionsRootDir = sessionsDir,
                legacyFilesRootDir = null,
                okHttpClient = OkHttpClient(),
                connectivityChecker = FakeConnectivity(true),
                allowLocalHttpForTests = true
            )
            val targetStoryId = "story_205"
            val summary = StorySummary(
                id = targetStoryId,
                title = "Beyond Cap Chronicle",
                category = "Mystery",
                language = "en",
                coverUrl = "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/$targetStoryId/cover.jpg",
                manifestUrl = "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/$targetStoryId/manifest.json",
                pageCount = 4L,
                durationMs = 12_000L,
                isPublished = true
            )
            val catalog = object : StoryCatalogSource {
                override suspend fun fetchPublishedCatalogPage(pageSize: Int, startAfterCursor: Any?) =
                    Result.success(com.storymotion.app.data.remote.CatalogPage(emptyList(), null, false))

                override fun observePublishedStory(storyId: String): Flow<CatalogRecord?> =
                    flowOf(CatalogRecord.ValidStory(summary))
            }

            val forceRefreshCalls = mutableListOf<Boolean>()
            val invalidatedUids = mutableListOf<String?>()
            var nextProgressResult: StoryProgressResult =
                StoryProgressResult.LoadError("Simulated network outage")
            val favoriteDocFlow = MutableStateFlow(true)

            val fakeUserData = object : UserDataSource {
                override fun observeUserProfile(userId: String): Flow<UserProfile?> = flowOf(null)

                // Simulate >200 favorites where story_205 is NOT inside the first 200 list
                override fun observeFavorites(userId: String): Flow<List<FavoriteRecord>> = flowOf(
                    (1..200).map { FavoriteRecord(storyId = "fav_$it") }
                )

                // Direct 1-doc listener MUST reflect story_205 regardless of the 200-doc cap
                override fun observeStoryFavorite(userId: String, storyId: String): Flow<Boolean> {
                    assertEquals(targetStoryId, storyId)
                    return favoriteDocFlow
                }

                override fun observeProgress(userId: String): Flow<List<ReadingProgress>> = flowOf(emptyList())

                override suspend fun fetchProgressSnapshotResult(
                    userId: String,
                    forceRefresh: Boolean
                ): Result<ProgressSnapshotResult> =
                    Result.success(ProgressSnapshotResult(emptyMap(), isComplete = false))

                override suspend fun fetchStoryProgressResult(
                    userId: String,
                    storyId: String,
                    forceRefresh: Boolean
                ): StoryProgressResult {
                    forceRefreshCalls += forceRefresh
                    return nextProgressResult
                }

                override fun invalidateProgressCache(userId: String?) {
                    invalidatedUids += userId
                }

                override suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit> =
                    Result.success(Unit)
            }

            val vm = StoryDetailsViewModel(
                storyId = targetStoryId,
                currentUserId = "uid_1",
                storyRepositoryProvider = { catalog },
                userDataRepositoryProvider = { fakeUserData },
                storySessionManager = manager,
                connectivityChecker = FakeConnectivity(true),
                ioDispatcher = dispatcher
            )

            val collectJob = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()

            // Initial failure must produce Error (never fake NotStarted) and still reflect 1-doc favorite beyond 200
            val errAvailable = vm.uiState.value.loadState as StoryDetailsLoadState.Available
            assertTrue(errAvailable.progressState is StoryDetailsProgressState.Error)
            assertTrue("Direct single-doc favorite beyond 200 must stay true", errAvailable.isFavorite)
            assertEquals(listOf(false), forceRefreshCalls)

            // Retry progress: forces remote refresh and recovers to Loaded
            val recoveredProgress = ReadingProgress(
                storyId = targetStoryId,
                currentPage = 3L,
                positionMs = 7_500L,
                durationMs = 12_000L,
                completed = false
            )
            nextProgressResult = StoryProgressResult.Found(recoveredProgress)
            vm.retryProgress()
            advanceUntilIdle()

            val loadedAvailable = vm.uiState.value.loadState as StoryDetailsLoadState.Available
            assertEquals(StoryDetailsProgressState.Loaded(recoveredProgress), loadedAvailable.progressState)
            assertEquals(listOf(false, true), forceRefreshCalls)

            // Confirmed absent record (NotFound) maps cleanly to NotStarted
            nextProgressResult = StoryProgressResult.NotFound
            vm.retryLoad()
            advanceUntilIdle()

            val notStartedAvailable = vm.uiState.value.loadState as StoryDetailsLoadState.Available
            assertEquals(StoryDetailsProgressState.NotStarted, notStartedAvailable.progressState)
            assertEquals(listOf("uid_1"), invalidatedUids)
            assertEquals(listOf(false, true, true), forceRefreshCalls)

            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `firestoreErrorHandler redacts emails UIDs and paths without logging PII`() {
        val uid = "SecretUid987654"
        val email = "reader.private@example.com"

        assertEquals(
            "users/<uid>/progress/story_1",
            sanitizeDiagnosticsPath("users/$uid/progress/story_1", uidToScrub = uid)
        )
        assertEquals(
            "Forbidden for <redacted-email> on <uid>",
            sanitizeDiagnosticsMessage("Forbidden for $email on $uid", uidToScrub = uid)
        )

        val firestoreException = FirebaseFirestoreException(
            "PERMISSION_DENIED for $email accessing users/$uid/favorites",
            FirebaseFirestoreException.Code.PERMISSION_DENIED
        )
        val rawJson = buildFirestoreErrorDiagnosticsJson(
            exception = firestoreException,
            operationType = OperationType.GET,
            path = "users/$uid/favorites",
            isSignedIn = true,
            emailVerified = true,
            hasTenant = false,
            providerIds = listOf("google.com"),
            uidToScrub = uid
        )

        assertFalse("Raw email must never appear in diagnostics JSON", rawJson.contains(email))
        assertFalse("Raw UID must never appear in diagnostics JSON", rawJson.contains(uid))
        assertFalse("tenantId field must be omitted", rawJson.contains("tenantId"))

        val parsed = JSONObject(rawJson)
        assertEquals("PERMISSION_DENIED", parsed.getString("errorCode"))
        assertEquals("users/<uid>/favorites", parsed.getString("path"))
        assertEquals("get", parsed.getString("operationType"))
        val authInfo = parsed.getJSONObject("authInfo")
        assertTrue(authInfo.getBoolean("isSignedIn"))
        assertTrue(authInfo.getBoolean("emailVerified"))
        assertFalse(authInfo.getBoolean("hasTenant"))
        assertFalse(authInfo.has("email"))
        assertFalse(authInfo.has("uid"))
    }

    @Test
    fun `authRepository resolveWebClientId safely returns null when google-services string is absent`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = AuthRepository { error("FirebaseAuth not needed for resolveWebClientId check") }
        val resolved = repo.resolveWebClientId(context)
        // google-services.json is gitignored in clean CI checkouts; if absent it returns null cleanly without crashing.
        val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        if (resId == 0) {
            assertNull(resolved)
        } else {
            assertEquals(context.getString(resId).trim().ifEmpty { null }, resolved)
        }
    }

    @Test
    fun `validateProgressInputs enforces story pageCount durationMs and completion bounds`() {
        UserDataRepository.validateProgressInputs(
            storyId = "lighthouse_signal",
            currentPage = 2L,
            positionMs = 8400L,
            durationMs = 8400L,
            completed = true,
            storyPageCount = 3L
        )
        UserDataRepository.validateProgressInputs(
            storyId = "lighthouse_signal",
            currentPage = 3L,
            positionMs = 4000L,
            durationMs = 8400L,
            completed = true,
            storyPageCount = 3L
        )
        assertTrue(
            runCatching {
                UserDataRepository.validateProgressInputs(
                    storyId = "lighthouse_signal",
                    currentPage = 4L,
                    positionMs = 1000L,
                    durationMs = 8400L,
                    completed = false,
                    storyPageCount = 3L
                )
            }.isFailure
        )
        assertTrue(
            runCatching {
                UserDataRepository.validateProgressInputs(
                    storyId = "lighthouse_signal",
                    currentPage = 1L,
                    positionMs = 1000L,
                    durationMs = 8400L,
                    completed = true,
                    storyPageCount = 3L
                )
            }.isFailure
        )
        assertTrue(
            runCatching {
                UserDataRepository.validateProgressInputs(
                    storyId = "lighthouse_signal",
                    currentPage = 1L,
                    positionMs = 9000L,
                    durationMs = 8400L,
                    completed = false,
                    storyPageCount = 3L
                )
            }.isFailure
        )
    }
}
