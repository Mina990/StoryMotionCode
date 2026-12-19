package com.storymotion.app.data.session

import java.io.File
import java.io.IOException
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

data class SafeDeleteOutcome(
    val allCleaned: Boolean,
    val failedEntries: List<String> = emptyList(),
    val securityBlocked: Boolean = false
)

/**
 * Authoritative typed NOFOLLOW filesystem entry inspection outcome.
 *
 * Eliminates ambiguous Boolean checks (`Files.exists` / `Files.isSymbolicLink`), which
 * silently swallow `IOException`, `AccessDeniedException`, and `SecurityException` as `false`.
 * Only a genuine [NoSuchFileException] maps to [Missing].
 */
sealed interface FilesystemEntryInspection {
    data object Missing : FilesystemEntryInspection
    data class RegularFile(val sizeBytes: Long, val fileKey: Any?) : FilesystemEntryInspection
    data class Directory(val fileKey: Any?) : FilesystemEntryInspection
    data class SymbolicLink(val fileKey: Any?) : FilesystemEntryInspection
    data class OtherNonRegularEntry(val fileKey: Any?) : FilesystemEntryInspection
    data class InspectionFailed(val reason: String) : FilesystemEntryInspection
}

sealed interface RegularFileVerificationResult {
    data object Valid : RegularFileVerificationResult
    data object Missing : RegularFileVerificationResult
    data class Rejected(val reason: String) : RegularFileVerificationResult
    data class InspectionFailed(val reason: String) : RegularFileVerificationResult
}

enum class SymlinkInspectionResult {
    NOT_SYMLINK,
    SYMBOLIC_LINK,
    MISSING,
    INSPECTION_FAILED
}

sealed interface DirectoryListingResult {
    data object Missing : DirectoryListingResult
    data object Empty : DirectoryListingResult
    data class Entries(val children: List<File>) : DirectoryListingResult
    data class NotADirectory(val isSymbolicLink: Boolean) : DirectoryListingResult
    data class Failure(val reason: String, val redactedEntry: String) : DirectoryListingResult
}

sealed interface DirectorySizeResult {
    data object Missing : DirectorySizeResult
    data class Complete(val bytes: Long) : DirectorySizeResult
    data class Incomplete(
        val bytesRead: Long,
        val failedEntries: List<String>
    ) : DirectorySizeResult
}

sealed interface PartScanResult {
    data object Clean : PartScanResult
    data class Found(val partFiles: List<String>) : PartScanResult
    data class Failed(
        val reason: String,
        val partialFound: List<String> = emptyList(),
        val failedEntries: List<String> = emptyList()
    ) : PartScanResult
}

interface SessionFileOperations {
    fun inspectEntry(file: File): FilesystemEntryInspection
    fun computeDirectorySize(dir: File): DirectorySizeResult
    fun deleteTreeSafely(target: File, boundaryRoot: File? = null): SafeDeleteOutcome
    fun deleteSingleFileSafely(file: File, boundaryRoot: File? = null): SafeDeleteOutcome
    fun listDirectChildren(dir: File): DirectoryListingResult
    fun isDirectoryNoFollow(file: File): Boolean =
        inspectEntry(file) is FilesystemEntryInspection.Directory
    fun inspectSymbolicLink(file: File): SymlinkInspectionResult = when (inspectEntry(file)) {
        FilesystemEntryInspection.Missing -> SymlinkInspectionResult.MISSING
        is FilesystemEntryInspection.SymbolicLink -> SymlinkInspectionResult.SYMBOLIC_LINK
        is FilesystemEntryInspection.InspectionFailed -> SymlinkInspectionResult.INSPECTION_FAILED
        is FilesystemEntryInspection.RegularFile,
        is FilesystemEntryInspection.Directory,
        is FilesystemEntryInspection.OtherNonRegularEntry -> SymlinkInspectionResult.NOT_SYMLINK
    }
    fun isSymbolicLink(file: File): Boolean =
        inspectEntry(file) is FilesystemEntryInspection.SymbolicLink
    fun verifyRegularFileEntry(file: File, expectedBoundaryRoot: File? = null): RegularFileVerificationResult
    fun verifyRegularFileNoFollow(file: File, expectedBoundaryRoot: File? = null): Boolean =
        verifyRegularFileEntry(file, expectedBoundaryRoot) is RegularFileVerificationResult.Valid
    fun findLeftoverPartFilesNoFollow(sessionDir: File): PartScanResult
}

