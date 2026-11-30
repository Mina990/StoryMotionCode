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
}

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
    val totalVerifiedBytes: Long
) {
    fun verifyRequiredFilesPresent(): List<String> {
        val missing = mutableListOf<String>()
        coverFile?.let { if (!it.exists() || !it.isFile || it.length() <= 0L) missing += it.name }
        narrationFile?.let { if (!it.exists() || !it.isFile || it.length() <= 0L) missing += it.name }
        manifest.pages.forEach { page ->
            val primary = pagePrimaryFiles[page.pageNumber]
            if (primary == null || !primary.exists() || !primary.isFile || primary.length() <= 0L) {
                missing += page.primaryImagePath
            }
            if (page.secondaryImagePath != null) {
                val sec = pageSecondaryFiles[page.pageNumber]
                if (sec == null || !sec.exists() || !sec.isFile || sec.length() <= 0L) {
                    missing += page.secondaryImagePath
                }
            }
            if (page.audioClipPath != null) {
                val clip = pageAudioFiles[page.pageNumber]
                if (clip == null || !clip.exists() || !clip.isFile || clip.length() <= 0L) {
                    missing += page.audioClipPath
                }
            }
        }
        manifest.sfxEvents.filter { it.file.isNotBlank() }.forEach { evt ->
            val sfxFile = sfxFiles[evt.file]
            if (sfxFile == null || !sfxFile.exists() || !sfxFile.isFile || sfxFile.length() <= 0L) {
                missing += evt.file
            }
        }
        return missing.distinct()
    }
}

sealed interface SessionPreparationState {
    data object Idle : SessionPreparationState

    data class Validating(
        val storyId: String,
        val step: PreparationStep
    ) : SessionPreparationState

    data class Downloading(
        val storyId: String,
        val version: Long,
        val bytesDownloaded: Long,
        val totalExpectedBytes: Long?,
        val completedAssets: Int,
        val totalAssets: Int,
        val currentAssetPath: String
    ) : SessionPreparationState

    data class Verifying(
        val storyId: String,
        val version: Long
    ) : SessionPreparationState

    data class Ready(
        val session: ReadyStorySession
    ) : SessionPreparationState

    data class PausedOffline(
        val session: ReadyStorySession
    ) : SessionPreparationState

    data class Cancelled(
        val storyId: String
    ) : SessionPreparationState

    data class Error(
        val storyId: String,
        val error: SessionPreparationError
    ) : SessionPreparationState
}

enum class PreparationStep {
    CHECKING_CONNECTIVITY,
    VALIDATING_CATALOG,
    FETCHING_MANIFEST,
    CHECKING_STORAGE
}

data class SessionCacheStats(
    val activeSessionId: String? = null,
    val activeBytes: Long = 0L,
    val inactiveBytes: Long = 0L,
    val inactiveSessionCount: Int = 0
) {
    val totalBytes: Long get() = activeBytes + inactiveBytes
}
