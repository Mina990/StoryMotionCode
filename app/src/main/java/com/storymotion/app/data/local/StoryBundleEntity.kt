package com.storymotion.app.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "story_bundles")
data class StoryBundleEntity(
    @PrimaryKey val bundleKey: String, // "{storyId}_v{version}"
    val storyId: String,
    val version: Int,
    val localDirPath: String,
    val totalBytes: Long,
    val manifestSha256: String,
    val status: String, // "READY", "DOWNLOADING", "CORRUPT"
    val lastAccessedAtMs: Long,
    val isPinned: Boolean = false
)
