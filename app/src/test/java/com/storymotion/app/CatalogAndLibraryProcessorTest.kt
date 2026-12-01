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
import com.storymotion.app.model.UserProfile
import com.storymotion.app.ui.library.LibraryCatalogProcessor
import com.storymotion.app.ui.library.LibraryStoryItem
import com.storymotion.app.ui.library.LibraryViewModel
import com.storymotion.app.ui.library.SortOption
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
    fun `strict CDN allowlist permits only exact StoryMotion raw githubusercontent repo`() {
        assertTrue(
            CatalogValidation.isApprovedCdnUrl(
                "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/lighthouse_signal/v002/manifest.json"
            )
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl(
                "https://github.com/Mina990/storymotion-cdn/raw/main/stories/lighthouse_signal/v002/manifest.json"
            )
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl(
                "https://raw.githubusercontent.com/OtherUser/storymotion-cdn/main/manifest.json"
            )
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl(
                "https://raw.githubusercontent.com/Mina990/other-repo/main/manifest.json"
            )
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl(
                "https://user:pass@raw.githubusercontent.com/Mina990/storymotion-cdn/main/manifest.json"
            )
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl(
                "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/../evil/manifest.json"
            )
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl(
                "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main//manifest.json"
            )
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl(
                "http://raw.githubusercontent.com/Mina990/storymotion-cdn/main/manifest.json"
            )
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl(
                "https://raw.githubusercontent.com:8443/Mina990/storymotion-cdn/main/manifest.json"
            )
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl("http://127.0.0.1:8080/manifest.json", allowLocalHttpForTests = false)
        )
        assertTrue(
            CatalogValidation.isApprovedCdnUrl("http://127.0.0.1:8080/manifest.json", allowLocalHttpForTests = true)
        )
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
}
