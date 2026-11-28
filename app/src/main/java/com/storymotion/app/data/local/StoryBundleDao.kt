package com.storymotion.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface StoryBundleDao {
    @Query("SELECT * FROM story_bundles WHERE status = 'READY' ORDER BY lastAccessedAtMs DESC")
    fun observeReadyBundles(): Flow<List<StoryBundleEntity>>

    @Query("SELECT * FROM story_bundles WHERE storyId = :storyId AND version = :version LIMIT 1")
    suspend fun getBundle(storyId: String, version: Int): StoryBundleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBundle(entity: StoryBundleEntity)

    @Query("DELETE FROM story_bundles WHERE storyId = :storyId AND version = :version")
    suspend fun deleteBundle(storyId: String, version: Int)

    @Query("DELETE FROM story_bundles")
    suspend fun clearAll()

    @Query("SELECT COALESCE(SUM(totalBytes), 0) FROM story_bundles WHERE status = 'READY'")
    fun observeTotalReadyBytes(): Flow<Long>
}
