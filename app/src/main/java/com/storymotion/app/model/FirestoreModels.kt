package com.storymotion.app.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.PropertyName
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

@Keep
@IgnoreExtraProperties
data class AppConfig(
    @DocumentId val id: String = "",
    val maintenanceMode: Boolean = false,
    val maintenanceMessage: String = "",
    val minimumSupportedVersionCode: Long = 1L,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class StorySummary(
    @DocumentId val id: String = "",
    val title: String = "",
    val author: String? = null,
    val category: String = "",
    val language: String = "en",
    val coverUrl: String = "",
    val manifestUrl: String = "",
    val version: Long = 1L,
    val pageCount: Long = 1L,
    val durationMs: Long = 0L,
    @get:PropertyName("isPublished")
    @PropertyName("isPublished")
    val isPublished: Boolean = true,
    val ratingSum: Long = 0L,
    val ratingCount: Long = 0L,
    val averageRating: Double = 0.0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val displayedStars: Float
        get() = if (ratingCount <= 0L) 0f else (averageRating / 2.0).toFloat().coerceIn(0f, 5f)
}

@Keep
@IgnoreExtraProperties
data class UserPreferences(
    val autoTurn: Boolean = false,
    val narrationVolume: Double = 1.0,
    val sfxEnabled: Boolean = true,
    val textScale: Double = 1.0
) {
    fun toMap(): Map<String, Any> = mapOf(
        "autoTurn" to autoTurn,
        "narrationVolume" to narrationVolume.coerceIn(0.0, 1.0),
        "sfxEnabled" to sfxEnabled,
        "textScale" to textScale.coerceIn(0.8, 2.0)
    )
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val uid: String = "",
    val displayName: String = "",
    val email: String = "",
    val photoUrl: String? = null,
    val preferences: UserPreferences = UserPreferences(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class FavoriteRecord(
    @DocumentId val storyId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class ReadingProgress(
    @DocumentId val storyId: String = "",
    val currentPage: Long = 1L,
    val positionMs: Long = 0L,
    val durationMs: Long = 1L,
    val completed: Boolean = false,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class UserRating(
    @DocumentId val storyId: String = "",
    val rating: Long = 0L,
    @ServerTimestamp val updatedAt: Timestamp? = null
)
