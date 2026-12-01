package com.storymotion.app.data.remote

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import com.storymotion.app.R
import com.storymotion.app.model.FavoriteRecord
import com.storymotion.app.model.ReadingProgress
import com.storymotion.app.model.UserPreferences
import com.storymotion.app.model.UserProfile
import com.storymotion.app.model.UserRating
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ConcurrentHashMap

interface UserDataSource {
    fun observeUserProfile(userId: String): Flow<UserProfile?>
    fun observeFavorites(userId: String): Flow<List<FavoriteRecord>>
    fun observeProgress(userId: String): Flow<List<ReadingProgress>>
    suspend fun fetchProgressSnapshot(userId: String): List<ReadingProgress> =
        observeProgress(userId).first()
    suspend fun fetchStoryProgress(userId: String, storyId: String): ReadingProgress? =
        observeProgress(userId).first().firstOrNull { it.storyId == storyId }
    suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit>
}

open class UserDataRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) : UserDataSource {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val profileInitMutex = Mutex()
    private val cacheLock = Any()
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sharedProfileResults = mutableMapOf<String, SharedFlow<Result<UserProfile?>>>()
    private val sharedFavoriteResults = mutableMapOf<String, SharedFlow<Result<List<FavoriteRecord>>>>()
    private val cachedProgressByUid = mutableMapOf<String, MutableMap<String, ReadingProgress>>()
    private val progressFetchMutexByUid = ConcurrentHashMap<String, Mutex>()

