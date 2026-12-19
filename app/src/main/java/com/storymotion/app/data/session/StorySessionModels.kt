package com.storymotion.app.data.session

import com.storymotion.app.model.IntegrityCoverage
import com.storymotion.app.model.NormalizedStoryManifest
import com.storymotion.app.model.StorySummary
import java.io.File

sealed interface SessionPreparationError {
    data object Offline : SessionPreparationError
    data object Unauthenticated : SessionPreparationError
    data class StoryNotPublishedOrInvalid(val reason: String) : SessionPreparationError
    data class InvalidManifestUrl(val url: String) : SessionPreparationError
    data class UnsupportedSchema(val schemaVersion: Int, val reason: String) : SessionPreparationError
    data class ManifestValidationFailed(val details: List<String>) : SessionPreparationError
    data class InsufficientStorage(val requiredBytes: Long, val availableBytes: Long) : SessionPreparationError
    data class NetworkFailure(val message: String, val httpCode: Int? = null) : SessionPreparationError
    data class IntegrityVerificationFailed(val assetPath: String, val reason: String) : SessionPreparationError
    data class InvalidMediaFormat(val assetPath: String, val reason: String) : SessionPreparationError
    data class FileSizeLimitExceeded(val assetPath: String, val sizeBytes: Long, val limitBytes: Long) : SessionPreparationError
    data class CacheEvicted(val missingPaths: List<String>) : SessionPreparationError
    data class StorageFailure(val reason: String) : SessionPreparationError
}

data class VerifiedAssetRecord(
    val relativePath: String,
    val file: File,
    val actualSizeBytes: Long,
    val actualSha256: String,
    val expectedSha256: String?,
    val expectedSizeBytes: Long?,
    val sha256Verified: Boolean,
    val formatVerified: Boolean
)

data class ReadyStorySession(
    val sessionId: String,
    val ownerUid: String,
    val storySummary: StorySummary,
    val manifest: NormalizedStoryManifest,
    val sessionDir: File,
    val coverFile: File?,
    val narrationFile: File?,
    val pagePrimaryFiles: Map<Int, File>,
    val pageSecondaryFiles: Map<Int, File>,
    val pageAudioFiles: Map<Int, File>,
    val sfxFiles: Map<String, File>,
    val integrityCoverage: IntegrityCoverage,
    val totalVerifiedBytes: Long,
    val verifiedAssets: Map<String, VerifiedAssetRecord> = emptyMap()
) {
    fun findLeftoverPartFiles(fileOps: SessionFileOperations = DEFAULT_FILE_OPS): PartScanResult =
        fileOps.findLeftoverPartFilesNoFollow(sessionDir)

    fun verifyRequiredFilesPresent(fileOps: SessionFileOperations = DEFAULT_FILE_OPS): List<String> {
        val missing = mutableListOf<String>()
        if (!fileOps.isDirectoryNoFollow(sessionDir)) {
            return listOf("session_dir_missing")
        }
        when (val scan = findLeftoverPartFiles(fileOps)) {
            PartScanResult.Clean -> Unit
            is PartScanResult.Found -> {
                missing += scan.partFiles.map { "leftover_part:$it" }
            }
            is PartScanResult.Failed -> {
                missing += "part_scan_failed:${scan.reason}"
                missing += scan.partialFound.map { "leftover_part:$it" }
            }
        }
        coverFile?.let {
            if (!fileOps.verifyRegularFileNoFollow(it, sessionDir)) missing += it.name
        }
        narrationFile?.let {
            if (!fileOps.verifyRegularFileNoFollow(it, sessionDir)) missing += it.name
        }
        manifest.pages.forEach { page ->
            val primary = pagePrimaryFiles[page.pageNumber]
            if (primary == null || !fileOps.verifyRegularFileNoFollow(primary, sessionDir)) {
                missing += page.primaryImagePath
            }
            if (page.secondaryImagePath != null) {
                val sec = pageSecondaryFiles[page.pageNumber]
                if (sec == null || !fileOps.verifyRegularFileNoFollow(sec, sessionDir)) {
                    missing += page.secondaryImagePath
                }
            }
            if (page.audioClipPath != null) {
                val clip = pageAudioFiles[page.pageNumber]
                if (clip == null || !fileOps.verifyRegularFileNoFollow(clip, sessionDir)) {
                    missing += page.audioClipPath
                }
            }
        }
        manifest.sfxEvents.filter { it.file.isNotBlank() }.forEach { evt ->
            val sfxFile = sfxFiles[evt.file]
            if (sfxFile == null || !fileOps.verifyRegularFileNoFollow(sfxFile, sessionDir)) {
                missing += evt.file
            }
        }
        return missing.distinct()
    }

    private companion object {
        val DEFAULT_FILE_OPS: SessionFileOperations = NioSessionFileOperations()
    }
}

