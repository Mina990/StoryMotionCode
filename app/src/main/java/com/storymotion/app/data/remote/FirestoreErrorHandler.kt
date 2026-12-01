package com.storymotion.app.data.remote

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

private val EMAIL_PII_REGEX = Regex("[a-zA-Z0-9._%+\\-]+@[a-zA-Z0-9.\\-]+\\.[a-zA-Z]{2,}")
private val USERS_PATH_UID_REGEX = Regex("(^|/)users/[^/]+")

fun sanitizeDiagnosticsPath(path: String?, uidToScrub: String? = null): String? {
    if (path.isNullOrBlank()) return path
    var sanitized = USERS_PATH_UID_REGEX.replace(path) { match ->
        "${match.groupValues[1]}users/<uid>"
    }
    if (!uidToScrub.isNullOrBlank()) {
        sanitized = sanitized.replace(uidToScrub, "<uid>")
    }
    return EMAIL_PII_REGEX.replace(sanitized, "<redacted-email>")
}

fun sanitizeDiagnosticsMessage(message: String, uidToScrub: String? = null): String {
    var sanitized = EMAIL_PII_REGEX.replace(message, "<redacted-email>")
    if (!uidToScrub.isNullOrBlank()) {
        sanitized = sanitized.replace(uidToScrub, "<uid>")
    }
    return sanitized
}

internal fun buildFirestoreErrorDiagnosticsJson(
    exception: Throwable,
    operationType: OperationType,
    path: String?,
    isSignedIn: Boolean,
    emailVerified: Boolean?,
    hasTenant: Boolean,
    providerIds: List<String>,
    uidToScrub: String? = null
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val errorCode = (rootError as? FirebaseFirestoreException)?.code?.name
    val providerInfoList = providerIds.map { pid ->
        JSONObject().apply {
            put("providerId", pid)
        }
    }

    val authInfoJson = JSONObject().apply {
        put("isSignedIn", isSignedIn)
        put("emailVerified", emailVerified)
        put("hasTenant", hasTenant)
        put("providerInfo", JSONArray(providerInfoList))
    }

    val errorInfoJson = JSONObject().apply {
        if (errorCode != null) {
            put("errorCode", errorCode)
        }
        put(
            "error",
            sanitizeDiagnosticsMessage(rootError.message ?: rootError::class.java.simpleName, uidToScrub)
        )
        put("operationType", operationType.value)
        put("path", sanitizeDiagnosticsPath(path, uidToScrub))
        put("authInfo", authInfoJson)
    }

    return errorInfoJson.toString()
}

fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?
): String {
    val currentUser = runCatching { Firebase.auth.currentUser }.getOrNull()
    val providerIds = currentUser?.providerData?.mapNotNull { it.providerId }.orEmpty()

    val jsonString = buildFirestoreErrorDiagnosticsJson(
        exception = exception,
        operationType = operationType,
        path = path,
        isSignedIn = currentUser != null,
        emailVerified = currentUser?.isEmailVerified,
        hasTenant = !currentUser?.tenantId.isNullOrBlank(),
        providerIds = providerIds,
        uidToScrub = currentUser?.uid
    )
    runCatching { Log.e("FirestoreError", "Firestore Error: $jsonString") }
    return jsonString
}