    fun close() {
        repoScope.cancel()
        synchronized(cacheLock) {
            sharedProfileResults.clear()
            sharedFavoriteResults.clear()
            cachedProgressByUid.clear()
        }
        progressFetchMutexByUid.clear()
    }

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in before accessing user data.")
    }

    suspend fun ensureUserProfileInitialized(user: FirebaseUser): Result<Unit> {
        val uid = user.uid
        val docPath = "users/$uid"
        return profileInitMutex.withLock {
            try {
                val currentUid = requireUserId()
                check(currentUid == uid) { "Authenticated user mismatch." }
                val userRef = db.collection("users").document(uid)

                val existingSnap = try {
                    userRef.get().await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    handleFirestoreError(e, OperationType.GET, docPath)
                    return@withLock Result.failure(e)
                }

                if (existingSnap.exists()) {
                    return@withLock Result.success(Unit)
                }

                val safeDisplayName = user.displayName?.trim().orEmpty()
                    .ifBlank { "StoryMotion Reader" }
                    .take(100)
                val safeEmail = user.email?.trim().orEmpty()
                    .ifBlank { "${uid}@storymotion.app" }
                    .take(254)
                val safePhotoUrl = user.photoUrl?.toString()?.trim()?.take(500)
                    ?.takeIf { it.isNotEmpty() }

                val payload = mapOf(
                    "displayName" to safeDisplayName,
                    "email" to safeEmail,
                    "photoUrl" to safePhotoUrl,
                    "preferences" to UserPreferences().toMap(),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }

                db.runTransaction { transaction ->
                    val serverSnap = transaction.get(userRef)
                    if (!serverSnap.exists()) {
                        transaction.set(userRef, payload)
                    }
                }.await()

                Result.success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.CREATE, docPath)
                Result.failure(e)
            }
        }
    }

    override fun observeUserProfile(userId: String): Flow<UserProfile?> =
        getOrCreateSharedProfileFlow(userId).map { it.getOrThrow() }

    private fun getOrCreateSharedProfileFlow(userId: String): SharedFlow<Result<UserProfile?>> =
        synchronized(cacheLock) {
            sharedProfileResults.getOrPut(userId) {
                val path = "users/$userId"
                db.collection("users").document(userId)
                    .snapshots()
                    .map { snapshot ->
                        Result.success(
                            snapshot.toObject(
                                UserProfile::class.java,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                            )
                        )
                    }
                    .catch { error ->
                        unwrapAndLog(error, OperationType.GET, path, userId)
                        emit(Result.failure(error))
                    }
                    .shareIn(
                        scope = repoScope,
                        started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L, replayExpirationMillis = 0L),
                        replay = 1
                    )
            }
        }

    override fun observeFavorites(userId: String): Flow<List<FavoriteRecord>> =
        getOrCreateSharedFavoritesFlow(userId).map { it.getOrThrow() }

    private fun getOrCreateSharedFavoritesFlow(userId: String): SharedFlow<Result<List<FavoriteRecord>>> =
        synchronized(cacheLock) {
            sharedFavoriteResults.getOrPut(userId) {
                val path = "users/$userId/favorites"
                db.collection("users").document(userId).collection("favorites")
                    .limit(MAX_USER_SUBCOLLECTION_DOCS)
                    .snapshots()
                    .map { snapshot ->
                        Result.success(
                            snapshot.toObjects(
                                FavoriteRecord::class.java,
                                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                            )
                        )
                    }
                    .catch { error ->
                        unwrapAndLog(error, OperationType.LIST, path, userId)
                        emit(Result.failure(error))
                    }
                    .shareIn(
                        scope = repoScope,
                        started = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000L, replayExpirationMillis = 0L),
                        replay = 1
                    )
            }
        }

    /**
     * One-time bounded session snapshot read for Phase 4/5 read-only Library progress indicators.
     * Avoids keeping an active real-time progress listener open while Phase 6 reading writes are deferred.
     */
    override suspend fun fetchProgressSnapshot(userId: String): List<ReadingProgress> {
        synchronized(cacheLock) {
            cachedProgressByUid[userId]?.let { return it.values.toList() }
        }
        val mutex = progressFetchMutexByUid.computeIfAbsent(userId) { Mutex() }
        return mutex.withLock {
            synchronized(cacheLock) {
                cachedProgressByUid[userId]?.let { return@withLock it.values.toList() }
            }
            val path = "users/$userId/progress"
            try {
                requireUserId()
                val snapshot = db.collection("users").document(userId)
                    .collection("progress")
                    .limit(MAX_USER_SUBCOLLECTION_DOCS)
                    .get()
                    .await()
                val list = snapshot.toObjects(
                    ReadingProgress::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                synchronized(cacheLock) {
                    val map = linkedMapOf<String, ReadingProgress>()
                    list.forEach { map[it.storyId] = it }
                    cachedProgressByUid[userId] = map
                }
                list
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.LIST, path)
                emptyList()
            }
        }
    }

    /**
     * Single-story progress lookup: serves from session memory cache when available (0 Firestore reads),
     * or executes a direct single-document get (max 1 read) rather than listing the whole progress collection.
     */
    override suspend fun fetchStoryProgress(userId: String, storyId: String): ReadingProgress? {
        synchronized(cacheLock) {
            cachedProgressByUid[userId]?.let { return it[storyId] }
        }
        val path = "users/$userId/progress/$storyId"
        return try {
            requireUserId()
            require(storyId.isNotBlank()) { "storyId must not be blank" }
            val snap = db.collection("users").document(userId)
                .collection("progress").document(storyId)
                .get()
                .await()
            val progress = if (snap.exists()) {
                snap.toObject(
                    ReadingProgress::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            } else {
                null
            }
            if (progress != null) {
                synchronized(cacheLock) {
                    val map = cachedProgressByUid[userId]
                    if (map != null) {
                        map[storyId] = progress
                    }
                }
            }
            progress
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            null
        }
    }

    // Reserved for Phase 6 live reader progress tracking.
    override fun observeProgress(userId: String): Flow<List<ReadingProgress>> = flow {
        val path = "users/$userId/progress"
        emitAll(
            db.collection("users").document(userId).collection("progress")
                .limit(MAX_USER_SUBCOLLECTION_DOCS)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ReadingProgress::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    fun observeRatings(userId: String): Flow<List<UserRating>> = flow {
        val path = "users/$userId/ratings"
        emitAll(
            db.collection("users").document(userId).collection("ratings")
                .limit(MAX_USER_SUBCOLLECTION_DOCS)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        UserRating::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    unwrapAndLog(error, OperationType.LIST, path, userId)
                    throw error
                }
        )
    }

    override suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid ?: "unauthenticated"
        val docPath = "users/$uid/favorites/$storyId"
        return try {
            val activeUid = requireUserId()
            require(storyId.isNotBlank()) { "storyId must not be blank" }
            val ref = db.collection("users").document(activeUid)
                .collection("favorites").document(storyId)
            if (makeFavorite) {
                ref.set(mapOf("createdAt" to FieldValue.serverTimestamp())).await()
            } else {
                ref.delete().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveProgress(
        storyId: String,
        currentPage: Long,
        positionMs: Long,
        durationMs: Long,
        completed: Boolean
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: "unauthenticated"
        val docPath = "users/$uid/progress/$storyId"
        return try {
            val activeUid = requireUserId()
            require(storyId.isNotBlank()) { "storyId must not be blank" }
            val safeDuration = durationMs.coerceAtLeast(1L)
            val safePosition = positionMs.coerceIn(0L, safeDuration)
            val safePage = currentPage.coerceAtLeast(1L)
            val payload = mapOf(
                "currentPage" to safePage,
                "positionMs" to safePosition,
                "durationMs" to safeDuration,
                "completed" to completed,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("users").document(activeUid)
                .collection("progress").document(storyId)
                .set(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun submitRatingTransaction(storyId: String, newRating: Int): Result<Unit> {
        val uid = auth.currentUser?.uid ?: "unauthenticated"
        val docPath = "users/$uid/ratings/$storyId"
        return try {
            val activeUid = requireUserId()
            require(storyId.isNotBlank()) { "storyId must not be blank" }
            require(newRating in 1..10) { "Rating must be between 1 and 10" }

            val storyRef = db.collection("stories").document(storyId)
            val ratingRef = db.collection("users").document(activeUid)
                .collection("ratings").document(storyId)

            db.runTransaction { transaction ->
                val storySnap = transaction.get(storyRef)
                if (!storySnap.exists()) {
                    throw IllegalStateException("Story $storyId does not exist.")
                }
                val existingRatingSnap = transaction.get(ratingRef)
                val oldRating = (existingRatingSnap.getLong("rating") ?: 0L)
                val oldCount = (storySnap.getLong("ratingCount") ?: 0L)
                val oldSum = (storySnap.getLong("ratingSum") ?: 0L)

                val newCount = if (existingRatingSnap.exists()) oldCount else oldCount + 1L
                val newSum = oldSum + newRating.toLong() - oldRating
                val newAvg = if (newCount <= 0L) 0.0 else newSum.toDouble() / newCount.toDouble()

                if (existingRatingSnap.exists()) {
                    transaction.update(
                        ratingRef,
                        mapOf(
                            "rating" to newRating.toLong(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                } else {
                    transaction.set(
                        ratingRef,
                        mapOf(
                            "rating" to newRating.toLong(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }

                transaction.update(
                    storyRef,
                    mapOf(
                        "ratingCount" to newCount,
                        "ratingSum" to newSum,
                        "averageRating" to newAvg
                    )
                )
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteRatingTransaction(storyId: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: "unauthenticated"
        val docPath = "users/$uid/ratings/$storyId"
        return try {
            val activeUid = requireUserId()
            require(storyId.isNotBlank()) { "storyId must not be blank" }

            val storyRef = db.collection("stories").document(storyId)
            val ratingRef = db.collection("users").document(activeUid)
                .collection("ratings").document(storyId)

            db.runTransaction { transaction ->
                val existingRatingSnap = transaction.get(ratingRef)
                if (!existingRatingSnap.exists()) {
                    return@runTransaction
                }
                val oldRating = existingRatingSnap.getLong("rating") ?: 0L
                val storySnap = transaction.get(storyRef)
                if (storySnap.exists()) {
                    val oldCount = storySnap.getLong("ratingCount") ?: 0L
                    val oldSum = storySnap.getLong("ratingSum") ?: 0L
                    val newCount = (oldCount - 1L).coerceAtLeast(0L)
                    val newSum = if (newCount == 0L) 0L else (oldSum - oldRating).coerceAtLeast(0L)
                    val newAvg = if (newCount <= 0L) 0.0 else newSum.toDouble() / newCount.toDouble()

                    transaction.update(
                        storyRef,
                        mapOf(
                            "ratingCount" to newCount,
                            "ratingSum" to newSum,
                            "averageRating" to newAvg
                        )
                    )
                }
                transaction.delete(ratingRef)
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    private fun unwrapAndLog(
        error: Throwable,
        operationType: OperationType,
        path: String,
        expectedUid: String
    ) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val exceptionToLog = firestoreError ?: (error as? Exception)
        if (exceptionToLog != null && auth.currentUser?.uid == expectedUid) {
            handleFirestoreError(exceptionToLog, operationType, path)
        }
    }

    companion object {
        private const val MAX_USER_SUBCOLLECTION_DOCS = 200L
    }
}
