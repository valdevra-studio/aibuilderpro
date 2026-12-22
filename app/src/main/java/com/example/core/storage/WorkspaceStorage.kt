package com.example.core.storage

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class WorkspaceFileNode(
    val relativePath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val depth: Int
)

data class FileSearchHit(
    val relativePath: String,
    val lineNumber: Int,
    val linePreview: String
)

data class FileVersionSnapshot(
    val versionId: String,
    val timestamp: Long,
    val sizeBytes: Long
)

data class WriteFileOutcome(
    val created: Boolean,
    val bytesWritten: Long,
    val charsWritten: Long,
    val wordsWritten: Long
)

class WorkspaceStorage(private val context: Context) {

    val workspacesRoot: File
        get() = File(context.filesDir, "workspaces").apply { mkdirs() }

    val modelsRoot: File
        get() = File(context.filesDir, "models").apply { mkdirs() }

    val backupsRoot: File
        get() = File(context.filesDir, "backups").apply { mkdirs() }

    fun getProjectDir(projectId: String): File {
        val safeId = projectId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(workspacesRoot, safeId).apply { mkdirs() }
    }

    /**
     * Enforces strict project workspace isolation — rejects any path traversal outside project root.
     */
    fun resolveSafe(projectId: String, relativePath: String): File {
        if (relativePath.contains('\u0000')) {
            throw SecurityException("Access denied: path contains null byte ($relativePath)")
        }
        val root = getProjectDir(projectId)
        val normalized = relativePath.trim().replace('\\', '/').trimStart('/')
        if (normalized.isEmpty() || normalized == ".") return root
        val target = File(root, normalized)
        val rootCanonical = root.canonicalPath
        val targetCanonical = target.canonicalPath
        if (targetCanonical != rootCanonical && !targetCanonical.startsWith("$rootCanonical${File.separator}")) {
            throw SecurityException("Access denied: path escapes project workspace ($relativePath)")
        }
        return target
    }

    suspend fun listFilesFlat(
        projectId: String,
        includeHiddenInternal: Boolean = false
    ): List<WorkspaceFileNode> = withContext(Dispatchers.IO) {
        val root = getProjectDir(projectId)
        val results = mutableListOf<WorkspaceFileNode>()

        fun walk(dir: File, depth: Int) {
            val children = dir.listFiles()
                ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
                ?: return
            for (child in children) {
                if (!includeHiddenInternal && child.name.startsWith(".aibuilder_")) continue
                val rel = child.relativeTo(root).path.replace(File.separatorChar, '/')
                results.add(
                    WorkspaceFileNode(
                        relativePath = rel,
                        name = child.name,
                        isDirectory = child.isDirectory,
                        sizeBytes = if (child.isDirectory) 0L else child.length(),
                        lastModified = child.lastModified(),
                        depth = depth
                    )
                )
                if (child.isDirectory) {
                    walk(child, depth + 1)
                }
            }
        }

        walk(root, 0)
        results
    }

    suspend fun readGitIgnorePatterns(projectId: String): List<String> = withContext(Dispatchers.IO) {
        val file = resolveSafe(projectId, ".gitignore")
        if (!file.exists() || !file.isFile) return@withContext emptyList()
        runCatching {
            file.readLines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
        }.getOrDefault(emptyList())
    }

    fun isIgnoredPath(relativePath: String, patterns: List<String>): Boolean {
        if (relativePath.contains(".aibuilder_")) return true
        if (patterns.isEmpty()) return false
        val segments = relativePath.split('/')
        for (raw in patterns) {
            val pattern = raw.trimEnd('/')
            if (pattern.isEmpty()) continue
            if (pattern.startsWith("*.")) {
                val suffix = pattern.removePrefix("*")
                if (relativePath.endsWith(suffix)) return true
            } else if (relativePath == pattern ||
                relativePath.startsWith("$pattern/") ||
                segments.any { it == pattern }
            ) {
                return true
            }
        }
        return false
    }

    suspend fun listSourcePaths(projectId: String): List<String> =
        listFilesFlat(projectId).filter { !it.isDirectory }.map { it.relativePath }

