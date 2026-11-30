package com.storymotion.app.data.session

import android.content.Context
import android.os.StatFs
import com.storymotion.app.data.remote.CoilImageLoaderProvider
import com.storymotion.app.data.remote.NetworkConnectivityChecker
import com.storymotion.app.model.AssetRole
import com.storymotion.app.model.CatalogRecord
import com.storymotion.app.model.CatalogValidation
import com.storymotion.app.model.ManifestClassification
import com.storymotion.app.model.NormalizedStoryManifest
import com.storymotion.app.model.StoryManifestCompatParser
import com.storymotion.app.model.StorySummary
import com.storymotion.app.model.VerifiedAssetRequirement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class StorySessionManager(
    private val sessionsRootDir: File,
    private val legacyFilesRootDir: File?,
    private val legacyDatabaseDeleter: () -> Unit = {},
    private val okHttpClient: OkHttpClient,
    private val connectivityChecker: NetworkConnectivityChecker,
    private val availableBytesProvider: (File) -> Long = { dir ->
        dir.mkdirs()
        runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(0L)
    },
    private val maxPerAssetBytes: Long = DEFAULT_MAX_ASSET_BYTES,
    private val maxPerStoryBytes: Long = DEFAULT_MAX_STORY_BYTES,
    private val minStorageHeadroomBytes: Long = DEFAULT_MIN_HEADROOM_BYTES,
    private val maxConcurrentDownloads: Int = DEFAULT_CONCURRENCY,
    private val allowLocalHttpForTests: Boolean = false,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val scope = CoroutineScope(ioDispatcher)
    private val requestMutex = Mutex()
    private val activeRegistry = ConcurrentHashMap.newKeySet<String>()
    private val generationCounter = AtomicLong(0L)

    private val _state = MutableStateFlow<SessionPreparationState>(SessionPreparationState.Idle)
    val state: StateFlow<SessionPreparationState> = _state.asStateFlow()

    private val _cacheStats = MutableStateFlow(SessionCacheStats())
    val cacheStats: StateFlow<SessionCacheStats> = _cacheStats.asStateFlow()

    @Volatile
    private var currentJob: Job? = null

    @Volatile
    private var inFlightKey: Triple<String, String, Long>? = null // (uid, storyId, version)

    @Volatile
    private var pendingSessionDir: File? = null

    @Volatile
    private var lastAttemptedStory: StorySummary? = null

    @Volatile
    private var lastAttemptedUid: String? = null

    init {
        scope.launch {
            connectivityChecker.observeConnectivity().collect { online ->
                handleConnectivityChange(online)
            }
        }
    }

    fun activeSessionOrNull(sessionId: String): ReadyStorySession? {
        return when (val current = _state.value) {
            is SessionPreparationState.Ready -> current.session.takeIf { it.sessionId == sessionId }
            is SessionPreparationState.PausedOffline -> current.session.takeIf { it.sessionId == sessionId }
            else -> null
        }
    }

    fun startOrAttachPreparation(story: StorySummary, currentUid: String?) {
        lastAttemptedStory = story
        lastAttemptedUid = currentUid
        scope.launch {
            requestMutex.withLock {
                if (currentUid.isNullOrBlank()) {
                    _state.value = SessionPreparationState.Error(story.id, SessionPreparationError.Unauthenticated)
                    return@withLock
                }

                val requestKey = Triple(currentUid, story.id, story.version)
                val existingState = _state.value
                if (existingState is SessionPreparationState.Ready &&
                    existingState.session.ownerUid == currentUid &&
                    existingState.session.storySummary.id == story.id &&
                    existingState.session.storySummary.version == story.version &&
                    existingState.session.verifyRequiredFilesPresent().isEmpty()
                ) {
                    if (!connectivityChecker.isOnlineNow()) {
                        _state.value = SessionPreparationState.PausedOffline(existingState.session)
                    }
                    return@withLock
                }

                if (inFlightKey == requestKey && currentJob?.isActive == true) {
                    return@withLock
                }

                // Cancel any unrelated previous preparation or clear previous active session before switching
                cancelCurrentInternalLocked(clearReadySession = true)

                val generation = generationCounter.incrementAndGet()
                inFlightKey = requestKey
                currentJob = scope.launch {
                    runPreparation(story, currentUid, generation)
                }
            }
        }
    }

    fun retryLastPreparation() {
        val story = lastAttemptedStory ?: return
        startOrAttachPreparation(story, lastAttemptedUid)
    }

    fun cancelPreparation() {
        scope.launch {
            requestMutex.withLock {
                val cancelledStoryId = when (val s = _state.value) {
                    is SessionPreparationState.Validating -> s.storyId
                    is SessionPreparationState.Downloading -> s.storyId
                    is SessionPreparationState.Verifying -> s.storyId
                    else -> lastAttemptedStory?.id ?: ""
                }
                cancelCurrentInternalLocked(clearReadySession = false)
                _state.value = if (cancelledStoryId.isNotBlank()) {
                    SessionPreparationState.Cancelled(cancelledStoryId)
                } else {
                    SessionPreparationState.Idle
                }
                refreshCacheStatsInternal()
            }
        }
    }

    fun dismissPreparationStatus() {
        scope.launch {
            requestMutex.withLock {
                if (_state.value !is SessionPreparationState.Ready &&
                    _state.value !is SessionPreparationState.PausedOffline &&
                    _state.value !is SessionPreparationState.Downloading &&
                    _state.value !is SessionPreparationState.Validating &&
                    _state.value !is SessionPreparationState.Verifying
                ) {
                    _state.value = SessionPreparationState.Idle
                }
            }
        }
    }

    suspend fun closeSession(sessionId: String) {
        withContext(NonCancellable + ioDispatcher) {
            requestMutex.withLock {
                val currentReady = when (val s = _state.value) {
                    is SessionPreparationState.Ready -> s.session
                    is SessionPreparationState.PausedOffline -> s.session
                    else -> null
                }
                if (currentReady != null && currentReady.sessionId == sessionId) {
                    activeRegistry.remove(sessionId)
                    deleteDirectorySafely(currentReady.sessionDir)
                    _state.value = SessionPreparationState.Idle
                } else {
                    activeRegistry.remove(sessionId)
                    deleteDirectorySafely(File(sessionsRootDir, sessionId))
                }
                refreshCacheStatsInternal()
            }
        }
    }

    suspend fun onSignOutCleanup() {
        withContext(NonCancellable + ioDispatcher) {
            requestMutex.withLock {
                cancelCurrentInternalLocked(clearReadySession = true)
                activeRegistry.clear()
                deleteDirectorySafely(sessionsRootDir)
                _state.value = SessionPreparationState.Idle
                lastAttemptedStory = null
                lastAttemptedUid = null
                refreshCacheStatsInternal()
            }
        }
    }

    suspend fun cleanupStaleAndLegacyStorage(): SessionCacheStats = withContext(ioDispatcher) {
        requestMutex.withLock {
            if (sessionsRootDir.exists() && sessionsRootDir.isDirectory) {
                sessionsRootDir.listFiles()?.forEach { child ->
                    if (child.isDirectory && child.name !in activeRegistry) {
                        deleteDirectorySafely(child)
                    } else if (child.isFile) {
                        child.delete()
                    }
                }
            }
            legacyFilesRootDir?.let { legacy ->
                if (legacy.exists()) {
                    deleteDirectorySafely(legacy)
                }
            }
            runCatching { legacyDatabaseDeleter() }
            refreshCacheStatsInternal()
        }
    }

    suspend fun clearInactiveCache(): SessionCacheStats = withContext(ioDispatcher) {
        requestMutex.withLock {
            if (sessionsRootDir.exists() && sessionsRootDir.isDirectory) {
                sessionsRootDir.listFiles()?.forEach { child ->
                    if (child.isDirectory && child.name !in activeRegistry) {
                        deleteDirectorySafely(child)
                    } else if (child.isFile) {
                        child.delete()
                    }
                }
            }
            refreshCacheStatsInternal()
        }
    }

    suspend fun refreshCacheStats(): SessionCacheStats = withContext(ioDispatcher) {
        requestMutex.withLock {
            refreshCacheStatsInternal()
        }
    }

    fun verifyActiveSessionIntegrityOrFail(sessionId: String): List<String> {
        val session = activeSessionOrNull(sessionId) ?: return listOf("Session $sessionId is not active.")
        val missing = session.verifyRequiredFilesPresent()
        if (missing.isNotEmpty()) {
            scope.launch {
                requestMutex.withLock {
                    activeRegistry.remove(sessionId)
                    deleteDirectorySafely(session.sessionDir)
                    _state.value = SessionPreparationState.Error(
                        storyId = session.storySummary.id,
                        error = SessionPreparationError.CacheEvicted(missing)
                    )
                    refreshCacheStatsInternal()
                }
            }
        }
        return missing
    }

    private fun handleConnectivityChange(online: Boolean) {
        val current = _state.value
        if (!online && current is SessionPreparationState.Ready) {
            _state.value = SessionPreparationState.PausedOffline(current.session)
        } else if (online && current is SessionPreparationState.PausedOffline) {
            val missing = current.session.verifyRequiredFilesPresent()
            if (missing.isEmpty()) {
                _state.value = SessionPreparationState.Ready(current.session)
            } else {
                scope.launch {
                    requestMutex.withLock {
                        activeRegistry.remove(current.session.sessionId)
                        deleteDirectorySafely(current.session.sessionDir)
                        _state.value = SessionPreparationState.Error(
                            storyId = current.session.storySummary.id,
                            error = SessionPreparationError.CacheEvicted(missing)
                        )
                        refreshCacheStatsInternal()
                    }
                }
            }
        }
    }

    private suspend fun cancelCurrentInternalLocked(clearReadySession: Boolean) {
        currentJob?.cancel()
        currentJob = null
        inFlightKey = null
        pendingSessionDir?.let { dir ->
            activeRegistry.remove(dir.name)
            deleteDirectorySafely(dir)
            pendingSessionDir = null
        }
        if (clearReadySession) {
            val existingReady = when (val s = _state.value) {
                is SessionPreparationState.Ready -> s.session
                is SessionPreparationState.PausedOffline -> s.session
                else -> null
            }
            existingReady?.let { session ->
                activeRegistry.remove(session.sessionId)
                deleteDirectorySafely(session.sessionDir)
            }
        }
    }

    private suspend fun runPreparation(
        story: StorySummary,
        ownerUid: String,
        generation: Long
    ) {
        var sessionDir: File? = null
        try {
            if (generation != generationCounter.get()) return
            _state.value = SessionPreparationState.Validating(story.id, PreparationStep.CHECKING_CONNECTIVITY)
            if (!connectivityChecker.isOnlineNow()) {
                emitFailureIfCurrent(generation, story.id, SessionPreparationError.Offline)
                return
            }

            _state.value = SessionPreparationState.Validating(story.id, PreparationStep.VALIDATING_CATALOG)
            when (
                val classifiedStory = CatalogValidation.classify(
                    summary = story,
                    allowLocalHttpForTests = allowLocalHttpForTests
                )
            ) {
                is CatalogRecord.InvalidRecord -> {
                    emitFailureIfCurrent(
                        generation,
                        story.id,
                        SessionPreparationError.StoryNotPublishedOrInvalid(classifiedStory.reason)
                    )
                    return
                }
                is CatalogRecord.ValidStory -> Unit
            }

            if (!CatalogValidation.isValidHttpsUrl(story.manifestUrl, allowLocalHttpForTests)) {
                emitFailureIfCurrent(
                    generation,
                    story.id,
                    SessionPreparationError.InvalidManifestUrl(story.manifestUrl)
                )
                return
            }

            _state.value = SessionPreparationState.Validating(story.id, PreparationStep.FETCHING_MANIFEST)
            val manifestJson = fetchTextOverHttp(story.manifestUrl)
            val classification = StoryManifestCompatParser.parseAndClassify(manifestJson, story)
            val normalizedManifest = when (classification) {
                is ManifestClassification.ValidLegacyV1 -> classification.manifest
                is ManifestClassification.ValidSchemaV2 -> classification.manifest
                is ManifestClassification.ValidSchemaV3 -> classification.manifest
                is ManifestClassification.UnsupportedSchema -> {
                    emitFailureIfCurrent(
                        generation,
                        story.id,
                        SessionPreparationError.UnsupportedSchema(classification.schemaVersion, classification.reason)
                    )
                    return
                }
                is ManifestClassification.InvalidManifest -> {
                    emitFailureIfCurrent(
                        generation,
                        story.id,
                        SessionPreparationError.ManifestValidationFailed(classification.errors)
                    )
                    return
                }
                is ManifestClassification.InvalidAssetMetadata -> {
                    emitFailureIfCurrent(
                        generation,
                        story.id,
                        SessionPreparationError.ManifestValidationFailed(classification.errors)
                    )
                    return
                }
            }

            if (normalizedManifest.schemaVersion >= 2 && normalizedManifest.storyId != story.id) {
                emitFailureIfCurrent(
                    generation,
                    story.id,
                    SessionPreparationError.ManifestValidationFailed(
                        listOf("Manifest storyId '${normalizedManifest.storyId}' does not match catalog story '${story.id}'.")
                    )
                )
                return
            }

            _state.value = SessionPreparationState.Validating(story.id, PreparationStep.CHECKING_STORAGE)
            val assets = normalizedManifest.requiredAssets
            val knownTotalBytes = assets.mapNotNull { it.expectedSizeBytes }.sum().takeIf { it > 0L }
            val requiredCheckBytes = (knownTotalBytes ?: 1_048_576L) + minStorageHeadroomBytes
            val availableBytes = availableBytesProvider(sessionsRootDir)
            if (knownTotalBytes != null && knownTotalBytes > maxPerStoryBytes) {
                emitFailureIfCurrent(
                    generation,
                    story.id,
                    SessionPreparationError.FileSizeLimitExceeded(story.id, knownTotalBytes, maxPerStoryBytes)
                )
                return
            }
            if (availableBytes < requiredCheckBytes) {
                emitFailureIfCurrent(
                    generation,
                    story.id,
                    SessionPreparationError.InsufficientStorage(requiredCheckBytes, availableBytes)
                )
                return
            }

            val baseDirUrl = story.manifestUrl.substringBeforeLast('/')
            val sessionId = "${story.id}_v${story.version}_${UUID.randomUUID().toString().replace("-", "").take(8)}"
            sessionDir = File(sessionsRootDir, sessionId).apply { mkdirs() }
            pendingSessionDir = sessionDir
            activeRegistry.add(sessionId)

            val totalDownloaded = AtomicLong(0L)
            val completedCount = AtomicInteger(0)
            val downloadedFiles = ConcurrentHashMap<String, File>()
            val semaphore = Semaphore(maxConcurrentDownloads.coerceAtLeast(1))

            _state.value = SessionPreparationState.Downloading(
                storyId = story.id,
                version = story.version,
                bytesDownloaded = 0L,
                totalExpectedBytes = knownTotalBytes,
                completedAssets = 0,
                totalAssets = assets.size,
                currentAssetPath = assets.firstOrNull()?.relativePath ?: ""
            )

            coroutineScope {
                assets.map { req ->
                    async {
                        semaphore.withPermit {
                            coroutineContext.ensureActive()
                            val targetUrl = "$baseDirUrl/${req.relativePath}"
                            if (!CatalogValidation.isValidHttpsUrl(targetUrl, allowLocalHttpForTests)) {
                                throw SessionFailureException(
                                    SessionPreparationError.InvalidManifestUrl(targetUrl)
                                )
                            }
                            val finalFile = downloadAndVerifyAsset(
                                sessionDir = sessionDir,
                                url = targetUrl,
                                requirement = req,
                                cumulativeStoryBytes = totalDownloaded,
                                onProgressDelta = { delta ->
                                    val cumulative = totalDownloaded.addAndGet(delta)
                                    if (cumulative > maxPerStoryBytes) {
                                        throw SessionFailureException(
                                            SessionPreparationError.FileSizeLimitExceeded(
                                                req.relativePath,
                                                cumulative,
                                                maxPerStoryBytes
                                            )
                                        )
                                    }
                                    if (generation == generationCounter.get()) {
                                        _state.value = SessionPreparationState.Downloading(
                                            storyId = story.id,
                                            version = story.version,
                                            bytesDownloaded = cumulative,
                                            totalExpectedBytes = knownTotalBytes,
                                            completedAssets = completedCount.get(),
                                            totalAssets = assets.size,
                                            currentAssetPath = req.relativePath
                                        )
                                    }
                                }
                            )
                            downloadedFiles[req.relativePath] = finalFile
                            val done = completedCount.incrementAndGet()
                            if (generation == generationCounter.get()) {
                                _state.value = SessionPreparationState.Downloading(
                                    storyId = story.id,
                                    version = story.version,
                                    bytesDownloaded = totalDownloaded.get(),
                                    totalExpectedBytes = knownTotalBytes,
                                    completedAssets = done,
                                    totalAssets = assets.size,
                                    currentAssetPath = req.relativePath
                                )
                            }
                        }
                    }
                }.awaitAll()
            }

            if (generation != generationCounter.get()) {
                cleanupAbortedDir(sessionId, sessionDir)
                return
            }

            _state.value = SessionPreparationState.Verifying(story.id, story.version)

            val readySession = buildReadySession(
                sessionId = sessionId,
                ownerUid = ownerUid,
                story = story,
                manifest = normalizedManifest,
                sessionDir = sessionDir,
                downloadedFiles = downloadedFiles
            )

            val missingFiles = readySession.verifyRequiredFilesPresent()
            if (missingFiles.isNotEmpty()) {
                throw SessionFailureException(
                    SessionPreparationError.IntegrityVerificationFailed(
                        missingFiles.first(),
                        "Required verified files missing after promotion: ${missingFiles.joinToString()}"
                    )
                )
            }

            if (!connectivityChecker.isOnlineNow()) {
                pendingSessionDir = null
                inFlightKey = null
                _state.value = SessionPreparationState.PausedOffline(readySession)
                refreshCacheStats()
                return
            }

            pendingSessionDir = null
            inFlightKey = null
            _state.value = SessionPreparationState.Ready(readySession)
            refreshCacheStats()
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                sessionDir?.let { cleanupAbortedDir(it.name, it) }
                pendingSessionDir = null
                inFlightKey = null
                refreshCacheStats()
            }
            throw e
        } catch (e: SessionFailureException) {
            withContext(NonCancellable) {
                sessionDir?.let { cleanupAbortedDir(it.name, it) }
                pendingSessionDir = null
                inFlightKey = null
                emitFailureIfCurrent(generation, story.id, e.error)
                refreshCacheStats()
            }
        } catch (e: Exception) {
            withContext(NonCancellable) {
                sessionDir?.let { cleanupAbortedDir(it.name, it) }
                pendingSessionDir = null
                inFlightKey = null
                val mapped = if (!connectivityChecker.isOnlineNow()) {
                    SessionPreparationError.Offline
                } else {
                    SessionPreparationError.NetworkFailure(e.message ?: "Download failed.")
                }
                emitFailureIfCurrent(generation, story.id, mapped)
                refreshCacheStats()
            }
        }
    }

    private fun buildReadySession(
        sessionId: String,
        ownerUid: String,
        story: StorySummary,
        manifest: NormalizedStoryManifest,
        sessionDir: File,
        downloadedFiles: Map<String, File>
    ): ReadyStorySession {
        val coverFile = manifest.coverAsset?.let { downloadedFiles[it.relativePath] }
        val narrationFile = manifest.narrationAsset?.let { downloadedFiles[it.relativePath] }
        val primaryMap = mutableMapOf<Int, File>()
        val secondaryMap = mutableMapOf<Int, File>()
        val audioClipMap = mutableMapOf<Int, File>()
        manifest.pages.forEach { p ->
            downloadedFiles[p.primaryImagePath]?.let { primaryMap[p.pageNumber] = it }
            p.secondaryImagePath?.let { sec -> downloadedFiles[sec]?.let { secondaryMap[p.pageNumber] = it } }
            p.audioClipPath?.let { clip -> downloadedFiles[clip]?.let { audioClipMap[p.pageNumber] = it } }
        }
        val sfxMap = mutableMapOf<String, File>()
        manifest.requiredAssets.filter { it.role == AssetRole.SFX }.forEach { req ->
            downloadedFiles[req.relativePath]?.let { sfxMap[req.relativePath] = it }
        }
        val totalBytes = downloadedFiles.values.distinctBy { it.absolutePath }.sumOf { it.length() }
        return ReadyStorySession(
            sessionId = sessionId,
            ownerUid = ownerUid,
            storySummary = story,
            manifest = manifest,
            sessionDir = sessionDir,
            coverFile = coverFile,
            narrationFile = narrationFile,
            pagePrimaryFiles = primaryMap,
            pageSecondaryFiles = secondaryMap,
            pageAudioFiles = audioClipMap,
            sfxFiles = sfxMap,
            integrityCoverage = manifest.integrityCoverage,
            totalVerifiedBytes = totalBytes
        )
    }

    private fun fetchTextOverHttp(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Cache-Control", "no-store")
            .get()
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw SessionFailureException(
                    SessionPreparationError.NetworkFailure(
                        message = "Manifest HTTP ${response.code}",
                        httpCode = response.code
                    )
                )
            }
            val body = response.body ?: throw SessionFailureException(
                SessionPreparationError.NetworkFailure("Empty manifest response body.")
            )
            val bytes = body.bytes()
            if (bytes.size > MAX_MANIFEST_BYTES) {
                throw SessionFailureException(
                    SessionPreparationError.FileSizeLimitExceeded("manifest.json", bytes.size.toLong(), MAX_MANIFEST_BYTES.toLong())
                )
            }
            return bytes.toString(Charsets.UTF_8)
        }
    }

    private suspend fun downloadAndVerifyAsset(
        sessionDir: File,
        url: String,
        requirement: VerifiedAssetRequirement,
        cumulativeStoryBytes: AtomicLong,
        onProgressDelta: (Long) -> Unit
    ): File = coroutineScope {
        val finalFile = resolveCanonicalSessionChild(sessionDir, requirement.relativePath)
        finalFile.parentFile?.mkdirs()
        val partFile = File(finalFile.parentFile, "${finalFile.name}.part")
        if (partFile.exists()) partFile.delete()

        val request = Request.Builder()
            .url(url)
            .header("Cache-Control", "no-store")
            .get()
            .build()

        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw SessionFailureException(
                    SessionPreparationError.NetworkFailure(
                        message = "Failed downloading ${requirement.relativePath} (HTTP ${response.code})",
                        httpCode = response.code
                    )
                )
            }
            val body = response.body ?: throw SessionFailureException(
                SessionPreparationError.NetworkFailure("Empty response for ${requirement.relativePath}")
            )
            val contentLength = body.contentLength()
            if (requirement.expectedSizeBytes != null && contentLength > 0L && contentLength != requirement.expectedSizeBytes) {
                throw SessionFailureException(
                    SessionPreparationError.IntegrityVerificationFailed(
                        requirement.relativePath,
                        "HTTP Content-Length ($contentLength) != manifest sizeBytes (${requirement.expectedSizeBytes})."
                    )
                )
            }
            if (contentLength > maxPerAssetBytes) {
                throw SessionFailureException(
                    SessionPreparationError.FileSizeLimitExceeded(
                        requirement.relativePath,
                        contentLength,
                        maxPerAssetBytes
                    )
                )
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var bytesReadTotal = 0L
            val buffer = ByteArray(16 * 1024)

            try {
                FileOutputStream(partFile).use { fos ->
                    body.byteStream().use { input ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buffer)
                            if (n == -1) break
                            bytesReadTotal += n
                            if (bytesReadTotal > maxPerAssetBytes) {
                                throw SessionFailureException(
                                    SessionPreparationError.FileSizeLimitExceeded(
                                        requirement.relativePath,
                                        bytesReadTotal,
                                        maxPerAssetBytes
                                    )
                                )
                            }
                            digest.update(buffer, 0, n)
                            fos.write(buffer, 0, n)
                            onProgressDelta(n.toLong())
                        }
                        fos.fd.sync()
                    }
                }
            } catch (e: IOException) {
                partFile.delete()
                throw SessionFailureException(
                    SessionPreparationError.NetworkFailure(
                        "Interrupted downloading ${requirement.relativePath}: ${e.message}"
                    )
                )
            }

            if (bytesReadTotal <= 0L) {
                partFile.delete()
                throw SessionFailureException(
                    SessionPreparationError.IntegrityVerificationFailed(
                        requirement.relativePath,
                        "Downloaded asset was 0 bytes."
                    )
                )
            }

            requirement.expectedSizeBytes?.let { expectedSize ->
                if (bytesReadTotal != expectedSize) {
                    partFile.delete()
                    throw SessionFailureException(
                        SessionPreparationError.IntegrityVerificationFailed(
                            requirement.relativePath,
                            "Byte count mismatch: expected $expectedSize, got $bytesReadTotal."
                        )
                    )
                }
            } ?: run {
                if (contentLength > 0L && bytesReadTotal != contentLength) {
                    partFile.delete()
                    throw SessionFailureException(
                        SessionPreparationError.IntegrityVerificationFailed(
                            requirement.relativePath,
                            "Truncated stream: expected Content-Length $contentLength, got $bytesReadTotal."
                        )
                    )
                }
            }

            requirement.expectedSha256?.let { expectedHash ->
                val actualHash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                    partFile.delete()
                    throw SessionFailureException(
                        SessionPreparationError.IntegrityVerificationFailed(
                            requirement.relativePath,
                            "SHA-256 mismatch."
                        )
                    )
                }
            }

            when (val sniff = MediaFormatSniffer.verifyFileFormat(partFile, requirement.relativePath, requirement.expectedMimeType)) {
                is MediaFormatSniffer.SniffResult.Valid -> Unit
                is MediaFormatSniffer.SniffResult.Invalid -> {
                    partFile.delete()
                    throw SessionFailureException(
                        SessionPreparationError.InvalidMediaFormat(requirement.relativePath, sniff.reason)
                    )
                }
            }

            promoteAtomically(partFile, finalFile)
            if (!finalFile.exists() || finalFile.length() != bytesReadTotal) {
                throw SessionFailureException(
                    SessionPreparationError.IntegrityVerificationFailed(
                        requirement.relativePath,
                        "Atomic promotion verification failed."
                    )
                )
            }
            finalFile
        }
    }

    private fun resolveCanonicalSessionChild(sessionDir: File, relativePath: String): File {
        val rootCanonical = sessionDir.canonicalFile
        val target = File(rootCanonical, relativePath).canonicalFile
        val rootPrefix = rootCanonical.path + File.separator
        if (!target.path.startsWith(rootPrefix)) {
            throw SessionFailureException(
                SessionPreparationError.ManifestValidationFailed(
                    listOf("Unsafe asset path traversal rejected: $relativePath")
                )
            )
        }
        return target
    }

    private fun promoteAtomically(partFile: File, finalFile: File) {
        try {
            Files.move(
                partFile.toPath(),
                finalFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: Exception) {
            Files.move(
                partFile.toPath(),
                finalFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    private fun cleanupAbortedDir(sessionId: String, dir: File) {
        activeRegistry.remove(sessionId)
        deleteDirectorySafely(dir)
    }

    private fun emitFailureIfCurrent(
        generation: Long,
        storyId: String,
        error: SessionPreparationError
    ) {
        if (generation == generationCounter.get()) {
            _state.value = SessionPreparationState.Error(storyId, error)
        }
    }

    private fun refreshCacheStatsInternal(): SessionCacheStats {
        val activeId = when (val s = _state.value) {
            is SessionPreparationState.Ready -> s.session.sessionId
            is SessionPreparationState.PausedOffline -> s.session.sessionId
            else -> null
        }
        var activeBytes = 0L
        var inactiveBytes = 0L
        var inactiveCount = 0
        if (sessionsRootDir.exists() && sessionsRootDir.isDirectory) {
            sessionsRootDir.listFiles()?.forEach { child ->
                val size = computeDirSize(child)
                if (child.isDirectory && child.name == activeId) {
                    activeBytes += size
                } else {
                    inactiveBytes += size
                    if (child.isDirectory) inactiveCount += 1
                }
            }
        }
        val stats = SessionCacheStats(
            activeSessionId = activeId,
            activeBytes = activeBytes,
            inactiveBytes = inactiveBytes,
            inactiveSessionCount = inactiveCount
        )
        _cacheStats.value = stats
        return stats
    }

    private fun computeDirSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.listFiles()?.sumOf { computeDirSize(it) } ?: 0L
    }

    private fun deleteDirectorySafely(file: File) {
        if (!file.exists()) return
        runCatching { file.deleteRecursively() }
    }

    private class SessionFailureException(val error: SessionPreparationError) : RuntimeException()

    companion object {
        const val SESSIONS_DIR_NAME = "story_sessions"
        const val LEGACY_BUNDLES_DIR_NAME = "story_bundles"
        const val LEGACY_ROOM_DB_NAME = "storymotion_bundles.db"
        private const val MAX_MANIFEST_BYTES = 5 * 1024 * 1024
        private const val DEFAULT_MAX_ASSET_BYTES = 64L * 1024L * 1024L
        private const val DEFAULT_MAX_STORY_BYTES = 256L * 1024L * 1024L
        private const val DEFAULT_MIN_HEADROOM_BYTES = 8L * 1024L * 1024L
        private const val DEFAULT_CONCURRENCY = 3

        fun createDefault(
            context: Context,
            connectivityChecker: NetworkConnectivityChecker
        ): StorySessionManager {
            val appCtx = context.applicationContext
            return StorySessionManager(
                sessionsRootDir = File(appCtx.cacheDir, SESSIONS_DIR_NAME),
                legacyFilesRootDir = File(appCtx.filesDir, LEGACY_BUNDLES_DIR_NAME),
                legacyDatabaseDeleter = { appCtx.deleteDatabase(LEGACY_ROOM_DB_NAME) },
                okHttpClient = CoilImageLoaderProvider.createNoDiskCacheOkHttpClient(),
                connectivityChecker = connectivityChecker
            )
        }
    }
}