/**
 * Android API 26-compatible NOFOLLOW filesystem operations using typed attribute inspection.
 *
 * Residual platform limitation: `java.nio.file` on Android API 26 does not expose
 * POSIX `openat(O_NOFOLLOW)` directory-descriptor handles to Kotlin, so a narrow
 * TOCTOU race window remains between attribute inspection and opening or unlinking a path.
 * Mitigations:
 * - Authoritative `readAttributes(..., LinkOption.NOFOLLOW_LINKS)` for every decision.
 * - Zero reliance on ambiguous Boolean `Files.exists()` or `Files.isSymbolicLink()`.
 * - Strict canonical boundary and ancestor-segment validation before mutations.
 * - Explicit post-deletion verification requiring [FilesystemEntryInspection.Missing].
 * - Fail-closed error propagation on any indeterminate or failed inspection/enumeration.
 */
open class NioSessionFileOperations : SessionFileOperations {

    private sealed interface AncestorCheckResult {
        data object Clear : AncestorCheckResult
        data object HasSymlink : AncestorCheckResult
        data class Failed(val reason: String) : AncestorCheckResult
    }

    /**
     * Authoritative NOFOLLOW attribute inspection hook.
     * Subclasses/tests override this single typed entry point so injected failures
     * can never be misrepresented as a Boolean `false`.
     */
    protected open fun inspectEntryPath(path: Path): FilesystemEntryInspection = try {
        val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        when {
            attrs.isSymbolicLink -> FilesystemEntryInspection.SymbolicLink(attrs.fileKey())
            attrs.isDirectory -> FilesystemEntryInspection.Directory(attrs.fileKey())
            attrs.isRegularFile -> FilesystemEntryInspection.RegularFile(
                sizeBytes = attrs.size().coerceAtLeast(0L),
                fileKey = attrs.fileKey()
            )
            else -> FilesystemEntryInspection.OtherNonRegularEntry(attrs.fileKey())
        }
    } catch (_: NoSuchFileException) {
        FilesystemEntryInspection.Missing
    } catch (_: IOException) {
        FilesystemEntryInspection.InspectionFailed("io_error")
    } catch (_: SecurityException) {
        FilesystemEntryInspection.InspectionFailed("security_denied")
    } catch (_: RuntimeException) {
        FilesystemEntryInspection.InspectionFailed("runtime_inspection_error")
    }

    protected open fun openDirectoryStream(path: Path): DirectoryStream<Path> =
        Files.newDirectoryStream(path)

    protected open fun deletePathIfExists(path: Path): Boolean =
        Files.deleteIfExists(path)

    protected open fun resolveRealPath(path: Path): Path =
        path.toRealPath()

    override fun inspectEntry(file: File): FilesystemEntryInspection =
        inspectEntryPath(file.toPath())

    override fun inspectSymbolicLink(file: File): SymlinkInspectionResult =
        when (inspectEntryPath(file.toPath())) {
            FilesystemEntryInspection.Missing -> SymlinkInspectionResult.MISSING
            is FilesystemEntryInspection.SymbolicLink -> SymlinkInspectionResult.SYMBOLIC_LINK
            is FilesystemEntryInspection.InspectionFailed -> SymlinkInspectionResult.INSPECTION_FAILED
            is FilesystemEntryInspection.RegularFile,
            is FilesystemEntryInspection.Directory,
            is FilesystemEntryInspection.OtherNonRegularEntry -> SymlinkInspectionResult.NOT_SYMLINK
        }

    override fun isDirectoryNoFollow(file: File): Boolean =
        inspectEntryPath(file.toPath()) is FilesystemEntryInspection.Directory

