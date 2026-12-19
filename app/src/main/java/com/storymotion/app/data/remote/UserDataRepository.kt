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

data class ProgressSnapshotResult(
    val itemsByStoryId: Map<String, ReadingProgress>,
    val isComplete: Boolean,
    val fromCache: Boolean = false
)

sealed interface StoryProgressResult {
    data class Found(val progress: ReadingProgress) : StoryProgressResult
    data object NotFound : StoryProgressResult
    data class LoadError(val message: String, val cause: Throwable? = null) : StoryProgressResult
}

data class UserDataCacheMetrics(
    val progressSnapshotFetches: Int = 0,
    val progressSnapshotCacheHits: Int = 0,
    val storyProgressCacheHits: Int = 0,
    val storyProgressCacheCompleteMisses: Int = 0,
    val storyProgressSingleDocFallbacks: Int = 0
)

interface UserDataSource {
    fun observeUserProfile(userId: String): Flow<UserProfile?>
    fun observeFavorites(userId: String): Flow<List<FavoriteRecord>>
    fun observeStoryFavorite(userId: String, storyId: String): Flow<Boolean> =
        observeFavorites(userId).map { list -> list.any { it.storyId == storyId } }
    fun observeProgress(userId: String): Flow<List<ReadingProgress>>
    suspend fun fetchProgressSnapshot(userId: String): List<ReadingProgress> =
        observeProgress(userId).first()
    suspend fun fetchProgressSnapshotResult(
        userId: String,
        forceRefresh: Boolean = false
    ): Result<ProgressSnapshotResult> =
        runCatching {
            val list = fetchProgressSnapshot(userId)
            ProgressSnapshotResult(
                itemsByStoryId = list.associateBy(ReadingProgress::storyId),
                isComplete = list.size < UserDataRepository.MAX_USER_SUBCOLLECTION_DOCS_INT,
                fromCache = false
            )
        }
    suspend fun fetchStoryProgress(userId: String, storyId: String): ReadingProgress? =
        observeProgress(userId).first().firstOrNull { it.storyId == storyId }
    suspend fun fetchStoryProgressResult(
        userId: String,
        storyId: String,
        forceRefresh: Boolean = false
    ): StoryProgressResult =
        try {
            val found = fetchStoryProgress(userId, storyId)
            if (found != null) StoryProgressResult.Found(found) else StoryProgressResult.NotFound
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            StoryProgressResult.LoadError(e.message ?: "Could not load reading progress.", e)
        }
    fun invalidateProgressCache(userId: String? = null) {}
    fun cacheMetricsSnapshot(): UserDataCacheMetrics = UserDataCacheMetrics()
    suspend fun toggleFavorite(storyId: String, makeFavorite: Boolean): Result<Unit>
}

internal sealed interface CachedStoryLookup {
    data class Hit(val progress: ReadingProgress) : CachedStoryLookup
    data object CompleteMiss : CachedStoryLookup
    data object RequiresRemoteLookup : CachedStoryLookup
}