sealed interface SessionPreparationState {
    data object Idle : SessionPreparationState

    data class Created(
        val storyId: String,
        val sessionId: String
    ) : SessionPreparationState

    data class Validating(
        val storyId: String,
        val step: PreparationStep
    ) : SessionPreparationState

    data class Downloading(
        val storyId: String,
        val version: Long,
        val bytesDownloaded: Long,
        val knownExpectedBytes: Long?,
        val sizedAssetCount: Int,
        val totalAssets: Int,
        val completedAssets: Int,
        val currentAssetPath: String,
        val perAssetActualBytes: Map<String, Long> = emptyMap()
    ) : SessionPreparationState {
        val hasCompleteExpectedSize: Boolean
            get() = totalAssets > 0 && sizedAssetCount == totalAssets && knownExpectedBytes != null

        val totalExpectedBytes: Long?
            get() = if (hasCompleteExpectedSize) knownExpectedBytes else null
    }

    data class Verifying(
        val storyId: String,
        val version: Long
    ) : SessionPreparationState

    data class Ready(
        val session: ReadyStorySession
    ) : SessionPreparationState

    data class Active(
        val session: ReadyStorySession
    ) : SessionPreparationState

    data class Closing(
        val sessionId: String,
        val storyId: String
    ) : SessionPreparationState

    data class Closed(
        val sessionId: String,
        val storyId: String,
        val allCleaned: Boolean = true
    ) : SessionPreparationState

    data class Cancelled(
        val storyId: String
    ) : SessionPreparationState

    data class ConnectivityLost(
        val storyId: String,
        val sessionId: String? = null
    ) : SessionPreparationState

    data class Error(
        val storyId: String,
        val error: SessionPreparationError
    ) : SessionPreparationState

    fun sessionForIdOrNull(sessionId: String): ReadyStorySession? = when (this) {
        is Ready -> session.takeIf { it.sessionId == sessionId }
        is Active -> session.takeIf { it.sessionId == sessionId }
        else -> null
    }
}

enum class PreparationStep {
    CHECKING_CONNECTIVITY,
    VALIDATING_CATALOG,
    FETCHING_MANIFEST,
    CHECKING_STORAGE
}

sealed interface SessionVerificationState {
    data object Checking : SessionVerificationState
    data class Verified(val sessionId: String) : SessionVerificationState
    data class Invalid(val sessionId: String, val missingFiles: List<String>) : SessionVerificationState
}

data class SessionCleanupStatus(
    val pendingRetry: Boolean = false,
    val failedEntryCount: Int = 0,
    val lastOperationFailed: Boolean = false
)

data class SessionCacheStats(
    val activeSessionId: String? = null,
    val activeBytes: Long = 0L,
    val inactiveBytes: Long = 0L,
    val inactiveSessionCount: Int = 0,
    val hasMeasurementError: Boolean = false
) {
    val totalBytes: Long get() = activeBytes + inactiveBytes
}

data class SessionClearResult(
    val stats: SessionCacheStats,
    val allCleaned: Boolean,
    val failedPaths: List<String> = emptyList(),
    val legacyDatabaseCleaned: Boolean = true,
    val pendingRetry: Boolean = !allCleaned
)