    suspend fun readFile(projectId: String, relativePath: String, maxChars: Int = 250_000): String =
        withContext(Dispatchers.IO) {
            val file = resolveSafe(projectId, relativePath)
            if (!file.exists() || file.isDirectory) return@withContext ""
            if (file.length() > maxChars * 2L) {
                file.bufferedReader().use { reader ->
                    val buf = CharArray(maxChars)
                    val read = reader.read(buf)
                    if (read <= 0) "" else String(buf, 0, read) + "\n\n// [Truncated large file preview]"
                }
            } else {
                file.readText(Charsets.UTF_8)
            }
        }

    suspend fun writeFile(
        projectId: String,
        relativePath: String,
        content: String,
        saveHistorySnapshot: Boolean = true
    ): WriteFileOutcome = withContext(Dispatchers.IO) {
        val file = resolveSafe(projectId, relativePath)
        val existed = file.exists()
        if (existed && saveHistorySnapshot) {
            saveFileSnapshot(projectId, relativePath, file)
        }
        file.parentFile?.mkdirs()
        val tmpFile = File(file.parentFile, ".${file.name}.${System.nanoTime()}.tmp")
        try {
            tmpFile.writeText(content, Charsets.UTF_8)
            if (!tmpFile.renameTo(file)) {
                file.writeText(content, Charsets.UTF_8)
            }
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
        val wordCount = content.trim().split(Regex("\\s+")).count { it.isNotEmpty() }.toLong()
        WriteFileOutcome(
            created = !existed,
            bytesWritten = file.length(),
            charsWritten = content.length.toLong(),
            wordsWritten = wordCount
        )
    }

    suspend fun createFolder(projectId: String, relativePath: String): Boolean =
        withContext(Dispatchers.IO) {
            val dir = resolveSafe(projectId, relativePath)
            dir.mkdirs()
        }

    suspend fun deletePath(projectId: String, relativePath: String): Boolean =
        withContext(Dispatchers.IO) {
            val target = resolveSafe(projectId, relativePath)
            if (target == getProjectDir(projectId)) return@withContext false
            if (target.isFile) {
                saveFileSnapshot(projectId, relativePath, target)
            }
            target.deleteRecursively()
        }

    suspend fun renameOrMove(projectId: String, oldRelativePath: String, newRelativePath: String): Boolean =
        withContext(Dispatchers.IO) {
            val src = resolveSafe(projectId, oldRelativePath)
            val dst = resolveSafe(projectId, newRelativePath)
            if (!src.exists() || dst.exists()) return@withContext false
            dst.parentFile?.mkdirs()
            src.renameTo(dst)
        }

    suspend fun duplicateFile(projectId: String, relativePath: String): String? =
        withContext(Dispatchers.IO) {
            val src = resolveSafe(projectId, relativePath)
            if (!src.exists() || src.isDirectory) return@withContext null
            val baseName = src.nameWithoutExtension
            val ext = src.extension.let { if (it.isNotEmpty()) ".$it" else "" }
            val parentRel = relativePath.substringBeforeLast('/', "")
            var index = 1
            var candidateRel: String
            var candidateFile: File
            do {
                val suffix = if (index == 1) "_copy" else "_copy_$index"
                val newName = "$baseName$suffix$ext"
                candidateRel = if (parentRel.isEmpty()) newName else "$parentRel/$newName"
                candidateFile = resolveSafe(projectId, candidateRel)
                index++
            } while (candidateFile.exists())
            src.copyTo(candidateFile, overwrite = false)
            candidateRel
        }

    suspend fun copyPath(projectId: String, srcRelativePath: String, destFolderRelativePath: String): Boolean =
        withContext(Dispatchers.IO) {
            val src = resolveSafe(projectId, srcRelativePath)
            val destFolder = resolveSafe(projectId, destFolderRelativePath)
            if (!src.exists()) return@withContext false
            destFolder.mkdirs()
            val target = File(destFolder, src.name)
            val rootCanonical = getProjectDir(projectId).canonicalPath
            if (!target.canonicalPath.startsWith("$rootCanonical${File.separator}")) return@withContext false
            src.copyRecursively(target, overwrite = true)
        }

    suspend fun searchInsideFiles(
        projectId: String,
        query: String,
        maxHits: Int = 80
    ): List<FileSearchHit> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val root = getProjectDir(projectId)
        val hits = mutableListOf<FileSearchHit>()
        val lowerQuery = query.lowercase()
        root.walkTopDown()
            .filter { it.isFile && !it.path.contains(".aibuilder_") && it.length() < 1_000_000L }
            .forEach { file ->
                if (hits.size >= maxHits) return@forEach
                val rel = file.relativeTo(root).path.replace(File.separatorChar, '/')
                runCatching {
                    file.bufferedReader().useLines { lines ->
                        lines.forEachIndexed { idx, line ->
                            if (hits.size < maxHits && line.lowercase().contains(lowerQuery)) {
                                hits.add(
                                    FileSearchHit(
                                        relativePath = rel,
                                        lineNumber = idx + 1,
                                        linePreview = line.trim().take(160)
                                    )
                                )
                            }
                        }
                    }
                }
            }
        hits
    }

