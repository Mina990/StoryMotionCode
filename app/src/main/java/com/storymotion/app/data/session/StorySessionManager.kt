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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.internal.closeQuietly
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class StorySessionManager(
    private val sessionsRootDir: File,
    private val legacyFilesRootDir: File?,
    private val legacyDatabaseDeleter: () -> Boolean = { true },
    okHttpClient: OkHttpClient,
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
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val fileOps: SessionFileOperations = NioSessionFileOperations(),
    private val onBeforeAssetReVerify: suspend (String) -> Unit = {}
) {
    private val safeHttpClient: OkHttpClient = okHttpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val requestMutex = Mutex()
    private val activeRegistry = ConcurrentHashMap.newKeySet<String>()
    private val generationCounter = AtomicLong(0L)
    private val activeCalls = ConcurrentHashMap<Long, MutableSet<Call>>()

    private val _state = MutableStateFlow<SessionPreparationState>(SessionPreparationState.Idle)
    val state: StateFlow<SessionPreparationState> = _state.asStateFlow()

    private val _cacheStats = MutableStateFlow(SessionCacheStats())
    val cacheStats: StateFlow<SessionCacheStats> = _cacheStats.asStateFlow()

    private val _cleanupNeedsRetry = MutableStateFlow(false)
    val cleanupNeedsRetry: StateFlow<Boolean> = _cleanupNeedsRetry.asStateFlow()

    private val _lastCleanupResult = MutableStateFlow<SessionClearResult?>(null)
    val lastCleanupResult: StateFlow<SessionClearResult?> = _lastCleanupResult.asStateFlow()

    private val _cleanupStatus = MutableStateFlow(SessionCleanupStatus())
    val cleanupStatus: StateFlow<SessionCleanupStatus> = _cleanupStatus.asStateFlow()

    private val _offlineBlockedEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val offlineBlockedEvents: SharedFlow<String> = _offlineBlockedEvents.asSharedFlow()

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

    fun activeSessionOrNull(sessionId: String, currentUid: String? = null): ReadyStorySession? {
        val session = _state.value.sessionForIdOrNull(sessionId) ?: return null
        if (currentUid != null && session.ownerUid != currentUid) return null
        if (session.sessionId !in activeRegistry) return null
        return session
    }

    /**
     * Performs presence and leftover `.part` verification strictly on [ioDispatcher]
     * without promoting a `Ready` session to `Active` and without re-hashing SHA-256
     * on ordinary recompositions or rotations. Generation-fenced so stale results
     * cannot affect or validate a superseded session.
     */
    suspend fun verifySessionFilesOnIo(
        sessionId: String,
        expectedOwnerUid: String? = null
    ): SessionVerificationState = withContext(ioDispatcher) {
        val capturedGeneration = generationCounter.get()
        val session = requestMutex.withLock {
            val current = _state.value.sessionForIdOrNull(sessionId) ?: return@withLock null
            if (expectedOwnerUid != null && current.ownerUid != expectedOwnerUid) return@withLock null
            if (sessionId !in activeRegistry) return@withLock null
            current
        } ?: return@withContext SessionVerificationState.Invalid(
            sessionId = sessionId,
            missingFiles = listOf("session_unavailable")
        )

        kotlin.coroutines.coroutineContext.ensureActive()
        val missing = session.verifyRequiredFilesPresent(fileOps)
        kotlin.coroutines.coroutineContext.ensureActive()

        requestMutex.withLock {
            val stillCurrent = generationCounter.get() == capturedGeneration &&
                sessionId in activeRegistry &&
                _state.value.sessionForIdOrNull(sessionId)?.let {
                    expectedOwnerUid == null || it.ownerUid == expectedOwnerUid
                } == true
            if (!stillCurrent) {
                return@withLock SessionVerificationState.Invalid(
                    sessionId = sessionId,
                    missingFiles = listOf("session_stale_or_closed")
                )
            }
            if (missing.isEmpty()) {
                SessionVerificationState.Verified(sessionId)
            } else {
                SessionVerificationState.Invalid(sessionId, missing)
            }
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

                val online = connectivityChecker.isOnlineNow()
                val requestKey = Triple(currentUid, story.id, story.version)
                val currentState = _state.value

                if (!online) {
                    if (currentState is SessionPreparationState.Active &&
                        currentState.session.ownerUid == currentUid &&
                        currentState.session.sessionId in activeRegistry &&
                        currentState.session.verifyRequiredFilesPresent(fileOps).isEmpty()
                    ) {
                        if (currentState.session.storySummary.id == story.id &&
                            currentState.session.storySummary.version == story.version
                        ) {
                            // Allow re-entering the already-Active verified offline story without network.
                            return@withLock
                        } else {
                            // Finding H: Offline continuation must never permit opening a new story or
                            // disrupting the currently Active verified offline session.
                            _offlineBlockedEvents.tryEmit(story.id)
                            return@withLock
                        }
                    }

                    if (currentState is SessionPreparationState.Ready &&
                        currentState.session.ownerUid == currentUid
                    ) {
                        // Finding H: Ready (not-yet-Active) sessions cancel and clean up when offline.
                        val outcome = cleanupSessionLocked(
                            currentState.session.sessionId,
                            currentState.session.sessionDir
                        )
                        recordCleanupOutcomeLocked(outcome)
                        _state.value = SessionPreparationState.ConnectivityLost(
                            storyId = currentState.session.storySummary.id,
                            sessionId = currentState.session.sessionId
                        )
                        refreshCacheStatsInternal()
                        return@withLock
                    }

                    cancelCurrentInternalLocked(clearReadySession = true)
                    _state.value = SessionPreparationState.Error(story.id, SessionPreparationError.Offline)
                    refreshCacheStatsInternal()
                    return@withLock
                }

                val existingSession = when (currentState) {
                    is SessionPreparationState.Ready -> currentState.session
                    is SessionPreparationState.Active -> currentState.session
                    else -> null
                }
                if (existingSession != null &&
                    existingSession.ownerUid == currentUid &&
                    existingSession.storySummary.id == story.id &&
                    existingSession.storySummary.version == story.version &&
                    existingSession.sessionId in activeRegistry &&
                    existingSession.verifyRequiredFilesPresent(fileOps).isEmpty()
                ) {
                    return@withLock
                }

                if (inFlightKey == requestKey && currentJob?.isActive == true) {
                    return@withLock
                }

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
                    is SessionPreparationState.Created -> s.storyId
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
                when (_state.value) {
                    is SessionPreparationState.Idle,
                    is SessionPreparationState.Cancelled,
                    is SessionPreparationState.Closed,
                    is SessionPreparationState.ConnectivityLost,
                    is SessionPreparationState.Error -> {
                        _state.value = SessionPreparationState.Idle
                    }
                    else -> Unit
                }
            }
        }
    }

    private sealed interface ActivateCandidate {
        data class AlreadyActive(val session: ReadyStorySession) : ActivateCandidate
        data class NeedsVerification(val session: ReadyStorySession, val generation: Long) : ActivateCandidate
        data object Failed : ActivateCandidate
    }

    suspend fun activateSession(sessionId: String, currentUid: String?): ReadyStorySession? =
        withContext(ioDispatcher) {
            val gateCandidate = requestMutex.withLock {
                val currentState = _state.value
                val candidate = currentState.sessionForIdOrNull(sessionId) ?: return@withLock null
                if (currentUid.isNullOrBlank() || candidate.ownerUid != currentUid) {
                    return@withLock null
                }
                if (sessionId !in activeRegistry) {
                    return@withLock null
                }

                if (currentState is SessionPreparationState.Active) {
                    // Already Active (e.g. configuration change / rotation): fast-path regular-file check,
                    // allow offline continuation, and do NOT re-hash all assets on recompositions/rotations.
                    val missing = candidate.verifyRequiredFilesPresent(fileOps)
                    if (missing.isNotEmpty()) {
                        val outcome = cleanupSessionLocked(sessionId, candidate.sessionDir)
                        recordCleanupOutcomeLocked(outcome)
                        _state.value = SessionPreparationState.Error(
                            storyId = candidate.storySummary.id,
                            error = SessionPreparationError.CacheEvicted(missing)
                        )
                        refreshCacheStatsInternal()
                        return@withLock ActivateCandidate.Failed
                    }
                    return@withLock ActivateCandidate.AlreadyActive(candidate)
                }

                // State is Ready (entering Reader): reject and clean up if offline (Finding H).
                if (!connectivityChecker.isOnlineNow()) {
                    val outcome = cleanupSessionLocked(sessionId, candidate.sessionDir)
                    recordCleanupOutcomeLocked(outcome)
                    _state.value = SessionPreparationState.ConnectivityLost(candidate.storySummary.id, sessionId)
                    refreshCacheStatsInternal()
                    return@withLock ActivateCandidate.Failed
                }

                ActivateCandidate.NeedsVerification(candidate, generationCounter.get())
            } ?: return@withContext null

            val candidate = when (gateCandidate) {
                is ActivateCandidate.AlreadyActive -> return@withContext gateCandidate.session
                ActivateCandidate.Failed -> return@withContext null
                is ActivateCandidate.NeedsVerification -> gateCandidate.session
            }
            val capturedGeneration = gateCandidate.generation

            try {
                reVerifySessionAssetsAtReaderEntry(candidate)
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    requestMutex.withLock {
                        val stillTracked = sessionId in activeRegistry ||
                            _state.value.sessionForIdOrNull(sessionId) != null
                        if (stillTracked) {
                            val outcome = cleanupSessionLocked(sessionId, candidate.sessionDir)
                            recordCleanupOutcomeLocked(outcome)
                            val cur = _state.value
                            if (cur is SessionPreparationState.Ready && cur.session.sessionId == sessionId) {
                                _state.value = SessionPreparationState.Cancelled(candidate.storySummary.id)
                            }
                            refreshCacheStatsInternal()
                        }
                    }
                }
                throw e
            } catch (e: SessionFailureException) {
                withContext(NonCancellable) {
                    requestMutex.withLock {
                        val stillTracked = sessionId in activeRegistry ||
                            _state.value.sessionForIdOrNull(sessionId) != null
                        if (stillTracked || _state.value is SessionPreparationState.Ready) {
                            val outcome = cleanupSessionLocked(sessionId, candidate.sessionDir)
                            recordCleanupOutcomeLocked(outcome)
                            _state.value = SessionPreparationState.Error(candidate.storySummary.id, e.error)
                            refreshCacheStatsInternal()
                        }
                    }
                }
                return@withContext null
            } catch (e: Exception) {
                withContext(NonCancellable) {
                    requestMutex.withLock {
                        val stillTracked = sessionId in activeRegistry ||
                            _state.value.sessionForIdOrNull(sessionId) != null
                        if (stillTracked) {
                            val outcome = cleanupSessionLocked(sessionId, candidate.sessionDir)
                            recordCleanupOutcomeLocked(outcome)
                            _state.value = SessionPreparationState.Error(
                                candidate.storySummary.id,
                                SessionPreparationError.StorageFailure(
                                    e.message ?: "Reader-entry asset verification failed."
                                )
                            )
                            refreshCacheStatsInternal()
                        }
                    }
                }
                return@withContext null
            }

            withContext(NonCancellable) {
                requestMutex.withLock {
                    if (generationCounter.get() != capturedGeneration) return@withLock null
                    val currentState = _state.value
                    if (currentState !is SessionPreparationState.Ready ||
                        currentState.session.sessionId != sessionId ||
                        currentState.session.ownerUid != currentUid ||
                        sessionId !in activeRegistry
                    ) {
                        return@withLock null
                    }
                    if (!connectivityChecker.isOnlineNow()) {
                        val outcome = cleanupSessionLocked(sessionId, candidate.sessionDir)
                        recordCleanupOutcomeLocked(outcome)
                        _state.value = SessionPreparationState.ConnectivityLost(candidate.storySummary.id, sessionId)
                        refreshCacheStatsInternal()
                        return@withLock null
                    }
                    val missingAfterHash = candidate.verifyRequiredFilesPresent(fileOps)
                    if (missingAfterHash.isNotEmpty()) {
                        val outcome = cleanupSessionLocked(sessionId, candidate.sessionDir)
                        recordCleanupOutcomeLocked(outcome)
                        _state.value = SessionPreparationState.Error(
                            storyId = candidate.storySummary.id,
                            error = SessionPreparationError.CacheEvicted(missingAfterHash)
                        )
                        refreshCacheStatsInternal()
                        return@withLock null
                    }
                    _state.value = SessionPreparationState.Active(candidate)
                    refreshCacheStatsInternal()
                    candidate
                }
            }
        }

    private suspend fun reVerifySessionAssetsAtReaderEntry(candidate: ReadyStorySession) {
        val missing = candidate.verifyRequiredFilesPresent(fileOps)
        if (missing.isNotEmpty()) {
            throw SessionFailureException(SessionPreparationError.CacheEvicted(missing))
        }

        for (req in candidate.manifest.requiredAssets) {
            kotlin.coroutines.coroutineContext.ensureActive()
            onBeforeAssetReVerify(req.relativePath)
            kotlin.coroutines.coroutineContext.ensureActive()

            val targetFile = resolveCanonicalSessionChild(candidate.sessionDir, req.relativePath)
            when (val fileCheck = fileOps.verifyRegularFileEntry(targetFile, candidate.sessionDir)) {
                RegularFileVerificationResult.Valid -> Unit
                RegularFileVerificationResult.Missing,
                is RegularFileVerificationResult.Rejected,
                is RegularFileVerificationResult.InspectionFailed -> {
                    throw SessionFailureException(
                        SessionPreparationError.IntegrityVerificationFailed(
                            req.relativePath,
                            "Required session asset is missing or failed NOFOLLOW regular-file safety check."
                        )
                    )
                }
            }

            val (actualSize, actualSha256) = computeStreamingSizeAndSha256Cancellable(targetFile)
            if (actualSize <= 0L) {
                throw SessionFailureException(
                    SessionPreparationError.IntegrityVerificationFailed(
                        req.relativePath,
                        "Verified session asset was 0 bytes at Reader entry."
                    )
                )
            }
            req.expectedSizeBytes?.let { expectedSize ->
                if (actualSize != expectedSize) {
                    throw SessionFailureException(
                        SessionPreparationError.IntegrityVerificationFailed(
                            req.relativePath,
                            "Reader-entry size mismatch: expected $expectedSize, got $actualSize."
                        )
                    )
                }
            }

            val recorded = candidate.verifiedAssets[req.relativePath]
            if (recorded != null && recorded.actualSizeBytes != actualSize) {
                throw SessionFailureException(
                    SessionPreparationError.IntegrityVerificationFailed(
                        req.relativePath,
                        "Reader-entry file size drifted from verified download (${recorded.actualSizeBytes} != $actualSize)."
                    )
                )
            }

            req.expectedSha256?.let { expectedSha ->
                if (!actualSha256.equals(expectedSha, ignoreCase = true)) {
                    throw SessionFailureException(
                        SessionPreparationError.IntegrityVerificationFailed(
                            req.relativePath,
                            "Reader-entry SHA-256 mismatch against manifest digest."
                        )
                    )
                }
            }

            if (recorded != null && recorded.actualSha256.isNotBlank() &&
                !actualSha256.equals(recorded.actualSha256, ignoreCase = true)
            ) {
                throw SessionFailureException(
                    SessionPreparationError.IntegrityVerificationFailed(
                        req.relativePath,
                        "Reader-entry SHA-256 mismatch against downloaded session digest."
                    )
                )
            }

            when (val sniff = MediaFormatSniffer.verifyFileFormat(targetFile, req.relativePath, req.expectedMimeType)) {
                is MediaFormatSniffer.SniffResult.Valid -> Unit
                is MediaFormatSniffer.SniffResult.Invalid -> {
                    throw SessionFailureException(
                        SessionPreparationError.InvalidMediaFormat(req.relativePath, sniff.reason)
                    )
                }
            }
        }
    }

    suspend fun closeSession(sessionId: String, expectedOwnerUid: String? = null): SessionClearResult =
        withContext(NonCancellable + ioDispatcher) {
            requestMutex.withLock {
                val existing = _state.value.sessionForIdOrNull(sessionId)
                if (existing != null && expectedOwnerUid != null && existing.ownerUid != expectedOwnerUid) {
                    val stats = refreshCacheStatsInternal()
                    return@withLock SessionClearResult(
                        stats = stats,
                        allCleaned = true
                    )
                }

                val storyId = existing?.storySummary?.id ?: when (val s = _state.value) {
                    is SessionPreparationState.Created -> if (s.sessionId == sessionId) s.storyId else ""
                    is SessionPreparationState.Closing -> if (s.sessionId == sessionId) s.storyId else ""
                    is SessionPreparationState.Closed -> if (s.sessionId == sessionId) s.storyId else ""
                    is SessionPreparationState.ConnectivityLost -> if (s.sessionId == sessionId) s.storyId else ""
                    else -> ""
                }

                if (existing != null || pendingSessionDir?.name == sessionId) {
                    _state.value = SessionPreparationState.Closing(sessionId, storyId)
                }

                val cancelOutcome = if (pendingSessionDir?.name == sessionId) {
                    cancelCurrentInternalLocked(clearReadySession = false)
                } else {
                    SafeDeleteOutcome(allCleaned = true)
                }

                val targetDir = existing?.sessionDir ?: File(sessionsRootDir, sessionId)
                val closeOutcome = cleanupSessionLocked(sessionId, targetDir)

                val allFailed = (cancelOutcome.failedEntries + closeOutcome.failedEntries).distinct()
                val allCleaned = cancelOutcome.allCleaned && closeOutcome.allCleaned && allFailed.isEmpty()

                val stats = refreshCacheStatsInternal()
                val result = SessionClearResult(
                    stats = stats,
                    allCleaned = allCleaned,
                    failedPaths = allFailed,
                    legacyDatabaseCleaned = true,
                    pendingRetry = !allCleaned
                )
                recordClearResultLocked(result)
                _state.value = SessionPreparationState.Closed(sessionId, storyId, allCleaned = allCleaned)
                result
            }
        }

    suspend fun onSignOutCleanup(signedOutUid: String? = null): SessionClearResult =
        withContext(NonCancellable + ioDispatcher) {
            requestMutex.withLock {
                val activeOwnerUid = when (val s = _state.value) {
                    is SessionPreparationState.Ready -> s.session.ownerUid
                    is SessionPreparationState.Active -> s.session.ownerUid
                    else -> lastAttemptedUid
                }
                if (signedOutUid != null && activeOwnerUid != null && activeOwnerUid != signedOutUid) {
                    // Protect another user's active/pending session; clean only unreferenced dirs safely.
                    val outcome = cleanUnreferencedSessionChildrenLocked()
                    val stats = refreshCacheStatsInternal()
                    val result = SessionClearResult(
                        stats = stats,
                        allCleaned = outcome.allCleaned,
                        failedPaths = outcome.failedEntries,
                        legacyDatabaseCleaned = true,
                        pendingRetry = !outcome.allCleaned
                    )
                    recordClearResultLocked(result)
                    return@withLock result
                }
                val cancelOutcome = cancelCurrentInternalLocked(clearReadySession = true)
                activeRegistry.clear()
                val rootOutcome = fileOps.deleteTreeSafely(sessionsRootDir, boundaryRoot = sessionsRootDir)
                _state.value = SessionPreparationState.Idle
                lastAttemptedStory = null
                lastAttemptedUid = null

                val allFailed = (cancelOutcome.failedEntries + rootOutcome.failedEntries).distinct()
                val allCleaned = cancelOutcome.allCleaned && rootOutcome.allCleaned && allFailed.isEmpty()
                val stats = refreshCacheStatsInternal()
                val result = SessionClearResult(
                    stats = stats,
                    allCleaned = allCleaned,
                    failedPaths = allFailed,
                    legacyDatabaseCleaned = true,
                    pendingRetry = !allCleaned
                )
                recordClearResultLocked(result)
                result
            }
        }

    suspend fun cleanupStaleAndLegacyStorage(): SessionClearResult = withContext(ioDispatcher) {
        requestMutex.withLock {
            val failedEntries = mutableListOf<String>()
            val sessionsOutcome = cleanUnreferencedSessionChildrenLocked()
            if (!sessionsOutcome.allCleaned) {
                failedEntries += sessionsOutcome.failedEntries
            }

            legacyFilesRootDir?.let { legacy ->
                val legacyOutcome = fileOps.deleteTreeSafely(legacy, boundaryRoot = null)
                if (!legacyOutcome.allCleaned) {
                    failedEntries += legacyOutcome.failedEntries
                }
            }

            val legacyDbCleaned = runCatching { legacyDatabaseDeleter() }.getOrElse { false }
            if (!legacyDbCleaned) {
                failedEntries += "legacy_db:$LEGACY_ROOM_DB_NAME"
            }

            val distinctFailed = failedEntries.distinct()
            val allCleaned = sessionsOutcome.allCleaned && legacyDbCleaned && distinctFailed.isEmpty()
            val stats = refreshCacheStatsInternal()
            val result = SessionClearResult(
                stats = stats,
                allCleaned = allCleaned,
                failedPaths = distinctFailed,
                legacyDatabaseCleaned = legacyDbCleaned,
                pendingRetry = !allCleaned
            )
            recordClearResultLocked(result)
            result
        }
    }

    suspend fun clearInactiveCache(): SessionClearResult = withContext(ioDispatcher) {
        requestMutex.withLock {
            val outcome = cleanUnreferencedSessionChildrenLocked()
            val stats = refreshCacheStatsInternal()
            val result = SessionClearResult(
                stats = stats,
                allCleaned = outcome.allCleaned,
                failedPaths = outcome.failedEntries,
                legacyDatabaseCleaned = true,
                pendingRetry = !outcome.allCleaned
            )
            recordClearResultLocked(result)
            result
        }
    }

    suspend fun retryPendingCleanup(): SessionClearResult = cleanupStaleAndLegacyStorage()

    fun markCleanupPendingRetry(failedCount: Int = 1) {
        _cleanupNeedsRetry.value = true
        _cleanupStatus.value = SessionCleanupStatus(
            pendingRetry = true,
            failedEntryCount = failedCount.coerceAtLeast(1),
            lastOperationFailed = true
        )
    }

    suspend fun refreshCacheStats(): SessionCacheStats = withContext(ioDispatcher) {
        requestMutex.withLock {
            refreshCacheStatsInternal()
        }
    }

    fun verifyActiveSessionIntegrityOrFail(sessionId: String, currentUid: String? = null): List<String> {
        val session = activeSessionOrNull(sessionId, currentUid) ?: return listOf("Session $sessionId is not active.")
        val missing = session.verifyRequiredFilesPresent(fileOps)
        if (missing.isNotEmpty()) {
            scope.launch {
                requestMutex.withLock {
                    val outcome = cleanupSessionLocked(sessionId, session.sessionDir)
                    recordCleanupOutcomeLocked(outcome)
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
        if (online) {
            // Policy: never auto-restart or auto-reopen on connectivity restoration.
            return
        }
        scope.launch {
            requestMutex.withLock {
                when (val current = _state.value) {
                    is SessionPreparationState.Created -> {
                        val outcome = cancelCurrentInternalLocked(clearReadySession = false)
                        recordCleanupOutcomeLocked(outcome)
                        _state.value = SessionPreparationState.ConnectivityLost(current.storyId, current.sessionId)
                        refreshCacheStatsInternal()
                    }
                    is SessionPreparationState.Validating -> {
                        val outcome = cancelCurrentInternalLocked(clearReadySession = false)
                        recordCleanupOutcomeLocked(outcome)
                        _state.value = SessionPreparationState.ConnectivityLost(current.storyId, null)
                        refreshCacheStatsInternal()
                    }
                    is SessionPreparationState.Downloading -> {
                        val pendingId = pendingSessionDir?.name
                        val outcome = cancelCurrentInternalLocked(clearReadySession = false)
                        recordCleanupOutcomeLocked(outcome)
                        _state.value = SessionPreparationState.ConnectivityLost(current.storyId, pendingId)
                        refreshCacheStatsInternal()
                    }
                    is SessionPreparationState.Verifying -> {
                        val pendingId = pendingSessionDir?.name
                        val outcome = cancelCurrentInternalLocked(clearReadySession = false)
                        recordCleanupOutcomeLocked(outcome)
                        _state.value = SessionPreparationState.ConnectivityLost(current.storyId, pendingId)
                        refreshCacheStatsInternal()
                    }
                    is SessionPreparationState.Ready -> {
                        val outcome = cleanupSessionLocked(current.session.sessionId, current.session.sessionDir)
                        recordCleanupOutcomeLocked(outcome)
                        _state.value = SessionPreparationState.ConnectivityLost(
                            storyId = current.session.storySummary.id,
                            sessionId = current.session.sessionId
                        )
                        refreshCacheStatsInternal()
                    }
                    is SessionPreparationState.Active -> {
                        // Finding H: Preserve an Active, integrity-verified session across connectivity loss
                        // so the current story can continue offline. Still fail closed if files are evicted/symlinked.
                        val missing = current.session.verifyRequiredFilesPresent(fileOps)
                        if (missing.isNotEmpty()) {
                            val outcome = cleanupSessionLocked(current.session.sessionId, current.session.sessionDir)
                            recordCleanupOutcomeLocked(outcome)
                            _state.value = SessionPreparationState.Error(
                                storyId = current.session.storySummary.id,
                                error = SessionPreparationError.CacheEvicted(missing)
                            )
                            refreshCacheStatsInternal()
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun cleanUnreferencedSessionChildrenLocked(): SafeDeleteOutcome {
        when (fileOps.inspectEntry(sessionsRootDir)) {
            FilesystemEntryInspection.Missing -> return SafeDeleteOutcome(allCleaned = true)
            is FilesystemEntryInspection.Directory -> Unit
            is FilesystemEntryInspection.SymbolicLink,
            is FilesystemEntryInspection.RegularFile,
            is FilesystemEntryInspection.OtherNonRegularEntry,
            is FilesystemEntryInspection.InspectionFailed -> {
                return SafeDeleteOutcome(
                    allCleaned = false,
                    failedEntries = listOf("root_boundary_invalid"),
                    securityBlocked = true
                )
            }
        }

        val listing = fileOps.listDirectChildren(sessionsRootDir)
        val children = when (listing) {
            DirectoryListingResult.Missing,
            DirectoryListingResult.Empty -> return SafeDeleteOutcome(allCleaned = true)
            is DirectoryListingResult.NotADirectory -> {
                return SafeDeleteOutcome(
                    allCleaned = false,
                    failedEntries = listOf("root_boundary_invalid"),
                    securityBlocked = true
                )
            }
            is DirectoryListingResult.Failure -> {
                return SafeDeleteOutcome(
                    allCleaned = false,
                    failedEntries = listOf("enumerate_failed:${listing.redactedEntry}")
                )
            }
            is DirectoryListingResult.Entries -> listing.children
        }

        val failed = mutableListOf<String>()
        var allOk = true
        children.forEach { child ->
            when (fileOps.inspectEntry(child)) {
                is FilesystemEntryInspection.InspectionFailed -> {
                    allOk = false
                    failed += "inspect_failed:${child.name}"
                }
                FilesystemEntryInspection.Missing -> Unit
                is FilesystemEntryInspection.SymbolicLink -> {
                    // Delete symlink leaf only; never traverse target.
                    val outcome = fileOps.deleteSingleFileSafely(child, boundaryRoot = sessionsRootDir)
                    if (!outcome.allCleaned) {
                        allOk = false
                        failed += outcome.failedEntries
                    }
                }
                is FilesystemEntryInspection.Directory -> {
                    if (child.name !in activeRegistry) {
                        val outcome = fileOps.deleteTreeSafely(child, boundaryRoot = sessionsRootDir)
                        if (!outcome.allCleaned) {
                            allOk = false
                            failed += outcome.failedEntries
                        }
                    }
                }
                is FilesystemEntryInspection.RegularFile,
                is FilesystemEntryInspection.OtherNonRegularEntry -> {
                    // Non-directory entries never belong unreferenced at root.
                    val outcome = fileOps.deleteSingleFileSafely(child, boundaryRoot = sessionsRootDir)
                    if (!outcome.allCleaned) {
                        allOk = false
                        failed += outcome.failedEntries
                    }
                }
            }
        }
        return SafeDeleteOutcome(
            allCleaned = allOk && failed.isEmpty(),
            failedEntries = failed.distinct()
        )
    }

    private fun cleanupSessionLocked(sessionId: String, sessionDir: File): SafeDeleteOutcome {
        activeRegistry.remove(sessionId)
        return fileOps.deleteTreeSafely(sessionDir, boundaryRoot = sessionsRootDir)
    }

    private fun recordCleanupOutcomeLocked(outcome: SafeDeleteOutcome) {
        if (!outcome.allCleaned) {
            _cleanupNeedsRetry.value = true
            _cleanupStatus.value = SessionCleanupStatus(
                pendingRetry = true,
                failedEntryCount = outcome.failedEntries.size.coerceAtLeast(1),
                lastOperationFailed = true
            )
        }
    }

    private fun recordClearResultLocked(result: SessionClearResult) {
        _lastCleanupResult.value = result
        _cleanupNeedsRetry.value = !result.allCleaned
        _cleanupStatus.value = SessionCleanupStatus(
            pendingRetry = !result.allCleaned,
            failedEntryCount = result.failedPaths.size,
            lastOperationFailed = !result.allCleaned
        )
    }

    private suspend fun cancelCurrentInternalLocked(clearReadySession: Boolean): SafeDeleteOutcome {
        generationCounter.incrementAndGet()
        cancelAllInFlightCalls()
        currentJob?.cancel()
        currentJob = null
        inFlightKey = null
        val failed = mutableListOf<String>()
        var allCleaned = true
        pendingSessionDir?.let { dir ->
            val outcome = cleanupSessionLocked(dir.name, dir)
            if (!outcome.allCleaned) {
                allCleaned = false
                failed += outcome.failedEntries
            }
            pendingSessionDir = null
        }
        if (clearReadySession) {
            val existingReady = when (val s = _state.value) {
                is SessionPreparationState.Ready -> s.session
                is SessionPreparationState.Active -> s.session
                else -> null
            }
            existingReady?.let { session ->
                val outcome = cleanupSessionLocked(session.sessionId, session.sessionDir)
                if (!outcome.allCleaned) {
                    allCleaned = false
                    failed += outcome.failedEntries
                }
            }
        }
        val combined = SafeDeleteOutcome(
            allCleaned = allCleaned && failed.isEmpty(),
            failedEntries = failed.distinct()
        )
        recordCleanupOutcomeLocked(combined)
        return combined
    }

    private fun registerCall(generation: Long, call: Call) {
        activeCalls.computeIfAbsent(generation) { ConcurrentHashMap.newKeySet() }.add(call)
    }

    private fun unregisterCall(generation: Long, call: Call) {
        activeCalls[generation]?.remove(call)
    }

    private fun cancelAllInFlightCalls() {
        activeCalls.values.forEach { set ->
            set.forEach { call -> runCatching { call.cancel() } }
            set.clear()
        }
        activeCalls.clear()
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

            if (!CatalogValidation.isApprovedCdnUrl(story.manifestUrl, allowLocalHttpForTests)) {
                emitFailureIfCurrent(
                    generation,
                    story.id,
                    SessionPreparationError.InvalidManifestUrl(story.manifestUrl)
                )
                return
            }

            _state.value = SessionPreparationState.Validating(story.id, PreparationStep.FETCHING_MANIFEST)
            val manifestJson = fetchTextOverHttp(generation, story.manifestUrl)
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
            val knownTotalBytes = normalizedManifest.knownExpectedBytes
            val sizedAssetCount = normalizedManifest.sizedAssetCount
            val unsizedAssetCount = (assets.size - sizedAssetCount).coerceAtLeast(0)
            val conservativeUnsizedEstimate = unsizedAssetCount.toLong() * CONSERVATIVE_UNBOUNDED_ASSET_ESTIMATE_BYTES
            val requiredCheckBytes = (knownTotalBytes ?: 0L) + conservativeUnsizedEstimate + minStorageHeadroomBytes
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

            when (fileOps.inspectEntry(sessionsRootDir)) {
                FilesystemEntryInspection.Missing,
                is FilesystemEntryInspection.Directory -> Unit
                is FilesystemEntryInspection.SymbolicLink,
                is FilesystemEntryInspection.RegularFile,
                is FilesystemEntryInspection.OtherNonRegularEntry,
                is FilesystemEntryInspection.InspectionFailed -> {
                    emitFailureIfCurrent(
                        generation,
                        story.id,
                        SessionPreparationError.StorageFailure("Unable to verify safe session cache root.")
                    )
                    return
                }
            }

            val baseDirUrl = story.manifestUrl.substringBeforeLast('/')
            val sessionId = "${story.id}_v${story.version}_${UUID.randomUUID().toString().replace("-", "").take(8)}"
            sessionDir = File(sessionsRootDir, sessionId).apply { mkdirs() }
            if (fileOps.inspectEntry(sessionDir) !is FilesystemEntryInspection.Directory) {
                emitFailureIfCurrent(
                    generation,
                    story.id,
                    SessionPreparationError.StorageFailure("Unable to initialize safe session directory.")
                )
                return
            }
            pendingSessionDir = sessionDir
            activeRegistry.add(sessionId)
            if (generation == generationCounter.get()) {
                _state.value = SessionPreparationState.Created(story.id, sessionId)
            }

            val totalDownloaded = AtomicLong(0L)
            val completedCount = AtomicInteger(0)
            val verifiedRecords = ConcurrentHashMap<String, VerifiedAssetRecord>()
            val perAssetActualBytes = ConcurrentHashMap<String, Long>()
            val semaphore = Semaphore(maxConcurrentDownloads.coerceAtLeast(1))

            if (generation == generationCounter.get()) {
                _state.value = SessionPreparationState.Downloading(
                    storyId = story.id,
                    version = story.version,
                    bytesDownloaded = 0L,
                    knownExpectedBytes = knownTotalBytes,
                    sizedAssetCount = sizedAssetCount,
                    totalAssets = assets.size,
                    completedAssets = 0,
                    currentAssetPath = assets.firstOrNull()?.relativePath ?: "",
                    perAssetActualBytes = emptyMap()
                )
            }

            coroutineScope {
                assets.map { req ->
                    async {
                        semaphore.withPermit {
                            coroutineContext.ensureActive()
                            if (generation != generationCounter.get()) {
                                throw CancellationException("Stale preparation generation.")
                            }
                            if (!connectivityChecker.isOnlineNow()) {
                                throw SessionFailureException(SessionPreparationError.Offline)
                            }
                            val targetUrl = "$baseDirUrl/${req.relativePath}"
                            if (!CatalogValidation.isApprovedCdnUrl(targetUrl, allowLocalHttpForTests)) {
                                throw SessionFailureException(
                                    SessionPreparationError.InvalidManifestUrl(targetUrl)
                                )
                            }
                            val verifiedRecord = downloadAndVerifyAsset(
                                generation = generation,
                                sessionDir = sessionDir,
                                url = targetUrl,
                                requirement = req,
                                cumulativeStoryBytes = totalDownloaded,
                                onProgressDelta = { assetBytesRead, delta ->
                                    perAssetActualBytes[req.relativePath] = assetBytesRead
                                    val cumulative = totalDownloaded.get()
                                    if (generation == generationCounter.get()) {
                                        _state.value = SessionPreparationState.Downloading(
                                            storyId = story.id,
                                            version = story.version,
                                            bytesDownloaded = cumulative,
                                            knownExpectedBytes = knownTotalBytes,
                                            sizedAssetCount = sizedAssetCount,
                                            totalAssets = assets.size,
                                            completedAssets = completedCount.get(),
                                            currentAssetPath = req.relativePath,
                                            perAssetActualBytes = perAssetActualBytes.toMap()
                                        )
                                    }
                                }
                            )
                            verifiedRecords[req.relativePath] = verifiedRecord
                            perAssetActualBytes[req.relativePath] = verifiedRecord.actualSizeBytes
                            val done = completedCount.incrementAndGet()
                            if (generation == generationCounter.get()) {
                                _state.value = SessionPreparationState.Downloading(
                                    storyId = story.id,
                                    version = story.version,
                                    bytesDownloaded = totalDownloaded.get(),
                                    knownExpectedBytes = knownTotalBytes,
                                    sizedAssetCount = sizedAssetCount,
                                    totalAssets = assets.size,
                                    completedAssets = done,
                                    currentAssetPath = req.relativePath,
                                    perAssetActualBytes = perAssetActualBytes.toMap()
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
                verifiedRecords = verifiedRecords
            )

            // Multi-condition atomic readiness audit under requestMutex
            requestMutex.withLock {
                if (generation != generationCounter.get()) {
                    cleanupAbortedDir(sessionId, sessionDir)
                    return@withLock
                }
                if (!connectivityChecker.isOnlineNow()) {
                    cleanupAbortedDir(sessionId, sessionDir)
                    pendingSessionDir = null
                    inFlightKey = null
                    _state.value = SessionPreparationState.ConnectivityLost(story.id, sessionId)
                    refreshCacheStatsInternal()
                    return@withLock
                }

                val missingFiles = readySession.verifyRequiredFilesPresent(fileOps)
                if (missingFiles.isNotEmpty()) {
                    throw SessionFailureException(
                        SessionPreparationError.IntegrityVerificationFailed(
                            missingFiles.first(),
                            "Required verified files missing after promotion: ${missingFiles.joinToString()}"
                        )
                    )
                }

                if (readySession.ownerUid != ownerUid || readySession.sessionId !in activeRegistry) {
                    throw SessionFailureException(
                        SessionPreparationError.StorageFailure("Session ownership or active registry check failed.")
                    )
                }

                // Verify every manifest requirement has a matching verified record
                val auditFailures = mutableListOf<String>()
                normalizedManifest.requiredAssets.forEach { req ->
                    val rec = verifiedRecords[req.relativePath]
                    if (rec == null || !rec.formatVerified) {
                        auditFailures += "Missing verified record for ${req.relativePath}"
                    } else if (req.expectedSha256 != null && !rec.sha256Verified) {
                        auditFailures += "SHA-256 verification flag missing for ${req.relativePath}"
                    } else if (req.expectedSizeBytes != null && rec.actualSizeBytes != req.expectedSizeBytes) {
                        auditFailures += "Actual byte count mismatch for ${req.relativePath}"
                    }
                }
                if (auditFailures.isNotEmpty()) {
                    throw SessionFailureException(
                        SessionPreparationError.IntegrityVerificationFailed(
                            auditFailures.first(),
                            auditFailures.joinToString()
                        )
                    )
                }

                pendingSessionDir = null
                inFlightKey = null
                _state.value = SessionPreparationState.Ready(readySession)
                refreshCacheStatsInternal()
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                sessionDir?.let { cleanupAbortedDir(it.name, it) }
                if (pendingSessionDir == sessionDir) {
                    pendingSessionDir = null
                }
                if (generation == generationCounter.get()) {
                    inFlightKey = null
                }
                refreshCacheStats()
            }
            throw e
        } catch (e: SessionFailureException) {
            withContext(NonCancellable) {
                sessionDir?.let { cleanupAbortedDir(it.name, it) }
                if (pendingSessionDir == sessionDir) {
                    pendingSessionDir = null
                }
                if (generation == generationCounter.get()) {
                    inFlightKey = null
                }
                if (e.error == SessionPreparationError.Offline &&
                    _state.value !is SessionPreparationState.Validating
                ) {
                    if (generation == generationCounter.get()) {
                        _state.value = SessionPreparationState.ConnectivityLost(story.id, sessionDir?.name)
                    }
                } else {
                    emitFailureIfCurrent(generation, story.id, e.error)
                }
                refreshCacheStats()
            }
        } catch (e: Exception) {
            withContext(NonCancellable) {
                sessionDir?.let { cleanupAbortedDir(it.name, it) }
                if (pendingSessionDir == sessionDir) {
                    pendingSessionDir = null
                }
                if (generation == generationCounter.get()) {
                    inFlightKey = null
                    if (!connectivityChecker.isOnlineNow()) {
                        if (_state.value is SessionPreparationState.Validating) {
                            _state.value = SessionPreparationState.Error(story.id, SessionPreparationError.Offline)
                        } else {
                            _state.value = SessionPreparationState.ConnectivityLost(story.id, sessionDir?.name)
                        }
                    } else {
                        emitFailureIfCurrent(
                            generation,
                            story.id,
                            SessionPreparationError.NetworkFailure(e.message ?: "Download failed.")
                        )
                    }
                }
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
        verifiedRecords: Map<String, VerifiedAssetRecord>
    ): ReadyStorySession {
        val coverFile = manifest.coverAsset?.let { verifiedRecords[it.relativePath]?.file }
        val narrationFile = manifest.narrationAsset?.let { verifiedRecords[it.relativePath]?.file }
        val primaryMap = mutableMapOf<Int, File>()
        val secondaryMap = mutableMapOf<Int, File>()
        val audioClipMap = mutableMapOf<Int, File>()
        manifest.pages.forEach { p ->
            verifiedRecords[p.primaryImagePath]?.file?.let { primaryMap[p.pageNumber] = it }
            p.secondaryImagePath?.let { sec -> verifiedRecords[sec]?.file?.let { secondaryMap[p.pageNumber] = it } }
            p.audioClipPath?.let { clip -> verifiedRecords[clip]?.file?.let { audioClipMap[p.pageNumber] = it } }
        }
        val sfxMap = mutableMapOf<String, File>()
        manifest.requiredAssets.filter { it.role == AssetRole.SFX }.forEach { req ->
            verifiedRecords[req.relativePath]?.file?.let { sfxMap[req.relativePath] = it }
        }
        val totalBytes = verifiedRecords.values.distinctBy { it.file.absolutePath }.sumOf { it.actualSizeBytes }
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
            totalVerifiedBytes = totalBytes,
            verifiedAssets = verifiedRecords.toMap()
        )
    }

    private suspend fun <T> withTrackedResponse(
        generation: Long,
        request: Request,
        block: suspend (Response) -> T
    ): T {
        val call = safeHttpClient.newCall(request)
        registerCall(generation, call)
        val jobHandle = kotlin.coroutines.coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { call.cancel() }
            }
        }
        try {
            val response = suspendCancellableCoroutine<Response> { cont ->
                cont.invokeOnCancellation {
                    runCatching { call.cancel() }
                    unregisterCall(generation, call)
                }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        unregisterCall(generation, call)
                        if (cont.isActive) {
                            cont.resumeWithException(e)
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (cont.isActive) {
                            cont.resume(response) { _, _, _ -> response.closeQuietly() }
                        } else {
                            response.closeQuietly()
                            unregisterCall(generation, call)
                        }
                    }
                })
            }
            return response.use { resp ->
                validateResponseOriginAndRedirects(request.url.toString(), resp)
                block(resp)
            }
        } finally {
            jobHandle?.dispose()
            unregisterCall(generation, call)
        }
    }

    private fun validateResponseOriginAndRedirects(requestedUrl: String, response: Response) {
        if (response.isRedirect || response.code in 300..399) {
            val location = response.header("Location")?.trim().orEmpty()
            throw SessionFailureException(
                SessionPreparationError.InvalidManifestUrl(location.ifBlank { requestedUrl })
            )
        }
        val finalUrl = response.request.url.toString()
        if (!CatalogValidation.isApprovedCdnUrl(finalUrl, allowLocalHttpForTests)) {
            throw SessionFailureException(SessionPreparationError.InvalidManifestUrl(finalUrl))
        }
    }

    private suspend fun fetchTextOverHttp(generation: Long, url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Cache-Control", "no-store")
            .get()
            .build()

        return withTrackedResponse(generation, request) { response ->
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
            val contentLength = body.contentLength()
            if (contentLength > MAX_MANIFEST_BYTES.toLong()) {
                throw SessionFailureException(
                    SessionPreparationError.FileSizeLimitExceeded(
                        "manifest.json",
                        contentLength,
                        MAX_MANIFEST_BYTES.toLong()
                    )
                )
            }

            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var totalBytes = 0L
            body.byteStream().use { input ->
                while (true) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val n = input.read(buffer)
                    if (n == -1) break
                    if (totalBytes + n > MAX_MANIFEST_BYTES.toLong()) {
                        throw SessionFailureException(
                            SessionPreparationError.FileSizeLimitExceeded(
                                "manifest.json",
                                totalBytes + n,
                                MAX_MANIFEST_BYTES.toLong()
                            )
                        )
                    }
                    totalBytes += n
                    output.write(buffer, 0, n)
                }
            }
            output.toByteArray().toString(Charsets.UTF_8)
        }
    }

    private suspend fun downloadAndVerifyAsset(
        generation: Long,
        sessionDir: File,
        url: String,
        requirement: VerifiedAssetRequirement,
        cumulativeStoryBytes: AtomicLong,
        onProgressDelta: (assetBytesRead: Long, delta: Long) -> Unit
    ): VerifiedAssetRecord = coroutineScope {
        val finalFile = resolveCanonicalSessionChild(sessionDir, requirement.relativePath)
        finalFile.parentFile?.mkdirs()
        val partFile = File(finalFile.parentFile, "${finalFile.name}.part")
        val preCleanPart = fileOps.deleteSingleFileSafely(partFile, boundaryRoot = sessionDir)
        if (!preCleanPart.allCleaned) {
            throw SessionFailureException(
                SessionPreparationError.StorageFailure(
                    "Unable to safely clear stale part file for ${requirement.relativePath}."
                )
            )
        }

        val request = Request.Builder()
            .url(url)
            .header("Cache-Control", "no-store")
            .get()
            .build()

        withTrackedResponse(generation, request) { response ->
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
                            if (bytesReadTotal + n > maxPerAssetBytes) {
                                throw SessionFailureException(
                                    SessionPreparationError.FileSizeLimitExceeded(
                                        requirement.relativePath,
                                        bytesReadTotal + n,
                                        maxPerAssetBytes
                                    )
                                )
                            }
                            val newStoryTotal = cumulativeStoryBytes.addAndGet(n.toLong())
                            if (newStoryTotal > maxPerStoryBytes) {
                                throw SessionFailureException(
                                    SessionPreparationError.FileSizeLimitExceeded(
                                        requirement.relativePath,
                                        newStoryTotal,
                                        maxPerStoryBytes
                                    )
                                )
                            }
                            try {
                                fos.write(buffer, 0, n)
                            } catch (writeErr: IOException) {
                                if (isNoSpaceIoError(writeErr, sessionDir)) {
                                    throw SessionFailureException(
                                        SessionPreparationError.InsufficientStorage(
                                            bytesReadTotal + n,
                                            availableBytesProvider(sessionDir)
                                        )
                                    )
                                }
                                throw SessionFailureException(
                                    SessionPreparationError.StorageFailure(
                                        "Failed writing ${requirement.relativePath}: ${writeErr.message}"
                                    )
                                )
                            }
                            digest.update(buffer, 0, n)
                            bytesReadTotal += n
                            onProgressDelta(bytesReadTotal, n.toLong())
                        }
                        try {
                            fos.fd.sync()
                        } catch (syncErr: IOException) {
                            if (isNoSpaceIoError(syncErr, sessionDir)) {
                                throw SessionFailureException(
                                    SessionPreparationError.InsufficientStorage(
                                        bytesReadTotal,
                                        availableBytesProvider(sessionDir)
                                    )
                                )
                            }
                            throw SessionFailureException(
                                SessionPreparationError.StorageFailure(
                                    "Failed syncing ${requirement.relativePath}: ${syncErr.message}"
                                )
                            )
                        }
                    }
                }
            } catch (e: SessionFailureException) {
                partFile.delete()
                throw e
            } catch (e: CancellationException) {
                partFile.delete()
                throw e
            } catch (e: IOException) {
                partFile.delete()
                if (isNoSpaceIoError(e, sessionDir)) {
                    throw SessionFailureException(
                        SessionPreparationError.InsufficientStorage(
                            bytesReadTotal,
                            availableBytesProvider(sessionDir)
                        )
                    )
                }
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

            val actualPartSha256 = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            requirement.expectedSha256?.let { expectedHash ->
                if (!actualPartSha256.equals(expectedHash, ignoreCase = true)) {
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

            val usedNonAtomicFallback = promoteAtomically(partFile, finalFile, bytesReadTotal, sessionDir, requirement.relativePath)

            // Unconditional post-promotion NOFOLLOW regular-file & length check
            val postEntry = fileOps.inspectEntry(finalFile)
            if (postEntry !is FilesystemEntryInspection.RegularFile || postEntry.sizeBytes != bytesReadTotal) {
                fileOps.deleteSingleFileSafely(finalFile, boundaryRoot = sessionDir)
                throw SessionFailureException(
                    SessionPreparationError.IntegrityVerificationFailed(
                        requirement.relativePath,
                        "Post-promotion file length verification failed."
                    )
                )
            }
            if (usedNonAtomicFallback || requirement.expectedSha256 != null) {
                val (_, finalSha256) = computeStreamingSizeAndSha256Cancellable(finalFile)
                if (!finalSha256.equals(actualPartSha256, ignoreCase = true)) {
                    finalFile.delete()
                    throw SessionFailureException(
                        SessionPreparationError.IntegrityVerificationFailed(
                            requirement.relativePath,
                            "Post-promotion SHA-256 verification failed."
                        )
                    )
                }
                if (usedNonAtomicFallback) {
                    when (val postSniff = MediaFormatSniffer.verifyFileFormat(finalFile, requirement.relativePath, requirement.expectedMimeType)) {
                        is MediaFormatSniffer.SniffResult.Valid -> Unit
                        is MediaFormatSniffer.SniffResult.Invalid -> {
                            finalFile.delete()
                            throw SessionFailureException(
                                SessionPreparationError.InvalidMediaFormat(requirement.relativePath, postSniff.reason)
                            )
                        }
                    }
                }
            }

            VerifiedAssetRecord(
                relativePath = requirement.relativePath,
                file = finalFile,
                actualSizeBytes = bytesReadTotal,
                actualSha256 = actualPartSha256,
                expectedSha256 = requirement.expectedSha256,
                expectedSizeBytes = requirement.expectedSizeBytes,
                sha256Verified = requirement.expectedSha256 != null,
                formatVerified = true
            )
        }
    }

    private fun resolveCanonicalSessionChild(sessionDir: File, relativePath: String): File {
        val rootEntry = fileOps.inspectEntry(sessionsRootDir)
        val sessionEntry = fileOps.inspectEntry(sessionDir)
        if (rootEntry !is FilesystemEntryInspection.Directory ||
            sessionEntry !is FilesystemEntryInspection.Directory
        ) {
            throw SessionFailureException(
                SessionPreparationError.ManifestValidationFailed(
                    listOf("Unsafe or unverified session boundary.")
                )
            )
        }
        val rootPath = sessionDir.toPath().toAbsolutePath().normalize()
        val rawTargetPath = rootPath.resolve(relativePath).normalize()
        if (!rawTargetPath.startsWith(rootPath) || rawTargetPath == rootPath) {
            throw SessionFailureException(
                SessionPreparationError.ManifestValidationFailed(
                    listOf("Unsafe asset path traversal rejected: $relativePath")
                )
            )
        }
        // Reject any symlink or failed inspection on intermediate parent components or target itself.
        val rel = rootPath.relativize(rawTargetPath)
        var cursor = rootPath
        for (i in 0 until rel.nameCount) {
            cursor = cursor.resolve(rel.getName(i))
            when (fileOps.inspectEntry(cursor.toFile())) {
                is FilesystemEntryInspection.SymbolicLink -> {
                    throw SessionFailureException(
                        SessionPreparationError.ManifestValidationFailed(
                            listOf("Unsafe symlink asset path rejected: $relativePath")
                        )
                    )
                }
                is FilesystemEntryInspection.InspectionFailed -> {
                    throw SessionFailureException(
                        SessionPreparationError.ManifestValidationFailed(
                            listOf("Unverified asset path segment rejected: $relativePath")
                        )
                    )
                }
                FilesystemEntryInspection.Missing,
                is FilesystemEntryInspection.Directory,
                is FilesystemEntryInspection.RegularFile,
                is FilesystemEntryInspection.OtherNonRegularEntry -> Unit
            }
        }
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

    /**
     * Promotes [partFile] into [finalFile].
     * Returns `true` if `AtomicMoveNotSupportedException` triggered an explicit verified fallback.
     */
    private fun promoteAtomically(
        partFile: File,
        finalFile: File,
        expectedBytes: Long,
        sessionDir: File,
        relativePath: String
    ): Boolean {
        return try {
            Files.move(
                partFile.toPath(),
                finalFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
            false
        } catch (_: AtomicMoveNotSupportedException) {
            val partCheck = fileOps.inspectEntry(partFile)
            if (partCheck !is FilesystemEntryInspection.RegularFile || partCheck.sizeBytes != expectedBytes) {
                fileOps.deleteSingleFileSafely(partFile, boundaryRoot = sessionDir)
                throw SessionFailureException(
                    SessionPreparationError.IntegrityVerificationFailed(
                        relativePath,
                        "Staged part file invalid prior to fallback move."
                    )
                )
            }
            when (fileOps.inspectEntry(finalFile)) {
                FilesystemEntryInspection.Missing -> Unit
                is FilesystemEntryInspection.RegularFile,
                is FilesystemEntryInspection.SymbolicLink,
                is FilesystemEntryInspection.OtherNonRegularEntry -> {
                    val rm = fileOps.deleteSingleFileSafely(finalFile, boundaryRoot = sessionDir)
                    if (!rm.allCleaned) {
                        fileOps.deleteSingleFileSafely(partFile, boundaryRoot = sessionDir)
                        throw SessionFailureException(
                            SessionPreparationError.StorageFailure(
                                "Unable to clear conflicting target file for $relativePath."
                            )
                        )
                    }
                }
                is FilesystemEntryInspection.Directory,
                is FilesystemEntryInspection.InspectionFailed -> {
                    fileOps.deleteSingleFileSafely(partFile, boundaryRoot = sessionDir)
                    throw SessionFailureException(
                        SessionPreparationError.StorageFailure(
                            "Unable to safely replace target file for $relativePath."
                        )
                    )
                }
            }
            try {
                Files.move(
                    partFile.toPath(),
                    finalFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
                true
            } catch (fallbackErr: Exception) {
                partFile.delete()
                finalFile.delete()
                if (isNoSpaceIoError(fallbackErr, sessionDir)) {
                    throw SessionFailureException(
                        SessionPreparationError.InsufficientStorage(expectedBytes, availableBytesProvider(sessionDir))
                    )
                }
                throw SessionFailureException(
                    SessionPreparationError.StorageFailure(
                        "File promotion failed for $relativePath: ${fallbackErr.message}"
                    )
                )
            }
        } catch (moveErr: Exception) {
            partFile.delete()
            finalFile.delete()
            if (isNoSpaceIoError(moveErr, sessionDir)) {
                throw SessionFailureException(
                    SessionPreparationError.InsufficientStorage(expectedBytes, availableBytesProvider(sessionDir))
                )
            }
            throw SessionFailureException(
                SessionPreparationError.StorageFailure(
                    "Atomic promotion failed for $relativePath: ${moveErr.message}"
                )
            )
        }
    }

    private suspend fun computeStreamingSizeAndSha256Cancellable(file: File): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        var totalBytes = 0L
        FileInputStream(file).use { input ->
            while (true) {
                kotlin.coroutines.coroutineContext.ensureActive()
                val n = input.read(buffer)
                if (n == -1) break
                digest.update(buffer, 0, n)
                totalBytes += n
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return totalBytes to hex
    }

    private fun isNoSpaceIoError(error: Throwable, dir: File): Boolean {
        val msg = error.message?.lowercase().orEmpty()
        if (msg.contains("enospc") || msg.contains("no space left") || msg.contains("disk full")) {
            return true
        }
        return availableBytesProvider(dir) <= 0L
    }

    private fun cleanupAbortedDir(sessionId: String, dir: File): SafeDeleteOutcome {
        activeRegistry.remove(sessionId)
        val outcome = fileOps.deleteTreeSafely(dir, boundaryRoot = sessionsRootDir)
        recordCleanupOutcomeLocked(outcome)
        return outcome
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
            is SessionPreparationState.Active -> s.session.sessionId
            else -> null
        }
        var activeBytes = 0L
        var inactiveBytes = 0L
        var inactiveCount = 0
        var hasMeasurementError = false

        when (fileOps.inspectEntry(sessionsRootDir)) {
            FilesystemEntryInspection.Missing -> Unit
            is FilesystemEntryInspection.SymbolicLink,
            is FilesystemEntryInspection.RegularFile,
            is FilesystemEntryInspection.OtherNonRegularEntry,
            is FilesystemEntryInspection.InspectionFailed -> {
                hasMeasurementError = true
            }
            is FilesystemEntryInspection.Directory -> {
                when (val listing = fileOps.listDirectChildren(sessionsRootDir)) {
                    DirectoryListingResult.Missing,
                    DirectoryListingResult.Empty -> Unit
                    is DirectoryListingResult.NotADirectory,
                    is DirectoryListingResult.Failure -> {
                        hasMeasurementError = true
                    }
                    is DirectoryListingResult.Entries -> {
                        listing.children.forEach { child ->
                            when (val childEntry = fileOps.inspectEntry(child)) {
                                FilesystemEntryInspection.Missing -> Unit
                                is FilesystemEntryInspection.SymbolicLink -> {
                                    // Never follow or attribute symlink target bytes.
                                    inactiveCount += 1
                                }
                                is FilesystemEntryInspection.InspectionFailed -> {
                                    hasMeasurementError = true
                                    inactiveCount += 1
                                }
                                is FilesystemEntryInspection.Directory -> {
                                    val measuredBytes = when (val sizeRes = fileOps.computeDirectorySize(child)) {
                                        DirectorySizeResult.Missing -> 0L
                                        is DirectorySizeResult.Complete -> sizeRes.bytes
                                        is DirectorySizeResult.Incomplete -> {
                                            hasMeasurementError = true
                                            sizeRes.bytesRead
                                        }
                                    }
                                    if (child.name == activeId) {
                                        activeBytes += measuredBytes
                                    } else {
                                        inactiveBytes += measuredBytes
                                        inactiveCount += 1
                                    }
                                }
                                is FilesystemEntryInspection.RegularFile -> {
                                    inactiveBytes += childEntry.sizeBytes
                                }
                                is FilesystemEntryInspection.OtherNonRegularEntry -> {
                                    inactiveCount += 1
                                }
                            }
                        }
                    }
                }
            }
        }
        val stats = SessionCacheStats(
            activeSessionId = activeId,
            activeBytes = activeBytes,
            inactiveBytes = inactiveBytes,
            inactiveSessionCount = inactiveCount,
            hasMeasurementError = hasMeasurementError
        )
        _cacheStats.value = stats
        return stats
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
        private const val CONSERVATIVE_UNBOUNDED_ASSET_ESTIMATE_BYTES = 256L * 1024L
        private const val DEFAULT_CONCURRENCY = 2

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