    override fun verifyRegularFileEntry(
        file: File,
        expectedBoundaryRoot: File?
    ): RegularFileVerificationResult {
        val filePath = file.toPath()
        return when (val entry = inspectEntryPath(filePath)) {
            FilesystemEntryInspection.Missing -> RegularFileVerificationResult.Missing
            is FilesystemEntryInspection.InspectionFailed ->
                RegularFileVerificationResult.InspectionFailed("target_inspection_failed:${entry.reason}")
            is FilesystemEntryInspection.SymbolicLink ->
                RegularFileVerificationResult.Rejected("target_is_symlink")
            is FilesystemEntryInspection.Directory ->
                RegularFileVerificationResult.Rejected("target_is_directory")
            is FilesystemEntryInspection.OtherNonRegularEntry ->
                RegularFileVerificationResult.Rejected("target_is_non_regular")
            is FilesystemEntryInspection.RegularFile -> {
                if (entry.sizeBytes <= 0L) {
                    return RegularFileVerificationResult.Rejected("target_is_empty")
                }
                if (expectedBoundaryRoot != null) {
                    val rootPath = expectedBoundaryRoot.toPath()
                    when (val rootEntry = inspectEntryPath(rootPath)) {
                        FilesystemEntryInspection.Missing ->
                            return RegularFileVerificationResult.Missing
                        is FilesystemEntryInspection.InspectionFailed ->
                            return RegularFileVerificationResult.InspectionFailed("root_inspection_failed:${rootEntry.reason}")
                        is FilesystemEntryInspection.SymbolicLink ->
                            return RegularFileVerificationResult.Rejected("root_is_symlink")
                        is FilesystemEntryInspection.RegularFile,
                        is FilesystemEntryInspection.OtherNonRegularEntry ->
                            return RegularFileVerificationResult.Rejected("root_not_directory")
                        is FilesystemEntryInspection.Directory -> Unit
                    }

                    val rootAbs = rootPath.toAbsolutePath().normalize()
                    val targetAbs = filePath.toAbsolutePath().normalize()
                    if (!targetAbs.startsWith(rootAbs) || targetAbs == rootAbs) {
                        return RegularFileVerificationResult.Rejected("outside_boundary")
                    }
                    when (val ancestors = inspectAncestorSegments(rootAbs, targetAbs, includeTarget = true)) {
                        AncestorCheckResult.Clear -> Unit
                        AncestorCheckResult.HasSymlink ->
                            return RegularFileVerificationResult.Rejected("symlink_segment")
                        is AncestorCheckResult.Failed ->
                            return RegularFileVerificationResult.InspectionFailed(ancestors.reason)
                    }
                    val rootReal = try {
                        resolveRealPath(rootAbs)
                    } catch (_: Exception) {
                        return RegularFileVerificationResult.InspectionFailed("root_canonical_failed")
                    }
                    val targetReal = try {
                        resolveRealPath(targetAbs)
                    } catch (_: Exception) {
                        return RegularFileVerificationResult.InspectionFailed("target_canonical_failed")
                    }
                    if (!targetReal.startsWith(rootReal)) {
                        return RegularFileVerificationResult.Rejected("outside_canonical_boundary")
                    }
                }
                RegularFileVerificationResult.Valid
            }
        }
    }

    override fun listDirectChildren(dir: File): DirectoryListingResult {
        val path = dir.toPath()
        val redacted = redactRelativePath(path, null)
        return when (val entry = inspectEntryPath(path)) {
            FilesystemEntryInspection.Missing -> DirectoryListingResult.Missing
            is FilesystemEntryInspection.SymbolicLink -> DirectoryListingResult.NotADirectory(isSymbolicLink = true)
            is FilesystemEntryInspection.RegularFile,
            is FilesystemEntryInspection.OtherNonRegularEntry -> DirectoryListingResult.NotADirectory(isSymbolicLink = false)
            is FilesystemEntryInspection.InspectionFailed -> DirectoryListingResult.Failure(
                reason = "Directory inspection failed (${entry.reason}).",
                redactedEntry = redacted
            )
            is FilesystemEntryInspection.Directory -> try {
                val children = openDirectoryStream(path).use { stream ->
                    stream.map { it.toFile() }
                }
                if (children.isEmpty()) {
                    DirectoryListingResult.Empty
                } else {
                    DirectoryListingResult.Entries(children)
                }
            } catch (_: IOException) {
                DirectoryListingResult.Failure(
                    reason = "Directory enumeration failed.",
                    redactedEntry = redacted
                )
            } catch (_: SecurityException) {
                DirectoryListingResult.Failure(
                    reason = "Directory access denied.",
                    redactedEntry = redacted
                )
            } catch (_: RuntimeException) {
                DirectoryListingResult.Failure(
                    reason = "Directory enumeration error.",
                    redactedEntry = redacted
                )
            }
        }
    }

