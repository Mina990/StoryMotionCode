package com.storymotion.app

import com.google.firebase.Timestamp
import com.storymotion.app.data.remote.CatalogPage
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.remote.StoryCatalogSource
import com.storymotion.app.data.remote.UserDataSource
import com.storymotion.app.model.CatalogRecord
import com.storymotion.app.model.CatalogValidation
import com.storymotion.app.model.FavoriteRecord
import com.storymotion.app.model.ReadingProgress
import com.storymotion.app.model.StorySummary
import com.storymotion.app.model.UserPreferences
import com.storymotion.app.model.UserProfile
import com.storymotion.app.ui.library.LibraryCatalogProcessor
import com.storymotion.app.ui.library.LibraryStoryItem
import com.storymotion.app.ui.library.LibraryViewModel
import com.storymotion.app.ui.library.SortOption
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureTimeMillis

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogAndLibraryProcessorTest {

    private fun validStory(
        id: String,
        title: String = "Story $id",
        author: String? = null,
        category: String = "Adventure",
        language: String = "en",
        pageCount: Long = 8L,
        ratingCount: Long = 0L,
        ratingSum: Long = 0L,
        averageRating: Double = 0.0,
        createdSec: Long? = 1_700_000_000L,
        updatedSec: Long? = 1_700_000_100L
    ): StorySummary = StorySummary(
        id = id,
        title = title,
        author = author,
        category = category,
        language = language,
        coverUrl = "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/$id/cover.jpg",
        manifestUrl = "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/$id/manifest.json",
        version = 1L,
        pageCount = pageCount,
        durationMs = 45_000L,
        isPublished = true,
        ratingSum = ratingSum,
        ratingCount = ratingCount,
        averageRating = averageRating,
        createdAt = createdSec?.let { Timestamp(it, 0) },
        updatedAt = updatedSec?.let { Timestamp(it, 0) }
    )

    private class FakeConnectivity(initial: Boolean = true) : NetworkConnectivityChecker {
        val flow = MutableStateFlow(initial)
        override fun isOnlineNow(): Boolean = flow.value
        override fun observeConnectivity(): Flow<Boolean> = flow
    }

    private class FakeUserDataSource : UserDataSource {
        override fun observeUserProfile(userId: String): Flow<UserProfile?> = flowOf(null)
        override fun observeFavorites(userId: String): Flow<List<FavoriteRecord>> = flowOf(emptyList())
        override fun observeProgress(userId: String): Flow<List<ReadingProgress>> = flowOf(emptyList())
        override suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit> =
            Result.success(Unit)
    }

    @Test
    fun `catalog validation quarantines invalid unpublished or non-approved-cdn records`() {
        val valid = CatalogValidation.classify(validStory("lighthouse_signal"))
        assertTrue(valid is CatalogRecord.ValidStory)

        val unpublished = CatalogValidation.classify(validStory("draft_1").copy(isPublished = false))
        assertTrue(unpublished is CatalogRecord.InvalidRecord)

        val badCover = CatalogValidation.classify(
            validStory("bad_cover").copy(coverUrl = "http://insecure.example.com/cover.jpg")
        )
        assertTrue(badCover is CatalogRecord.InvalidRecord)

        val badManifest = CatalogValidation.classify(
            validStory("bad_manifest").copy(manifestUrl = "ftp://cdn.example.com/manifest.json")
        )
        assertTrue(badManifest is CatalogRecord.InvalidRecord)

        val badLang = CatalogValidation.classify(validStory("bad_lang").copy(language = "fr"))
        assertTrue(badLang is CatalogRecord.InvalidRecord)

        val zeroPages = CatalogValidation.classify(validStory("bad_pages").copy(pageCount = 0L))
        assertTrue(zeroPages is CatalogRecord.InvalidRecord)

        val badDocId = CatalogValidation.classify(validStory("bad doc id!"))
        assertTrue(badDocId is CatalogRecord.InvalidRecord)
    }

    @Test
    fun `strict CDN allowlist permits only exact StoryMotion raw githubusercontent main stories paths`() {
        // Approved v2/v3 versioned and v1 unversioned story asset paths on main branch
        assertTrue(
            CatalogValidation.isApprovedCdnUrl(
                "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/lighthouse_signal/versions/v002/manifest.json"
            )
        )
        assertTrue(
            CatalogValidation.isApprovedCdnUrl(
                "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/lighthouse_signal/story.json"
            )
        )
        // Rejected hosts, branches, commits, PR refs, root files, traversal & encoded bypasses
        val rejected = listOf(
            "https://github.com/Mina990/storymotion-cdn/raw/main/stories/lighthouse_signal/v002/manifest.json",
            "https://raw.githubusercontent.com.evil.com/Mina990/storymotion-cdn/main/stories/s1/manifest.json",
            "https://raw.githubusercontent.com/OtherUser/storymotion-cdn/main/stories/s1/manifest.json",
            "https://raw.githubusercontent.com/Mina990/other-repo/main/stories/s1/manifest.json",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/dev/stories/s1/manifest.json",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/refs/pull/42/head/stories/s1/manifest.json",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/0123456789abcdef/stories/s1/manifest.json",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/README.md",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/",
            "https://user:pass@raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/manifest.json",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/../evil/manifest.json",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/%2e%2e/evil/manifest.json",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/%252e%252e/manifest.json",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/./manifest.json",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories//s1/manifest.json",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/manifest.json?token=1",
            "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/manifest.json#frag",
            "http://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/s1/manifest.json",
            "https://raw.githubusercontent.com:8443/Mina990/storymotion-cdn/main/stories/s1/manifest.json"
        )
        rejected.forEach { url ->
            assertFalse("Expected URL to be rejected: $url", CatalogValidation.isApprovedCdnUrl(url))
        }

        assertFalse(
            CatalogValidation.isApprovedCdnUrl("http://127.0.0.1:8080/manifest.json", allowLocalHttpForTests = false)
        )
        assertTrue(
            CatalogValidation.isApprovedCdnUrl("http://127.0.0.1:8080/manifest.json", allowLocalHttpForTests = true)
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl("http://127.0.0.1:8080/s1/%2e%2e/manifest.json", allowLocalHttpForTests = true)
        )
    }

    @Test
    fun `userPreferences default schema map satisfies firestore rules schema contract`() {
        val prefsMap = UserPreferences().toMap()
        assertEquals(setOf("autoTurn", "narrationVolume", "sfxEnabled", "textScale"), prefsMap.keys)
        assertEquals(false, prefsMap["autoTurn"])
        assertEquals(true, prefsMap["sfxEnabled"])
        val vol = prefsMap["narrationVolume"] as Double
        val scale = prefsMap["textScale"] as Double
        assertTrue(vol in 0.0..1.0)
        assertTrue(scale in 0.8..2.0)

        val defaultProfile = com.storymotion.app.model.UserProfile(uid = "u1", displayName = "Reader", email = "r@example.com")
        assertFalse(defaultProfile.preferences.autoTurn)
        assertEquals(1.0, defaultProfile.preferences.narrationVolume, 0.0)
        assertTrue(defaultProfile.preferences.sfxEnabled)
        assertEquals(1.0, defaultProfile.preferences.textScale, 0.0)
    }

    @Test
    fun `topRated strictly excludes unrated stories even with stale rating values`() {
        val unratedZero = LibraryStoryItem(
            summary = validStory("unrated_a", ratingCount = 0L, averageRating = 0.0),
            isFavorite = false,
            progress = null
        )
        val unratedCorrupt = LibraryStoryItem(
            summary = validStory("unrated_b", ratingCount = 0L, averageRating = 9.9),
            isFavorite = false,
            progress = null
        )
        val ratedLower = LibraryStoryItem(
            summary = validStory("rated_low", ratingCount = 12L, ratingSum = 96L, averageRating = 8.0),
            isFavorite = false,
            progress = null
        )
        val ratedHigher = LibraryStoryItem(
            summary = validStory("rated_high", ratingCount = 4L, ratingSum = 38L, averageRating = 9.5),
            isFavorite = false,
            progress = null
        )

        val topRated = LibraryCatalogProcessor.topRatedStories(
            listOf(unratedZero, unratedCorrupt, ratedLower, ratedHigher)
        )
        assertEquals(listOf("rated_high", "rated_low"), topRated.map { it.summary.id })
    }

    @Test
    fun `recentlyAdded orders by createdAt descending with missing timestamps last`() {
        val items = listOf(
            LibraryStoryItem(validStory("no_ts", createdSec = null, updatedSec = null), false, null),
            LibraryStoryItem(validStory("older", createdSec = 100L, updatedSec = 500L), false, null),
            LibraryStoryItem(validStory("newest", createdSec = 300L, updatedSec = 300L), false, null),
            LibraryStoryItem(validStory("middle", createdSec = 200L, updatedSec = 200L), false, null)
        )
        val recent = LibraryCatalogProcessor.recentlyAddedStories(items)
        assertEquals(listOf("newest", "middle", "older", "no_ts"), recent.map { it.summary.id })
    }

    @Test
    fun `deriveCategories deduplicates case-insensitively and ignores blanks`() {
        val categories = LibraryCatalogProcessor.deriveCategories(
            listOf(
                validStory("1", category = " Mystery "),
                validStory("2", category = "mystery"),
                validStory("3", category = ""),
                validStory("4", category = "   "),
                validStory("5", category = "Bedtime")
            )
        )
        assertEquals(listOf("Bedtime", "Mystery"), categories)
    }

    @Test
    fun `filterAndSort handles search including nullable author category favorites and all 5 sort options`() {
        val a = LibraryStoryItem(
            validStory("a", title = "Alpha Wind", author = "Nadia Karim", category = "Nature", pageCount = 6L, ratingCount = 2L, averageRating = 7.0, createdSec = 100L),
            isFavorite = true,
            progress = null
        )
        val b = LibraryStoryItem(
            validStory("b", title = "Beacon Harbor", author = null, category = "Mystery", pageCount = 14L, ratingCount = 5L, averageRating = 9.2, createdSec = 300L),
            isFavorite = false,
            progress = null
        )
        val c = LibraryStoryItem(
            validStory("c", title = "Coral Cove", author = "Tariq Zayd", category = "Nature", pageCount = 10L, ratingCount = 0L, averageRating = 0.0, createdSec = 200L),
            isFavorite = true,
            progress = null
        )
        val all = listOf(a, b, c)

        assertEquals(
            listOf("c", "a"),
            LibraryCatalogProcessor.filterAndSort(all, "", "nature", favoritesOnly = true, SortOption.NEWEST)
                .map { it.summary.id }
        )
        assertEquals(
            listOf("a", "c"),
            LibraryCatalogProcessor.filterAndSort(all, "", "Nature", favoritesOnly = false, SortOption.OLDEST)
                .map { it.summary.id }
        )
        assertEquals(
            listOf("b", "a", "c"),
            LibraryCatalogProcessor.filterAndSort(all, "", null, favoritesOnly = false, SortOption.HIGHEST_RATED)
                .map { it.summary.id }
        )
        assertEquals(
            listOf("b", "c", "a"),
            LibraryCatalogProcessor.filterAndSort(all, "", null, favoritesOnly = false, SortOption.PAGE_COUNT)
                .map { it.summary.id }
        )
        assertEquals(
            listOf("a", "b", "c"),
            LibraryCatalogProcessor.filterAndSort(all, "", null, favoritesOnly = false, SortOption.TITLE)
                .map { it.summary.id }
        )
        assertEquals(
            listOf("b"),
            LibraryCatalogProcessor.filterAndSort(all, "harbor", null, favoritesOnly = false, SortOption.TITLE)
                .map { it.summary.id }
        )
        // Author present matches and nullable author does not crash
        assertEquals(
            listOf("a"),
            LibraryCatalogProcessor.filterAndSort(all, "karim", null, favoritesOnly = false, SortOption.TITLE)
                .map { it.summary.id }
        )
    }

    @Test
    fun `large catalog benchmark 1000 stories filters and sorts fast`() {
        val categories = listOf("Adventure", "Mystery", "Nature", "Folklore", "Sci-Fi")
        val thousand = (1..1000).map { idx ->
            val rated = idx % 3 != 0
            LibraryStoryItem(
                summary = validStory(
                    id = "story_%04d".format(idx),
                    title = if (idx % 20 == 0) "Moonlight Quest $idx" else "Tale Number $idx",
                    category = categories[idx % categories.size],
                    pageCount = ((idx % 18) + 4).toLong(),
                    ratingCount = if (rated) (idx % 40 + 1).toLong() else 0L,
                    averageRating = if (rated) ((idx % 10) + 1).toDouble().coerceAtMost(10.0) else 0.0,
                    createdSec = 1_700_000_000L + idx
                ),
                isFavorite = idx % 5 == 0,
                progress = null
            )
        }

        lateinit var filtered: List<LibraryStoryItem>
        val elapsedMs = measureTimeMillis {
            val top = LibraryCatalogProcessor.topRatedStories(thousand)
            assertEquals(10, top.size)
            assertTrue(top.all { it.summary.ratingCount > 0L })

            filtered = LibraryCatalogProcessor.filterAndSort(
                items = thousand,
                query = "Moonlight",
                selectedCategory = "Adventure",
                favoritesOnly = true,
                sortOption = SortOption.HIGHEST_RATED
            )
        }

        assertTrue("Expected fast processing on 1000 items, took ${elapsedMs}ms", elapsedMs < 1500L)
        assertTrue(filtered.isNotEmpty())
        assertTrue(filtered.all { it.isFavorite && it.summary.category == "Adventure" && it.summary.title.contains("Moonlight") })
    }

    @Test
    fun `libraryViewModel cursor pagination deduplicates guards concurrent loadMore and handles retry`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val s1 = CatalogRecord.ValidStory(validStory("s1", title = "Story One", createdSec = 100L))
            val s2 = CatalogRecord.ValidStory(validStory("s2", title = "Story Two", createdSec = 200L))
            val s3 = CatalogRecord.ValidStory(validStory("s3", title = "Story Three", createdSec = 300L))

            val page2Gate = CompletableDeferred<Unit>()
            var failPage2Once = true
            var page2Requests = 0

            val fakeCatalog = object : StoryCatalogSource {
                override suspend fun fetchPublishedCatalogPage(
                    pageSize: Int,
                    startAfterCursor: Any?
                ): Result<CatalogPage> {
                    return when (startAfterCursor) {
                        null -> Result.success(
                            CatalogPage(
                                records = listOf(s1, s2),
                                cursor = "cursor_page_1",
                                hasMoreServerPages = true
                            )
                        )
                        "cursor_page_1" -> {
                            page2Requests++
                            page2Gate.await()
                            if (failPage2Once) {
                                failPage2Once = false
                                Result.failure(RuntimeException("Transient page 2 error"))
                            } else {
                                Result.success(
                                    CatalogPage(
                                        // Include s2 again to prove deduplication across page boundaries
                                        records = listOf(s2, s3),
                                        cursor = "cursor_page_2",
                                        hasMoreServerPages = false
                                    )
                                )
                            }
                        }
                        else -> Result.success(CatalogPage(emptyList(), null, false))
                    }
                }

                override fun observePublishedStory(storyId: String): Flow<CatalogRecord?> = flowOf(null)
            }

            val vm = LibraryViewModel(
                currentUserId = "uid_1",
                storyRepositoryProvider = { fakeCatalog },
                userDataRepositoryProvider = { FakeUserDataSource() },
                connectivityChecker = FakeConnectivity(true),
                pageSize = 2,
                ioDispatcher = testDispatcher,
                defaultDispatcher = testDispatcher
            )

            val collectJob = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()

            assertFalse(vm.uiState.value.isLoading)
            assertEquals(2, vm.uiState.value.totalCatalogCount)
            assertTrue(vm.uiState.value.hasMoreServerPages)

            // Trigger concurrent loadMore calls while page 2 is suspended
            vm.loadMore()
            advanceTimeBy(10L)
            vm.loadMore()
            vm.loadMore()
            assertTrue(vm.uiState.value.isLoadingMore)

            page2Gate.complete(Unit)
            advanceUntilIdle()

            // Only 1 network fetch happened despite 3 concurrent calls
            assertEquals(1, page2Requests)
            assertFalse(vm.uiState.value.isLoadingMore)
            assertNotNull(vm.uiState.value.loadMoreError)
            assertEquals(2, vm.uiState.value.totalCatalogCount)

            // Retry page 2 and verify s2 deduplication + s3 addition + end of catalog
            vm.retryLoadMore()
            advanceUntilIdle()
            assertEquals(2, page2Requests)
            assertNull(vm.uiState.value.loadMoreError)
            assertFalse(vm.uiState.value.hasMoreServerPages)
            assertEquals(3, vm.uiState.value.totalCatalogCount)
            assertEquals(
                listOf("s3", "s2", "s1"),
                vm.uiState.value.visibleCatalogStories.map { it.summary.id }
            )

            // Verify offline session notice toggle
            vm.notifyOfflineSessionInterrupted()
            advanceUntilIdle()
            assertTrue(vm.uiState.value.offlineInterruptedNotice)
            vm.dismissOfflineInterruptedNotice()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.offlineInterruptedNotice)

            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `libraryViewModel uses one-time progress snapshot without attaching live progress listener or duplicating reads on navigation`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            var liveProgressCalls = 0
            var snapshotProgressCalls = 0
            var favoriteListenerCalls = 0
            val story = CatalogRecord.ValidStory(validStory("prog_story"))
            val spyCatalog = object : StoryCatalogSource {
                override suspend fun fetchPublishedCatalogPage(pageSize: Int, startAfterCursor: Any?): Result<CatalogPage> =
                    Result.success(CatalogPage(listOf(story), cursor = null, hasMoreServerPages = false))

                override fun observePublishedStory(storyId: String): Flow<CatalogRecord?> = flowOf(story)
            }
            val spyUserData = object : UserDataSource {
                override fun observeUserProfile(userId: String): Flow<UserProfile?> = flowOf(null)
                override fun observeFavorites(userId: String): Flow<List<FavoriteRecord>> {
                    favoriteListenerCalls++
                    return flowOf(emptyList())
                }
                override fun observeProgress(userId: String): Flow<List<ReadingProgress>> {
                    liveProgressCalls++
                    return flowOf(emptyList())
                }
                override suspend fun fetchProgressSnapshot(userId: String): List<ReadingProgress> {
                    snapshotProgressCalls++
                    return listOf(ReadingProgress(storyId = "prog_story", currentPage = 2L, completed = true))
                }
                override suspend fun fetchStoryProgress(userId: String, storyId: String): ReadingProgress? = null
                override suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit> =
                    Result.success(Unit)
            }

            val vm = LibraryViewModel(
                currentUserId = "uid_1",
                storyRepositoryProvider = { spyCatalog },
                userDataRepositoryProvider = { spyUserData },
                connectivityChecker = FakeConnectivity(true),
                ioDispatcher = testDispatcher,
                defaultDispatcher = testDispatcher
            )

            // Collect once (simulating initial Library screen entry), leave for >5s (simulating Settings navigation), then re-collect
            val firstVal = vm.uiState.first { !it.isLoading }
            assertEquals(true, firstVal.visibleCatalogStories.single().progress?.completed)
            advanceTimeBy(6_000L)
            val secondVal = vm.uiState.first { !it.isLoading }
            assertEquals(true, secondVal.visibleCatalogStories.single().progress?.completed)

            assertEquals("Phase 4/5 Library must never attach real-time progress listener", 0, liveProgressCalls)
            assertEquals("Progress snapshot must execute once per session in LibraryViewModel", 1, snapshotProgressCalls)
            assertTrue(favoriteListenerCalls >= 1)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `libraryViewModel refreshCatalog preserves loaded items and cursor on failure and recovers on retry`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val s1 = CatalogRecord.ValidStory(validStory("r1", title = "Dawn Harbor", createdSec = 100L))
            val s2 = CatalogRecord.ValidStory(validStory("r2", title = "Starlight Map", createdSec = 200L))
            var phase = 0
            val catalog = object : StoryCatalogSource {
                override suspend fun fetchPublishedCatalogPage(pageSize: Int, startAfterCursor: Any?): Result<CatalogPage> =
                    when (phase) {
                        0 -> Result.success(CatalogPage(listOf(s1), cursor = "c1", hasMoreServerPages = true))
                        1 -> Result.failure(RuntimeException("Temporary refresh outage"))
                        else -> Result.success(CatalogPage(listOf(s1, s2), cursor = "c2", hasMoreServerPages = false))
                    }

                override fun observePublishedStory(storyId: String): Flow<CatalogRecord?> = flowOf(null)
            }

            val vm = LibraryViewModel(
                currentUserId = "uid_1",
                storyRepositoryProvider = { catalog },
                userDataRepositoryProvider = { FakeUserDataSource() },
                connectivityChecker = FakeConnectivity(true),
                pageSize = 1,
                ioDispatcher = testDispatcher,
                defaultDispatcher = testDispatcher
            )

            val job = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.totalCatalogCount)
            assertTrue(vm.uiState.value.hasMoreServerPages)

            // Fail during refresh: existing items & pagination state must stay intact while refreshError surfaces
            phase = 1
            vm.refreshCatalog()
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.totalCatalogCount)
            assertTrue(vm.uiState.value.hasMoreServerPages)
            assertNotNull(vm.uiState.value.refreshError)
            assertNull(vm.uiState.value.error)

            // Recover on subsequent refresh
            phase = 2
            vm.refreshCatalog()
            advanceUntilIdle()
            assertEquals(2, vm.uiState.value.totalCatalogCount)
            assertNull(vm.uiState.value.refreshError)
            assertFalse(vm.uiState.value.hasMoreServerPages)
            job.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `libraryViewModel retryCatalog cancels active initial and loadMore requests and tracks telemetry`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val s1 = CatalogRecord.ValidStory(validStory("c1", title = "Lantern One", createdSec = 100L))
            val s2 = CatalogRecord.ValidStory(validStory("c2", title = "Lantern Two", createdSec = 200L))
            val suspendedPage2 = CompletableDeferred<Unit>()
            var initialCalls = 0
            val catalog = object : StoryCatalogSource {
                override suspend fun fetchPublishedCatalogPage(pageSize: Int, startAfterCursor: Any?): Result<CatalogPage> {
                    if (startAfterCursor == null) {
                        initialCalls++
                        return Result.success(CatalogPage(listOf(s1), cursor = "cur_1", hasMoreServerPages = true))
                    }
                    suspendedPage2.await()
                    return Result.success(CatalogPage(listOf(s2), cursor = null, hasMoreServerPages = false))
                }

                override fun observePublishedStory(storyId: String): Flow<CatalogRecord?> = flowOf(null)
            }

            val vm = LibraryViewModel(
                currentUserId = "uid_1",
                storyRepositoryProvider = { catalog },
                userDataRepositoryProvider = { FakeUserDataSource() },
                connectivityChecker = FakeConnectivity(true),
                pageSize = 1,
                ioDispatcher = testDispatcher,
                defaultDispatcher = testDispatcher
            )

            val collectJob = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()

            // Start loadMore and leave it suspended in-flight
            vm.loadMore()
            advanceTimeBy(10L)
            assertTrue(vm.uiState.value.isLoadingMore)

            // retryCatalog must cancel the active loadMore request immediately and increment cancelledRequests
            vm.retryCatalog()
            assertTrue(vm.telemetrySnapshot.value.cancelledRequests >= 1)
            advanceUntilIdle()

            assertEquals(2, initialCalls)
            assertEquals(1, vm.uiState.value.totalCatalogCount)
            assertEquals(2, vm.telemetrySnapshot.value.initialRequests)
            assertEquals(1, vm.telemetrySnapshot.value.loadMoreRequests)
            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `libraryViewModel distinguishes failed progress snapshot from empty and marks capped collections`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        try {
            val story = CatalogRecord.ValidStory(validStory("s_cov"))
            val catalog = object : StoryCatalogSource {
                override suspend fun fetchPublishedCatalogPage(pageSize: Int, startAfterCursor: Any?): Result<CatalogPage> =
                    Result.success(CatalogPage(listOf(story), cursor = null, hasMoreServerPages = false))

                override fun observePublishedStory(storyId: String): Flow<CatalogRecord?> = flowOf(story)
            }
            var failSnapshot = true
            val cappedUserData = object : UserDataSource {
                override fun observeUserProfile(userId: String): Flow<UserProfile?> = flowOf(null)
                override fun observeFavorites(userId: String): Flow<List<FavoriteRecord>> = flowOf(
                    (1..200).map { FavoriteRecord(storyId = "fav_$it") }
                )
                override fun observeProgress(userId: String): Flow<List<ReadingProgress>> = flowOf(emptyList())
                override suspend fun fetchProgressSnapshotResult(
                    userId: String,
                    forceRefresh: Boolean
                ): Result<com.storymotion.app.data.remote.ProgressSnapshotResult> {
                    return if (failSnapshot) {
                        Result.failure(RuntimeException("Progress snapshot permission/network failure"))
                    } else {
                        Result.success(
                            com.storymotion.app.data.remote.ProgressSnapshotResult(
                                itemsByStoryId = mapOf(
                                    "s_cov" to ReadingProgress(storyId = "s_cov", currentPage = 2L, completed = false)
                                ),
                                isComplete = false
                            )
                        )
                    }
                }
                override suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit> =
                    Result.success(Unit)
            }

            val vm = LibraryViewModel(
                currentUserId = "uid_1",
                storyRepositoryProvider = { catalog },
                userDataRepositoryProvider = { cappedUserData },
                connectivityChecker = FakeConnectivity(true),
                ioDispatcher = testDispatcher,
                defaultDispatcher = testDispatcher
            )

            val job = backgroundScope.launch { vm.uiState.collect {} }
            advanceUntilIdle()

            assertTrue(vm.uiState.value.progressSnapshotFailed)
            assertTrue(vm.uiState.value.isFavoritesCapped)
            assertEquals(1, vm.telemetrySnapshot.value.progressSnapshotFetches)
            assertEquals(1, vm.telemetrySnapshot.value.progressSnapshotFailures)

            // Retry progress snapshot -> recovers and surfaces capped disclosure
            failSnapshot = false
            vm.retryProgressSnapshot()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.progressSnapshotFailed)
            assertTrue(vm.uiState.value.isProgressCapped)
            assertEquals(2L, vm.uiState.value.visibleCatalogStories.single().progress?.currentPage)
            assertEquals(2, vm.telemetrySnapshot.value.progressSnapshotFetches)
            assertEquals(1, vm.telemetrySnapshot.value.progressSnapshotFailures)
            job.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }
}