    private fun historyDirFor(projectId: String, relativePath: String): File {
        val safeKey = relativePath.replace("/", "__").replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(getProjectDir(projectId), ".aibuilder_history/$safeKey").apply { mkdirs() }
    }

    private fun saveFileSnapshot(projectId: String, relativePath: String, file: File) {
        if (!file.exists() || !file.isFile || file.length() > 512_000L) return
        val dir = historyDirFor(projectId, relativePath)
        val snap = File(dir, "${System.currentTimeMillis()}.bak")
        runCatching { file.copyTo(snap, overwrite = true) }
        // Keep last 10 snapshots per file to protect low-end device storage
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(10)?.forEach { it.delete() }
    }

    suspend fun getFileHistory(projectId: String, relativePath: String): List<FileVersionSnapshot> =
        withContext(Dispatchers.IO) {
            val dir = historyDirFor(projectId, relativePath)
            dir.listFiles()
                ?.sortedByDescending { it.lastModified() }
                ?.map {
                    FileVersionSnapshot(
                        versionId = it.name,
                        timestamp = it.lastModified(),
                        sizeBytes = it.length()
                    )
                }
                ?: emptyList()
        }

    suspend fun readFileSnapshotContent(projectId: String, relativePath: String, versionId: String): String =
        withContext(Dispatchers.IO) {
            val safeVer = versionId.substringAfterLast('/')
            val dir = historyDirFor(projectId, relativePath)
            val snap = File(dir, safeVer)
            if (!snap.exists() || !snap.isFile) return@withContext ""
            runCatching { snap.readText(Charsets.UTF_8).take(16_000) }.getOrDefault("")
        }

    suspend fun restoreFileSnapshot(projectId: String, relativePath: String, versionId: String): Boolean =
        withContext(Dispatchers.IO) {
            val dir = historyDirFor(projectId, relativePath)
            val snap = File(dir, versionId.substringAfterLast('/'))
            if (!snap.exists()) return@withContext false
            val target = resolveSafe(projectId, relativePath)
            target.parentFile?.mkdirs()
            snap.copyTo(target, overwrite = true)
            true
        }

    suspend fun getProjectStorageBytes(projectId: String): Long = withContext(Dispatchers.IO) {
        getProjectDir(projectId).walkTopDown()
            .filter { it.isFile && !it.path.contains(".aibuilder_") }
            .sumOf { it.length() }
    }

    suspend fun duplicateProjectFiles(srcProjectId: String, dstProjectId: String) =
        withContext(Dispatchers.IO) {
            val src = getProjectDir(srcProjectId)
            val dst = getProjectDir(dstProjectId)
            src.walkTopDown()
                .filter { !it.path.contains(".aibuilder_") }
                .forEach { file ->
                    val rel = file.relativeTo(src).path
                    if (rel.isEmpty()) return@forEach
                    val target = File(dst, rel)
                    if (file.isDirectory) target.mkdirs() else {
                        target.parentFile?.mkdirs()
                        file.copyTo(target, overwrite = true)
                    }
                }
        }

    suspend fun deleteProjectWorkspace(projectId: String) = withContext(Dispatchers.IO) {
        getProjectDir(projectId).deleteRecursively()
    }