    override fun computeDirectorySize(dir: File): DirectorySizeResult {
        val rootPath = dir.toPath()
        val rootEntry = inspectEntryPath(rootPath)
        when (rootEntry) {
            FilesystemEntryInspection.Missing -> return DirectorySizeResult.Missing
            is FilesystemEntryInspection.InspectionFailed -> {
                return DirectorySizeResult.Incomplete(
                    bytesRead = 0L,
                    failedEntries = listOf(redactRelativePath(rootPath, null))
                )
            }
            is FilesystemEntryInspection.SymbolicLink -> return DirectorySizeResult.Complete(0L)
            is FilesystemEntryInspection.OtherNonRegularEntry -> return DirectorySizeResult.Complete(0L)
            is FilesystemEntryInspection.RegularFile -> return DirectorySizeResult.Complete(rootEntry.sizeBytes)
            is FilesystemEntryInspection.Directory -> Unit
        }

        val visitedDirs = HashSet<Any>()
        val failed = mutableListOf<String>()
        var totalBytes = 0L

        fun sizeOf(path: Path, preInspected: FilesystemEntryInspection? = null) {
            val entry = preInspected ?: inspectEntryPath(path)
            when (entry) {
                FilesystemEntryInspection.Missing,
                is FilesystemEntryInspection.SymbolicLink,
                is FilesystemEntryInspection.OtherNonRegularEntry -> Unit
                is FilesystemEntryInspection.InspectionFailed -> {
                    failed += redactRelativePath(path, rootPath)
                }
                is FilesystemEntryInspection.RegularFile -> {
                    totalBytes += entry.sizeBytes
                }
                is FilesystemEntryInspection.Directory -> {
                    val dirKey: Any = entry.fileKey ?: path.toAbsolutePath().normalize().toString()
                    if (!visitedDirs.add(dirKey)) return
                    try {
                        openDirectoryStream(path).use { stream ->
                            for (child in stream) {
                                sizeOf(child)
                            }
                        }
                    } catch (_: Exception) {
                        failed += redactRelativePath(path, rootPath)
                    }
                }
            }
        }

        sizeOf(rootPath, preInspected = rootEntry)
        return if (failed.isEmpty()) {
            DirectorySizeResult.Complete(totalBytes)
        } else {
            DirectorySizeResult.Incomplete(
                bytesRead = totalBytes,
                failedEntries = failed.distinct()
            )
        }
    }

