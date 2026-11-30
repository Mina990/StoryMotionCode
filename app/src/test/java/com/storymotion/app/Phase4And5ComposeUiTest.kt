package com.storymotion.app

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.storymotion.app.data.local.AppLanguage
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.model.IntegrityCoverage
import com.storymotion.app.model.NormalizedPage
import com.storymotion.app.model.NormalizedStoryManifest
import com.storymotion.app.model.NormalizedWord
import com.storymotion.app.model.StorySummary
import com.storymotion.app.ui.library.LibraryStoryItem
import com.storymotion.app.ui.library.StoryGridCard
import com.storymotion.app.ui.readergate.ReaderEntryGateScreen
import com.storymotion.app.ui.theme.StoryMotionTheme
import com.storymotion.app.util.LocaleHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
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
class Phase4And5ComposeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeConnectivity(initial: Boolean = true) : NetworkConnectivityChecker {
        val state = MutableStateFlow(initial)
        override fun isOnlineNow(): Boolean = state.value
        override fun observeConnectivity(): Flow<Boolean> = state
    }

    @Test
    fun `storyCard renders Unrated badge without New badge when ratingCount is zero`() {
        val unratedItem = LibraryStoryItem(
            summary = StorySummary(
                id = "unrated_story",
                title = "Silent Harbor",
                category = "Mystery",
                language = "en",
                coverUrl = "https://example.com/cover.jpg",
                manifestUrl = "https://example.com/manifest.json",
                pageCount = 5L,
                durationMs = 12_000L,
                isPublished = true,
                ratingCount = 0L,
                averageRating = 0.0
            ),
            isFavorite = false,
            progress = null
        )

        var clicked = false
        composeRule.setContent {
            StoryMotionTheme {
                StoryGridCard(
                    item = unratedItem,
                    onClick = { clicked = true }
                )
            }
        }

        composeRule.onNodeWithText("Silent Harbor").assertIsDisplayed()
        composeRule.onNodeWithText("Unrated").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("New").fetchSemanticsNodes().size)

        composeRule.onNodeWithTag("story_card_unrated_story").performClick()
        assertTrue(clicked)
    }

    @Test
    fun `readerEntryGate blocks unready session and cleans up on close`() {
        val sessionsDir = tempFolder.newFolder("gate_sessions")
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = FakeConnectivity(true),
            allowLocalHttpForTests = true
        )

        var closed = false
        composeRule.setContent {
            StoryMotionTheme {
                ReaderEntryGateScreen(
                    sessionId = "non_existent_session",
                    sessionManager = manager,
                    onCloseAndReturn = { closed = true }
                )
            }
        }

        composeRule.onNodeWithTag("reader_gate_blocked_card").assertIsDisplayed()
        composeRule.onNodeWithTag("reader_gate_blocked_exit_button").performClick()
        composeRule.waitUntil(3000L) { closed }
        assertTrue(closed)
    }

    @Test
    fun `localeHelper resolves Arabic strings and RTL LayoutDirection cleanly`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val arContext = LocaleHelper.applyLocaleToContext(baseContext, AppLanguage.ARABIC)
        val enContext = LocaleHelper.applyLocaleToContext(baseContext, AppLanguage.ENGLISH)

        assertEquals("المكتبة", arContext.getString(R.string.library_title))
        assertEquals("غير مُقيّمة", arContext.getString(R.string.rating_unrated))
        assertEquals("Library", enContext.getString(R.string.library_title))
        assertEquals(LayoutDirection.Rtl, LocaleHelper.resolvedLayoutDirection(AppLanguage.ARABIC))
        assertEquals(LayoutDirection.Ltr, LocaleHelper.resolvedLayoutDirection(AppLanguage.ENGLISH))

        var capturedDirection: LayoutDirection? = null
        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LocaleHelper.resolvedLayoutDirection(AppLanguage.ARABIC)
            ) {
                capturedDirection = LocalLayoutDirection.current
                StoryMotionTheme {
                    StoryGridCard(
                        item = LibraryStoryItem(
                            summary = StorySummary(
                                id = "ar_story",
                                title = "قمر البحر",
                                category = "خيال",
                                language = "ar",
                                pageCount = 4L
                            ),
                            isFavorite = false,
                            progress = null
                        ),
                        onClick = {}
                    )
                }
            }
        }
        assertEquals(LayoutDirection.Rtl, capturedDirection)
        composeRule.onNodeWithText("قمر البحر").assertIsDisplayed()
    }
}
