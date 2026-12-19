package com.storymotion.app

import com.storymotion.app.data.remote.CoilImageLoaderProvider
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.session.DirectoryListingResult
import com.storymotion.app.data.session.DirectorySizeResult
import com.storymotion.app.data.session.FilesystemEntryInspection
import com.storymotion.app.data.session.NioSessionFileOperations
import com.storymotion.app.data.session.PartScanResult
import com.storymotion.app.data.session.RegularFileVerificationResult
import com.storymotion.app.data.session.SafeDeleteOutcome
import com.storymotion.app.data.session.SessionFileOperations
import com.storymotion.app.data.session.SessionPreparationError
import com.storymotion.app.data.session.SessionPreparationState
import com.storymotion.app.data.session.SessionVerificationState
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.data.session.SymlinkInspectionResult
import com.storymotion.app.model.CatalogValidation
import com.storymotion.app.model.IntegrityCoverage
import com.storymotion.app.model.StorySummary
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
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
        val delayPerChunkMs: Long = 0L,
        val headers: Map<String, String> = emptyMap(),
        val repeatCount: Int = 1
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
            payload.headers.forEach { (k, v) ->
                exchange.responseHeaders.add(k, v)
            }
            val totalLen = payload.advertisedContentLength ?: (payload.bytes.size.toLong() * payload.repeatCount)
            exchange.sendResponseHeaders(payload.status, totalLen)
            exchange.responseBody.use { out ->
                repeat(payload.repeatCount) {
                    if (payload.delayPerChunkMs > 0L) {
                        val half = (payload.bytes.size / 2).coerceAtLeast(1)
                        out.write(payload.bytes, 0, half)
                        out.flush()
                        Thread.sleep(payload.delayPerChunkMs)
                        if (payload.bytes.size > half) {
                            out.write(payload.bytes, half, payload.bytes.size - half)
                        }
                    } else if (payload.bytes.isNotEmpty()) {
                        out.write(payload.bytes)
                    }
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
        allowLocalHttpForTests: Boolean = true,
        legacyDbDeleter: () -> Boolean = { true },
        fileOps: SessionFileOperations = NioSessionFileOperations(),
        sessionsRootOverride: File = sessionsDir,
        onBeforeAssetReVerify: suspend (String) -> Unit = {}
    ): StorySessionManager = StorySessionManager(
        sessionsRootDir = sessionsRootOverride,
        legacyFilesRootDir = legacyBundlesDir,
        legacyDatabaseDeleter = legacyDbDeleter,
        okHttpClient = OkHttpClient(),
        connectivityChecker = connectivity,
        availableBytesProvider = availableBytesProvider,
        maxPerAssetBytes = maxPerAssetBytes,
        maxPerStoryBytes = maxPerStoryBytes,
        allowLocalHttpForTests = allowLocalHttpForTests,
        fileOps = fileOps,
        onBeforeAssetReVerify = onBeforeAssetReVerify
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
                is SessionPreparationState.ConnectivityLost ->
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
                  "endTimeMs": 4000,
                  "primaryImage": {
                    "file": "images/page_001.jpg",
                    "sha256": "${sha256Hex(page1)}",
                    "sizeBytes": ${page1.size},
                    "mimeType": "image/jpeg",
                    "role": "page_primary_image"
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
                        "mimeType": "audio/wav",
                        "role": "sfx"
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
        assertEquals(4, session.verifiedAssets.size)
        assertTrue(session.verifiedAssets.values.all { it.sha256Verified && it.formatVerified })
        val leftoverParts = session.sessionDir.walkTopDown().filter { it.name.endsWith(".part") }.toList()
        assertTrue("No .part files may remain after promotion", leftoverParts.isEmpty())
    }

    @Test
    fun `partial v2 manifest like lighthouse_signal reports incomplete sizes honestly and computes actual verified bytes`() = runBlocking {
        val prefix = "/v2partial"
        val cover = fakeJpeg(200)
        val narration = fakeMp3(300)
        val page1 = fakeJpeg(1000)
        val page2 = fakeJpeg(1200)
        val sfx = fakeWav(400)

        val v2Manifest = """
            {
              "schemaVersion": 2,
              "storyId": "lighthouse_signal",
              "version": 2,
              "title": "The Signal at Blackrock",
              "language": "en",
              "totalDurationMs": 8000,
              "narration": { "file": "narration.mp3", "sha256": "${sha256Hex(narration)}", "sizeBytes": ${narration.size} },
              "cover": { "file": "cover.jpg", "sha256": "${sha256Hex(cover)}", "sizeBytes": ${cover.size}, "width": 700, "height": 1000 },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 4000,
                  "primaryImage": "images/page_001.jpg",
                  "words": [{ "text": "Look", "startMs": 0, "endMs": 500 }]
                },
                {
                  "pageNumber": 2,
                  "startTimeMs": 4000,
                  "endTimeMs": 8000,
                  "primaryImage": "images/page_002.jpg",
                  "words": [
                    {
                      "text": "Fog",
                      "startMs": 4000,
                      "endMs": 4800,
                      "sfx": { "id": "horn", "file": "sfx/horn.wav", "sha256": "${sha256Hex(sfx)}" }
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        routes["$prefix/manifest.json"] = RoutePayload(bytes = v2Manifest.toByteArray())
        routes["$prefix/cover.jpg"] = RoutePayload(bytes = cover)
        routes["$prefix/narration.mp3"] = RoutePayload(bytes = narration)
        routes["$prefix/images/page_001.jpg"] = RoutePayload(bytes = page1)
        routes["$prefix/images/page_002.jpg"] = RoutePayload(bytes = page2)
        routes["$prefix/sfx/horn.wav"] = RoutePayload(bytes = sfx)

        val story = StorySummary(
            id = "lighthouse_signal",
            title = "The Signal at Blackrock",
            category = "Mystery",
            language = "en",
            coverUrl = "$baseUrl$prefix/cover.jpg",
            manifestUrl = "$baseUrl$prefix/manifest.json",
            version = 2L,
            pageCount = 2L,
            durationMs = 8000L,
            isPublished = true
        )

        val observedDownloadingStates = mutableListOf<SessionPreparationState.Downloading>()
        val manager = createManager()
        manager.startOrAttachPreparation(story, "uid_1")
        val deadline = System.currentTimeMillis() + 6000L
        while (System.currentTimeMillis() < deadline) {
            val st = manager.state.value
            if (st is SessionPreparationState.Downloading) observedDownloadingStates += st
            if (st is SessionPreparationState.Ready) break
            delay(5L)
        }

        val ready = manager.state.value as SessionPreparationState.Ready
        assertEquals(IntegrityCoverage.PARTIAL_V2_LEGACY, ready.session.integrityCoverage)
        assertFalse(ready.session.manifest.hasCompleteExpectedSize)
        assertEquals(2, ready.session.manifest.sizedAssetCount)
        assertEquals(5, ready.session.manifest.totalAssetCount)
        assertEquals(500L, ready.session.manifest.knownExpectedBytes)
        val expectedActualBytes = (cover.size + narration.size + page1.size + page2.size + sfx.size).toLong()
        assertEquals(expectedActualBytes, ready.session.totalVerifiedBytes)
        assertTrue(observedDownloadingStates.all { !it.hasCompleteExpectedSize && it.totalExpectedBytes == null })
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
    fun `blocks 302 redirects to github com and untrusted hosts`() = runBlocking {
        val story = registerValidV3Bundle("/redir", storyId = "moon_redir")
        routes["/redir/manifest.json"] = RoutePayload(
            status = 302,
            bytes = ByteArray(0),
            headers = mapOf("Location" to "https://github.com/Mina990/storymotion-cdn/blob/main/manifest.json")
        )
        val manager = createManager()
        manager.startOrAttachPreparation(story, "uid_1")
        val st = awaitTerminalOrReady(manager, "moon_redir")
        assertTrue("Expected InvalidManifestUrl error but got $st", (st as? SessionPreparationState.Error)?.error is SessionPreparationError.InvalidManifestUrl)

        val assetRedir = registerValidV3Bundle("/asset_redir", storyId = "moon_asset_redir")
        routes["/asset_redir/images/page_001.jpg"] = RoutePayload(
            status = 302,
            bytes = ByteArray(0),
            headers = mapOf("Location" to "https://evil.example.com/payload.jpg")
        )
        manager.startOrAttachPreparation(assetRedir, "uid_1")
        val st2 = awaitTerminalOrReady(manager, "moon_asset_redir")
        assertTrue((st2 as? SessionPreparationState.Error)?.error is SessionPreparationError.InvalidManifestUrl)

        val branchRedir = registerValidV3Bundle("/branch_redir", storyId = "moon_branch_redir")
        routes["/branch_redir/manifest.json"] = RoutePayload(
            status = 302,
            bytes = ByteArray(0),
            headers = mapOf("Location" to "https://raw.githubusercontent.com/Mina990/storymotion-cdn/dev/stories/moon_branch_redir/manifest.json")
        )
        manager.startOrAttachPreparation(branchRedir, "uid_1")
        val st3 = awaitTerminalOrReady(manager, "moon_branch_redir")
        assertTrue((st3 as? SessionPreparationState.Error)?.error is SessionPreparationError.InvalidManifestUrl)

        val coilClient = CoilImageLoaderProvider.createNoDiskCacheOkHttpClient()
        assertFalse(coilClient.followRedirects)
        assertFalse(coilClient.followSslRedirects)
        assertNull(coilClient.cache)
        assertEquals(0, sessionsDir.listFiles()?.size ?: 0)
    }

    @Test
    fun `rejects non-allowlisted manifest URLs in production allowlist mode`() = runBlocking {
        assertTrue(
            CatalogValidation.isApprovedCdnUrl(
                "https://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/lighthouse_signal/v002/manifest.json",
                allowLocalHttpForTests = false
            )
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl(
                "https://github.com/Mina990/storymotion-cdn/raw/main/stories/lighthouse_signal/v002/manifest.json",
                allowLocalHttpForTests = false
            )
        )
        assertFalse(
            CatalogValidation.isApprovedCdnUrl(
                "https://raw.githubusercontent.com/attacker/storymotion-cdn/main/manifest.json",
                allowLocalHttpForTests = false
            )
        )

        val prodManager = createManager(allowLocalHttpForTests = false)
        val untrustedStory = StorySummary(
            id = "bad_host",
            title = "Bad Host",
            category = "Mystery",
            language = "en",
            coverUrl = "https://example.com/cover.jpg",
            manifestUrl = "https://example.com/manifest.json",
            version = 1L,
            pageCount = 1L,
            durationMs = 1000L,
            isPublished = true
        )
        prodManager.startOrAttachPreparation(untrustedStory, "uid_1")
        val st = awaitTerminalOrReady(prodManager, "bad_host")
        assertTrue((st as? SessionPreparationState.Error)?.error is SessionPreparationError.StoryNotPublishedOrInvalid)
    }

    @Test
    fun `streaming manifest reader rejects over-5MB manifest before allocating full body`() = runBlocking {
        val story = registerValidV3Bundle("/bigmanifest", storyId = "moon_big_manifest")
        val chunk = ByteArray(1024 * 1024) { ' '.code.toByte() }
        routes["/bigmanifest/manifest.json"] = RoutePayload(
            bytes = chunk,
            advertisedContentLength = 6L * 1024L * 1024L,
            repeatCount = 6
        )
        val manager = createManager()
        manager.startOrAttachPreparation(story, "uid_1")
        val st = awaitTerminalOrReady(manager, "moon_big_manifest")
        assertTrue((st as? SessionPreparationState.Error)?.error is SessionPreparationError.FileSizeLimitExceeded)
        assertEquals(0, sessionsDir.listFiles()?.size ?: 0)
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
    fun `storage limit per-asset cap and per-story cap enforce hard bounds`() = runBlocking {
        val story = registerValidV3Bundle("/limits", storyId = "moon_limits")
        val lowSpaceManager = createManager(availableBytesProvider = { 1024L })
        lowSpaceManager.startOrAttachPreparation(story, "uid_1")
        val lowSpaceState = awaitTerminalOrReady(lowSpaceManager, "moon_limits")
        assertTrue((lowSpaceState as? SessionPreparationState.Error)?.error is SessionPreparationError.InsufficientStorage)

        val tinyCapManager = createManager(maxPerAssetBytes = 100L)
        tinyCapManager.startOrAttachPreparation(story, "uid_1")
        val tinyCapState = awaitTerminalOrReady(tinyCapManager, "moon_limits")
        assertTrue((tinyCapState as? SessionPreparationState.Error)?.error is SessionPreparationError.FileSizeLimitExceeded)

        val tinyStoryManager = createManager(maxPerStoryBytes = 600L)
        tinyStoryManager.startOrAttachPreparation(story, "uid_1")
        val tinyStoryState = awaitTerminalOrReady(tinyStoryManager, "moon_limits")
        assertTrue((tinyStoryState as? SessionPreparationState.Error)?.error is SessionPreparationError.FileSizeLimitExceeded)
    }

    @Test
    fun `duplicate concurrent request attaches cleanly and slow download cancellation cleans part files immediately`() = runBlocking {
        val story = registerValidV3Bundle("/slow", storyId = "moon_slow")
        val origNar = routes["/slow/narration.mp3"]!!
        routes["/slow/narration.mp3"] = origNar.copy(delayPerChunkMs = 200L)

        val manager = createManager()
        manager.startOrAttachPreparation(story, "uid_1")
        delay(40L)
        manager.startOrAttachPreparation(story, "uid_1")

        val ready = awaitTerminalOrReady(manager, "moon_slow")
        assertTrue(ready is SessionPreparationState.Ready)
        assertEquals(1, requestCounts["/slow/manifest.json"]?.get())

        val slowStory = registerValidV3Bundle("/cancel", storyId = "moon_cancel")
        routes["/cancel/narration.mp3"] = routes["/cancel/narration.mp3"]!!.copy(delayPerChunkMs = 1500L)
        manager.startOrAttachPreparation(slowStory, "uid_1")
        delay(80L)
        val t0 = System.currentTimeMillis()
        manager.cancelPreparation()
        val cancelled = awaitTerminalOrReady(manager, "moon_cancel", timeoutMs = 1500L)
        val cancelElapsed = System.currentTimeMillis() - t0
        assertTrue("Expected Cancelled but got $cancelled", cancelled is SessionPreparationState.Cancelled)
        assertTrue("Cancellation should abort blocked HTTP stream quickly (<1000ms), took ${cancelElapsed}ms", cancelElapsed < 1000L)
        delay(80L)
        assertTrue(sessionsDir.listFiles()?.isEmpty() ?: true)
    }

    @Test
    fun `READY audit rejects leftover part files and activateSession and closeSession enforce ownership and idempotency`() = runBlocking {
        val story = registerValidV3Bundle("/ownership", storyId = "moon_owner")
        val manager = createManager()
        manager.startOrAttachPreparation(story, "uid_owner")
        val ready = awaitTerminalOrReady(manager, "moon_owner") as SessionPreparationState.Ready
        val sid = ready.session.sessionId

        // Wrong UID cannot activate or retrieve or close session
        assertNull(manager.activeSessionOrNull(sid, currentUid = "uid_other"))
        assertNull(manager.activateSession(sid, currentUid = "uid_other"))

        // Leftover .part file fails integrity audit
        val fakePart = File(ready.session.sessionDir, "cover.webp.part").apply { writeText("partial") }
        val partScan = ready.session.findLeftoverPartFiles()
        assertTrue(partScan is PartScanResult.Found && partScan.partFiles.isNotEmpty())
        assertTrue(ready.session.verifyRequiredFilesPresent().any { it.startsWith("leftover_part:") })
        fakePart.delete()

        // Owner activates cleanly -> Active state
        val activated = manager.activateSession(sid, "uid_owner")
        assertNotNull(activated)
        assertTrue(manager.state.value is SessionPreparationState.Active)

        // Concurrent / repeated closes are completely idempotent and leave Closed state without errors
        coroutineScope {
            listOf(
                async { manager.closeSession(sid, "uid_owner") },
                async { manager.closeSession(sid, "uid_owner") },
                async { manager.closeSession("unknown_id", "uid_owner") }
            ).awaitAll()
        }
        assertTrue(manager.state.value is SessionPreparationState.Closed)
        assertFalse(ready.session.sessionDir.exists())
        assertEquals(0L, manager.cacheStats.value.totalBytes)
    }

    @Test
    fun `connectivity drop cleans active session without auto-restarting and signOut and startup cleanup behave safely`() = runBlocking {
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
            legacyDbDeleter = {
                legacyDbDeleted = true
                true
            }
        )
        val story = registerValidV3Bundle("/conn")
        manager.startOrAttachPreparation(story, "uid_1")
        val ready = awaitTerminalOrReady(manager) as SessionPreparationState.Ready

        // Cold startup sweep must wipe stale session + legacy bundles WITHOUT touching active session
        val sweepResult = manager.cleanupStaleAndLegacyStorage()
        assertTrue(sweepResult.allCleaned)
        assertTrue(legacyDbDeleted)
        assertFalse(legacyBundlesDir.exists())
        assertFalse(staleSessionDir.exists())
        assertTrue(ready.session.sessionDir.exists())

        // Offline drop cleans Ready session and transitions to ConnectivityLost (no PausedOffline!)
        fakeConn.flow.value = false
        delay(100L)
        assertTrue(manager.state.value is SessionPreparationState.ConnectivityLost)
        assertFalse(ready.session.sessionDir.exists())

        // Reconnecting MUST NOT automatically restart download or restore Ready
        fakeConn.flow.value = true
        delay(100L)
        assertTrue(manager.state.value is SessionPreparationState.ConnectivityLost)

        // Mid-download connectivity loss cancels cleanly and wipes partial files
        val midDropStory = registerValidV3Bundle("/middrop", storyId = "moon_middrop")
        routes["/middrop/narration.mp3"] = routes["/middrop/narration.mp3"]!!.copy(delayPerChunkMs = 1500L)
        manager.startOrAttachPreparation(midDropStory, "uid_1")
        delay(80L)
        fakeConn.flow.value = false
        val lostState = awaitTerminalOrReady(manager, "moon_middrop", timeoutMs = 1500L)
        assertTrue("Expected ConnectivityLost but got $lostState", lostState is SessionPreparationState.ConnectivityLost)
        delay(80L)
        assertTrue(sessionsDir.listFiles()?.isEmpty() ?: true)

        // Sign out by a DIFFERENT user must NOT destroy uid_1's active transfer/session
        fakeConn.flow.value = true
        manager.startOrAttachPreparation(midDropStory, "uid_1")
        delay(80L)
        manager.onSignOutCleanup(signedOutUid = "uid_other")
        assertTrue(manager.state.value !is SessionPreparationState.Idle)

        // Sign out by owning user cancels HTTP transfer immediately and wipes all temp dirs
        manager.onSignOutCleanup(signedOutUid = "uid_1")
        assertEquals(SessionPreparationState.Idle, manager.state.value)
        assertEquals(0L, manager.cacheStats.value.totalBytes)
        assertFalse(sessionsDir.exists())
    }

    @Test
    fun `blocks 301 307 308 redirects, http downgrade, truncated streams, and invalid asset paths`() = runBlocking {
        for (code in listOf(301, 307, 308)) {
            val sid = "moon_redir_$code"
            val story = registerValidV3Bundle("/r_$code", storyId = sid)
            routes["/r_$code/manifest.json"] = RoutePayload(
                status = code,
                bytes = ByteArray(0),
                headers = mapOf("Location" to "https://evil.example.com/manifest.json")
            )
            val manager = createManager()
            manager.startOrAttachPreparation(story, "uid_1")
            val st = awaitTerminalOrReady(manager, sid)
            assertTrue(
                "HTTP $code redirect must fail with InvalidManifestUrl, got $st",
                (st as? SessionPreparationState.Error)?.error is SessionPreparationError.InvalidManifestUrl
            )
            assertEquals(0, sessionsDir.listFiles()?.size ?: 0)
        }

        // HTTP downgrade attempt in production allowlist mode is rejected
        assertFalse(
            CatalogValidation.isApprovedCdnUrl(
                "http://raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/lighthouse_signal/manifest.json",
                allowLocalHttpForTests = false
            )
        )

        // Truncated stream (advertised Content-Length > actual bytes on unhashed v2 page image) cleans up cleanly
        val cover = fakeJpeg(80)
        val narration = fakeMp3(160)
        val page1 = fakeJpeg(160)
        val truncatedManifest = """
            {
              "schemaVersion": 2,
              "storyId": "moon_truncated",
              "version": 1,
              "title": "Truncated Tale",
              "language": "en",
              "totalDurationMs": 4000,
              "narration": { "file": "narration.mp3", "sha256": "${sha256Hex(narration)}", "sizeBytes": ${narration.size} },
              "cover": { "file": "cover.jpg", "sha256": "${sha256Hex(cover)}", "sizeBytes": ${cover.size}, "width": 700, "height": 1000 },
              "pages": [
                {
                  "pageNumber": 1,
                  "startTimeMs": 0,
                  "endTimeMs": 4000,
                  "primaryImage": "images/page_001.jpg",
                  "words": [{ "text": "Cut", "startMs": 0, "endMs": 800 }]
                }
              ]
            }
        """.trimIndent()
        routes["/trunc/manifest.json"] = RoutePayload(bytes = truncatedManifest.toByteArray())
        routes["/trunc/cover.jpg"] = RoutePayload(bytes = cover)
        routes["/trunc/narration.mp3"] = RoutePayload(bytes = narration)
        routes["/trunc/images/page_001.jpg"] = RoutePayload(
            bytes = page1.copyOf(40),
            advertisedContentLength = 160L
        )
        val truncStory = StorySummary(
            id = "moon_truncated",
            title = "Truncated Tale",
            category = "Mystery",
            language = "en",
            coverUrl = "$baseUrl/trunc/cover.jpg",
            manifestUrl = "$baseUrl/trunc/manifest.json",
            version = 1L,
            pageCount = 1L,
            durationMs = 4000L,
            isPublished = true
        )
        val manager = createManager()
        manager.startOrAttachPreparation(truncStory, "uid_1")
        val truncState = awaitTerminalOrReady(manager, "moon_truncated")
        assertTrue("Expected Error for truncated stream, got $truncState", truncState is SessionPreparationState.Error)
        val err = (truncState as SessionPreparationState.Error).error
        assertTrue(
            "Truncated stream must produce NetworkFailure or IntegrityVerificationFailed, got $err",
            err is SessionPreparationError.NetworkFailure || err is SessionPreparationError.IntegrityVerificationFailed
        )
        assertEquals(0, sessionsDir.listFiles()?.size ?: 0)
    }

    // -------------------------------------------------------------------------
    // Finding A: Symlink-safe NIO traversal, deletion, and canonical containment
    // -------------------------------------------------------------------------

    @Test
    fun `finding A1 and A2 - cache stats and inactive cache cleanup ignore symlink targets without external deletion`() = runBlocking {
        val outsideDir = tempFolder.newFolder("external_sensitive_dir")
        val sentinelFile = File(outsideDir, "sentinel.bin").apply {
            writeBytes(ByteArray(4096) { 0x42 })
        }

        val inactiveDir = File(sessionsDir, "stale_with_symlink").apply { mkdirs() }
        val localFile = File(inactiveDir, "local.bin").apply { writeBytes(ByteArray(128) { 0x11 }) }
        val symlinkInsideInactive = File(inactiveDir, "linked_outside").toPath()
        Files.createSymbolicLink(symlinkInsideInactive, outsideDir.toPath())

        val directSymlinkChild = File(sessionsDir, "direct_link_child").toPath()
        Files.createSymbolicLink(directSymlinkChild, outsideDir.toPath())

        val manager = createManager()
        val stats = manager.refreshCacheStats()
        assertEquals("Cache stats must count only real session bytes, not symlink target bytes", 128L, stats.inactiveBytes)

        val clearResult = manager.clearInactiveCache()
        assertTrue(clearResult.allCleaned)
        assertFalse(localFile.exists())
        assertFalse(inactiveDir.exists())
        assertFalse(Files.exists(directSymlinkChild, java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertTrue("External directory must remain untouched", outsideDir.exists())
        assertTrue("External sentinel file must remain untouched", sentinelFile.exists())
        assertEquals(4096, sentinelFile.length().toInt())
    }

    @Test
    fun `finding A3 - deleteTreeSafely unlinks symlink itself without traversing target`() {
        val ops = NioSessionFileOperations()
        val externalDir = tempFolder.newFolder("ext_target_dir")
        val externalFile = File(externalDir, "preserve_me.txt").apply { writeText("keep") }

        val nestedSession = File(sessionsDir, "sess_link_test").apply { mkdirs() }
        val innerLink = File(nestedSession, "shortcut").toPath()
        Files.createSymbolicLink(innerLink, externalDir.toPath())

        val outcome = ops.deleteTreeSafely(nestedSession, boundaryRoot = sessionsDir)
        assertTrue(outcome.allCleaned)
        assertFalse(Files.exists(innerLink, java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertFalse(nestedSession.exists())
        assertTrue("Symlink target file must NOT be deleted", externalFile.exists())
    }

    @Test
    fun `finding A4 - rejects unexpected symlink at sessionsRootDir and handles symlinked session child safely`() = runBlocking {
        val externalTarget = tempFolder.newFolder("root_symlink_target")
        val externalMarker = File(externalTarget, "untouched.dat").apply { writeText("safe") }
        val symlinkRoot = File(tempFolder.root, "symlink_story_sessions")
        Files.createSymbolicLink(symlinkRoot.toPath(), externalTarget.toPath())

        val managerWithSymlinkRoot = createManager(sessionsRootOverride = symlinkRoot)
        val clearRes = managerWithSymlinkRoot.clearInactiveCache()
        assertFalse("clearInactiveCache must reject symlinked sessionsRootDir", clearRes.allCleaned)
        assertTrue(clearRes.failedPaths.contains("root_boundary_invalid"))
        assertTrue("External target files must stay intact", externalMarker.exists())

        val story = registerValidV3Bundle("/symroot", storyId = "moon_symroot")
        managerWithSymlinkRoot.startOrAttachPreparation(story, "uid_1")
        val prepState = awaitTerminalOrReady(managerWithSymlinkRoot, "moon_symroot")
        assertTrue((prepState as? SessionPreparationState.Error)?.error is SessionPreparationError.StorageFailure)

        // Child session entry that is itself a symlink under real sessionsDir must be unlinked without traversing external target
        val ops = NioSessionFileOperations()
        val childSymlinkSession = File(sessionsDir, "child_session_symlink").toPath()
        Files.createSymbolicLink(childSymlinkSession, externalTarget.toPath())
        val childOutcome = ops.deleteTreeSafely(childSymlinkSession.toFile(), boundaryRoot = sessionsDir)
        assertTrue(childOutcome.allCleaned)
        assertFalse(Files.exists(childSymlinkSession, java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertTrue(externalMarker.exists())
    }

    @Test
    fun `finding A5 - rejects path traversal outside canonical story_sessions root`() {
        val ops = NioSessionFileOperations()
        val outsideDir = tempFolder.newFolder("outside_story_sessions")
        val outsideMarker = File(outsideDir, "important.txt").apply { writeText("precious") }

        val escapingTarget = File(sessionsDir, "../outside_story_sessions")
        val outcome = ops.deleteTreeSafely(escapingTarget, boundaryRoot = sessionsDir)
        assertFalse(outcome.allCleaned)
        assertTrue(outcome.securityBlocked)
        assertTrue(outsideMarker.exists())
    }

    @Test
    fun `finding A6 - avoids infinite traversal through symlink cycles in stats, part-scan, and cleanup`() {
        val ops = NioSessionFileOperations()
        val cycleDir = File(sessionsDir, "cyclic_session").apply { mkdirs() }
        val payload = File(cycleDir, "asset.bin").apply { writeBytes(ByteArray(64) { 1 }) }
        val part = File(cycleDir, "pending.part").apply { writeBytes(ByteArray(12)) }
        val selfLink = File(cycleDir, "loop_to_self").toPath()
        Files.createSymbolicLink(selfLink, cycleDir.toPath())

        assertEquals(DirectorySizeResult.Complete(76L), ops.computeDirectorySize(cycleDir))
        assertEquals(PartScanResult.Found(listOf("pending.part")), ops.findLeftoverPartFilesNoFollow(cycleDir))

        val outcome = ops.deleteTreeSafely(cycleDir, boundaryRoot = sessionsDir)
        assertTrue(outcome.allCleaned)
        assertFalse(payload.exists())
        assertFalse(part.exists())
        assertFalse(cycleDir.exists())
    }

    @Test
    fun `finding A7 and A8 - handles non-regular files and dangling symlinks safely`() = runBlocking {
        val ops = NioSessionFileOperations()
        val testDir = File(sessionsDir, "special_entries").apply { mkdirs() }
        val brokenLink = File(testDir, "broken_target.webp").toPath()
        Files.createSymbolicLink(brokenLink, File(tempFolder.root, "does_not_exist_target").toPath())

        // Attempt POSIX FIFO creation (non-regular file); skip only the FIFO sub-check if OS lacks mkfifo
        val fifoFile = File(testDir, "named_pipe.fifo")
        val mkfifoRes = runCatching {
            val proc = ProcessBuilder("mkfifo", fifoFile.absolutePath).start()
            proc.waitFor(3, TimeUnit.SECONDS) && proc.exitValue() == 0
        }.getOrDefault(false)

        if (mkfifoRes) {
            assertFalse("FIFO is non-regular and must fail verifyRegularFileNoFollow", ops.verifyRegularFileNoFollow(fifoFile, testDir))
        }
        assertFalse("Dangling symlink must fail verifyRegularFileNoFollow", ops.verifyRegularFileNoFollow(brokenLink.toFile(), testDir))
        assertEquals(DirectorySizeResult.Complete(0L), ops.computeDirectorySize(testDir))

        val clearRes = createManager().clearInactiveCache()
        assertTrue("Dangling symlink and special entries must delete cleanly", clearRes.allCleaned)
        assertFalse(testDir.exists())
    }

    @Test
    fun `finding A9 - verifyRequiredFilesPresent rejects symlinked asset inside active session`() = runBlocking {
        val outsideSecret = File(tempFolder.root, "secret_cover.webp").apply { writeBytes(fakeWebp(96)) }
        val story = registerValidV3Bundle("/assetlink", storyId = "moon_assetlink")
        val manager = createManager()
        manager.startOrAttachPreparation(story, "uid_1")
        val ready = awaitTerminalOrReady(manager, "moon_assetlink") as SessionPreparationState.Ready

        val coverFile = ready.session.coverFile!!
        assertTrue(coverFile.delete())
        Files.createSymbolicLink(coverFile.toPath(), outsideSecret.toPath())

        val missing = ready.session.verifyRequiredFilesPresent()
        assertTrue("Symlinked asset inside session must be rejected", missing.contains(coverFile.name))
        assertTrue("External target must remain untouched after closing session", outsideSecret.exists())
        manager.closeSession(ready.session.sessionId, "uid_1")
        assertTrue("External target must remain untouched after cleanup", outsideSecret.exists())
    }

    // -------------------------------------------------------------------------
    // Finding B: Cleanup status propagation, lock-failure injection, and retry
    // -------------------------------------------------------------------------

    private class InjectableFailingFileOps(
        private val delegate: SessionFileOperations = NioSessionFileOperations()
    ) : SessionFileOperations by delegate {
        @Volatile
        var failDeletesForDirName: String? = null

        @Volatile
        var failRootDelete: Boolean = false

        override fun deleteTreeSafely(target: File, boundaryRoot: File?): SafeDeleteOutcome {
            if (failRootDelete && boundaryRoot != null && target.toPath().normalize() == boundaryRoot.toPath().normalize()) {
                return SafeDeleteOutcome(allCleaned = false, failedEntries = listOf("story_sessions"))
            }
            val blockName = failDeletesForDirName
            if (blockName != null && target.name == blockName) {
                return SafeDeleteOutcome(allCleaned = false, failedEntries = listOf("$blockName/locked_asset.bin"))
            }
            return delegate.deleteTreeSafely(target, boundaryRoot)
        }
    }

    @Test
    fun `finding B1 to B7 - cleanup failures propagate accurately, never leak raw paths, preserve safety on close and signout, and recover on retry`() = runBlocking {
        val failingOps = InjectableFailingFileOps()
        val staleDir = File(sessionsDir, "locked_stale_dir").apply {
            mkdirs()
            File(this, "stale.bin").writeText("locked")
        }

        failingOps.failDeletesForDirName = "locked_stale_dir"
        var allowLegacyDbDelete = false
        val manager = createManager(
            fileOps = failingOps,
            legacyDbDeleter = { allowLegacyDbDelete }
        )

        // 1. clearInactiveCache reports allCleaned = false + cleanupNeedsRetry = true without leaking raw absolute path
        val inactiveErr = manager.clearInactiveCache()
        assertFalse(inactiveErr.allCleaned)
        assertTrue(inactiveErr.pendingRetry)
        assertTrue(manager.cleanupNeedsRetry.value)
        assertTrue(inactiveErr.failedPaths.any { it.contains("locked_stale_dir") })
        assertTrue(
            "failedPaths must use redacted relative names, never raw absolute filesystem paths: ${inactiveErr.failedPaths}",
            inactiveErr.failedPaths.none { it.contains(sessionsDir.absolutePath) }
        )

        // 2. StartupCleanupCoordinator retries after initial legacy DB or FS failure, then stops once allCleaned = true
        val coordinator = com.storymotion.app.StartupCleanupCoordinator()
        val firstRun = coordinator.runIfNeeded(manager)
        assertNotNull(firstRun)
        assertFalse(firstRun!!.allCleaned)
        assertFalse(firstRun.legacyDatabaseCleaned)
        assertFalse(coordinator.isCompletedCleanly())

        // Retry with FS fixed but legacyDb still failing -> still retries & incomplete
        failingOps.failDeletesForDirName = null
        val secondRun = coordinator.runIfNeeded(manager)
        assertNotNull(secondRun)
        assertFalse(secondRun!!.allCleaned)
        assertFalse(secondRun.legacyDatabaseCleaned)
        assertFalse(coordinator.isCompletedCleanly())

        // Third run after legacyDb deleter succeeds -> allCleaned = true, cleanupNeedsRetry cleared, 4th run skips
        allowLegacyDbDelete = true
        val thirdRun = coordinator.runIfNeeded(manager)
        assertNotNull(thirdRun)
        assertTrue(thirdRun!!.allCleaned)
        assertTrue(thirdRun.legacyDatabaseCleaned)
        assertFalse(manager.cleanupNeedsRetry.value)
        assertTrue(coordinator.isCompletedCleanly())
        assertNull("Subsequent startup check must skip cleanly when already complete", coordinator.runIfNeeded(manager))

        // 3. closeSession with injected deletion failure returns allCleaned = false, Closed(allCleaned = false),
        //    sets cleanupNeedsRetry = true, AND revokes session so it cannot be reactivated
        val story = registerValidV3Bundle("/b_close", storyId = "moon_b_close")
        manager.startOrAttachPreparation(story, "uid_1")
        val ready = awaitTerminalOrReady(manager, "moon_b_close") as SessionPreparationState.Ready
        val sid = ready.session.sessionId
        failingOps.failDeletesForDirName = sid

        val closeRes = manager.closeSession(sid, "uid_1")
        assertFalse(closeRes.allCleaned)
        assertTrue(closeRes.pendingRetry)
        assertTrue(manager.cleanupNeedsRetry.value)
        val closedState = manager.state.value as SessionPreparationState.Closed
        assertFalse(closedState.allCleaned)
        assertNull("Closed session must NEVER remain retrievable even if file deletion fails", manager.activeSessionOrNull(sid, "uid_1"))
        assertNull("Closed session must NEVER be reactivable even if file deletion fails", manager.activateSession(sid, "uid_1"))

        // Re-arm coordinator should now run because cleanupNeedsRetry = true!
        failingOps.failDeletesForDirName = null
        val recoveryRun = coordinator.runIfNeeded(manager)
        assertNotNull("Coordinator must re-run when cleanupNeedsRetry was set after close failure", recoveryRun)
        assertTrue(recoveryRun!!.allCleaned)
        assertFalse(manager.cleanupNeedsRetry.value)

        // 4. onSignOutCleanup with injected failure still completes Idle state & revokes session without hanging sign-out
        val storySignOut = registerValidV3Bundle("/b_signout", storyId = "moon_b_signout")
        manager.startOrAttachPreparation(storySignOut, "uid_1")
        val readySignOut = awaitTerminalOrReady(manager, "moon_b_signout") as SessionPreparationState.Ready
        failingOps.failRootDelete = true
        failingOps.failDeletesForDirName = readySignOut.session.sessionId

        val signOutRes = manager.onSignOutCleanup("uid_1")
        assertFalse(signOutRes.allCleaned)
        assertTrue(manager.cleanupNeedsRetry.value)
        assertEquals(SessionPreparationState.Idle, manager.state.value)
        assertNull(manager.activeSessionOrNull(readySignOut.session.sessionId, "uid_1"))

        // Recovery clears remaining residual session cleanly
        failingOps.failRootDelete = false
        failingOps.failDeletesForDirName = null
        assertTrue(manager.cleanupStaleAndLegacyStorage().allCleaned)
        assertFalse(manager.cleanupNeedsRetry.value)
    }

    @Test
    fun `finding B8 and B9 - connectivity loss deletion failure sets retry flag and cross-user signout propagates inactive failures while protecting active owner`() = runBlocking {
        val fakeConn = FakeConnectivity(true)
        val failingOps = InjectableFailingFileOps()
        val orphan = File(sessionsDir, "other_user_orphan").apply {
            mkdirs()
            File(this, "orphan.dat").writeText("orphan")
        }

        val manager = createManager(connectivity = fakeConn, fileOps = failingOps)
        val story = registerValidV3Bundle("/b_conn", storyId = "moon_b_conn")
        manager.startOrAttachPreparation(story, "uid_owner")
        val ready = awaitTerminalOrReady(manager, "moon_b_conn") as SessionPreparationState.Ready

        // Cross-user sign-out fails to delete orphan -> reports failure cleanly WITHOUT disrupting uid_owner's session
        failingOps.failDeletesForDirName = "other_user_orphan"
        val crossUserRes = manager.onSignOutCleanup(signedOutUid = "uid_other")
        assertFalse(crossUserRes.allCleaned)
        assertTrue(manager.cleanupNeedsRetry.value)
        assertNotNull("Owning user's session must stay protected", manager.activeSessionOrNull(ready.session.sessionId, "uid_owner"))

        // Clear retry flag after unblocking orphan deletion
        failingOps.failDeletesForDirName = null
        assertTrue(manager.clearInactiveCache().allCleaned)
        assertFalse(orphan.exists())

        // Ready session connectivity loss with injected deletion failure -> transitions to ConnectivityLost AND marks cleanupNeedsRetry = true
        failingOps.failDeletesForDirName = ready.session.sessionId
        fakeConn.flow.value = false
        delay(120L)
        assertTrue(manager.state.value is SessionPreparationState.ConnectivityLost)
        assertTrue(manager.cleanupNeedsRetry.value)

        // Throwing legacyDatabaseDeleter handled gracefully with legacyDatabaseCleaned = false
        failingOps.failDeletesForDirName = null
        val throwingMgr = createManager(legacyDbDeleter = { throw IllegalStateException("DB locked") })
        val throwRes = throwingMgr.cleanupStaleAndLegacyStorage()
        assertFalse(throwRes.allCleaned)
        assertFalse(throwRes.legacyDatabaseCleaned)
        assertTrue(throwRes.failedPaths.any { it.contains("legacy_db") })
    }

    // -------------------------------------------------------------------------
    // Finding G: Reader-Entry SHA-256 Re-Verification & Integrity
    // -------------------------------------------------------------------------

    @Test
    fun `finding G1 - same-size bit-flip tampering in cached asset is rejected and cleaned at Reader entry`() = runBlocking {
        val story = registerValidV3Bundle("/g_bitflip", storyId = "moon_bitflip")
        val manager = createManager()
        manager.startOrAttachPreparation(story, "uid_1")
        val ready = awaitTerminalOrReady(manager, "moon_bitflip") as SessionPreparationState.Ready

        val pageFile = ready.session.pagePrimaryFiles[1]!!
        val originalBytes = pageFile.readBytes()
        val tamperedBytes = originalBytes.copyOf()
        // Flip a byte near the end so file length and JPEG SOI header bytes stay identical!
        tamperedBytes[tamperedBytes.lastIndex] = (tamperedBytes[tamperedBytes.lastIndex].toInt() xor 0xFF).toByte()
        assertEquals(originalBytes.size, tamperedBytes.size)
        pageFile.writeBytes(tamperedBytes)

        val activated = manager.activateSession(ready.session.sessionId, "uid_1")
        assertNull("Tampered asset must fail closed at Reader entry", activated)
        val errState = manager.state.value as SessionPreparationState.Error
        assertTrue(
            "Expected IntegrityVerificationFailed but got ${errState.error}",
            errState.error is SessionPreparationError.IntegrityVerificationFailed
        )
        assertNull(manager.activeSessionOrNull(ready.session.sessionId, "uid_1"))
        assertFalse("Tampered session directory must be cleaned up", ready.session.sessionDir.exists())
    }

    @Test
    fun `finding G2 and G3 - missing or symlinked asset at Reader entry fails closed without harming external targets`() = runBlocking {
        // Missing asset
        val storyMissing = registerValidV3Bundle("/g_missing", storyId = "moon_g_missing")
        val manager = createManager()
        manager.startOrAttachPreparation(storyMissing, "uid_1")
        val readyMissing = awaitTerminalOrReady(manager, "moon_g_missing") as SessionPreparationState.Ready
        assertTrue(readyMissing.session.narrationFile!!.delete())

        assertNull(manager.activateSession(readyMissing.session.sessionId, "uid_1"))
        assertTrue((manager.state.value as SessionPreparationState.Error).error is SessionPreparationError.CacheEvicted)
        assertFalse(readyMissing.session.sessionDir.exists())

        // Symlinked asset swap after Ready
        val outsideTarget = File(tempFolder.root, "external_preserve.jpg").apply { writeBytes(fakeJpeg(160)) }
        val storyLink = registerValidV3Bundle("/g_symlink", storyId = "moon_g_symlink")
        manager.startOrAttachPreparation(storyLink, "uid_1")
        val readyLink = awaitTerminalOrReady(manager, "moon_g_symlink") as SessionPreparationState.Ready
        val targetCover = readyLink.session.coverFile!!
        val replacementBytes = fakeWebp(targetCover.length().toInt())
        outsideTarget.writeBytes(replacementBytes)
        assertTrue(targetCover.delete())
        Files.createSymbolicLink(targetCover.toPath(), outsideTarget.toPath())

        assertNull(manager.activateSession(readyLink.session.sessionId, "uid_1"))
        assertFalse(readyLink.session.sessionDir.exists())
        assertTrue("External symlink target must remain untouched", outsideTarget.exists())
    }

    @Test
    fun `finding G4 - cancellation mid Reader-entry verification aborts safely, prevents Active, and cleans session`() = runBlocking {
        val story = registerValidV3Bundle("/g_cancel", storyId = "moon_g_cancel")
        val enteredHook = CompletableDeferred<Unit>()
        val holdVerification = CompletableDeferred<Unit>()
        val verifiedPaths = mutableListOf<String>()

        val manager = createManager(
            onBeforeAssetReVerify = { relPath ->
                verifiedPaths += relPath
                if (!enteredHook.isCompleted) {
                    enteredHook.complete(Unit)
                    holdVerification.await()
                }
            }
        )
        manager.startOrAttachPreparation(story, "uid_1")
        val ready = awaitTerminalOrReady(manager, "moon_g_cancel") as SessionPreparationState.Ready
        val sid = ready.session.sessionId

        val activationJob = async {
            manager.activateSession(sid, "uid_1")
        }
        withTimeout(5_000L) {
            enteredHook.await()
            activationJob.cancelAndJoin()
        }

        assertFalse("Cancelled verification must never promote session to Active", manager.state.value is SessionPreparationState.Active)
        assertTrue("Cancelled verification must transition to Cancelled", manager.state.value is SessionPreparationState.Cancelled)
        assertNull(manager.activeSessionOrNull(sid, "uid_1"))
        assertFalse("Session directory must be cleaned on verification cancellation", ready.session.sessionDir.exists())
        assertEquals("Only the first asset should have started before cancellation", 1, verifiedPaths.size)
    }

    @Test
    fun `finding G5 - already Active fast-paths without re-hashing or failing offline and preserves IntegrityCoverage`() = runBlocking {
        val connectivity = FakeConnectivity(true)
        var reverifyHookCount = 0
        val manager = createManager(
            connectivity = connectivity,
            onBeforeAssetReVerify = { reverifyHookCount++ }
        )

        val storyV3 = registerValidV3Bundle("/g_fastpath", storyId = "moon_g_fastpath")
        manager.startOrAttachPreparation(storyV3, "uid_1")
        val ready = awaitTerminalOrReady(manager, "moon_g_fastpath") as SessionPreparationState.Ready
        assertEquals(IntegrityCoverage.FULL_PER_ASSET_SHA256, ready.session.integrityCoverage)
        val expectedAssetCount = ready.session.manifest.requiredAssets.size
        assertEquals(0, reverifyHookCount)

        // First activation (Ready -> Active) re-verifies every required asset off the main thread
        val firstActivation = manager.activateSession(ready.session.sessionId, "uid_1")
        assertNotNull(firstActivation)
        assertTrue(manager.state.value is SessionPreparationState.Active)
        assertEquals(expectedAssetCount, reverifyHookCount)

        // Drop connectivity and invoke activateSession again (simulating rotation / recomposition while Active):
        // must fast-path presence check offline WITHOUT re-hashing all assets
        connectivity.flow.value = false
        val rotationActivation = manager.activateSession(ready.session.sessionId, "uid_1")
        assertNotNull("Active session must continue offline without failing activation", rotationActivation)
        assertEquals("Re-activation while already Active must NOT re-hash all assets", expectedAssetCount, reverifyHookCount)

        manager.closeSession(ready.session.sessionId, "uid_1")
        Unit
    }

    // -------------------------------------------------------------------------
    // Finding H: Connectivity Loss Policy (Gate & Ready cancel; Active continues offline)
    // -------------------------------------------------------------------------

    @Test
    fun `finding H1 - Gate and Ready cancel and clean offline while Active continues offline`() = runBlocking {
        val connectivity = FakeConnectivity(true)
        val manager = createManager(connectivity = connectivity)

        // 1. Ready session (Reader not started) cancels & cleans up on connectivity loss
        val readyStory = registerValidV3Bundle("/h_ready", storyId = "moon_h_ready")
        manager.startOrAttachPreparation(readyStory, "uid_1")
        val ready = awaitTerminalOrReady(manager, "moon_h_ready") as SessionPreparationState.Ready
        connectivity.flow.value = false
        delay(120L)
        assertTrue(manager.state.value is SessionPreparationState.ConnectivityLost)
        assertFalse("Ready session dir must be deleted on offline loss", ready.session.sessionDir.exists())

        // Reconnect must NOT auto-restart
        connectivity.flow.value = true
        delay(100L)
        assertTrue(manager.state.value is SessionPreparationState.ConnectivityLost)

        // 2. Active session (Reader started) survives connectivity loss cleanly
        val activeStory = registerValidV3Bundle("/h_active", storyId = "moon_h_active")
        manager.startOrAttachPreparation(activeStory, "uid_1")
        val activeReady = awaitTerminalOrReady(manager, "moon_h_active") as SessionPreparationState.Ready
        val active = manager.activateSession(activeReady.session.sessionId, "uid_1")
        assertNotNull(active)
        assertTrue(manager.state.value is SessionPreparationState.Active)

        connectivity.flow.value = false
        delay(120L)
        assertTrue("Active Reader session must stay Active offline", manager.state.value is SessionPreparationState.Active)
        assertNotNull(manager.activeSessionOrNull(active!!.sessionId, "uid_1"))
        assertTrue("Active Reader session files must stay intact offline", active.sessionDir.exists())
    }

    @Test
    fun `finding H2 and H3 - Active offline blocks opening new stories and still cleans on manual close and signOut`() = runBlocking {
        val connectivity = FakeConnectivity(true)
        val manager = createManager(connectivity = connectivity)

        val storyA = registerValidV3Bundle("/h_story_a", storyId = "moon_h_a")
        val storyB = registerValidV3Bundle("/h_story_b", storyId = "moon_h_b")

        manager.startOrAttachPreparation(storyA, "uid_1")
        val readyA = awaitTerminalOrReady(manager, "moon_h_a") as SessionPreparationState.Ready
        val activeA = manager.activateSession(readyA.session.sessionId, "uid_1")!!
        connectivity.flow.value = false
        delay(80L)

        // Attempting to open storyB while offline & Active(storyA) must emit blocked event, make 0 HTTP requests, and leave storyA Active
        val blockedDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            manager.offlineBlockedEvents.first()
        }
        manager.startOrAttachPreparation(storyB, "uid_1")
        assertEquals("moon_h_b", withTimeout(5_000L) { blockedDeferred.await() })
        delay(60L)
        assertTrue(manager.state.value is SessionPreparationState.Active)
        assertEquals("moon_h_a", (manager.state.value as SessionPreparationState.Active).session.storySummary.id)
        assertEquals(0, requestCounts["/h_story_b/manifest.json"]?.get() ?: 0)
        assertTrue(activeA.sessionDir.exists())

        // Manual closeSession while offline still cleans session completely
        val closeRes = manager.closeSession(activeA.sessionId, "uid_1")
        assertTrue(closeRes.allCleaned)
        assertTrue(manager.state.value is SessionPreparationState.Closed)
        assertFalse(activeA.sessionDir.exists())

        // Reconnect enables opening a fresh story cleanly without auto-restarting anything on its own
        connectivity.flow.value = true
        delay(80L)
        assertTrue(manager.state.value is SessionPreparationState.Closed)

        // Repeat with sign-out while Active offline -> still wipes all files & transitions to Idle
        manager.startOrAttachPreparation(storyA, "uid_1")
        val readyA2 = awaitTerminalOrReady(manager, "moon_h_a") as SessionPreparationState.Ready
        val activeA2 = manager.activateSession(readyA2.session.sessionId, "uid_1")!!
        connectivity.flow.value = false
        delay(80L)
        assertTrue(manager.state.value is SessionPreparationState.Active)

        val signOutRes = manager.onSignOutCleanup("uid_1")
        assertTrue(signOutRes.allCleaned)
        assertEquals(SessionPreparationState.Idle, manager.state.value)
        assertFalse(activeA2.sessionDir.exists())
        assertFalse(sessionsDir.exists())
    }

    // -------------------------------------------------------------------------
    // Finding K: Explicit filesystem outcome semantics & fail-closed behavior
    // -------------------------------------------------------------------------

    private class HookableNioFileOps : NioSessionFileOperations() {
        @Volatile var failOpenStreamForName: String? = null
        @Volatile var failReadAttrsForName: String? = null
        @Volatile var failSymlinkCheckForName: String? = null
        @Volatile var failAfterFirstStreamEntryForName: String? = null
        @Volatile var failPostDeleteInspectForName: String? = null
        @Volatile var failResolveRealPathForName: String? = null
        @Volatile var failDeleteForName: String? = null
        @Volatile var failDeleteByExceptionForName: String? = null
        @Volatile var inspectCallCountForName: String? = null
        @Volatile var otherNonRegularForName: String? = null
        val deletedNames = ConcurrentHashMap.newKeySet<String>()
        val openedStreamNames = ConcurrentHashMap<String, AtomicInteger>()
        val inspectHits = AtomicInteger(0)

        override fun inspectEntryPath(path: java.nio.file.Path): FilesystemEntryInspection {
            val name = path.fileName?.toString()
            if (inspectCallCountForName != null && name == inspectCallCountForName) {
                inspectHits.incrementAndGet()
            }
            if (failReadAttrsForName != null && name == failReadAttrsForName) {
                return FilesystemEntryInspection.InspectionFailed("injected_attrs_io_error")
            }
            if (failSymlinkCheckForName != null && name == failSymlinkCheckForName) {
                return FilesystemEntryInspection.InspectionFailed("injected_symlink_io_error")
            }
            if (otherNonRegularForName != null && name == otherNonRegularForName) {
                return FilesystemEntryInspection.OtherNonRegularEntry(fileKey = "non_regular:$name")
            }
            if (failPostDeleteInspectForName != null && name != null && name == failPostDeleteInspectForName && deletedNames.contains(name)) {
                return FilesystemEntryInspection.InspectionFailed("injected_post_delete_io_error")
            }
            return super.inspectEntryPath(path)
        }

        override fun openDirectoryStream(path: java.nio.file.Path): java.nio.file.DirectoryStream<java.nio.file.Path> {
            val name = path.fileName?.toString()
            if (name != null) {
                openedStreamNames.computeIfAbsent(name) { AtomicInteger(0) }.incrementAndGet()
            }
            if (failOpenStreamForName != null && name == failOpenStreamForName) {
                throw java.io.IOException("Injected DirectoryStream failure for $name")
            }
            if (failAfterFirstStreamEntryForName != null && name == failAfterFirstStreamEntryForName) {
                val delegateStream = super.openDirectoryStream(path)
                val realIterator = delegateStream.iterator()
                return object : java.nio.file.DirectoryStream<java.nio.file.Path> {
                    private var yielded = 0
                    override fun iterator(): MutableIterator<java.nio.file.Path> =
                        object : MutableIterator<java.nio.file.Path> {
                            override fun hasNext(): Boolean {
                                if (yielded >= 1) {
                                    throw java.io.IOException("Injected mid-traversal failure")
                                }
                                return realIterator.hasNext()
                            }
                            override fun next(): java.nio.file.Path {
                                if (yielded >= 1) {
                                    throw java.io.IOException("Injected mid-traversal failure")
                                }
                                yielded++
                                return realIterator.next()
                            }
                            override fun remove() = throw UnsupportedOperationException()
                        }
                    override fun close() = delegateStream.close()
                }
            }
            return super.openDirectoryStream(path)
        }

        override fun deletePathIfExists(path: java.nio.file.Path): Boolean {
            val name = path.fileName?.toString()
            if (failDeleteByExceptionForName != null && name == failDeleteByExceptionForName) {
                throw java.io.IOException("Injected delete failure for $name")
            }
            if (failDeleteForName != null && name == failDeleteForName) {
                return false
            }
            val result = super.deletePathIfExists(path)
            if (name != null) deletedNames.add(name)
            return result
        }

        override fun resolveRealPath(path: java.nio.file.Path): java.nio.file.Path {
            val name = path.fileName?.toString()
            if (failResolveRealPathForName != null && name == failResolveRealPathForName) {
                throw java.io.IOException("Injected toRealPath failure for $name")
            }
            return super.resolveRealPath(path)
        }
    }

    @Test
    fun `finding K1 to K6 - distinguishes missing, empty, and failure across listing, size, part scan, and symlink inspection`() = runBlocking {
        val hookOps = HookableNioFileOps()
        val externalDir = tempFolder.newFolder("k_external_safe")
        val externalSentinel = File(externalDir, "sentinel.dat").apply { writeText("never-touch") }

        // 1. Missing vs truly empty vs unreadable root
        val missingDir = File(tempFolder.root, "does_not_exist_dir")
        assertEquals(DirectoryListingResult.Missing, hookOps.listDirectChildren(missingDir))
        assertEquals(DirectorySizeResult.Missing, hookOps.computeDirectorySize(missingDir))

        val emptyDir = File(tempFolder.root, "truly_empty_dir").apply { mkdirs() }
        assertEquals(DirectoryListingResult.Empty, hookOps.listDirectChildren(emptyDir))
        assertEquals(DirectorySizeResult.Complete(0L), hookOps.computeDirectorySize(emptyDir))
        assertEquals(PartScanResult.Clean, hookOps.findLeftoverPartFilesNoFollow(emptyDir))

        hookOps.failOpenStreamForName = emptyDir.name
        assertTrue(hookOps.listDirectChildren(emptyDir) is DirectoryListingResult.Failure)
        assertTrue(hookOps.computeDirectorySize(emptyDir) is DirectorySizeResult.Incomplete)
        assertTrue(hookOps.findLeftoverPartFilesNoFollow(emptyDir) is PartScanResult.Failed)
        hookOps.failOpenStreamForName = null

        // 2. Unreadable child attrs and symlink inspection failure
        val sampleDir = File(sessionsDir, "k_sample_session").apply {
            mkdirs()
            File(this, "a.bin").writeBytes(ByteArray(32) { 1 })
            File(this, "b.bin").writeBytes(ByteArray(48) { 2 })
        }
        hookOps.failReadAttrsForName = "b.bin"
        val partialSize = hookOps.computeDirectorySize(sampleDir)
        assertTrue("Size must be Incomplete on child attrs error, got $partialSize", partialSize is DirectorySizeResult.Incomplete)
        val partialScan = hookOps.findLeftoverPartFilesNoFollow(sampleDir)
        assertTrue("Part scan must fail closed on child attrs error, got $partialScan", partialScan is PartScanResult.Failed)
        hookOps.failReadAttrsForName = null

        hookOps.failSymlinkCheckForName = sampleDir.name
        assertEquals(SymlinkInspectionResult.INSPECTION_FAILED, hookOps.inspectSymbolicLink(sampleDir))
        val failDeleteOnSym = hookOps.deleteTreeSafely(sampleDir, boundaryRoot = sessionsDir)
        assertFalse("deleteTreeSafely must fail closed on symlink inspection failure", failDeleteOnSym.allCleaned)
        hookOps.failSymlinkCheckForName = null

        // 3. Mid-traversal exception fails closed and preserves external sentinel
        hookOps.failAfterFirstStreamEntryForName = sampleDir.name
        val midSize = hookOps.computeDirectorySize(sampleDir)
        assertTrue("Mid-traversal error must yield Incomplete size", midSize is DirectorySizeResult.Incomplete)
        val midPart = hookOps.findLeftoverPartFilesNoFollow(sampleDir)
        assertTrue("Mid-traversal error must yield Failed part scan", midPart is PartScanResult.Failed)
        hookOps.failAfterFirstStreamEntryForName = null

        // 4. Symlink encountered during walk is never traversed into externalDir
        val linkPath = File(sampleDir, "ext_link").toPath()
        Files.createSymbolicLink(linkPath, externalDir.toPath())
        val sizeWithLink = hookOps.computeDirectorySize(sampleDir)
        assertEquals(DirectorySizeResult.Complete(80L), sizeWithLink)
        assertTrue(externalSentinel.exists())

        // 5. Manager cache stats report hasMeasurementError = true on root enumeration failure (never falsely 0 B)
        val manager = createManager(fileOps = hookOps)
        hookOps.failOpenStreamForName = sessionsDir.name
        val badStats = manager.refreshCacheStats()
        assertTrue("hasMeasurementError must be true when sessions root cannot be listed", badStats.hasMeasurementError)
        val failedClear = manager.clearInactiveCache()
        assertFalse("clearInactiveCache must never report allCleaned when root cannot be listed", failedClear.allCleaned)
        assertTrue(manager.cleanupNeedsRetry.value)
        assertTrue(manager.cleanupStatus.value.pendingRetry)
        assertTrue(failedClear.failedPaths.none { it.contains(sessionsDir.absolutePath) })

        // 6. Retry after clearing injected failure succeeds and clears retry state
        hookOps.failOpenStreamForName = null
        val retryRes = manager.retryPendingCleanup()
        assertTrue("Retry after recovery must clean completely", retryRes.allCleaned)
        assertFalse(manager.cleanupNeedsRetry.value)
        assertFalse(manager.cleanupStatus.value.pendingRetry)
        assertFalse(manager.cacheStats.value.hasMeasurementError)
        assertTrue("External sentinel must remain intact", externalSentinel.exists())
    }

    @Test
    fun `finding K7 - verifyRequiredFilesPresent and activateSession fail closed when leftover part scan fails`() = runBlocking {
        val hookOps = HookableNioFileOps()
        val manager = createManager(fileOps = hookOps)
        val story = registerValidV3Bundle("/k_partfail", storyId = "moon_k_partfail")
        manager.startOrAttachPreparation(story, "uid_1")
        val ready = awaitTerminalOrReady(manager, "moon_k_partfail") as SessionPreparationState.Ready

        hookOps.failOpenStreamForName = ready.session.sessionDir.name
        val missing = ready.session.verifyRequiredFilesPresent(hookOps)
        assertTrue("Part scan failure must fail closed with part_scan_failed marker: $missing", missing.any { it.startsWith("part_scan_failed:") })

        val failedIoCheck = manager.verifySessionFilesOnIo(ready.session.sessionId, "uid_1")
        assertTrue("IO verification must fail closed when part scan fails", failedIoCheck is SessionVerificationState.Invalid)

        hookOps.failOpenStreamForName = null
        val recoveredIoCheck = manager.verifySessionFilesOnIo(ready.session.sessionId, "uid_1")
        assertTrue("IO verification must succeed once directory is readable again", recoveredIoCheck is SessionVerificationState.Verified)
        assertTrue("verifySessionFilesOnIo must NEVER promote Ready to Active", manager.state.value is SessionPreparationState.Ready)

        // Now inject part scan failure again and confirm activateSession fails closed and cleans up the session
        hookOps.failOpenStreamForName = ready.session.sessionDir.name
        val activated = manager.activateSession(ready.session.sessionId, "uid_1")
        assertNull("activateSession must NOT succeed when part scan fails", activated)
        assertTrue("Failed activateSession must transition out of Ready/Active", manager.state.value is SessionPreparationState.Error)
        hookOps.failOpenStreamForName = null
        manager.closeSession(ready.session.sessionId, "uid_1")
        Unit
    }

    @Test
    fun `finding M1 - verifySessionFilesOnIo enforces IO execution, generation fencing, and never promotes Ready to Active`() = runBlocking {
        val hookOps = HookableNioFileOps()
        val manager = createManager(fileOps = hookOps)
        val story = registerValidV3Bundle("/m_io", storyId = "moon_m_io")
        manager.startOrAttachPreparation(story, "uid_1")
        val ready = awaitTerminalOrReady(manager, "moon_m_io") as SessionPreparationState.Ready
        val sid = ready.session.sessionId

        // Wrong owner rejected
        val wrongOwner = manager.verifySessionFilesOnIo(sid, "uid_other")
        assertTrue(wrongOwner is SessionVerificationState.Invalid)

        // Valid owner verifies cleanly without promoting Ready -> Active
        val valid = manager.verifySessionFilesOnIo(sid, "uid_1")
        assertEquals(SessionVerificationState.Verified(sid), valid)
        assertTrue(manager.state.value is SessionPreparationState.Ready)

        // After closing session, verification fails cleanly (stale/unavailable)
        manager.closeSession(sid, "uid_1")
        val afterClose = manager.verifySessionFilesOnIo(sid, "uid_1")
        assertTrue(afterClose is SessionVerificationState.Invalid)
    }

    @Test
    fun `finding K8 - typed inspectEntryPath never maps inspection failure to Missing or NOT_SYMLINK`() = runBlocking {
        val hookOps = HookableNioFileOps()
        val sampleDir = File(sessionsDir, "k8_typed_dir").apply { mkdirs() }
        val sampleFile = File(sampleDir, "k8_asset.bin").apply { writeBytes(ByteArray(24) { 3 }) }

        // Control: valid regular file inspects as RegularFile / NOT_SYMLINK / Valid
        assertTrue(hookOps.inspectEntry(sampleFile) is FilesystemEntryInspection.RegularFile)
        assertEquals(SymlinkInspectionResult.NOT_SYMLINK, hookOps.inspectSymbolicLink(sampleFile))
        assertTrue(hookOps.verifyRegularFileEntry(sampleFile, sampleDir) is RegularFileVerificationResult.Valid)

        // Inject attribute failure: must NEVER map to Missing, NOT_SYMLINK, Empty, Clean, or Valid
        hookOps.failReadAttrsForName = sampleFile.name
        assertTrue(hookOps.inspectEntry(sampleFile) is FilesystemEntryInspection.InspectionFailed)
        assertEquals(SymlinkInspectionResult.INSPECTION_FAILED, hookOps.inspectSymbolicLink(sampleFile))
        assertFalse(hookOps.isDirectoryNoFollow(sampleFile))
        assertTrue(hookOps.verifyRegularFileEntry(sampleFile, sampleDir) is RegularFileVerificationResult.InspectionFailed)
        assertFalse(hookOps.verifyRegularFileNoFollow(sampleFile, sampleDir))
        val failedDel = hookOps.deleteSingleFileSafely(sampleFile, sampleDir)
        assertFalse("deleteSingleFileSafely must fail closed when inspection fails", failedDel.allCleaned)
        assertTrue("Target file must remain untouched when pre-delete inspection fails", sampleFile.exists())
        hookOps.failReadAttrsForName = null

        // Directory inspection failure: listing, size, part scan, and deleteTreeSafely all fail closed
        hookOps.failReadAttrsForName = sampleDir.name
        assertTrue(hookOps.inspectEntry(sampleDir) is FilesystemEntryInspection.InspectionFailed)
        assertEquals(SymlinkInspectionResult.INSPECTION_FAILED, hookOps.inspectSymbolicLink(sampleDir))
        assertTrue(hookOps.listDirectChildren(sampleDir) is DirectoryListingResult.Failure)
        assertTrue(hookOps.computeDirectorySize(sampleDir) is DirectorySizeResult.Incomplete)
        assertTrue(hookOps.findLeftoverPartFilesNoFollow(sampleDir) is PartScanResult.Failed)
        val failedTree = hookOps.deleteTreeSafely(sampleDir, sessionsDir)
        assertFalse("deleteTreeSafely must fail closed on dir inspection failure", failedTree.allCleaned)
        assertTrue("Dir must remain untouched when pre-delete inspection fails", sampleDir.exists())
    }

    @Test
    fun `finding K9 - post-delete inspection failure, ancestor failure, and boundary failure fail closed`() = runBlocking {
        val hookOps = HookableNioFileOps()
        val nestedDir = File(sessionsDir, "k9_session/k9_ancestor").apply { mkdirs() }
        val targetFile = File(nestedDir, "k9_postdel.bin").apply { writeBytes(ByteArray(16) { 9 }) }
        val keepFile = File(nestedDir, "k9_keep.bin").apply { writeBytes(ByteArray(16) { 5 }) }

        // 1. Post-delete inspection failure must NOT report allCleaned = true
        hookOps.failPostDeleteInspectForName = targetFile.name
        val postDelOutcome = hookOps.deleteSingleFileSafely(targetFile, sessionsDir)
        assertFalse("Post-delete InspectionFailed must NOT report allCleaned=true", postDelOutcome.allCleaned)
        assertTrue(postDelOutcome.failedEntries.any { it.contains("k9_postdel.bin") })
        hookOps.failPostDeleteInspectForName = null

        // 2. Failed ancestor inspection must block deletion and verification without touching target
        hookOps.failReadAttrsForName = "k9_ancestor"
        val ancestorDel = hookOps.deleteSingleFileSafely(keepFile, sessionsDir)
        assertFalse(ancestorDel.allCleaned)
        assertTrue("Ancestor inspection failure must set securityBlocked=true", ancestorDel.securityBlocked)
        assertTrue(keepFile.exists())
        val ancestorVerify = hookOps.verifyRegularFileEntry(keepFile, sessionsDir)
        assertTrue("Ancestor inspection failure must yield InspectionFailed", ancestorVerify is RegularFileVerificationResult.InspectionFailed)
        hookOps.failReadAttrsForName = null

        // 3. Failed boundary root inspection and toRealPath failure must fail closed with securityBlocked
        hookOps.failReadAttrsForName = sessionsDir.name
        val badRootDel = hookOps.deleteSingleFileSafely(keepFile, sessionsDir)
        assertFalse(badRootDel.allCleaned)
        assertTrue(badRootDel.securityBlocked)
        assertTrue(keepFile.exists())
        hookOps.failReadAttrsForName = null

        hookOps.failResolveRealPathForName = sessionsDir.name
        val badCanonDel = hookOps.deleteSingleFileSafely(keepFile, sessionsDir)
        assertFalse(badCanonDel.allCleaned)
        assertTrue(badCanonDel.securityBlocked)
        assertTrue(keepFile.exists())
        val badCanonVerify = hookOps.verifyRegularFileEntry(keepFile, sessionsDir)
        assertTrue(badCanonVerify is RegularFileVerificationResult.InspectionFailed)
        hookOps.failResolveRealPathForName = null

        // 4. Recovery succeeds cleanly
        val recovered = hookOps.deleteTreeSafely(File(sessionsDir, "k9_session"), sessionsDir)
        assertTrue("Delete must succeed once injected failures clear", recovered.allCleaned)
        assertFalse(File(sessionsDir, "k9_session").exists())
    }

    @Test
    fun `finding K10 - manager flags retry when verify or delete fails under inspection error and protects other user active session`() = runBlocking {
        val hookOps = HookableNioFileOps()
        val manager = createManager(fileOps = hookOps)
        val story = registerValidV3Bundle("/k10_story", storyId = "moon_k10")
        manager.startOrAttachPreparation(story, "uid_owner")
        val ready = awaitTerminalOrReady(manager, "moon_k10") as SessionPreparationState.Ready
        val active = manager.activateSession(ready.session.sessionId, "uid_owner")!!

        // Another user's sign-out cleanup must NOT delete uid_owner's active session
        val foreignSignOut = manager.onSignOutCleanup("uid_other")
        assertTrue(foreignSignOut.allCleaned)
        assertTrue("Other user's active session dir must remain intact", active.sessionDir.exists())
        assertTrue(manager.state.value is SessionPreparationState.Active)

        // Inject delete failure during closeSession -> session becomes unusable, retry flagged
        hookOps.failDeleteByExceptionForName = active.sessionDir.name
        val closeIncomplete = manager.closeSession(active.sessionId, "uid_owner")
        assertFalse(closeIncomplete.allCleaned)
        assertTrue(manager.cleanupNeedsRetry.value)
        assertNull(manager.activeSessionOrNull(active.sessionId, "uid_owner"))

        // Clear failure and retry -> completely removed and retry cleared
        hookOps.failDeleteByExceptionForName = null
        val retryRes = manager.retryPendingCleanup()
        assertTrue(retryRes.allCleaned)
        assertFalse(manager.cleanupNeedsRetry.value)
        assertFalse(active.sessionDir.exists())
    }

    // -------------------------------------------------------------------------
    // Residual .part scanner regression suite (fail-closed on symlink/non-regular .part)
    // -------------------------------------------------------------------------

    @Test
    fun `partScanner 1 - detects normal regular dot-part file with relative path`() {
        val sessionDir = File(sessionsDir, "ps_regular").apply { mkdirs() }
        val nested = File(sessionDir, "pages").apply { mkdirs() }
        File(nested, "page1.webp.part").writeBytes(ByteArray(12) { 1 })

        val result = NioSessionFileOperations().findLeftoverPartFilesNoFollow(sessionDir)
        assertTrue("Expected Found, got $result", result is PartScanResult.Found)
        val found = result as PartScanResult.Found
        assertEquals(listOf("pages/page1.webp.part"), found.partFiles)
    }

    @Test
    fun `partScanner 2 - returns Clean for valid session directory without dot-part entries`() {
        val sessionDir = File(sessionsDir, "ps_clean").apply { mkdirs() }
        File(sessionDir, "cover.webp").writeBytes(ByteArray(16) { 2 })
        File(sessionDir, "pages").apply {
            mkdirs()
            File(this, "page1.jpg").writeBytes(ByteArray(24) { 3 })
        }

        val result = NioSessionFileOperations().findLeftoverPartFilesNoFollow(sessionDir)
        assertEquals(PartScanResult.Clean, result)
    }

    @Test
    fun `partScanner 3 - fails closed on symbolic link ending in dot-part without following target`() {
        val sessionDir = File(sessionsDir, "ps_symlink_part").apply { mkdirs() }
        val externalDir = tempFolder.newFolder("ps_external_target_dir")
        val externalTarget = File(externalDir, "secret_target.bin").apply { writeText("do-not-touch") }
        val linkPath = File(sessionDir, "staged.mp3.part").toPath()
        val created = try {
            Files.createSymbolicLink(linkPath, externalDir.toPath())
            true
        } catch (e: UnsupportedOperationException) {
            org.junit.Assume.assumeTrue("Symbolic links unsupported on this filesystem: ${e.message}", false)
            false
        } catch (e: java.nio.file.FileSystemException) {
            org.junit.Assume.assumeTrue("Symbolic link creation denied by host OS: ${e.message}", false)
            false
        }
        assertTrue(created)

        val hookOps = HookableNioFileOps()
        hookOps.inspectCallCountForName = externalTarget.name
        val result = hookOps.findLeftoverPartFilesNoFollow(sessionDir)

        assertTrue("Symlink .part must yield Failed (never Clean), got $result", result is PartScanResult.Failed)
        val failed = result as PartScanResult.Failed
        assertTrue("Expected staged.mp3.part in failedEntries: ${failed.failedEntries}", failed.failedEntries.contains("staged.mp3.part"))
        assertEquals("External target dir must never be opened/enumerated", 0, hookOps.openedStreamNames[externalDir.name]?.get() ?: 0)
        assertEquals("External target file must never be inspected", 0, hookOps.inspectHits.get())
        assertTrue("External target must remain present", externalTarget.exists())
        assertEquals("do-not-touch", externalTarget.readText())
        assertFalse("Must not leak session absolute path", failed.failedEntries.any { it.contains(sessionDir.absolutePath) })
        assertFalse("Must not leak external absolute path", failed.failedEntries.any { it.contains(externalDir.absolutePath) })
        assertFalse("Must not leak external path in reason", failed.reason.contains(externalDir.absolutePath))
    }

    @Test
    fun `partScanner 4 - fails closed on OtherNonRegularEntry ending in dot-part`() {
        val sessionDir = File(sessionsDir, "ps_non_regular_part").apply { mkdirs() }
        File(sessionDir, "special.bin.part").writeBytes(ByteArray(8) { 4 })

        val hookOps = HookableNioFileOps().apply {
            otherNonRegularForName = "special.bin.part"
        }
        val result = hookOps.findLeftoverPartFilesNoFollow(sessionDir)

        assertTrue("OtherNonRegularEntry .part must yield Failed (never Clean), got $result", result is PartScanResult.Failed)
        val failed = result as PartScanResult.Failed
        assertTrue("Expected special.bin.part in failedEntries: ${failed.failedEntries}", failed.failedEntries.contains("special.bin.part"))
        assertTrue("Special entry must not be reported as regular partialFound: ${failed.partialFound}", failed.partialFound.isEmpty())
        assertFalse(failed.failedEntries.any { it.contains(sessionDir.absolutePath) })
    }

    @Test
    fun `partScanner 5 - fails closed on InspectionFailed for dot-part child entry`() {
        val sessionDir = File(sessionsDir, "ps_inspect_fail_part").apply { mkdirs() }
        File(sessionDir, "unreadable.mp3.part").writeBytes(ByteArray(8) { 5 })

        val hookOps = HookableNioFileOps().apply {
            failReadAttrsForName = "unreadable.mp3.part"
        }
        val result = hookOps.findLeftoverPartFilesNoFollow(sessionDir)

        assertTrue("InspectionFailed .part must yield Failed (never Missing or Clean), got $result", result is PartScanResult.Failed)
        val failed = result as PartScanResult.Failed
        assertTrue(failed.failedEntries.contains("unreadable.mp3.part"))
        assertFalse(failed.failedEntries.any { it.contains(sessionDir.absolutePath) })
    }

    @Test
    fun `partScanner 6 - preserves partialFound when another entry fails`() {
        val sessionDir = File(sessionsDir, "ps_partial_plus_fail").apply { mkdirs() }
        File(sessionDir, "good_partial.mp3.part").writeBytes(ByteArray(12) { 6 })
        File(sessionDir, "bad_special.jpg.part").writeBytes(ByteArray(12) { 7 })

        val hookOps = HookableNioFileOps().apply {
            otherNonRegularForName = "bad_special.jpg.part"
        }
        val result = hookOps.findLeftoverPartFilesNoFollow(sessionDir)

        assertTrue("Expected Failed, got $result", result is PartScanResult.Failed)
        val failed = result as PartScanResult.Failed
        assertTrue("partialFound must keep regular .part file: ${failed.partialFound}", failed.partialFound.contains("good_partial.mp3.part"))
        assertTrue("failedEntries must contain failing .part entry: ${failed.failedEntries}", failed.failedEntries.contains("bad_special.jpg.part"))
        assertFalse(failed.failedEntries.any { it.contains(sessionDir.absolutePath) })
    }

    @Test
    fun `partScanner 7 - directory enumeration failure fails closed and preserves earlier partial finding`() {
        val sessionDir = File(sessionsDir, "ps_enum_fail").apply { mkdirs() }
        File(sessionDir, "first.part").writeBytes(ByteArray(10) { 1 })
        File(sessionDir, "second.part").writeBytes(ByteArray(10) { 2 })

        val hookOps = HookableNioFileOps().apply {
            failAfterFirstStreamEntryForName = sessionDir.name
        }
        val result = hookOps.findLeftoverPartFilesNoFollow(sessionDir)

        assertTrue("Enumeration failure must yield Failed (never Clean), got $result", result is PartScanResult.Failed)
        val failed = result as PartScanResult.Failed
        assertEquals("Exactly one regular .part file should be preserved before mid-stream failure", 1, failed.partialFound.size)
        assertTrue(failed.partialFound.single() in setOf("first.part", "second.part"))
        assertTrue("failedEntries must contain redacted dir name: ${failed.failedEntries}", failed.failedEntries.contains(sessionDir.name))
        assertFalse(failed.failedEntries.any { it.contains(sessionDir.absolutePath) })
    }

    @Test
    fun `partScanner 8 - verifyRequiredFilesPresent treats symlink dot-part as failure and redacts absolute paths`() = runBlocking {
        val hookOps = HookableNioFileOps()
        val manager = createManager(fileOps = hookOps)
        val story = registerValidV3Bundle("/ps_redact", storyId = "moon_ps_redact")
        manager.startOrAttachPreparation(story, "uid_1")
        val ready = awaitTerminalOrReady(manager, "moon_ps_redact") as SessionPreparationState.Ready
        val sessionDir = ready.session.sessionDir
        val externalDir = tempFolder.newFolder("ps_redaction_external")
        val linkPath = File(sessionDir, "audio.part").toPath()
        val created = try {
            Files.createSymbolicLink(linkPath, externalDir.toPath())
            true
        } catch (e: UnsupportedOperationException) {
            org.junit.Assume.assumeTrue("Symbolic links unsupported: ${e.message}", false)
            false
        } catch (e: java.nio.file.FileSystemException) {
            org.junit.Assume.assumeTrue("Symbolic link creation denied: ${e.message}", false)
            false
        }
        assertTrue(created)

        val scan = hookOps.findLeftoverPartFilesNoFollow(sessionDir)
        assertTrue(scan is PartScanResult.Failed)
        val failed = scan as PartScanResult.Failed
        val allScanText = (failed.failedEntries + failed.partialFound + listOf(failed.reason)).joinToString("|")
        assertFalse("Scanner output must not leak sessionsDir absolute path", allScanText.contains(sessionsDir.absolutePath))
        assertFalse("Scanner output must not leak sessionDir absolute path", allScanText.contains(sessionDir.absolutePath))
        assertFalse("Scanner output must not leak externalDir absolute path", allScanText.contains(externalDir.absolutePath))

        val callerIssues = ready.session.verifyRequiredFilesPresent(hookOps)
        assertTrue("Caller must treat Failed scan as invalid: $callerIssues", callerIssues.any { it.startsWith("part_scan_failed:") })
        val allCallerText = callerIssues.joinToString("|")
        assertFalse("Caller output must not leak sessionDir absolute path", allCallerText.contains(sessionDir.absolutePath))
        assertFalse("Caller output must not leak externalDir absolute path", allCallerText.contains(externalDir.absolutePath))
        manager.closeSession(ready.session.sessionId, "uid_1")
        Unit
    }
}
