package com.storymotion.app

import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.session.SessionPreparationError
import com.storymotion.app.data.session.SessionPreparationState
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.model.IntegrityCoverage
import com.storymotion.app.model.StorySummary
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class StorySessionManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var sessionsDir: File
    private lateinit var legacyBundlesDir: File
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private val routes = ConcurrentHashMap<String, RoutePayload>()
    private val requestCounts = ConcurrentHashMap<String, AtomicInteger>()

    private class FakeConnectivity(initial: Boolean = true) : NetworkConnectivityChecker {
        val flow = MutableStateFlow(initial)
        override fun isOnlineNow(): Boolean = flow.value
        override fun observeConnectivity(): Flow<Boolean> = flow
    }

    private data class RoutePayload(
        val status: Int = 200,
        val bytes: ByteArray,
        val advertisedContentLength: Long? = null,
        val delayPerChunkMs: Long = 0L
    )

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

    private fun fakeMp3(size: Int = 128): ByteArray = ByteArray(size) { idx ->
        when (idx) {
            0 -> 'I'.code.toByte()
            1 -> 'D'.code.toByte()
            2 -> '3'.code.toByte()
            else -> ((idx * 7) and 0x7F).toByte()
        }
    }

    private fun fakeWav(size: Int = 64): ByteArray = ByteArray(size) { idx ->
        when (idx) {
            0 -> 'R'.code.toByte()
            1 -> 'I'.code.toByte()
            2 -> 'F'.code.toByte()
            3 -> 'F'.code.toByte()
            8 -> 'W'.code.toByte()
            9 -> 'A'.code.toByte()
            10 -> 'V'.code.toByte()
            11 -> 'E'.code.toByte()
            else -> 0x11
        }
    }

    @Before
    fun setUp() {
        sessionsDir = tempFolder.newFolder("story_sessions")
        legacyBundlesDir = tempFolder.newFolder("story_bundles")
        routes.clear()
        requestCounts.clear()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            requestCounts.computeIfAbsent(path) { AtomicInteger(0) }.incrementAndGet()
            val payload = routes[path]
            if (payload == null) {
                val msg = "Not found".toByteArray()
                exchange.sendResponseHeaders(404, msg.size.toLong())
                exchange.responseBody.use { it.write(msg) }
                return@createContext
            }
            val lengthHeader = payload.advertisedContentLength ?: payload.bytes.size.toLong()
            exchange.sendResponseHeaders(payload.status, lengthHeader)
            exchange.responseBody.use { out ->
                if (payload.delayPerChunkMs > 0L) {
                    val half = payload.bytes.size / 2
                    out.write(payload.bytes, 0, half)
                    out.flush()
                    Thread.sleep(payload.delayPerChunkMs)
                    out.write(payload.bytes, half, payload.bytes.size - half)
                } else {
                    out.write(payload.bytes)
                }
            }
        }
        server.start()
        baseUrl = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
    }

    private fun createManager(
        connectivity: NetworkConnectivityChecker = FakeConnectivity(true),
        availableBytesProvider: (File) -> Long = { 512L * 1024L * 1024L },
        maxPerAssetBytes: Long = 10L * 1024L * 1024L,
        maxPerStoryBytes: Long = 32L * 1024L * 1024L,
        legacyDbDeleter: () -> Unit = {}
    ): StorySessionManager = StorySessionManager(
        sessionsRootDir = sessionsDir,
        legacyFilesRootDir = legacyBundlesDir,
        legacyDatabaseDeleter = legacyDbDeleter,
        okHttpClient = OkHttpClient(),
        connectivityChecker = connectivity,
        availableBytesProvider = availableBytesProvider,
        maxPerAssetBytes = maxPerAssetBytes,
        maxPerStoryBytes = maxPerStoryBytes,
        allowLocalHttpForTests = true
    )

    private suspend fun awaitTerminalOrReady(
        manager: StorySessionManager,
        expectedStoryId: String? = null,
        timeoutMs: Long = 6000L
    ): SessionPreparationState {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            when (val st = manager.state.value) {
                is SessionPreparationState.Ready ->
                    if (expectedStoryId == null || st.session.storySummary.id == expectedStoryId) return st
                is SessionPreparationState.Error ->
                    if (expectedStoryId == null || st.storyId == expectedStoryId) return st
                is SessionPreparationState.Cancelled ->
                    if (expectedStoryId == null || st.storyId == expectedStoryId) return st
                else -> Unit
            }
            delay(15L)
        }
        return manager.state.value
    }

    private fun registerValidV3Bundle(
        prefix: String = "/bundle",
        storyId: String = "moon_lantern",
        version: Long = 1L
    ): StorySummary {
        val cover = fakeWebp(96)
        val narration = fakeMp3(512)
        val page1 = fakeJpeg(160)
        val sfx = fakeWav(80)

        val manifestJson = """
            {
              "schemaVersion": 3,
              "storyId": "$storyId",
              "version": $version,
              "title": "Moon Lantern",
              "language": "en",
              "totalDurationMs": 4000,
              "narration": {
                "file": "narration.mp3",
                "sha256": "${sha256Hex(narration)}",
                "sizeBytes": ${narration.size},
                "mimeType": "audio/mpeg"
              },
              "cover": {
                "file": "cover.webp",
                "sha256": "${sha256Hex(cover)}",
                "sizeBytes": ${cover.size},
                "mimeType": "image/webp",
                "width": 700,
                "height": 1000
              },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 4000,
                  "primaryImage": {
                    "file": "images/page_001.jpg",
                    "sha256": "${sha256Hex(page1)}",
                    "sizeBytes": ${page1.size},
                    "mimeType": "image/jpeg"
                  },
                  "words": [
                    {
                      "text": "Ring",
                      "startMs": 0,
                      "endMs": 900,
                      "sfx": {
                        "id": "chime",
                        "file": "sfx/chime.wav",
                        "sha256": "${sha256Hex(sfx)}",
                        "sizeBytes": ${sfx.size},
                        "mimeType": "audio/wav"
                      }
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        routes["$prefix/manifest.json"] = RoutePayload(bytes = manifestJson.toByteArray())
        routes["$prefix/cover.webp"] = RoutePayload(bytes = cover)
        routes["$prefix/narration.mp3"] = RoutePayload(bytes = narration)
        routes["$prefix/images/page_001.jpg"] = RoutePayload(bytes = page1)
        routes["$prefix/sfx/chime.wav"] = RoutePayload(bytes = sfx)

        return StorySummary(
            id = storyId,
            title = "Moon Lantern",
            category = "Adventure",
            language = "en",
            coverUrl = "$baseUrl$prefix/cover.webp",
            manifestUrl = "$baseUrl$prefix/manifest.json",
            version = version,
            pageCount = 1L,
            durationMs = 4000L,
            isPublished = true
        )
    }

    @Test
    fun `happy path v3 downloads stages part verifies sha256 and promotes atomically`() = runBlocking {
        val story = registerValidV3Bundle("/v3ok")
        val manager = createManager()

        manager.startOrAttachPreparation(story, "uid_1")
        val finalState = awaitTerminalOrReady(manager)
        assertTrue("Expected Ready but got $finalState", finalState is SessionPreparationState.Ready)
        val session = (finalState as SessionPreparationState.Ready).session

        assertEquals(IntegrityCoverage.FULL_PER_ASSET_SHA256, session.integrityCoverage)
        assertTrue(session.verifyRequiredFilesPresent().isEmpty())
        assertTrue(session.sessionDir.exists())
        val leftoverParts = session.sessionDir.walkTopDown().filter { it.name.endsWith(".part") }.toList()
        assertTrue("No .part files may remain after promotion", leftoverParts.isEmpty())
    }

    @Test
    fun `offline preflight fails cleanly before network`() = runBlocking {
        val story = registerValidV3Bundle("/offline")
        val manager = createManager(connectivity = FakeConnectivity(false))

        manager.startOrAttachPreparation(story, "uid_1")
        val finalState = awaitTerminalOrReady(manager)
        assertTrue(finalState is SessionPreparationState.Error)
        assertEquals(SessionPreparationError.Offline, (finalState as SessionPreparationState.Error).error)
        assertEquals(0, requestCounts["/offline/manifest.json"]?.get() ?: 0)
    }

    @Test
    fun `missing asset 404 and sha256 mismatch and bad media format clean session directory`() = runBlocking {
        val story404 = registerValidV3Bundle("/missing", storyId = "moon_missing")
        routes.remove("/missing/images/page_001.jpg")
        val manager = createManager()
        manager.startOrAttachPreparation(story404, "uid_1")
        val state404 = awaitTerminalOrReady(manager, "moon_missing")
        assertTrue(state404 is SessionPreparationState.Error)
        assertTrue((state404 as SessionPreparationState.Error).error is SessionPreparationError.NetworkFailure)
        assertEquals(0, sessionsDir.listFiles()?.size ?: 0)

        val storyBadSha = registerValidV3Bundle("/badsha", storyId = "moon_badsha")
        val tamperedJpeg = fakeJpeg(160).also { it[20] = 0x55 }
        routes["/badsha/images/page_001.jpg"] = RoutePayload(bytes = tamperedJpeg)
        manager.startOrAttachPreparation(storyBadSha, "uid_1")
        val stateBadSha = awaitTerminalOrReady(manager, "moon_badsha")
        assertTrue(stateBadSha is SessionPreparationState.Error)
        assertTrue((stateBadSha as SessionPreparationState.Error).error is SessionPreparationError.IntegrityVerificationFailed)
        assertEquals(0, sessionsDir.listFiles()?.size ?: 0)

        val storyBadFormat = registerValidV3Bundle("/badfmt", storyId = "moon_badfmt")
        val htmlPayload = "<html>403 Forbidden</html>".toByteArray()
        val manifestHtml = String(routes["/badfmt/manifest.json"]!!.bytes)
            .replace(sha256Hex(routes["/badfmt/cover.webp"]!!.bytes), sha256Hex(htmlPayload))
            .replace("\"sizeBytes\": ${routes["/badfmt/cover.webp"]!!.bytes.size}", "\"sizeBytes\": ${htmlPayload.size}")
        routes["/badfmt/manifest.json"] = RoutePayload(bytes = manifestHtml.toByteArray())
        routes["/badfmt/cover.webp"] = RoutePayload(bytes = htmlPayload)
        manager.startOrAttachPreparation(storyBadFormat, "uid_1")
        val stateBadFormat = awaitTerminalOrReady(manager, "moon_badfmt")
        assertTrue(stateBadFormat is SessionPreparationState.Error)
        assertTrue((stateBadFormat as SessionPreparationState.Error).error is SessionPreparationError.InvalidMediaFormat)
    }

    @Test
    fun `storage limit and per-asset ceiling enforce hard caps`() = runBlocking {
        val story = registerValidV3Bundle("/limits", storyId = "moon_limits")
        val lowSpaceManager = createManager(availableBytesProvider = { 1024L })
        lowSpaceManager.startOrAttachPreparation(story, "uid_1")
        val lowSpaceState = awaitTerminalOrReady(lowSpaceManager, "moon_limits")
        assertTrue((lowSpaceState as? SessionPreparationState.Error)?.error is SessionPreparationError.InsufficientStorage)

        val tinyCapManager = createManager(maxPerAssetBytes = 100L)
        tinyCapManager.startOrAttachPreparation(story, "uid_1")
        val tinyCapState = awaitTerminalOrReady(tinyCapManager, "moon_limits")
        assertTrue((tinyCapState as? SessionPreparationState.Error)?.error is SessionPreparationError.FileSizeLimitExceeded)
    }

    @Test
    fun `duplicate concurrent request attaches cleanly and cancellation cleans temp files`() = runBlocking {
        val story = registerValidV3Bundle("/slow", storyId = "moon_slow")
        val origNar = routes["/slow/narration.mp3"]!!
        routes["/slow/narration.mp3"] = origNar.copy(delayPerChunkMs = 250L)

        val manager = createManager()
        manager.startOrAttachPreparation(story, "uid_1")
        delay(40L)
        manager.startOrAttachPreparation(story, "uid_1")

        val ready = awaitTerminalOrReady(manager, "moon_slow")
        assertTrue(ready is SessionPreparationState.Ready)
        assertEquals(1, requestCounts["/slow/manifest.json"]?.get())

        val slowStory = registerValidV3Bundle("/cancel", storyId = "moon_cancel")
        routes["/cancel/narration.mp3"] = routes["/cancel/narration.mp3"]!!.copy(delayPerChunkMs = 600L)
        manager.startOrAttachPreparation(slowStory, "uid_1")
        delay(80L)
        manager.cancelPreparation()
        val cancelled = awaitTerminalOrReady(manager, "moon_cancel")
        assertTrue("Expected Cancelled but got $cancelled", cancelled is SessionPreparationState.Cancelled)
        delay(120L)
        val remainingActiveId = (ready as SessionPreparationState.Ready).session.sessionId
        val leftover = sessionsDir.listFiles()?.filter { it.name != remainingActiveId }.orEmpty()
        assertTrue(leftover.isEmpty())
    }

    @Test
    fun `connectivity drop pauses active session and close and signOut and startup cleanup behave safely`() = runBlocking {
        val fakeConn = FakeConnectivity(true)
        var legacyDbDeleted = false
        File(legacyBundlesDir, "stale_story").apply {
            mkdirs()
            File(this, "old.mp3").writeText("old")
        }
        val staleSessionDir = File(sessionsDir, "stale_orphan_session").apply {
            mkdirs()
            File(this, "stale.bin").writeText("orphan")
        }

        val manager = createManager(
            connectivity = fakeConn,
            legacyDbDeleter = { legacyDbDeleted = true }
        )
        val story = registerValidV3Bundle("/conn")
        manager.startOrAttachPreparation(story, "uid_1")
        val ready = awaitTerminalOrReady(manager) as SessionPreparationState.Ready

        // Cold startup sweep must wipe stale session + legacy bundles WITHOUT touching active session
        manager.cleanupStaleAndLegacyStorage()
        assertTrue(legacyDbDeleted)
        assertFalse(legacyBundlesDir.exists())
        assertFalse(staleSessionDir.exists())
        assertTrue(ready.session.sessionDir.exists())

        // Offline drop transitions Ready -> PausedOffline
        fakeConn.flow.value = false
        delay(80L)
        assertTrue(manager.state.value is SessionPreparationState.PausedOffline)

        // Back online restores Ready cleanly while files remain
        fakeConn.flow.value = true
        delay(80L)
        assertTrue(manager.state.value is SessionPreparationState.Ready)

        // Closing deletes active session directory
        manager.closeSession(ready.session.sessionId)
        assertFalse(ready.session.sessionDir.exists())
        assertEquals(0L, manager.cacheStats.value.totalBytes)

        // Sign out wipes everything
        manager.startOrAttachPreparation(story, "uid_1")
        awaitTerminalOrReady(manager)
        manager.onSignOutCleanup()
        assertEquals(SessionPreparationState.Idle, manager.state.value)
        assertEquals(0L, manager.cacheStats.value.totalBytes)
    }
}
