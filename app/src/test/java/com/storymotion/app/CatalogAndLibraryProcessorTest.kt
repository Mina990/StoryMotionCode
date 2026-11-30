package com.storymotion.app

import com.google.firebase.Timestamp
import com.storymotion.app.model.CatalogRecord
import com.storymotion.app.model.CatalogValidation
import com.storymotion.app.model.StorySummary
import com.storymotion.app.ui.library.LibraryCatalogProcessor
import com.storymotion.app.ui.library.LibraryStoryItem
import com.storymotion.app.ui.library.SortOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.system.measureTimeMillis

class CatalogAndLibraryProcessorTest {

    private fun validStory(
        id: String,
        title: String = "Story $id",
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

    @Test
    fun `catalog validation quarantines invalid unpublished or non-https records`() {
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
    fun `filterAndSort handles search category favorites and all 5 sort options`() {
        val a = LibraryStoryItem(
            validStory("a", title = "Alpha Wind", category = "Nature", pageCount = 6L, ratingCount = 2L, averageRating = 7.0, createdSec = 100L),
            isFavorite = true,
            progress = null
        )
        val b = LibraryStoryItem(
            validStory("b", title = "Beacon Harbor", category = "Mystery", pageCount = 14L, ratingCount = 5L, averageRating = 9.2, createdSec = 300L),
            isFavorite = false,
            progress = null
        )
        val c = LibraryStoryItem(
            validStory("c", title = "Coral Cove", category = "Nature", pageCount = 10L, ratingCount = 0L, averageRating = 0.0, createdSec = 200L),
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
}