    override fun findLeftoverPartFilesNoFollow(sessionDir: File): PartScanResult {
        val rootPath = sessionDir.toPath().toAbsolutePath().normalize()
        val rootEntry = inspectEntryPath(rootPath)
        when (rootEntry) {
            FilesystemEntryInspection.Missing -> {
                return PartScanResult.Failed(
                    reason = "Session directory is missing.",
                    failedEntries = listOf(redactRelativePath(rootPath, null))
                )
            }
            is FilesystemEntryInspection.SymbolicLink -> {
                return PartScanResult.Failed(
                    reason = "Session root is a symbolic link.",
                    failedEntries = listOf(redactRelativePath(rootPath, null))
                )
            }
            is FilesystemEntryInspection.InspectionFailed -> {
                return PartScanResult.Failed(
                    reason = "Unable to inspect session directory attributes (${rootEntry.reason}).",
                    failedEntries = listOf(redactRelativePath(rootPath, null))
                )
            }
            is FilesystemEntryInspection.RegularFile,
            is FilesystemEntryInspection.OtherNonRegularEntry -> {
                return PartScanResult.Failed(
                    reason = "Session root is not a regular directory.",
                    failedEntries = listOf(redactRelativePath(rootPath, null))
                )
            }
            is FilesystemEntryInspection.Directory -> Unit
        }

        val visitedDirs = HashSet<Any>()
        val results = mutableListOf<String>()
        val failed = mutableListOf<String>()

        fun walk(dir: Path, preInspected: FilesystemEntryInspection? = null) {
            val entry = preInspected ?: inspectEntryPath(dir)
            when (entry) {
                is FilesystemEntryInspection.InspectionFailed -> {
                    failed += redactRelativePath(dir, rootPath)
                    return
                }
                is FilesystemEntryInspection.Directory -> Unit
                FilesystemEntryInspection.Missing,
                is FilesystemEntryInspection.SymbolicLink,
                is FilesystemEntryInspection.RegularFile,
                is FilesystemEntryInspection.OtherNonRegularEntry -> return
            }
            val dirKey: Any = entry.fileKey ?: dir.toAbsolutePath().normalize().toString()
            if (!visitedDirs.add(dirKey)) return

            try {
                openDirectoryStream(dir).use { stream ->
                    for (child in stream) {
                        val isPartName = child.fileName?.toString()?.endsWith(".part") == true
                        when (val cEntry = inspectEntryPath(child)) {
                            is FilesystemEntryInspection.InspectionFailed -> {
                                failed += redactRelativePath(child, rootPath)
                            }
                            is FilesystemEntryInspection.Directory -> walk(child, preInspected = cEntry)
                            is FilesystemEntryInspection.RegularFile -> {
                                if (isPartName) {
                                    results += rootPath.relativize(child.toAbsolutePath().normalize())
                                        .toString()
                                        .replace('\\', '/')
                                }
                            }
                            is FilesystemEntryInspection.SymbolicLink,
                            is FilesystemEntryInspection.OtherNonRegularEntry -> {
                                if (isPartName) {
                                    failed += redactRelativePath(child, rootPath)
                                }
                            }
                            FilesystemEntryInspection.Missing -> Unit
                        }
                    }
                }
            } catch (_: Exception) {
                failed += redactRelativePath(dir, rootPath)
            }
        }

        walk(rootPath, preInspected = rootEntry)
        return when {
            failed.isNotEmpty() -> PartScanResult.Failed(
                reason = "Incomplete leftover .part file scan.",
                partialFound = results.distinct(),
                failedEntries = failed.distinct()
            )
            results.isNotEmpty() -> PartScanResult.Found(results.distinct())
            else -> PartScanResult.Clean
        }
    }

    override fun deleteSingleFileSafely(file: File, boundaryRoot: File?): SafeDeleteOutcome {
        val boundaryCheck = validateBoundary(file.toPath(), boundaryRoot?.toPath())
        if (boundaryCheck != null) return boundaryCheck

        val path = file.toPath()
        val redacted = redactRelativePath(path, boundaryRoot?.toPath())
        when (inspectEntryPath(path)) {
            FilesystemEntryInspection.Missing -> return SafeDeleteOutcome(allCleaned = true)
            is FilesystemEntryInspection.InspectionFailed -> {
                return SafeDeleteOutcome(
                    allCleaned = false,
                    failedEntries = listOf(redacted)
                )
            }
            is FilesystemEntryInspection.Directory -> return deleteTreeSafely(file, boundaryRoot)
            is FilesystemEntryInspection.SymbolicLink,
            is FilesystemEntryInspection.RegularFile,
            is FilesystemEntryInspection.OtherNonRegularEntry -> Unit
        }

        return try {
            deletePathIfExists(path)
            when (inspectEntryPath(path)) {
                FilesystemEntryInspection.Missing -> SafeDeleteOutcome(allCleaned = true)
                else -> SafeDeleteOutcome(
                    allCleaned = false,
                    failedEntries = listOf(redacted)
                )
            }
        } catch (_: IOException) {
            SafeDeleteOutcome(allCleaned = false, failedEntries = listOf(redacted))
        } catch (_: SecurityException) {
            SafeDeleteOutcome(allCleaned = false, failedEntries = listOf(redacted))
        } catch (_: RuntimeException) {
            SafeDeleteOutcome(allCleaned = false, failedEntries = listOf(redacted))
        }
    }

