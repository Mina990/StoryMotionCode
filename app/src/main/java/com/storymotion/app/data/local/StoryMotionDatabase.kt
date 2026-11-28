package com.storymotion.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [StoryBundleEntity::class],
    version = 1,
    exportSchema = false
)
abstract class StoryMotionDatabase : RoomDatabase() {
    abstract fun storyBundleDao(): StoryBundleDao

    companion object {
        @Volatile
        private var INSTANCE: StoryMotionDatabase? = null

        fun getInstance(context: Context): StoryMotionDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    StoryMotionDatabase::class.java,
                    "storymotion_bundles.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