    private fun isSensitiveExportFile(relativePath: String): Boolean {
        val fileName = relativePath.substringAfterLast('/').lowercase()
        if (fileName == ".env.example") return false
        return fileName == ".env" ||
            fileName.startsWith(".env.") ||
            fileName == "local.properties" ||
            fileName == "signing.properties" ||
            fileName == "secrets.properties" ||
            fileName.endsWith(".jks") ||
            fileName.endsWith(".keystore") ||
            fileName.endsWith(".p12") ||
            fileName.endsWith(".p8") ||
            fileName.endsWith(".pfx") ||
            fileName.endsWith(".pem") ||
            fileName.endsWith(".key")
    }

    suspend fun exportProjectZip(projectId: String, outputStream: OutputStream): Int =
        withContext(Dispatchers.IO) {
            val root = getProjectDir(projectId)
            var fileCount = 0
            ZipOutputStream(BufferedOutputStream(outputStream)).use { zip ->
                root.walkTopDown()
                    .filter { it.isFile && !it.path.contains(".aibuilder_") }
                    .forEach { file ->
                        val rel = file.relativeTo(root).path.replace(File.separatorChar, '/')
                        // Never export raw secrets, keystores, or local properties
                        if (isSensitiveExportFile(rel)) return@forEach
                        zip.putNextEntry(ZipEntry(rel))
                        file.inputStream().use { input -> input.copyTo(zip) }
                        zip.closeEntry()
                        fileCount++
                    }
            }
            fileCount
        }

    suspend fun importProjectZip(projectId: String, inputStream: InputStream): Int =
        withContext(Dispatchers.IO) {
            val root = getProjectDir(projectId)
            val rootCanonical = root.canonicalPath
            val maxEntries = 2_000
            val maxEntryBytes = 16L * 1024L * 1024L
            val maxTotalBytes = 64L * 1024L * 1024L
            var imported = 0
            var totalBytes = 0L
            val buffer = ByteArray(8192)
            ZipInputStream(BufferedInputStream(inputStream)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null && imported < maxEntries && totalBytes < maxTotalBytes) {
                    val safeEntryName = entry.name.replace('\\', '/').trimStart('/')
                    val isSafeName = safeEntryName.isNotEmpty() &&
                        !safeEntryName.contains('\u0000') &&
                        !safeEntryName.startsWith(".aibuilder_") &&
                        !safeEntryName.contains("/.aibuilder_") &&
                        !safeEntryName.startsWith(".git/")
                    if (!entry.isDirectory && isSafeName) {
                        val target = File(root, safeEntryName)
                        if (target.canonicalPath.startsWith("$rootCanonical${File.separator}")) {
                            target.parentFile?.mkdirs()
                            var entryBytes = 0L
                            var exceededLimit = false
                            target.outputStream().use { out ->
                                while (true) {
                                    val read = zip.read(buffer)
                                    if (read <= 0) break
                                    entryBytes += read
                                    totalBytes += read
                                    if (entryBytes > maxEntryBytes || totalBytes > maxTotalBytes) {
                                        exceededLimit = true
                                        break
                                    }
                                    out.write(buffer, 0, read)
                                }
                            }
                            if (exceededLimit) {
                                target.delete()
                            } else {
                                imported++
                            }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            imported
        }

    suspend fun createInternalBackup(projectId: String, projectName: String): File =
        withContext(Dispatchers.IO) {
            val safeName = projectName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val backupFile = File(backupsRoot, "${safeName}_${System.currentTimeMillis()}.zip")
            backupFile.outputStream().use { out -> exportProjectZip(projectId, out) }
            backupFile
        }

    suspend fun writeInternalMeta(projectId: String, fileName: String, content: String) =
        withContext(Dispatchers.IO) {
            val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val metaDir = File(getProjectDir(projectId), ".aibuilder_meta").apply { mkdirs() }
            File(metaDir, safeName).writeText(content, Charsets.UTF_8)
        }

    suspend fun readInternalMeta(projectId: String, fileName: String): String =
        withContext(Dispatchers.IO) {
            val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val target = File(File(getProjectDir(projectId), ".aibuilder_meta"), safeName)
            if (!target.exists() || !target.isFile) "" else runCatching { target.readText(Charsets.UTF_8) }.getOrDefault("")
        }
}