    override fun deleteTreeSafely(target: File, boundaryRoot: File?): SafeDeleteOutcome {
        val targetPath = target.toPath()
        val boundaryPath = boundaryRoot?.toPath()
        val boundaryCheck = validateBoundary(targetPath, boundaryPath)
        if (boundaryCheck != null) return boundaryCheck

        val rootRedacted = redactRelativePath(targetPath, boundaryPath)
        val initialRoot = inspectEntryPath(targetPath)
        when (initialRoot) {
            FilesystemEntryInspection.Missing -> return SafeDeleteOutcome(allCleaned = true)
            is FilesystemEntryInspection.InspectionFailed -> {
                return SafeDeleteOutcome(
                    allCleaned = false,
                    failedEntries = listOf(rootRedacted)
                )
            }
            is FilesystemEntryInspection.SymbolicLink,
            is FilesystemEntryInspection.Directory,
            is FilesystemEntryInspection.RegularFile,
            is FilesystemEntryInspection.OtherNonRegularEntry -> Unit
        }

        val failed = mutableListOf<String>()
        val visitedDirs = HashSet<Any>()

        fun deleteRec(node: Path, preInspected: FilesystemEntryInspection? = null) {
            val redacted = redactRelativePath(node, boundaryPath)
            val entry = preInspected ?: inspectEntryPath(node)
            when (entry) {
                FilesystemEntryInspection.Missing -> return
                is FilesystemEntryInspection.InspectionFailed -> {
                    failed += redacted
                    return
                }
                is FilesystemEntryInspection.SymbolicLink -> {
                    // Delete the symlink itself; never traverse or touch its target.
                    try {
                        deletePathIfExists(node)
                    } catch (_: Exception) {
                        failed += redacted
                    }
                    if (inspectEntryPath(node) !is FilesystemEntryInspection.Missing) {
                        failed += redacted
                    }
                    return
                }
                is FilesystemEntryInspection.Directory -> {
                    val dirKey: Any = entry.fileKey ?: node.toAbsolutePath().normalize().toString()
                    if (!visitedDirs.add(dirKey)) return
                    try {
                        openDirectoryStream(node).use { stream ->
                            for (child in stream) {
                                deleteRec(child)
                            }
                        }
                    } catch (_: Exception) {
                        failed += redacted
                    }
                }
                is FilesystemEntryInspection.RegularFile,
                is FilesystemEntryInspection.OtherNonRegularEntry -> Unit
            }

            try {
                deletePathIfExists(node)
            } catch (_: Exception) {
                failed += redacted
            }
            if (inspectEntryPath(node) !is FilesystemEntryInspection.Missing) {
                failed += redacted
            }
        }

        deleteRec(targetPath, preInspected = initialRoot)
        val distinctFailed = failed.distinct()
        val rootConfirmedMissing = inspectEntryPath(targetPath) is FilesystemEntryInspection.Missing
        return SafeDeleteOutcome(
            allCleaned = rootConfirmedMissing && distinctFailed.isEmpty(),
            failedEntries = if (!rootConfirmedMissing && distinctFailed.isEmpty()) {
                listOf(rootRedacted)
            } else {
                distinctFailed
            }
        )
    }