internal class BoundedProgressSessionCache(
    private val maxSubcollectionDocs: Int = UserDataRepository.MAX_USER_SUBCOLLECTION_DOCS_INT
) {
    private data class CachedEntry(
        val itemsByStoryId: MutableMap<String, ReadingProgress>,
        val isComplete: Boolean
    )

    private val lock = Any()
    private val byUid = mutableMapOf<String, CachedEntry>()
    private var metrics = UserDataCacheMetrics()

    fun getSnapshotIfPresent(userId: String): ProgressSnapshotResult? = synchronized(lock) {
        val entry = byUid[userId] ?: return null
        metrics = metrics.copy(progressSnapshotCacheHits = metrics.progressSnapshotCacheHits + 1)
        ProgressSnapshotResult(
            itemsByStoryId = entry.itemsByStoryId.toMap(),
            isComplete = entry.isComplete,
            fromCache = true
        )
    }

    fun putSnapshot(
        userId: String,
        items: List<ReadingProgress>,
        rawDocumentCount: Int
    ): ProgressSnapshotResult = synchronized(lock) {
        val isComplete = rawDocumentCount < maxSubcollectionDocs
        val map = linkedMapOf<String, ReadingProgress>()
        items.forEach { map[it.storyId] = it }
        byUid[userId] = CachedEntry(itemsByStoryId = map, isComplete = isComplete)
        metrics = metrics.copy(progressSnapshotFetches = metrics.progressSnapshotFetches + 1)
        ProgressSnapshotResult(
            itemsByStoryId = map.toMap(),
            isComplete = isComplete,
            fromCache = false
        )
    }

    fun lookupStory(userId: String, storyId: String): CachedStoryLookup = synchronized(lock) {
        val entry = byUid[userId] ?: return CachedStoryLookup.RequiresRemoteLookup
        val hit = entry.itemsByStoryId[storyId]
        if (hit != null) {
            metrics = metrics.copy(storyProgressCacheHits = metrics.storyProgressCacheHits + 1)
            return CachedStoryLookup.Hit(hit)
        }
        return if (entry.isComplete) {
            metrics = metrics.copy(
                storyProgressCacheCompleteMisses = metrics.storyProgressCacheCompleteMisses + 1
            )
            CachedStoryLookup.CompleteMiss
        } else {
            CachedStoryLookup.RequiresRemoteLookup
        }
    }

    fun recordRemoteFallbackAttempt() {
        synchronized(lock) {
            metrics = metrics.copy(
                storyProgressSingleDocFallbacks = metrics.storyProgressSingleDocFallbacks + 1
            )
        }
    }

    fun upsertIfUserCached(userId: String, progress: ReadingProgress) {
        synchronized(lock) {
            byUid[userId]?.itemsByStoryId?.set(progress.storyId, progress)
        }
    }

    fun evictStoryIfUserCached(userId: String, storyId: String) {
        synchronized(lock) {
            byUid[userId]?.itemsByStoryId?.remove(storyId)
        }
    }

    fun invalidate(userId: String? = null) {
        synchronized(lock) {
            if (userId == null) {
                byUid.clear()
            } else {
                byUid.remove(userId)
            }
        }
    }

    fun metricsSnapshot(): UserDataCacheMetrics = synchronized(lock) { metrics }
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
    private val progressCache = BoundedProgressSessionCache(MAX_USER_SUBCOLLECTION_DOCS_INT)
    private val progressFetchMutexByUid = ConcurrentHashMap<String, Mutex>()

    fun close() {
        repoScope.cancel()
        synchronized(cacheLock) {
            sharedProfileResults.clear()
            sharedFavoriteResults.clear()
        }
        progressCache.invalidate(null)
        progressFetchMutexByUid.clear()
    }

    override fun invalidateProgressCache(userId: String?) {
        progressCache.invalidate(userId)
    }

    override fun cacheMetricsSnapshot(): UserDataCacheMetrics = progressCache.metricsSnapshot()

    private fun requireUserId(expectedUserId: String? = null): String {
        val current = auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in before accessing user data.")
        if (expectedUserId != null && current != expectedUserId) {
            invalidateProgressCache(expectedUserId)
            throw IllegalStateException("Authenticated user mismatch.")
        }
        return current
    }

    suspend fun ensureUserProfileInitialized(user: FirebaseUser): Result<Unit> {
        val uid = user.uid
        val docPath = "users/$uid"
        return profileInitMutex.withLock {
            try {
                requireUserId(uid)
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
                        synchronized(cacheLock) { sharedProfileResults.remove(userId) }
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

    override fun observeStoryFavorite(userId: String, storyId: String): Flow<Boolean> = flow {
        requireUserId(userId)
        require(storyId.isNotBlank()) { "storyId must not be blank" }
        val path = "users/$userId/favorites/$storyId"
        emitAll(
            db.collection("users").document(userId)
                .collection("favorites").document(storyId)
                .snapshots()
                .map { it.exists() }
                .catch { error ->
                    unwrapAndLog(error, OperationType.GET, path, userId)
                    throw error
                }
        )
    }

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
                        synchronized(cacheLock) { sharedFavoriteResults.remove(userId) }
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
     * Avoids keeping an active real-time progress listener open while Phase 6 reading writes are deferred,
     * and propagates read errors cleanly instead of impersonating an empty progress collection.
     */
    override suspend fun fetchProgressSnapshotResult(
        userId: String,
        forceRefresh: Boolean
    ): Result<ProgressSnapshotResult> {
        try {
            requireUserId(userId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(e)
        }

        if (!forceRefresh) {
            progressCache.getSnapshotIfPresent(userId)?.let { return Result.success(it) }
        }

        val mutex = progressFetchMutexByUid.computeIfAbsent(userId) { Mutex() }
        return mutex.withLock {
            if (!forceRefresh) {
                progressCache.getSnapshotIfPresent(userId)?.let { return@withLock Result.success(it) }
            }
            val path = "users/$userId/progress"
            try {
                requireUserId(userId)
                val snapshot = db.collection("users").document(userId)
                    .collection("progress")
                    .limit(MAX_USER_SUBCOLLECTION_DOCS)
                    .get()
                    .await()
                val list = snapshot.toObjects(
                    ReadingProgress::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
                val result = progressCache.putSnapshot(
                    userId = userId,
                    items = list,
                    rawDocumentCount = snapshot.documents.size
                )
                Result.success(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleFirestoreError(e, OperationType.LIST, path)
                Result.failure(e)
            }
        }
    }

    override suspend fun fetchProgressSnapshot(userId: String): List<ReadingProgress> {
        return fetchProgressSnapshotResult(userId).getOrThrow().itemsByStoryId.values.toList()
    }

    /**
     * Single-story progress lookup: serves from session memory cache when found or when the cached
     * snapshot is complete (< 200 docs) unless [forceRefresh] is set; otherwise executes a direct
     * single-document get (max 1 read) and distinguishes [StoryProgressResult.NotFound] from
     * [StoryProgressResult.LoadError].
     */
    override suspend fun fetchStoryProgressResult(
        userId: String,
        storyId: String,
        forceRefresh: Boolean
    ): StoryProgressResult {
        try {
            requireUserId(userId)
            require(storyId.isNotBlank()) { "storyId must not be blank" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return StoryProgressResult.LoadError(e.message ?: "Invalid progress request.", e)
        }

        if (!forceRefresh) {
            when (val lookup = progressCache.lookupStory(userId, storyId)) {
                is CachedStoryLookup.Hit -> return StoryProgressResult.Found(lookup.progress)
                CachedStoryLookup.CompleteMiss -> return StoryProgressResult.NotFound
                CachedStoryLookup.RequiresRemoteLookup -> Unit
            }
        }

        val path = "users/$userId/progress/$storyId"
        return try {
            requireUserId(userId)
            progressCache.recordRemoteFallbackAttempt()
            val snap = db.collection("users").document(userId)
                .collection("progress").document(storyId)
                .get()
                .await()
            if (!snap.exists()) {
                progressCache.evictStoryIfUserCached(userId, storyId)
                StoryProgressResult.NotFound
            } else {
                val progress = snap.toObject(
                    ReadingProgress::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                ) ?: return StoryProgressResult.LoadError("Malformed progress record.")
                progressCache.upsertIfUserCached(userId, progress)
                StoryProgressResult.Found(progress)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            StoryProgressResult.LoadError(e.message ?: "Could not load reading progress.", e)
        }
    }

    override suspend fun fetchStoryProgress(userId: String, storyId: String): ReadingProgress? {
        return when (val result = fetchStoryProgressResult(userId, storyId)) {
            is StoryProgressResult.Found -> result.progress
            StoryProgressResult.NotFound -> null
            is StoryProgressResult.LoadError -> throw (result.cause ?: IllegalStateException(result.message))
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
        completed: Boolean,
        storyPageCount: Long? = null
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: "unauthenticated"
        val docPath = "users/$uid/progress/$storyId"
        return try {
            val activeUid = requireUserId()
            validateProgressInputs(
                storyId = storyId,
                currentPage = currentPage,
                positionMs = positionMs,
                durationMs = durationMs,
                completed = completed,
                storyPageCount = storyPageCount
            )
            val payload = mapOf(
                "currentPage" to currentPage,
                "positionMs" to positionMs,
                "durationMs" to durationMs,
                "completed" to completed,
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection("users").document(activeUid)
                .collection("progress").document(storyId)
                .set(payload)
                .await()
            progressCache.upsertIfUserCached(
                activeUid,
                ReadingProgress(
                    storyId = storyId,
                    currentPage = currentPage,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    completed = completed
                )
            )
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
        const val MAX_USER_SUBCOLLECTION_DOCS = 200L
        const val MAX_USER_SUBCOLLECTION_DOCS_INT = 200

        internal fun validateProgressInputs(
            storyId: String,
            currentPage: Long,
            positionMs: Long,
            durationMs: Long,
            completed: Boolean,
            storyPageCount: Long? = null
        ) {
            require(storyId.isNotBlank()) { "storyId must not be blank" }
            require(durationMs >= 1L) { "durationMs must be >= 1" }
            require(currentPage >= 1L) { "currentPage must be >= 1" }
            if (storyPageCount != null) {
                require(storyPageCount >= 1L) { "storyPageCount must be >= 1" }
                require(currentPage <= storyPageCount) { "currentPage must not exceed storyPageCount" }
            }
            require(positionMs in 0L..durationMs) { "positionMs must be within 0..durationMs" }
            if (completed && storyPageCount != null) {
                require(currentPage == storyPageCount || positionMs == durationMs) {
                    "completed progress must reach storyPageCount or durationMs"
                }
            }
        }
    }
}
