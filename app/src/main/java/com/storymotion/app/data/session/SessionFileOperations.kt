package com.storymotion.app.data.session

import java.io.File
import java.io.IOException
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

data class SafeDeleteOutcome(
    val allCleaned: Boolean,
    val failedEntries: List<String> = emptyList(),
    val securityBlocked: Boolean = false
)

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
    fun computeDirectorySize(dir: File): DirectorySizeResult
    fun deleteTreeSafely(target: File, boundaryRoot: File? = null): SafeDeleteOutcome
    fun deleteSingleFileSafely(file: File, boundaryRoot: File? = null): SafeDeleteOutcome
    fun listDirectChildren(dir: File): DirectoryListingResult
    fun isDirectoryNoFollow(file: File): Boolean
    fun inspectSymbolicLink(file: File): SymlinkInspectionResult
    fun isSymbolicLink(file: File): Boolean =
        inspectSymbolicLink(file) == SymlinkInspectionResult.SYMBOLIC_LINK
    fun verifyRegularFileNoFollow(file: File, expectedBoundaryRoot: File? = null): Boolean
    fun findLeftoverPartFilesNoFollow(sessionDir: File): PartScanResult
}

/**
 * Android API 26-compatible NOFOLLOW filesystem operations.
 *
 * Residual platform limitation: `java.nio.file` on Android API 26 does not expose
 * POSIX `openat(O_NOFOLLOW)` directory-descriptor handles to Kotlin, so a narrow
 * TOCTOU race window remains between attribute inspection and opening a path.
 * We mitigate this with `NOFOLLOW_LINKS` checks, canonical boundary validation,
 * and explicit failure propagation whenever inspection or enumeration fails.
 */
open class NioSessionFileOperations : SessionFileOperations {

    protected open fun existsNoFollow(path: Path): Boolean =
        Files.exists(path, LinkOption.NOFOLLOW_LINKS)