    private fun validateBoundary(targetPath: Path, boundaryPath: Path?): SafeDeleteOutcome? {
        if (boundaryPath == null) return null
        val bAbs = boundaryPath.toAbsolutePath().normalize()
        val tAbs = targetPath.toAbsolutePath().normalize()

        val boundaryEntry = inspectEntryPath(bAbs)
        val boundaryExistsAsDir = when (boundaryEntry) {
            FilesystemEntryInspection.Missing -> false
            is FilesystemEntryInspection.Directory -> true
            is FilesystemEntryInspection.SymbolicLink,
            is FilesystemEntryInspection.RegularFile,
            is FilesystemEntryInspection.OtherNonRegularEntry,
            is FilesystemEntryInspection.InspectionFailed -> {
                return SafeDeleteOutcome(
                    allCleaned = false,
                    failedEntries = listOf("root_boundary_invalid"),
                    securityBlocked = true
                )
            }
        }

        if (tAbs != bAbs && !tAbs.startsWith(bAbs)) {
            return SafeDeleteOutcome(
                allCleaned = false,
                failedEntries = listOf("outside_boundary:${tAbs.fileName ?: "unknown"}"),
                securityBlocked = true
            )
        }

        if (tAbs != bAbs) {
            when (val ancestors = inspectAncestorSegments(bAbs, tAbs, includeTarget = false)) {
                AncestorCheckResult.Clear -> Unit
                AncestorCheckResult.HasSymlink -> {
                    return SafeDeleteOutcome(
                        allCleaned = false,
                        failedEntries = listOf("symlink_ancestor:${redactRelativePath(tAbs, bAbs)}"),
                        securityBlocked = true
                    )
                }
                is AncestorCheckResult.Failed -> {
                    return SafeDeleteOutcome(
                        allCleaned = false,
                        failedEntries = listOf("ancestor_inspection_failed:${redactRelativePath(tAbs, bAbs)}"),
                        securityBlocked = true
                    )
                }
            }
            if (boundaryExistsAsDir) {
                val bReal = try {
                    resolveRealPath(bAbs)
                } catch (_: Exception) {
                    return SafeDeleteOutcome(
                        allCleaned = false,
                        failedEntries = listOf("root_canonical_failed"),
                        securityBlocked = true
                    )
                }
                val parentPath = tAbs.parent
                if (parentPath != null) {
                    val parentInspection = inspectEntryPath(parentPath)
                    when (parentInspection) {
                        FilesystemEntryInspection.Missing -> Unit
                        is FilesystemEntryInspection.Directory -> {
                            val parentReal = try {
                                resolveRealPath(parentPath)
                            } catch (_: Exception) {
                                return SafeDeleteOutcome(
                                    allCleaned = false,
                                    failedEntries = listOf("outside_canonical_boundary:${redactRelativePath(tAbs, bAbs)}"),
                                    securityBlocked = true
                                )
                            }
                            if (!parentReal.startsWith(bReal)) {
                                return SafeDeleteOutcome(
                                    allCleaned = false,
                                    failedEntries = listOf("outside_canonical_boundary:${redactRelativePath(tAbs, bAbs)}"),
                                    securityBlocked = true
                                )
                            }
                        }
                        is FilesystemEntryInspection.SymbolicLink,
                        is FilesystemEntryInspection.RegularFile,
                        is FilesystemEntryInspection.OtherNonRegularEntry,
                        is FilesystemEntryInspection.InspectionFailed -> {
                            return SafeDeleteOutcome(
                                allCleaned = false,
                                failedEntries = listOf("outside_canonical_boundary:${redactRelativePath(tAbs, bAbs)}"),
                                securityBlocked = true
                            )
                        }
                    }
                }
            }
        }

        return null
    }

    private fun inspectAncestorSegments(
        rootAbs: Path,
        targetAbs: Path,
        includeTarget: Boolean
    ): AncestorCheckResult {
        val rel = rootAbs.relativize(targetAbs)
        val count = rel.nameCount
        val limit = if (includeTarget) count else (count - 1).coerceAtLeast(0)
        var cursor = rootAbs
        for (i in 0 until limit) {
            cursor = cursor.resolve(rel.getName(i))
            when (val seg = inspectEntryPath(cursor)) {
                is FilesystemEntryInspection.SymbolicLink -> return AncestorCheckResult.HasSymlink
                is FilesystemEntryInspection.InspectionFailed ->
                    return AncestorCheckResult.Failed("ancestor_inspection_failed:${seg.reason}")
                FilesystemEntryInspection.Missing -> {
                    if (includeTarget) {
                        return AncestorCheckResult.Failed("ancestor_missing")
                    }
                    // For delete boundary checks on non-existent descendants, stop only when absent.
                    return AncestorCheckResult.Clear
                }
                is FilesystemEntryInspection.Directory -> Unit
                is FilesystemEntryInspection.RegularFile,
                is FilesystemEntryInspection.OtherNonRegularEntry -> {
                    if (i < count - 1) {
                        return AncestorCheckResult.Failed("ancestor_not_directory")
                    }
                }
            }
        }
        return AncestorCheckResult.Clear
    }

    private fun redactRelativePath(node: Path, boundary: Path?): String {
        val normNode = node.toAbsolutePath().normalize()
        if (boundary != null) {
            val normBoundary = boundary.toAbsolutePath().normalize()
            if (normNode == normBoundary) {
                return normBoundary.fileName?.toString() ?: "session_root"
            }
            if (normNode.startsWith(normBoundary)) {
                return normBoundary.relativize(normNode).toString().replace('\\', '/')
            }
        }
        return normNode.fileName?.toString() ?: "entry"
    }
}
