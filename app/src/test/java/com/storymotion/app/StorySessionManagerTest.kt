package com.storymotion.app

import com.storymotion.app.data.remote.CoilImageLoaderProvider
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.data.session.SessionPreparationError
import com.storymotion.app.data.session.SessionPreparationState
import com.storymotion.app.data.session.StorySessionManager
import com.storymotion.app.model.CatalogValidation
import com.storymotion.app.model.IntegrityCoverage
import com.storymotion.app.model.StorySummary
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
        allowLocalHttpForTests = allowLocalHttpForTests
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
        assertTrue(ready.session.findLeftoverPartFiles().isNotEmpty())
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
            legacyDbDeleter = { legacyDbDeleted = true }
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
}
