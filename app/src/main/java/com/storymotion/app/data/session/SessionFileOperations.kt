package com.storymotion.app.data.session

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

data class SafeDeleteOutcome(
    val allCleaned: Boolean,
    val failedEntries: List<String> = emptyList(),
    val securityBlocked: Boolean = false
)

interface SessionFileOperations {
    fun computeDirectorySize(dir: File): Long
    fun deleteTreeSafely(target: File, boundaryRoot: File? = null): SafeDeleteOutcome
    fun deleteSingleFileSafely(file: File, boundaryRoot: File? = null): SafeDeleteOutcome
    fun listDirectChildren(dir: File): List<File>
    fun isDirectoryNoFollow(file: File): Boolean
    fun isSymbolicLink(file: File): Boolean
    fun verifyRegularFileNoFollow(file: File, expectedBoundaryRoot: File? = null): Boolean
    fun findLeftoverPartFilesNoFollow(sessionDir: File): List<String>
}

class NioSessionFileOperations : SessionFileOperations {

    override fun isSymbolicLink(file: File): Boolean =
        runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)

    override fun isDirectoryNoFollow(file: File): Boolean = runCatching {
        val path = file.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return@runCatching false
        val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        !attrs.isSymbolicLink && attrs.isDirectory
    }.getOrDefault(false)

    override fun verifyRegularFileNoFollow(file: File, expectedBoundaryRoot: File?): Boolean = runCatching {
        val filePath = file.toPath()
        if (!Files.exists(filePath, LinkOption.NOFOLLOW_LINKS)) return@runCatching false
        val attrs = Files.readAttributes(filePath, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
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

    override fun listDirectChildren(dir: File): List<File> = runCatching {
        val path = dir.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return@runCatching emptyList()
        val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (attrs.isSymbolicLink || !attrs.isDirectory) return@runCatching emptyList()
        Files.newDirectoryStream(path).use { stream ->
            stream.map { it.toFile() }
        }
    }.getOrDefault(emptyList())

    override fun computeDirectorySize(dir: File): Long {
        val rootPath = dir.toPath()
        val visitedDirs = HashSet<Any>()
        fun sizeOf(path: Path): Long = runCatching {
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return@runCatching 0L
            val attrs = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            when {
                attrs.isSymbolicLink -> 0L
                attrs.isRegularFile -> attrs.size().coerceAtLeast(0L)
                attrs.isDirectory -> {
                    val dirKey: Any = attrs.fileKey() ?: path.toAbsolutePath().normalize().toString()
                    if (!visitedDirs.add(dirKey)) return@runCatching 0L
                    var sum = 0L
                    Files.newDirectoryStream(path).use { stream ->
                        for (child in stream) {
                            sum += sizeOf(child)
                        }
                    }
                    sum
                }
                else -> 0L
            }
        }.getOrDefault(0L)
        return sizeOf(rootPath)
    }

    override fun findLeftoverPartFilesNoFollow(sessionDir: File): List<String> {
        if (!isDirectoryNoFollow(sessionDir)) return emptyList()
        val rootPath = sessionDir.toPath().toAbsolutePath().normalize()
        val visitedDirs = HashSet<Any>()
        val results = mutableListOf<String>()

        fun walk(dir: Path) {
            runCatching {
                val attrs = Files.readAttributes(dir, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                if (attrs.isSymbolicLink || !attrs.isDirectory) return
                val dirKey: Any = attrs.fileKey() ?: dir.toAbsolutePath().normalize().toString()
                if (!visitedDirs.add(dirKey)) return
                Files.newDirectoryStream(dir).use { stream ->
                    for (child in stream) {
                        val cAttrs = Files.readAttributes(child, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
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
            }
        }

        walk(rootPath)
        return results
    }

    override fun deleteSingleFileSafely(file: File, boundaryRoot: File?): SafeDeleteOutcome {
        val boundaryCheck = validateBoundary(file.toPath(), boundaryRoot?.toPath())
        if (boundaryCheck != null) return boundaryCheck

        val path = file.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return SafeDeleteOutcome(allCleaned = true)
        }
        val attrs = runCatching {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        }.getOrNull()

        if (attrs != null && !attrs.isSymbolicLink && attrs.isDirectory) {
            return deleteTreeSafely(file, boundaryRoot)
        }

        return try {
            Files.deleteIfExists(path)
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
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

        if (!Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS)) {
            return SafeDeleteOutcome(allCleaned = true)
        }

        val failed = mutableListOf<String>()
        val visitedDirs = HashSet<Any>()

        fun deleteRec(node: Path) {
            val attrs = try {
                if (!Files.exists(node, LinkOption.NOFOLLOW_LINKS)) return
                Files.readAttributes(node, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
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
                if (Files.exists(node, LinkOption.NOFOLLOW_LINKS)) {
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
                    Files.newDirectoryStream(node).use { stream ->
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
            if (Files.exists(node, LinkOption.NOFOLLOW_LINKS)) {
                failed += redactRelativePath(node, boundaryPath)
            }
        }

        deleteRec(targetPath)
        val distinctFailed = failed.distinct()
        val stillExists = Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS)
        return SafeDeleteOutcome(
            allCleaned = !stillExists && distinctFailed.isEmpty(),
            failedEntries = distinctFailed
        )
    }

    private fun validateBoundary(targetPath: Path, boundaryPath: Path?): SafeDeleteOutcome? {
        if (boundaryPath == null) return null
        val bAbs = boundaryPath.toAbsolutePath().normalize()
        val tAbs = targetPath.toAbsolutePath().normalize()

        if (Files.exists(bAbs, LinkOption.NOFOLLOW_LINKS)) {
            val bAttrs = runCatching {
                Files.readAttributes(bAbs, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            }.getOrNull()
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
            if (hasSymlinkSegmentBetween(bAbs, tAbs, includeTarget = false)) {
                return SafeDeleteOutcome(
                    allCleaned = false,
                    failedEntries = listOf("symlink_ancestor:${redactRelativePath(tAbs, bAbs)}"),
                    securityBlocked = true
                )
            }
            if (Files.exists(bAbs, LinkOption.NOFOLLOW_LINKS)) {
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
            if (Files.isSymbolicLink(cursor)) {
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