    protected open fun readAttributesNoFollow(path: Path): BasicFileAttributes =
        Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)

    protected open fun openDirectoryStream(path: Path): DirectoryStream<Path> =
        Files.newDirectoryStream(path)

    protected open fun isSymbolicLinkPath(path: Path): Boolean =
        Files.isSymbolicLink(path)

    override fun inspectSymbolicLink(file: File): SymlinkInspectionResult = try {
        val path = file.toPath()
        if (isSymbolicLinkPath(path)) {
            SymlinkInspectionResult.SYMBOLIC_LINK
        } else if (!existsNoFollow(path)) {
            SymlinkInspectionResult.MISSING
        } else {
            val attrs = readAttributesNoFollow(path)
            if (attrs.isSymbolicLink) {
                SymlinkInspectionResult.SYMBOLIC_LINK
            } else {
                SymlinkInspectionResult.NOT_SYMLINK
            }
        }
    } catch (_: IOException) {
        SymlinkInspectionResult.INSPECTION_FAILED
    } catch (_: SecurityException) {
        SymlinkInspectionResult.INSPECTION_FAILED
    } catch (_: RuntimeException) {
        SymlinkInspectionResult.INSPECTION_FAILED
    }

    override fun isDirectoryNoFollow(file: File): Boolean = runCatching {
        val path = file.toPath()
        if (!existsNoFollow(path)) return@runCatching false
        val attrs = readAttributesNoFollow(path)
        !attrs.isSymbolicLink && attrs.isDirectory
    }.getOrDefault(false)

    override fun verifyRegularFileNoFollow(file: File, expectedBoundaryRoot: File?): Boolean = runCatching {
        val filePath = file.toPath()
        if (!existsNoFollow(filePath)) return@runCatching false
        val attrs = readAttributesNoFollow(filePath)
        if (attrs.isSymbolicLink || !attrs.isRegularFile || attrs.size() <= 0L) {
            return@runCatching false
        }
        if (expectedBoundaryRoot != null) {
            if (!isDirectoryNoFollow(expectedBoundaryRoot)) return@runCatching false
            val rootAbs = expectedBoundaryRoot.toPath().toAbsolutePath().normalize()
            val targetAbs = filePath.toAbsolutePath().normalize()
            if (!targetAbs.startsWith(rootAbs) || targetAbs == rootAbs) return@runCatching false
            if (hasSymlinkSegmentBetween(rootAbs, targetAbs, includeTarget = true)) {
                return@runCatching false
            }
            val rootReal = rootAbs.toRealPath()
            val targetReal = targetAbs.toRealPath()
            if (!targetReal.startsWith(rootReal)) return@runCatching false
        }
        true
    }.getOrDefault(false)

    override fun listDirectChildren(dir: File): DirectoryListingResult {
        val path = dir.toPath()
        val redacted = redactRelativePath(path, null)
        return try {
            if (!existsNoFollow(path)) {
                return if (isSymbolicLinkPath(path)) {
                    DirectoryListingResult.NotADirectory(isSymbolicLink = true)
                } else {
                    DirectoryListingResult.Missing
                }
            }
            val attrs = readAttributesNoFollow(path)
            if (attrs.isSymbolicLink) {
                return DirectoryListingResult.NotADirectory(isSymbolicLink = true)
            }
            if (!attrs.isDirectory) {
                return DirectoryListingResult.NotADirectory(isSymbolicLink = false)
            }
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
                reason = "Directory inspection failed.",
                redactedEntry = redacted
            )
        }
    }

    override fun computeDirectorySize(dir: File): DirectorySizeResult {
        val rootPath = dir.toPath()
        val visitedDirs = HashSet<Any>()
        val failed = mutableListOf<String>()
        var totalBytes = 0L

        val rootExists = try {
            existsNoFollow(rootPath)
        } catch (_: Exception) {
            return DirectorySizeResult.Incomplete(
                bytesRead = 0L,
                failedEntries = listOf(redactRelativePath(rootPath, null))
            )
        }
        if (!rootExists) {
            return if (inspectSymbolicLink(dir) == SymlinkInspectionResult.INSPECTION_FAILED) {
                DirectorySizeResult.Incomplete(
                    bytesRead = 0L,
                    failedEntries = listOf(redactRelativePath(rootPath, null))
                )
            } else {
                DirectorySizeResult.Missing
            }
        }

        fun sizeOf(path: Path) {
            val attrs = try {
                if (!existsNoFollow(path)) {
                    if (isSymbolicLinkPath(path)) return
                    return
                }
                readAttributesNoFollow(path)
            } catch (_: Exception) {
                failed += redactRelativePath(path, rootPath)
                return
            }

            when {
                attrs.isSymbolicLink -> Unit
                attrs.isRegularFile -> {
                    totalBytes += attrs.size().coerceAtLeast(0L)
                }
                attrs.isDirectory -> {
                    val dirKey: Any = attrs.fileKey() ?: path.toAbsolutePath().normalize().toString()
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
                else -> Unit
            }
        }

        sizeOf(rootPath)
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
        val rootAttrs = try {
            if (!existsNoFollow(rootPath)) {
                return if (isSymbolicLinkPath(rootPath)) {
                    PartScanResult.Failed(
                        reason = "Session root is a symbolic link.",
                        failedEntries = listOf(redactRelativePath(rootPath, null))
                    )
                } else {
                    PartScanResult.Failed(
                        reason = "Session directory is missing.",
                        failedEntries = listOf(redactRelativePath(rootPath, null))
                    )
                }
            }
            readAttributesNoFollow(rootPath)
        } catch (_: Exception) {
            return PartScanResult.Failed(
                reason = "Unable to inspect session directory attributes.",
                failedEntries = listOf(redactRelativePath(rootPath, null))
            )
        }

        if (rootAttrs.isSymbolicLink || !rootAttrs.isDirectory) {
            return PartScanResult.Failed(
                reason = "Session root is not a regular directory.",
                failedEntries = listOf(redactRelativePath(rootPath, null))
            )
        }

        val visitedDirs = HashSet<Any>()
        val results = mutableListOf<String>()
        val failed = mutableListOf<String>()

        fun walk(dir: Path) {
            val attrs = try {
                readAttributesNoFollow(dir)
            } catch (_: Exception) {
                failed += redactRelativePath(dir, rootPath)
                return
            }
            if (attrs.isSymbolicLink || !attrs.isDirectory) {
                return
            }
            val dirKey: Any = attrs.fileKey() ?: dir.toAbsolutePath().normalize().toString()
            if (!visitedDirs.add(dirKey)) return

            try {
                openDirectoryStream(dir).use { stream ->
                    for (child in stream) {
                        val cAttrs = try {
                            readAttributesNoFollow(child)
                        } catch (_: Exception) {
                            failed += redactRelativePath(child, rootPath)
                            continue
                        }
                        when {
                            cAttrs.isSymbolicLink -> Unit
                            cAttrs.isDirectory -> walk(child)
                            cAttrs.isRegularFile && child.fileName.toString().endsWith(".part") -> {
                                results += rootPath.relativize(child.toAbsolutePath().normalize())
                                    .toString()
                                    .replace('\\', '/')
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                failed += redactRelativePath(dir, rootPath)
            }
        }

        walk(rootPath)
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
        val exists = try {
            existsNoFollow(path)
        } catch (_: Exception) {
            return SafeDeleteOutcome(
                allCleaned = false,
                failedEntries = listOf(redactRelativePath(path, boundaryRoot?.toPath()))
            )
        }
        val isSymlink = try {
            isSymbolicLinkPath(path)
        } catch (_: Exception) {
            return SafeDeleteOutcome(
                allCleaned = false,
                failedEntries = listOf(redactRelativePath(path, boundaryRoot?.toPath()))
            )
        }
        if (!exists && !isSymlink) {
            return SafeDeleteOutcome(allCleaned = true)
        }
        val attrs = runCatching { readAttributesNoFollow(path) }.getOrNull()

        if (attrs != null && !attrs.isSymbolicLink && attrs.isDirectory) {
            return deleteTreeSafely(file, boundaryRoot)
        }

        return try {
            Files.deleteIfExists(path)
            if (existsNoFollow(path) || isSymbolicLinkSafe(path)) {
                SafeDeleteOutcome(
                    allCleaned = false,
                    failedEntries = listOf(redactRelativePath(path, boundaryRoot?.toPath()))
                )
            } else {
                SafeDeleteOutcome(allCleaned = true)
            }
        } catch (_: IOException) {
            SafeDeleteOutcome(
                allCleaned = false,
                failedEntries = listOf(redactRelativePath(path, boundaryRoot?.toPath()))
            )
        } catch (_: SecurityException) {
            SafeDeleteOutcome(
                allCleaned = false,
                failedEntries = listOf(redactRelativePath(path, boundaryRoot?.toPath()))
            )
        }
    }

    override fun deleteTreeSafely(target: File, boundaryRoot: File?): SafeDeleteOutcome {
        val targetPath = target.toPath()
        val boundaryPath = boundaryRoot?.toPath()
        val boundaryCheck = validateBoundary(targetPath, boundaryPath)
        if (boundaryCheck != null) return boundaryCheck

        val rootExists = try {
            existsNoFollow(targetPath)
        } catch (_: Exception) {
            return SafeDeleteOutcome(
                allCleaned = false,
                failedEntries = listOf(redactRelativePath(targetPath, boundaryPath))
            )
        }
        val rootIsSymlink = try {
            isSymbolicLinkPath(targetPath)
        } catch (_: Exception) {
            return SafeDeleteOutcome(
                allCleaned = false,
                failedEntries = listOf(redactRelativePath(targetPath, boundaryPath))
            )
        }
        if (!rootExists && !rootIsSymlink) {
            return SafeDeleteOutcome(allCleaned = true)
        }

        val failed = mutableListOf<String>()
        val visitedDirs = HashSet<Any>()

        fun deleteRec(node: Path) {
            val attrs = try {
                if (!existsNoFollow(node) && !isSymbolicLinkPath(node)) return
                readAttributesNoFollow(node)
            } catch (_: Exception) {
                failed += redactRelativePath(node, boundaryPath)
                return
            }

            if (attrs.isSymbolicLink) {
                // Delete the symlink itself; never traverse or touch the target.
                try {
                    Files.deleteIfExists(node)
                } catch (_: Exception) {
                    failed += redactRelativePath(node, boundaryPath)
                }
                if (runCatching { existsNoFollow(node) || isSymbolicLinkSafe(node) }.getOrDefault(true)) {
                    failed += redactRelativePath(node, boundaryPath)
                }
                return
            }

            if (attrs.isDirectory) {
                val dirKey: Any = attrs.fileKey() ?: node.toAbsolutePath().normalize().toString()
                if (!visitedDirs.add(dirKey)) {
                    return
                }
                try {
                    openDirectoryStream(node).use { stream ->
                        for (child in stream) {
                            deleteRec(child)
                        }
                    }
                } catch (_: Exception) {
                    failed += redactRelativePath(node, boundaryPath)
                }
            }

            try {
                Files.deleteIfExists(node)
            } catch (_: Exception) {
                failed += redactRelativePath(node, boundaryPath)
            }
            if (runCatching { existsNoFollow(node) || isSymbolicLinkSafe(node) }.getOrDefault(true)) {
                failed += redactRelativePath(node, boundaryPath)
            }
        }

        deleteRec(targetPath)
        val distinctFailed = failed.distinct()
        val stillExists = runCatching { existsNoFollow(targetPath) || isSymbolicLinkSafe(targetPath) }.getOrDefault(true)
        return SafeDeleteOutcome(
            allCleaned = !stillExists && distinctFailed.isEmpty(),
            failedEntries = distinctFailed
        )
    }

    private fun isSymbolicLinkSafe(path: Path): Boolean =
        runCatching { isSymbolicLinkPath(path) }.getOrDefault(false)

    private fun validateBoundary(targetPath: Path, boundaryPath: Path?): SafeDeleteOutcome? {
        if (boundaryPath == null) return null
        val bAbs = boundaryPath.toAbsolutePath().normalize()
        val tAbs = targetPath.toAbsolutePath().normalize()

        val boundaryPresent = try {
            existsNoFollow(bAbs) || isSymbolicLinkPath(bAbs)
        } catch (_: Exception) {
            return SafeDeleteOutcome(
                allCleaned = false,
                failedEntries = listOf("root_boundary_invalid"),
                securityBlocked = true
            )
        }
        if (boundaryPresent) {
            val bAttrs = runCatching { readAttributesNoFollow(bAbs) }.getOrNull()
            if (bAttrs == null || bAttrs.isSymbolicLink || !bAttrs.isDirectory) {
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
            val ancestorSymlink = runCatching {
                hasSymlinkSegmentBetween(bAbs, tAbs, includeTarget = false)
            }.getOrElse {
                return SafeDeleteOutcome(
                    allCleaned = false,
                    failedEntries = listOf("ancestor_inspection_failed:${redactRelativePath(tAbs, bAbs)}"),
                    securityBlocked = true
                )
            }
            if (ancestorSymlink) {
                return SafeDeleteOutcome(
                    allCleaned = false,
                    failedEntries = listOf("symlink_ancestor:${redactRelativePath(tAbs, bAbs)}"),
                    securityBlocked = true
                )
            }
            if (boundaryPresent) {
                val bReal = runCatching { bAbs.toRealPath() }.getOrNull()
                val parentReal = runCatching { tAbs.parent?.toRealPath() }.getOrNull()
                if (bReal == null || parentReal == null || !parentReal.startsWith(bReal)) {
                    return SafeDeleteOutcome(
                        allCleaned = false,
                        failedEntries = listOf("outside_canonical_boundary:${redactRelativePath(tAbs, bAbs)}"),
                        securityBlocked = true
                    )
                }
            }
        }

        return null
    }

    private fun hasSymlinkSegmentBetween(rootAbs: Path, targetAbs: Path, includeTarget: Boolean): Boolean {
        val rel = rootAbs.relativize(targetAbs)
        val count = rel.nameCount
        val limit = if (includeTarget) count else (count - 1).coerceAtLeast(0)
        var cursor = rootAbs
        for (i in 0 until limit) {
            cursor = cursor.resolve(rel.getName(i))
            if (isSymbolicLinkPath(cursor)) {
                return true
            }
        }
        return false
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
