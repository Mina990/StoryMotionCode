package com.storymotion.app.data.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class LocalBundleRepository(
    context: Context,
    private val dao: StoryBundleDao
) {
    private val bundlesRootDir = File(context.applicationContext.filesDir, "story_bundles")

    fun observeReadyBundles(): Flow<List<StoryBundleEntity>> = dao.observeReadyBundles()

    fun observeTotalReadyBytes(): Flow<Long> = dao.observeTotalReadyBytes()

    fun versionDirectory(storyId: String, version: Int): File {
        val formattedVersion = "v${version.toString().padStart(3, '0')}"
        return File(File(bundlesRootDir, storyId), formattedVersion)
    }

    fun tempVersionDirectory(storyId: String, version: Int): File {
        val formattedVersion = "v${version.toString().padStart(3, '0')}"
        return File(bundlesRootDir, ".tmp_${storyId}_$formattedVersion")
    }

    suspend fun isBundleReady(storyId: String, version: Int): Boolean = withContext(Dispatchers.IO) {
        val record = dao.getBundle(storyId, version) ?: return@withContext false
        if (record.status != "READY") return@withContext false
        val manifestFile = File(record.localDirPath, "manifest.json")
        manifestFile.exists() && manifestFile.isFile
    }

    suspend fun clearAllDownloadedBundles() = withContext(Dispatchers.IO) {
        dao.clearAll()
        if (bundlesRootDir.exists()) {
            bundlesRootDir.deleteRecursively()
        }
    }
}
