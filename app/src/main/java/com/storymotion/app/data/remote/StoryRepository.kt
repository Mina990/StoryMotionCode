package com.storymotion.app.data.remote

import android.content.Context
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import com.storymotion.app.R
import com.storymotion.app.model.AppConfig
import com.storymotion.app.model.CatalogRecord
import com.storymotion.app.model.CatalogValidation
import com.storymotion.app.model.StorySummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

data class CatalogPage(
    val records: List<CatalogRecord>,
    val cursor: Any? = null,
    val hasMoreServerPages: Boolean = false
)

interface StoryCatalogSource {
    suspend fun fetchPublishedCatalogPage(
        pageSize: Int,
        startAfterCursor: Any? = null
    ): Result<CatalogPage>

    fun observePublishedStory(storyId: String): Flow<CatalogRecord?>
}

open class StoryRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) : StoryCatalogSource {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in before accessing stories.")
    }

    /**
     * Fetches one page of published stories using Firestore's built-in automatic single-field
     * index on (isPublished, __name__) so zero custom composite indexes are required.
     *
     * Note for future server-sorted pagination: server-side paging by createdAt DESC or
     * averageRating DESC would require deploying composite indexes (deferred, not active here).
     */
    override suspend fun fetchPublishedCatalogPage(
        pageSize: Int,
        startAfterCursor: Any?
    ): Result<CatalogPage> {
        val path = "stories"
        return try {
            requireUserId()
            require(pageSize > 0) { "pageSize must be positive" }
            var query = db.collection(path)
                .whereEqualTo("isPublished", true)
                .orderBy(FieldPath.documentId())
                .limit(pageSize.toLong())
            if (startAfterCursor is DocumentSnapshot) {
                query = query.startAfter(startAfterCursor)
            }
            val snapshot = query.get().await()
            val docs = snapshot.documents
            val records = docs.map { doc -> CatalogValidation.classify(doc) }
            Result.success(
                CatalogPage(
                    records = records,
                    cursor = docs.lastOrNull(),
                    hasMoreServerPages = docs.size >= pageSize
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, path)
            Result.failure(e)
        }
    }

    override fun observePublishedStory(storyId: String): Flow<CatalogRecord?> = flow {
        val uid = requireUserId()
        require(storyId.isNotBlank()) { "storyId must not be blank" }
        val path = "stories/$storyId"
        emitAll(
            db.collection("stories")
                .document(storyId)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null else CatalogValidation.classify(snapshot)
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    open fun observePublishedCatalog(): Flow<List<CatalogRecord>> = flow {
        val uid = requireUserId()
        val path = "stories"
        emitAll(
            db.collection(path)
                .whereEqualTo("isPublished", true)
                .snapshots()
                .map { snapshot ->
                    snapshot.documents.map { doc -> CatalogValidation.classify(doc) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observePublishedStories(): Flow<List<StorySummary>> =
        observePublishedCatalog().map { records ->
            records.filterIsInstance<CatalogRecord.ValidStory>().map { it.summary }
        }

    open suspend fun getPublishedStory(storyId: String): Result<CatalogRecord?> {
        val path = "stories/$storyId"
        return try {
            requireUserId()
            require(storyId.isNotBlank()) { "storyId must not be blank" }
            val snapshot = db.collection("stories").document(storyId).get().await()
            if (!snapshot.exists()) {
                Result.success(null)
            } else {
                Result.success(CatalogValidation.classify(snapshot))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    open suspend fun getAppConfig(): Result<AppConfig?> {
        val path = "app_config/global"
        return try {
            requireUserId()
            val snapshot = db.collection("app_config").document("global").get().await()
            val config = snapshot.toObject(
                AppConfig::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )
            Result.success(config)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }
}
