package com.storymotion.app

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.core.app.ApplicationProvider
import com.storymotion.app.data.local.AppLanguage
import com.storymotion.app.data.local.UserPreferencesDataStore
import com.storymotion.app.data.remote.AuthSignOutPort
import com.storymotion.app.data.remote.CatalogPage
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.remote.StoryCatalogSource
import com.storymotion.app.data.remote.UserDataSource
import com.storymotion.app.data.session.NioSessionFileOperations
import com.storymotion.app.data.session.SafeDeleteOutcome
import com.storymotion.app.data.session.SessionFileOperations
import com.storymotion.app.data.session.SessionPreparationState
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.model.CatalogRecord
import com.storymotion.app.model.FavoriteRecord
import com.storymotion.app.model.ReadingProgress
import com.storymotion.app.model.StorySummary
import com.storymotion.app.model.UserProfile
import com.storymotion.app.ui.details.StoryDetailsScreen
import com.storymotion.app.ui.details.StoryDetailsViewModel
import com.storymotion.app.ui.library.LibraryScreen
import com.storymotion.app.ui.library.LibraryStoryItem
import com.storymotion.app.ui.library.LibraryViewModel
import com.storymotion.app.ui.library.StoryGridCard
import com.storymotion.app.ui.readergate.ReaderEntryGateScreen
import com.storymotion.app.ui.settings.SettingsScreen
import com.storymotion.app.ui.settings.SettingsViewModel
import com.storymotion.app.ui.theme.StoryMotionTheme
import com.storymotion.app.util.LocaleHelper
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4And5ComposeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private val routes = ConcurrentHashMap<String, RoutePayload>()

    private data class RoutePayload(
        val bytes: ByteArray,
        val delayChunkMs: Long = 0L
    )

    private class FakeConnectivity(initial: Boolean = true) : NetworkConnectivityChecker {
        val state = MutableStateFlow(initial)
        override fun isOnlineNow(): Boolean = state.value
        override fun observeConnectivity(): Flow<Boolean> = state
    }

    private class FakeStoryCatalog(
        private val stories: List<StorySummary>
    ) : StoryCatalogSource {
        override suspend fun fetchPublishedCatalogPage(
            pageSize: Int,
            startAfterCursor: Any?
        ): Result<CatalogPage> = Result.success(
            CatalogPage(
                records = stories.map { CatalogRecord.ValidStory(it) },
                cursor = null,
                hasMoreServerPages = false
            )
        )

        override fun observePublishedStory(storyId: String): Flow<CatalogRecord?> =
            flowOf(stories.firstOrNull { it.id == storyId }?.let { CatalogRecord.ValidStory(it) })
    }

    private class FakeUserData(
        progressList: List<ReadingProgress> = emptyList(),
        favoritesList: List<FavoriteRecord> = emptyList(),
        private val profile: UserProfile = UserProfile(
            displayName = "Mina Reader",
            email = "mina@example.com"
        )
    ) : UserDataSource {
        private val progressFlow = MutableStateFlow(progressList)
        private val favoritesFlow = MutableStateFlow(favoritesList)

        override fun observeUserProfile(userId: String): Flow<UserProfile?> = flowOf(profile)
        override fun observeFavorites(userId: String): Flow<List<FavoriteRecord>> = favoritesFlow
        override fun observeProgress(userId: String): Flow<List<ReadingProgress>> = progressFlow
        override suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit> {
            favoritesFlow.value = if (makeFavorite) {
                favoritesFlow.value + FavoriteRecord(storyId = storyId)
            } else {
                favoritesFlow.value.filterNot { it.storyId == storyId }
            }
            return Result.success(Unit)
        }
    }

    private class FakeAuthPort : AuthSignOutPort {
        var signOutCalled = false
        override suspend fun signOut(context: Context) {
            signOutCalled = true
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun fakeJpeg(size: Int = 64): ByteArray = ByteArray(size) { idx ->
        when (idx) {
            0 -> 0xFF.toByte()
            1 -> 0xD8.toByte()
            2 -> 0xFF.toByte()
            3 -> 0xE0.toByte()
            else -> (idx and 0x7F).toByte()
        }
    }

    private fun fakeMp3(size: Int = 128): ByteArray = ByteArray(size) { idx ->
        when (idx) {
            0 -> 'I'.code.toByte()
            1 -> 'D'.code.toByte()
            2 -> '3'.code.toByte()
            else -> ((idx * 7) and 0x7F).toByte()
        }
    }

    private fun fakeWebp(size: Int = 64): ByteArray = ByteArray(size) { idx ->
        when (idx) {
            0 -> 'R'.code.toByte()
            1 -> 'I'.code.toByte()
            2 -> 'F'.code.toByte()
            3 -> 'F'.code.toByte()
            8 -> 'W'.code.toByte()
            9 -> 'E'.code.toByte()
            10 -> 'B'.code.toByte()
            11 -> 'P'.code.toByte()
            else -> (idx and 0x3F).toByte()
        }
    }

    @Before
    fun setUpServer() {
        routes.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val payload = routes[exchange.requestURI.path]
            if (payload == null) {
                val msg = "Not found".toByteArray()
                exchange.sendResponseHeaders(404, msg.size.toLong())
                exchange.responseBody.use { it.write(msg) }
                return@createContext
            }
            exchange.sendResponseHeaders(200, payload.bytes.size.toLong())
            exchange.responseBody.use { out ->
                if (payload.delayChunkMs > 0L) {
                    val half = (payload.bytes.size / 2).coerceAtLeast(1)
                    out.write(payload.bytes, 0, half)
                    out.flush()
                    Thread.sleep(payload.delayChunkMs)
                    if (payload.bytes.size > half) {
                        out.write(payload.bytes, half, payload.bytes.size - half)
                    }
                } else {
                    out.write(payload.bytes)
                }
            }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDownServer() {
        server.stop(0)
    }

    private fun registerV3Story(
        prefix: String,
        storyId: String,
        title: String,
        category: String,
        narrationDelayMs: Long = 0L
    ): StorySummary {
        val cover = fakeWebp(80)
        val narration = fakeMp3(256)
        val page1 = fakeJpeg(120)
        val manifest = """
            {
              "schemaVersion": 3,
              "storyId": "$storyId",
              "version": 1,
              "title": "$title",
              "language": "en",
              "totalDurationMs": 3000,
              "narration": {
                "file": "narration.mp3",
                "sha256": "${sha256Hex(narration)}",
                "sizeBytes": ${narration.size},
                "mimeType": "audio/mpeg",
                "role": "narration"
              },
              "cover": {
                "file": "cover.webp",
                "sha256": "${sha256Hex(cover)}",
                "sizeBytes": ${cover.size},
                "mimeType": "image/webp",
                "role": "cover",
                "width": 700,
                "height": 1000
              },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 3000,
                  "primaryImage": {
                    "file": "images/page_001.jpg",
                    "sha256": "${sha256Hex(page1)}",
                    "sizeBytes": ${page1.size},
                    "mimeType": "image/jpeg",
                    "role": "page_primary_image"
                  },
                  "words": [{ "text": "Hello", "startMs": 0, "endMs": 800 }]
                }
              ]
            }
        """.trimIndent()
        routes["$prefix/manifest.json"] = RoutePayload(manifest.toByteArray())
        routes["$prefix/cover.webp"] = RoutePayload(cover)
        routes["$prefix/narration.mp3"] = RoutePayload(narration, delayChunkMs = narrationDelayMs)
        routes["$prefix/images/page_001.jpg"] = RoutePayload(page1)

        return StorySummary(
            id = storyId,
            title = title,
            category = category,
            language = "en",
            coverUrl = "$baseUrl$prefix/cover.webp",
            manifestUrl = "$baseUrl$prefix/manifest.json",
            version = 1L,
            pageCount = 1L,
            durationMs = 3000L,
            isPublished = true
        )
    }

    @Test
    fun `storyCard renders Unrated badge without New badge when ratingCount is zero`() {
        val unratedItem = LibraryStoryItem(
            summary = StorySummary(
                id = "unrated_story",
                title = "Silent Harbor",
                category = "Mystery",
                language = "en",
                coverUrl = "$baseUrl/missing/cover.jpg",
                manifestUrl = "$baseUrl/missing/manifest.json",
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
        val sessionsDir = tempFolder.newFolder("gate_sessions_blocked")
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = FakeConnectivity(true),
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true
        )

        var closed = false
        composeRule.setContent {
            StoryMotionTheme {
                ReaderEntryGateScreen(
                    sessionId = "non_existent_session",
                    currentUserId = "uid_1",
                    sessionManager = manager,
                    connectivityChecker = FakeConnectivity(true),
                    onCloseAndReturn = { closed = true }
                )
            }
        }

        composeRule.onNodeWithTag("reader_gate_blocked_card").assertIsDisplayed()
        composeRule.onNodeWithTag("reader_gate_blocked_exit_button").performClick()
        composeRule.waitUntil(3000L) {
            ShadowLooper.idleMainLooper()
            closed
        }
        assertTrue(closed)
    }

    @Test
    fun `readerEntryGate single-tap close pops directly to Library without blocked flash or Details re-entry`() {
        val sessionsDir = tempFolder.newFolder("gate_sessions_close")
        val connectivity = FakeConnectivity(true)
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = connectivity,
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true
        )
        val story = registerV3Story("/moon_v3", "moon_v3", "Moon Lantern", "Mystery")
        val catalog = FakeStoryCatalog(listOf(story))
        val userData = FakeUserData()
        val libraryVm = LibraryViewModel(
            currentUserId = "uid_1",
            storyRepositoryProvider = { catalog },
            userDataRepositoryProvider = { userData },
            connectivityChecker = connectivity
        )

        var currentRoute: String? = null
        var blockedCardEverObserved = false

        composeRule.setContent {
            StoryMotionTheme {
                val navController = rememberNavController()
                val listState = rememberLazyListState()
                NavHost(navController = navController, startDestination = StoryMotionRoutes.LIBRARY) {
                    composable(StoryMotionRoutes.LIBRARY) {
                        currentRoute = StoryMotionRoutes.LIBRARY
                        LibraryScreen(
                            viewModel = libraryVm,
                            listState = listState,
                            onStoryClick = { id ->
                                navController.navigate(StoryMotionRoutes.detailsRoute(id)) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenSettings = {}
                        )
                    }
                    composable(
                        route = StoryMotionRoutes.DETAILS,
                        arguments = listOf(navArgument("storyId") { type = NavType.StringType })
                    ) { backStackEntry ->
                        currentRoute = StoryMotionRoutes.DETAILS
                        val id = Uri.decode(backStackEntry.arguments?.getString("storyId").orEmpty())
                        val detailsVm = remember(id) {
                            StoryDetailsViewModel(
                                storyId = id,
                                currentUserId = "uid_1",
                                storyRepositoryProvider = { catalog },
                                userDataRepositoryProvider = { userData },
                                storySessionManager = manager,
                                connectivityChecker = connectivity
                            )
                        }
                        StoryDetailsScreen(
                            viewModel = detailsVm,
                            onBack = { navController.popBackStack() },
                            onEnterReaderGate = { sid ->
                                navController.navigate(StoryMotionRoutes.readerGateRoute(sid)) {
                                    launchSingleTop = true
                                }
                            }
                        )
                    }
                    composable(
                        route = StoryMotionRoutes.READER_GATE,
                        arguments = listOf(navArgument("sessionId") { type = NavType.StringType })
                    ) { backStackEntry ->
                        currentRoute = StoryMotionRoutes.READER_GATE
                        val sid = Uri.decode(backStackEntry.arguments?.getString("sessionId").orEmpty())
                        ReaderEntryGateScreen(
                            sessionId = sid,
                            currentUserId = "uid_1",
                            sessionManager = manager,
                            connectivityChecker = connectivity,
                            onCloseAndReturn = {
                                navController.popBackStack(StoryMotionRoutes.LIBRARY, inclusive = false)
                            },
                            onConnectivityLostToLibrary = {
                                libraryVm.notifyOfflineSessionInterrupted()
                                navController.popBackStack(StoryMotionRoutes.LIBRARY, inclusive = false)
                            }
                        )
                    }
                }
            }
        }

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("featured_story_card_moon_v3").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("library_list").performScrollToNode(hasTestTag("story_card_moon_v3"))
        composeRule.onNodeWithTag("story_card_moon_v3").performClick()
        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("start_reading_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("start_reading_button").performScrollTo().performClick()

        composeRule.waitUntil(8000L) {
            composeRule.onAllNodesWithTag("reader_gate_ready_card").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(StoryMotionRoutes.READER_GATE, currentRoute)

        composeRule.onNodeWithTag("reader_gate_close_button").performScrollTo().performClick()
        composeRule.waitUntil(5000L) {
            if (composeRule.onAllNodesWithTag("reader_gate_blocked_card").fetchSemanticsNodes().isNotEmpty()) {
                blockedCardEverObserved = true
            }
            composeRule.onAllNodesWithTag("library_list").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        assertFalse("reader_gate_blocked_card must never flash while closing", blockedCardEverObserved)
        assertEquals(StoryMotionRoutes.LIBRARY, currentRoute)
        assertTrue(manager.state.value is SessionPreparationState.Closed)
        assertEquals(0, sessionsDir.listFiles()?.size ?: 0)
    }

    @Test
    fun `connectivity loss during preparation gate cleans session returns to Library preserves filters and does not auto-reopen`() {
        val sessionsDir = tempFolder.newFolder("gate_sessions_offline")
        val connectivity = FakeConnectivity(true)
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = connectivity,
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true
        )
        // Slow narration download so connectivity loss strikes while in the Gate preparation phase (before Active).
        val moon = registerV3Story("/off_moon", "off_moon", "Moon Harbor", "Mystery", narrationDelayMs = 1500L)
        val sun = registerV3Story("/off_sun", "off_sun", "Sun Valley", "Adventure")
        val catalog = FakeStoryCatalog(listOf(moon, sun))
        val userData = FakeUserData()
        val libraryVm = LibraryViewModel(
            currentUserId = "uid_1",
            storyRepositoryProvider = { catalog },
            userDataRepositoryProvider = { userData },
            connectivityChecker = connectivity
        )

        var currentRoute: String? = null
        composeRule.setContent {
            StoryMotionTheme {
                val navController = rememberNavController()
                val listState = rememberLazyListState()
                NavHost(navController = navController, startDestination = StoryMotionRoutes.LIBRARY) {
                    composable(StoryMotionRoutes.LIBRARY) {
                        currentRoute = StoryMotionRoutes.LIBRARY
                        LibraryScreen(
                            viewModel = libraryVm,
                            listState = listState,
                            onStoryClick = { id ->
                                navController.navigate(StoryMotionRoutes.detailsRoute(id)) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenSettings = {}
                        )
                    }
                    composable(
                        route = StoryMotionRoutes.DETAILS,
                        arguments = listOf(navArgument("storyId") { type = NavType.StringType })
                    ) { backStackEntry ->
                        currentRoute = StoryMotionRoutes.DETAILS
                        val id = Uri.decode(backStackEntry.arguments?.getString("storyId").orEmpty())
                        val detailsVm = remember(id) {
                            StoryDetailsViewModel(
                                storyId = id,
                                currentUserId = "uid_1",
                                storyRepositoryProvider = { catalog },
                                userDataRepositoryProvider = { userData },
                                storySessionManager = manager,
                                connectivityChecker = connectivity
                            )
                        }
                        StoryDetailsScreen(
                            viewModel = detailsVm,
                            onBack = { navController.popBackStack() },
                            onEnterReaderGate = { sid ->
                                navController.navigate(StoryMotionRoutes.readerGateRoute(sid)) {
                                    launchSingleTop = true
                                }
                            }
                        )
                    }
                    composable(
                        route = StoryMotionRoutes.READER_GATE,
                        arguments = listOf(navArgument("sessionId") { type = NavType.StringType })
                    ) { backStackEntry ->
                        currentRoute = StoryMotionRoutes.READER_GATE
                        val sid = Uri.decode(backStackEntry.arguments?.getString("sessionId").orEmpty())
                        ReaderEntryGateScreen(
                            sessionId = sid,
                            currentUserId = "uid_1",
                            sessionManager = manager,
                            connectivityChecker = connectivity,
                            onCloseAndReturn = {
                                navController.popBackStack(StoryMotionRoutes.LIBRARY, inclusive = false)
                            },
                            onConnectivityLostToLibrary = {
                                libraryVm.notifyOfflineSessionInterrupted()
                                navController.popBackStack(StoryMotionRoutes.LIBRARY, inclusive = false)
                            }
                        )
                    }
                }
            }
        }

        composeRule.waitUntil(5000L) {
            libraryVm.uiState.value.totalCatalogCount == 2 &&
                composeRule.onAllNodesWithTag("library_search_input").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("library_search_input").performTextInput("Moon")
        composeRule.onNodeWithTag("category_chip_mystery").performClick()
        composeRule.waitUntil(3000L) {
            libraryVm.uiState.value.visibleCatalogStories.size == 1 &&
                composeRule.onAllNodesWithTag("story_card_off_moon").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("story_card_off_moon").performClick()
        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("start_reading_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("start_reading_button").performScrollTo().performClick()
        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("prep_progress_card").fetchSemanticsNodes().isNotEmpty()
        }

        // Lose internet during Gate preparation -> cancels download, wipes temp files, shows offline banner
        connectivity.state.value = false
        composeRule.waitUntil(5000L) {
            manager.state.value is SessionPreparationState.ConnectivityLost &&
                composeRule.onAllNodesWithTag("prep_error_banner").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("details_back_button").performScrollTo().performClick()
        composeRule.waitUntil(5000L) {
            ShadowLooper.idleMainLooper()
            composeRule.onAllNodesWithTag("library_list").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(StoryMotionRoutes.LIBRARY, currentRoute)
        assertEquals("Moon", libraryVm.uiState.value.searchQuery)
        assertEquals("Mystery", libraryVm.uiState.value.selectedCategory)
        assertEquals(0, sessionsDir.listFiles()?.size ?: 0)

        // Reconnect: Gate MUST NOT auto-reopen and session MUST NOT auto-restart
        connectivity.state.value = true
        composeRule.waitForIdle()
        assertEquals(StoryMotionRoutes.LIBRARY, currentRoute)
        assertTrue(manager.state.value is SessionPreparationState.Idle || manager.state.value is SessionPreparationState.ConnectivityLost)
        assertEquals(0, composeRule.onAllNodesWithTag("reader_gate_ready_card").fetchSemanticsNodes().size)
    }

    @Test
    fun `connectivity loss after Active Reader entry preserves session offline with notice banner and cleans on manual close`() {
        val sessionsDir = tempFolder.newFolder("active_offline_ui")
        val connectivity = FakeConnectivity(true)
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = connectivity,
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true
        )
        val moon = registerV3Story("/act_moon", "act_moon", "Moon Active", "Mystery")
        manager.startOrAttachPreparation(moon, "uid_1")
        val deadline = System.currentTimeMillis() + 6000L
        while (manager.state.value !is SessionPreparationState.Ready && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L)
        }
        val ready = manager.state.value as SessionPreparationState.Ready
        // Finding L: ReaderEntryGateScreen no longer auto-promotes Ready -> Active.
        // Simulate genuine future Phase 6 Reader activation explicitly via manager.activateSession().
        kotlinx.coroutines.runBlocking<Unit> {
            assertNotNull(manager.activateSession(ready.session.sessionId, "uid_1"))
        }
        assertTrue(manager.state.value is SessionPreparationState.Active)

        var closedToLibrary = false
        var offlineLostTriggered = false

        composeRule.setContent {
            StoryMotionTheme {
                ReaderEntryGateScreen(
                    sessionId = ready.session.sessionId,
                    currentUserId = "uid_1",
                    sessionManager = manager,
                    connectivityChecker = connectivity,
                    onCloseAndReturn = { closedToLibrary = true },
                    onConnectivityLostToLibrary = { offlineLostTriggered = true }
                )
            }
        }

        composeRule.waitUntil(5000L) {
            manager.state.value is SessionPreparationState.Active &&
                composeRule.onAllNodesWithTag("reader_gate_ready_card").fetchSemanticsNodes().isNotEmpty()
        }

        // Drop internet AFTER Active state is reached -> Reader continues offline cleanly with notice banner
        connectivity.state.value = false
        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("reader_gate_offline_continuation_banner").fetchSemanticsNodes().isNotEmpty()
        }
        assertFalse("Active session must NOT auto-close on connectivity loss", offlineLostTriggered)
        assertTrue("Active session dir must stay intact offline", ready.session.sessionDir.exists())
        assertTrue(manager.state.value is SessionPreparationState.Active)

        // Manual Close while STILL offline must clean temp files and close cleanly
        composeRule.onNodeWithTag("reader_gate_close_button").performScrollTo().performClick()
        composeRule.waitUntil(5000L) {
            ShadowLooper.idleMainLooper()
            closedToLibrary
        }
        assertTrue(manager.state.value is SessionPreparationState.Closed)
        assertFalse(ready.session.sessionDir.exists())
    }

    @Test
    fun `storyDetails shows single Start Reading CTA with progress and honest partial manifest sizes`() {
        val sessionsDir = tempFolder.newFolder("details_partial_v2")
        val connectivity = FakeConnectivity(true)
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = connectivity,
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true
        )

        val cover = fakeJpeg(80)
        val narration = fakeMp3(256)
        val page1 = fakeJpeg(160)
        val v2Manifest = """
            {
              "schemaVersion": 2,
              "storyId": "lighthouse_v2",
              "version": 2,
              "title": "Lighthouse Signal",
              "language": "en",
              "totalDurationMs": 8000,
              "narration": { "file": "narration.mp3", "sha256": "${sha256Hex(narration)}", "sizeBytes": ${narration.size} },
              "cover": { "file": "cover.jpg", "sha256": "${sha256Hex(cover)}", "sizeBytes": ${cover.size}, "width": 700, "height": 1000 },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 8000,
                  "primaryImage": "images/page_001.jpg",
                  "words": [{ "text": "Look", "startMs": 0, "endMs": 800 }]
                }
              ]
            }
        """.trimIndent()
        routes["/v2/manifest.json"] = RoutePayload(v2Manifest.toByteArray())
        routes["/v2/cover.jpg"] = RoutePayload(cover)
        routes["/v2/narration.mp3"] = RoutePayload(narration, delayChunkMs = 500L)
        routes["/v2/images/page_001.jpg"] = RoutePayload(page1, delayChunkMs = 500L)

        val summary = StorySummary(
            id = "lighthouse_v2",
            title = "Lighthouse Signal",
            category = "Mystery",
            language = "en",
            coverUrl = "$baseUrl/v2/cover.jpg",
            manifestUrl = "$baseUrl/v2/manifest.json",
            version = 2L,
            pageCount = 1L,
            durationMs = 8000L,
            isPublished = true
        )
        val catalog = FakeStoryCatalog(listOf(summary))
        val userData = FakeUserData(
            progressList = listOf(
                ReadingProgress(
                    storyId = "lighthouse_v2",
                    currentPage = 1L,
                    positionMs = 3000L,
                    durationMs = 8000L,
                    completed = false
                )
            )
        )
        val vm = StoryDetailsViewModel(
            storyId = "lighthouse_v2",
            currentUserId = "uid_1",
            storyRepositoryProvider = { catalog },
            userDataRepositoryProvider = { userData },
            storySessionManager = manager,
            connectivityChecker = connectivity
        )

        composeRule.setContent {
            StoryMotionTheme {
                StoryDetailsScreen(
                    viewModel = vm,
                    onBack = {},
                    onEnterReaderGate = {}
                )
            }
        }

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("start_reading_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("start_reading_button").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("Resume Reading", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Start from Beginning", substring = true).fetchSemanticsNodes().size)

        composeRule.onNodeWithTag("start_reading_button").performClick()
        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("prep_bytes_text").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("prep_bytes_text")
            .performScrollTo()
            .assertTextContains("partial manifest sizes: 2/3 assets", substring = true)

        vm.cancelPreparation()
        composeRule.waitForIdle()
    }

    @Test
    fun `settingsScreen hides deferred Phase 6 controls and clears inactive cache without touching active session`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionsDir = tempFolder.newFolder("settings_sessions")
        val connectivity = FakeConnectivity(true)
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = connectivity,
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true
        )

        val story = registerV3Story("/set_v3", "set_v3", "Starry Boat", "Adventure")
        manager.startOrAttachPreparation(story, "uid_1")
        val deadline = System.currentTimeMillis() + 6000L
        while (manager.state.value !is SessionPreparationState.Ready && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L)
        }
        val activeDir = (manager.state.value as SessionPreparationState.Ready).session.sessionDir
        val inactiveOrphan = File(sessionsDir, "orphan_stale_session").apply {
            mkdirs()
            File(this, "stale.bin").writeText("123456")
        }

        val authPort = FakeAuthPort()
        val dataStore = UserPreferencesDataStore(context)
        val settingsVm = SettingsViewModel(
            currentUserId = "uid_1",
            fallbackName = "Mina Reader",
            fallbackEmail = "mina@example.com",
            fallbackPhotoUrl = null,
            authRepository = authPort,
            userDataRepositoryProvider = { FakeUserData() },
            preferencesDataStore = dataStore,
            storySessionManager = manager
        )

        composeRule.setContent {
            StoryMotionTheme {
                SettingsScreen(
                    viewModel = settingsVm,
                    onBack = {},
                    onLocaleChanged = {}
                )
            }
        }

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("clear_inactive_cache_button").fetchSemanticsNodes().isNotEmpty()
        }
        // Deferred Phase 6 controls must NOT exist
        assertEquals(0, composeRule.onAllNodesWithText("Auto Turn", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Sound effects", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Narration volume", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Reader text scale", substring = true, ignoreCase = true).fetchSemanticsNodes().size)

        // Clear inactive cache -> removes orphan, keeps active session intact
        composeRule.onNodeWithTag("clear_inactive_cache_button").performScrollTo().performClick()
        composeRule.waitUntil(3000L) { !inactiveOrphan.exists() }
        assertTrue("Active session must remain untouched", activeDir.exists())

        // Sign out confirmation cleans active session and calls AuthSignOutPort
        composeRule.onNodeWithTag("settings_sign_out_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("confirm_sign_out_button").performClick()
        composeRule.waitUntil(5000L) {
            ShadowLooper.idleMainLooper()
            authPort.signOutCalled
        }
        assertFalse(activeDir.exists())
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

    @Test
    fun `storyDetails uses single-story progress lookup instead of full progress collection listener`() {
        val sessionsDir = tempFolder.newFolder("details_single_prog")
        val connectivity = FakeConnectivity(true)
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = connectivity,
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true
        )
        val story = registerV3Story("/single_prog", "single_prog", "Lantern Bay", "Mystery")
        val catalog = FakeStoryCatalog(listOf(story))
        var observeProgressCalls = 0
        var fetchStoryProgressCalls = 0
        val spyUserData = object : UserDataSource {
            override fun observeUserProfile(userId: String): Flow<UserProfile?> = flowOf(null)
            override fun observeFavorites(userId: String): Flow<List<FavoriteRecord>> = flowOf(emptyList())
            override fun observeProgress(userId: String): Flow<List<ReadingProgress>> {
                observeProgressCalls++
                return flowOf(emptyList())
            }
            override suspend fun fetchStoryProgress(userId: String, storyId: String): ReadingProgress? {
                fetchStoryProgressCalls++
                return ReadingProgress(storyId = storyId, currentPage = 1L, positionMs = 1500L, durationMs = 3000L, completed = false)
            }
            override suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit> = Result.success(Unit)
        }

        val vm = StoryDetailsViewModel(
            storyId = "single_prog",
            currentUserId = "uid_1",
            storyRepositoryProvider = { catalog },
            userDataRepositoryProvider = { spyUserData },
            storySessionManager = manager,
            connectivityChecker = connectivity
        )
        composeRule.setContent {
            StoryMotionTheme {
                StoryDetailsScreen(viewModel = vm, onBack = {}, onEnterReaderGate = {})
            }
        }
        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("start_reading_button").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0, observeProgressCalls)
        assertTrue(fetchStoryProgressCalls >= 1)
    }

    @Test
    fun `libraryScreen shows loaded scope disclosure when more pages exist and allows loadMore from filtered empty state`() {
        val page1 = registerV3Story("/p1_s1", "p1_s1", "Sunrise Trail", "Adventure")
        val page2 = registerV3Story("/p2_s2", "p2_s2", "Moonlit Owl", "Mystery")
        val pagedCatalog = object : StoryCatalogSource {
            override suspend fun fetchPublishedCatalogPage(pageSize: Int, startAfterCursor: Any?): Result<CatalogPage> =
                if (startAfterCursor == null) {
                    Result.success(CatalogPage(listOf(CatalogRecord.ValidStory(page1)), cursor = "p1", hasMoreServerPages = true))
                } else {
                    Result.success(CatalogPage(listOf(CatalogRecord.ValidStory(page2)), cursor = "p2", hasMoreServerPages = false))
                }

            override fun observePublishedStory(storyId: String): Flow<CatalogRecord?> = flowOf(null)
        }
        val vm = LibraryViewModel(
            currentUserId = "uid_1",
            storyRepositoryProvider = { pagedCatalog },
            userDataRepositoryProvider = { FakeUserData() },
            connectivityChecker = FakeConnectivity(true),
            pageSize = 1
        )

        composeRule.setContent {
            StoryMotionTheme {
                LibraryScreen(
                    viewModel = vm,
                    listState = rememberLazyListState(),
                    onStoryClick = {},
                    onOpenSettings = {}
                )
            }
        }

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("library_loaded_scope_notice").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("library_loaded_scope_notice").assertIsDisplayed()

        // Search for page2 story before page 2 is loaded -> shows Load More button directly inside empty filter state
        composeRule.onNodeWithTag("library_search_input").performTextInput("Moonlit")
        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("filtered_empty_load_more_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("filtered_empty_load_more_button").performScrollTo().performClick()

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("story_card_p2_s2").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("story_card_p2_s2").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("library_loaded_scope_notice").fetchSemanticsNodes().size)
    }

    @Test
    fun `storyDetails shows explicit progress error and retry recovers without faking not started`() {
        val sessionsDir = tempFolder.newFolder("details_prog_err")
        val connectivity = FakeConnectivity(true)
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = connectivity,
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true
        )
        val story = registerV3Story("/prog_err", "prog_err", "Lantern Mist", "Mystery")
        val catalog = FakeStoryCatalog(listOf(story))
        var shouldFail = true
        val flakyUserData = object : UserDataSource {
            override fun observeUserProfile(userId: String): Flow<UserProfile?> = flowOf(null)
            override fun observeFavorites(userId: String): Flow<List<FavoriteRecord>> = flowOf(emptyList())
            override fun observeProgress(userId: String): Flow<List<ReadingProgress>> = flowOf(emptyList())
            override suspend fun fetchStoryProgress(userId: String, storyId: String): ReadingProgress? {
                if (shouldFail) throw RuntimeException("Simulated progress lookup outage")
                return ReadingProgress(storyId = storyId, currentPage = 1L, positionMs = 1500L, durationMs = 3000L, completed = false)
            }
            override suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit> = Result.success(Unit)
        }
        val vm = StoryDetailsViewModel(
            storyId = "prog_err",
            currentUserId = "uid_1",
            storyRepositoryProvider = { catalog },
            userDataRepositoryProvider = { flakyUserData },
            storySessionManager = manager,
            connectivityChecker = connectivity
        )
        composeRule.setContent {
            StoryMotionTheme {
                StoryDetailsScreen(viewModel = vm, onBack = {}, onEnterReaderGate = {})
            }
        }

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("details_progress_error").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(0, composeRule.onAllNodesWithText("Not started yet", substring = true).fetchSemanticsNodes().size)

        shouldFail = false
        composeRule.onNodeWithTag("details_progress_retry_button").performScrollTo().performClick()
        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("details_progress_error").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun `libraryScreen shows progress error banner, capped notice, and refresh button triggers reload`() {
        val initial = registerV3Story("/lib_init", "lib_init", "First Light", "Adventure")
        val refreshed = registerV3Story("/lib_ref", "lib_ref", "Second Light", "Adventure")
        var fetchPhase = 0
        val catalog = object : StoryCatalogSource {
            override suspend fun fetchPublishedCatalogPage(pageSize: Int, startAfterCursor: Any?): Result<CatalogPage> =
                if (fetchPhase == 0) {
                    Result.success(CatalogPage(listOf(CatalogRecord.ValidStory(initial)), cursor = null, hasMoreServerPages = false))
                } else {
                    Result.success(CatalogPage(listOf(CatalogRecord.ValidStory(initial), CatalogRecord.ValidStory(refreshed)), cursor = null, hasMoreServerPages = false))
                }

            override fun observePublishedStory(storyId: String): Flow<CatalogRecord?> = flowOf(null)
        }
        var failProgress = true
        val userData = object : UserDataSource {
            override fun observeUserProfile(userId: String): Flow<UserProfile?> = flowOf(null)
            override fun observeFavorites(userId: String): Flow<List<FavoriteRecord>> = flowOf(
                (1..200).map { FavoriteRecord(storyId = "fav_$it") }
            )
            override fun observeProgress(userId: String): Flow<List<ReadingProgress>> = flowOf(emptyList())
            override suspend fun fetchProgressSnapshotResult(
                userId: String,
                forceRefresh: Boolean
            ): Result<com.storymotion.app.data.remote.ProgressSnapshotResult> =
                if (failProgress) {
                    Result.failure(RuntimeException("Snapshot temporarily unavailable"))
                } else {
                    Result.success(
                        com.storymotion.app.data.remote.ProgressSnapshotResult(emptyMap(), isComplete = true)
                    )
                }
            override suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit> = Result.success(Unit)
        }
        val vm = LibraryViewModel(
            currentUserId = "uid_1",
            storyRepositoryProvider = { catalog },
            userDataRepositoryProvider = { userData },
            connectivityChecker = FakeConnectivity(true)
        )

        composeRule.setContent {
            StoryMotionTheme {
                LibraryScreen(
                    viewModel = vm,
                    listState = rememberLazyListState(),
                    onStoryClick = {},
                    onOpenSettings = {}
                )
            }
        }

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("library_progress_error_banner").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("library_user_data_capped_notice").assertIsDisplayed()

        failProgress = false
        composeRule.onNodeWithTag("library_retry_progress_button").performClick()
        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("library_progress_error_banner").fetchSemanticsNodes().isEmpty()
        }

        fetchPhase = 1
        composeRule.onNodeWithTag("library_refresh_button").performScrollTo().performClick()
        composeRule.waitUntil(5000L) {
            ShadowLooper.idleMainLooper()
            vm.uiState.value.totalCatalogCount == 2 && !vm.uiState.value.isRefreshing
        }
        assertEquals(1, vm.telemetrySnapshot.value.refreshRequests)
        composeRule.onNodeWithTag("library_list").performScrollToNode(hasTestTag("story_card_lib_ref"))
        composeRule.onNodeWithTag("story_card_lib_ref").assertIsDisplayed()
    }

    @Test
    fun `settingsScreen shows cache error feedback banner when inactive cache deletion fails`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionsDir = tempFolder.newFolder("settings_err_sessions")
        File(sessionsDir, "locked_stale").apply {
            mkdirs()
            File(this, "stale.bin").writeText("123456")
        }
        val failingFileOps = object : SessionFileOperations by NioSessionFileOperations() {
            override fun deleteTreeSafely(target: File, boundaryRoot: File?): SafeDeleteOutcome {
                return if (target.name == "locked_stale") {
                    SafeDeleteOutcome(allCleaned = false, failedEntries = listOf("locked_stale/stale.bin"))
                } else {
                    NioSessionFileOperations().deleteTreeSafely(target, boundaryRoot)
                }
            }
        }
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = FakeConnectivity(true),
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true,
            fileOps = failingFileOps
        )
        val settingsVm = SettingsViewModel(
            currentUserId = "uid_1",
            fallbackName = "Reader",
            fallbackEmail = "reader@example.com",
            fallbackPhotoUrl = null,
            authRepository = FakeAuthPort(),
            userDataRepositoryProvider = { FakeUserData() },
            preferencesDataStore = UserPreferencesDataStore(context),
            storySessionManager = manager
        )

        composeRule.setContent {
            StoryMotionTheme {
                SettingsScreen(
                    viewModel = settingsVm,
                    onBack = {},
                    onLocaleChanged = {}
                )
            }
        }

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("clear_inactive_cache_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("clear_inactive_cache_button").performScrollTo().performClick()
        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("settings_feedback_banner").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settings_feedback_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_cleanup_pending_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Some inactive temporary cache files could not be removed. Please try again.")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `finding L - readerEntryGate keeps Ready session as Ready and cancels on connectivity loss without auto-restart`() {
        val sessionsDir = tempFolder.newFolder("gate_stays_ready_l")
        val connectivity = FakeConnectivity(true)
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = connectivity,
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true
        )
        val moon = registerV3Story("/l_moon", "l_moon", "Gate Ready Story", "Mystery")
        manager.startOrAttachPreparation(moon, "uid_1")
        val deadline = System.currentTimeMillis() + 6000L
        while (manager.state.value !is SessionPreparationState.Ready && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L)
        }
        val ready = manager.state.value as SessionPreparationState.Ready
        var offlineReturned = false

        composeRule.setContent {
            StoryMotionTheme {
                ReaderEntryGateScreen(
                    sessionId = ready.session.sessionId,
                    currentUserId = "uid_1",
                    sessionManager = manager,
                    connectivityChecker = connectivity,
                    onCloseAndReturn = {},
                    onConnectivityLostToLibrary = { offlineReturned = true }
                )
            }
        }

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("reader_gate_ready_card").fetchSemanticsNodes().isNotEmpty()
        }
        // Must remain READY (never promoted to ACTIVE on Gate!)
        assertTrue("ReaderEntryGateScreen must NOT promote Ready to Active", manager.state.value is SessionPreparationState.Ready)
        composeRule.onNodeWithText("Session Ready & Verified", substring = true).assertIsDisplayed()

        // Connectivity loss while Gate is visible MUST cancel & clean up session
        connectivity.state.value = false
        composeRule.waitUntil(5000L) {
            ShadowLooper.idleMainLooper()
            offlineReturned
        }
        assertFalse("Ready session files must be cleaned on offline loss", ready.session.sessionDir.exists())
        assertTrue(manager.state.value is SessionPreparationState.Closed || manager.state.value is SessionPreparationState.ConnectivityLost)

        // Reconnect must NOT auto-restart preparation
        connectivity.state.value = true
        composeRule.waitForIdle()
        assertFalse(manager.state.value is SessionPreparationState.Ready)
        assertFalse(manager.state.value is SessionPreparationState.Active)
    }

    @Test
    fun `finding M - readerEntryGate recomposition does not repeat recursive part scan`() {
        val sessionsDir = tempFolder.newFolder("gate_no_rescan_m")
        val connectivity = FakeConnectivity(true)
        val partScanCounter = java.util.concurrent.atomic.AtomicInteger(0)
        val countingOps = object : NioSessionFileOperations() {
            override fun findLeftoverPartFilesNoFollow(sessionDir: File): com.storymotion.app.data.session.PartScanResult {
                partScanCounter.incrementAndGet()
                return super.findLeftoverPartFilesNoFollow(sessionDir)
            }
        }
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = connectivity,
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true,
            fileOps = countingOps
        )
        val moon = registerV3Story("/m_moon", "m_moon", "Recompose Story", "Mystery")
        manager.startOrAttachPreparation(moon, "uid_1")
        val deadline = System.currentTimeMillis() + 6000L
        while (manager.state.value !is SessionPreparationState.Ready && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L)
        }
        val ready = manager.state.value as SessionPreparationState.Ready
        partScanCounter.set(0)

        var tick by androidx.compose.runtime.mutableStateOf(0)
        composeRule.setContent {
            StoryMotionTheme {
                androidx.compose.foundation.layout.Column {
                    androidx.compose.material3.Text("tick=$tick")
                    ReaderEntryGateScreen(
                        sessionId = ready.session.sessionId,
                        currentUserId = "uid_1",
                        sessionManager = manager,
                        connectivityChecker = connectivity,
                        onCloseAndReturn = {}
                    )
                }
            }
        }

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("reader_gate_ready_card").fetchSemanticsNodes().isNotEmpty()
        }
        val baselineScans = partScanCounter.get()
        assertEquals("Initial Gate verification should scan .part files exactly once", 1, baselineScans)

        // Force several recompositions -> must NOT re-scan!
        repeat(4) {
            composeRule.runOnUiThread { tick++ }
            composeRule.waitForIdle()
        }
        assertEquals("Recomposing Gate must NOT repeat filesystem scan", baselineScans, partScanCounter.get())
    }

    @Test
    fun `finding N - gate close failure surfaces pending cleanup banner in Library and Settings retry clears it`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionsDir = tempFolder.newFolder("n_cleanup_visibility")
        var blockDelete = true
        val failingOps = object : NioSessionFileOperations() {
            override fun deleteTreeSafely(target: File, boundaryRoot: File?): SafeDeleteOutcome {
                return if (blockDelete && target.name.startsWith("sess_") || (blockDelete && target.parentFile == sessionsDir)) {
                    SafeDeleteOutcome(allCleaned = false, failedEntries = listOf("${target.name}/locked.bin"))
                } else {
                    super.deleteTreeSafely(target, boundaryRoot)
                }
            }
        }
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = FakeConnectivity(true),
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true,
            fileOps = failingOps
        )
        val moon = registerV3Story("/n_moon", "n_moon", "Cleanup Visibility", "Mystery")
        manager.startOrAttachPreparation(moon, "uid_1")
        val deadline = System.currentTimeMillis() + 6000L
        while (manager.state.value !is SessionPreparationState.Ready && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L)
        }
        val ready = manager.state.value as SessionPreparationState.Ready

        var cleanupPendingNotified = false
        var returnedToLibrary = false
        val libraryVm = LibraryViewModel(
            currentUserId = "uid_1",
            storyRepositoryProvider = { FakeStoryCatalog(listOf(moon)) },
            userDataRepositoryProvider = { FakeUserData() },
            connectivityChecker = FakeConnectivity(true),
            cleanupNeedsRetryFlow = manager.cleanupNeedsRetry
        )
        val settingsVm = SettingsViewModel(
            currentUserId = "uid_1",
            fallbackName = "Reader",
            fallbackEmail = "reader@example.com",
            fallbackPhotoUrl = null,
            authRepository = FakeAuthPort(),
            userDataRepositoryProvider = { FakeUserData() },
            preferencesDataStore = UserPreferencesDataStore(context),
            storySessionManager = manager
        )
        var screen by androidx.compose.runtime.mutableStateOf("gate")

        composeRule.setContent {
            StoryMotionTheme {
                when (screen) {
                    "gate" -> ReaderEntryGateScreen(
                        sessionId = ready.session.sessionId,
                        currentUserId = "uid_1",
                        sessionManager = manager,
                        connectivityChecker = FakeConnectivity(true),
                        onCloseAndReturn = {
                            returnedToLibrary = true
                            screen = "library"
                        },
                        onCleanupPending = {
                            cleanupPendingNotified = true
                            libraryVm.notifyCleanupPending()
                        }
                    )
                    "library" -> LibraryScreen(
                        viewModel = libraryVm,
                        listState = rememberLazyListState(),
                        onStoryClick = {},
                        onOpenSettings = { screen = "settings" }
                    )
                    "settings" -> SettingsScreen(
                        viewModel = settingsVm,
                        onBack = { screen = "library" },
                        onLocaleChanged = {}
                    )
                }
            }
        }

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("reader_gate_ready_card").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("reader_gate_close_button").performScrollTo().performClick()
        composeRule.waitUntil(5000L) {
            ShadowLooper.idleMainLooper()
            returnedToLibrary && composeRule.onAllNodesWithTag("library_cleanup_pending_banner").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue("Incomplete close must notify cleanup pending", cleanupPendingNotified)
        assertTrue(manager.cleanupNeedsRetry.value)
        assertNull("Closed session must NOT remain usable even when cleanup failed", manager.activeSessionOrNull(ready.session.sessionId, "uid_1"))

        // Navigate to Settings -> verify retry banner visible and retry clears state once deletion succeeds
        composeRule.onNodeWithTag("library_cleanup_pending_settings_button").performClick()
        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("settings_retry_cleanup_button").fetchSemanticsNodes().isNotEmpty()
        }
        blockDelete = false
        composeRule.onNodeWithTag("settings_retry_cleanup_button").performScrollTo().performClick()
        composeRule.waitUntil(5000L) {
            ShadowLooper.idleMainLooper()
            !manager.cleanupNeedsRetry.value &&
                composeRule.onAllNodesWithTag("settings_cleanup_pending_banner").fetchSemanticsNodes().isEmpty()
        }
        assertFalse(manager.cleanupStatus.value.pendingRetry)
    }

    @Test
    fun `finding N2 - settingsScreen displays unavailable storage notice when measurement fails`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionsDir = tempFolder.newFolder("n_measure_err")
        val unreadableOps = object : NioSessionFileOperations() {
            override fun openDirectoryStream(path: java.nio.file.Path): java.nio.file.DirectoryStream<java.nio.file.Path> {
                if (path.fileName?.toString() == sessionsDir.name) {
                    throw java.io.IOException("Injected storage enumeration failure")
                }
                return super.openDirectoryStream(path)
            }
        }
        val manager = StorySessionManager(
            sessionsRootDir = sessionsDir,
            legacyFilesRootDir = null,
            okHttpClient = OkHttpClient(),
            connectivityChecker = FakeConnectivity(true),
            availableBytesProvider = { 512L * 1024L * 1024L },
            allowLocalHttpForTests = true,
            fileOps = unreadableOps
        )
        val settingsVm = SettingsViewModel(
            currentUserId = "uid_1",
            fallbackName = "Reader",
            fallbackEmail = "reader@example.com",
            fallbackPhotoUrl = null,
            authRepository = FakeAuthPort(),
            userDataRepositoryProvider = { FakeUserData() },
            preferencesDataStore = UserPreferencesDataStore(context),
            storySessionManager = manager
        )

        composeRule.setContent {
            StoryMotionTheme {
                SettingsScreen(
                    viewModel = settingsVm,
                    onBack = {},
                    onLocaleChanged = {}
                )
            }
        }

        composeRule.waitUntil(5000L) {
            composeRule.onAllNodesWithTag("settings_storage_measurement_error").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settings_storage_measurement_error").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("clear_inactive_cache_button").performScrollTo().assertIsEnabled()
    }
}
