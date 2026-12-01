package com.storymotion.app.model

import com.google.firebase.firestore.DocumentSnapshot

sealed interface CatalogRecord {
    val storyId: String

    data class ValidStory(val summary: StorySummary) : CatalogRecord {
        override val storyId: String get() = summary.id
    }

    data class InvalidRecord(
        override val storyId: String,
        val reason: String
    ) : CatalogRecord
}

object CatalogValidation {
    private val DOC_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")
    private val SUPPORTED_LANGUAGES = setOf("en", "ar")
    private const val MAX_HTTPS_URL_LENGTH = 500

    fun classify(snapshot: DocumentSnapshot): CatalogRecord {
        val docId = snapshot.id
        if (docId.isBlank() || docId.length > 128 || !DOC_ID_REGEX.matches(docId)) {
            return CatalogRecord.InvalidRecord(docId, "Invalid story document ID.")
        }

        val summary = try {
            snapshot.toObject(
                StorySummary::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            )?.copy(id = docId)
        } catch (e: Exception) {
            return CatalogRecord.InvalidRecord(
                docId,
                "Malformed Firestore catalog fields: ${e.message ?: "parse failure"}"
            )
        } ?: return CatalogRecord.InvalidRecord(docId, "Empty Firestore story document.")

        return classify(summary, snapshot.getBoolean("isPublished"))
    }

    fun classify(
        summary: StorySummary,
        rawIsPublished: Boolean? = summary.isPublished,
        allowLocalHttpForTests: Boolean = false
    ): CatalogRecord {
        val id = summary.id
        if (id.isBlank() || id.length > 128 || !DOC_ID_REGEX.matches(id)) {
            return CatalogRecord.InvalidRecord(id, "Invalid story ID.")
        }
        if (rawIsPublished != true || !summary.isPublished) {
            return CatalogRecord.InvalidRecord(id, "Story is not published.")
        }
        if (summary.title.isBlank() || summary.title.length > 120) {
            return CatalogRecord.InvalidRecord(id, "Invalid story title.")
        }
        if (summary.category.isBlank() || summary.category.length > 50) {
            return CatalogRecord.InvalidRecord(id, "Invalid story category.")
        }
        if (summary.language !in SUPPORTED_LANGUAGES) {
            return CatalogRecord.InvalidRecord(id, "Unsupported language '${summary.language}'.")
        }
        if (!isApprovedCdnUrl(summary.coverUrl, allowLocalHttpForTests)) {
            return CatalogRecord.InvalidRecord(
                id,
                "coverUrl must target approved StoryMotion CDN (raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/)."
            )
        }
        if (!isApprovedCdnUrl(summary.manifestUrl, allowLocalHttpForTests)) {
            return CatalogRecord.InvalidRecord(
                id,
                "manifestUrl must target approved StoryMotion CDN (raw.githubusercontent.com/Mina990/storymotion-cdn/main/stories/)."
            )
        }
        if (summary.version < 1L) {
            return CatalogRecord.InvalidRecord(id, "Story version must be >= 1.")
        }
        if (summary.pageCount < 1L) {
            return CatalogRecord.InvalidRecord(id, "Story pageCount must be >= 1.")
        }
        if (summary.durationMs < 1L) {
            return CatalogRecord.InvalidRecord(id, "Story durationMs must be >= 1.")
        }
        if (summary.ratingCount < 0L || summary.ratingSum < 0L ||
            !summary.averageRating.isFinite() || summary.averageRating < 0.0 || summary.averageRating > 10.0
        ) {
            return CatalogRecord.InvalidRecord(id, "Invalid rating aggregate metadata.")
        }
        return CatalogRecord.ValidStory(summary)
    }

    const val APPROVED_CDN_HOST = "raw.githubusercontent.com"
    const val APPROVED_CDN_OWNER = "Mina990"
    const val APPROVED_CDN_REPO = "storymotion-cdn"
    const val APPROVED_CDN_BRANCH = "main"
    const val APPROVED_CDN_STORIES_DIR = "stories"
    const val APPROVED_CDN_PATH_PREFIX = "/$APPROVED_CDN_OWNER/$APPROVED_CDN_REPO/$APPROVED_CDN_BRANCH/$APPROVED_CDN_STORIES_DIR/"
    private val SAFE_URL_SEGMENT_REGEX = Regex("^[a-zA-Z0-9._-]+$")

    fun isValidHttpsUrl(url: String, allowLocalHttpForTests: Boolean = false): Boolean =
        isApprovedCdnUrl(url, allowLocalHttpForTests)

    fun isApprovedCdnUrl(url: String, allowLocalHttpForTests: Boolean = false): Boolean {
        val trimmed = url.trim()
        if (trimmed.length < 8 || trimmed.length > MAX_HTTPS_URL_LENGTH) return false
        if (trimmed.contains("..") ||
            trimmed.contains("\\") ||
            trimmed.contains('%') ||
            trimmed.any { it.isWhitespace() || it.isISOControl() }
        ) {
            return false
        }
        val uri = try {
            java.net.URI(trimmed)
        } catch (_: Exception) {
            return false
        }
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return false
        val scheme = uri.scheme?.lowercase(java.util.Locale.US) ?: return false
        val host = uri.host?.lowercase(java.util.Locale.US) ?: return false
        val path = uri.rawPath ?: return false
        if (!path.startsWith("/") || path.endsWith("/") || path.contains("..") || path.contains("//") || path.contains('%')) {
            return false
        }
        val segments = path.removePrefix("/").split("/")
        if (segments.isEmpty() || segments.any { it.isEmpty() || it == "." || it == ".." || !SAFE_URL_SEGMENT_REGEX.matches(it) }) {
            return false
        }

        if (allowLocalHttpForTests && scheme == "http" && (host == "127.0.0.1" || host == "localhost")) {
            return true
        }
        if (scheme != "https") return false
        if (host != APPROVED_CDN_HOST) return false
        if (uri.port != -1 && uri.port != 443) return false
        if (!path.startsWith(APPROVED_CDN_PATH_PREFIX)) return false
        return segments.size >= 6 &&
            segments[0] == APPROVED_CDN_OWNER &&
            segments[1] == APPROVED_CDN_REPO &&
            segments[2] == APPROVED_CDN_BRANCH &&
            segments[3] == APPROVED_CDN_STORIES_DIR
    }
}
