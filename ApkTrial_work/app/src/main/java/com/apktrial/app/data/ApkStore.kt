package com.apktrial.app.data

import android.content.Context
import android.system.Os
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class ApkStore(context: Context) {
    private val apkDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "apks").apply {
        check(isDirectory || mkdirs()) { "Cannot create APK storage directory" }
    }

    fun listApks(): List<ApkEntry> {
        return apkDir.listFiles { file -> file.isFile && file.extension.equals("apk", ignoreCase = true) }
            ?.map { file -> ApkEntry(file.name, file.absolutePath, file.length(), file.lastModified()) }
            ?.sortedByDescending { it.createdAt }
            ?: emptyList()
    }

    /** Extracts the first APK from a GitHub artifact without trusting archive-controlled paths. */
    fun extractApkFromArtifactZip(zipBytes: ByteArray, fileName: String): ApkEntry? {
        require(zipBytes.isNotEmpty()) { "Downloaded artifact is empty" }
        require(zipBytes.size.toLong() <= MAX_ARTIFACT_ZIP_BYTES) { "Artifact archive is too large" }

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entryCount = 0
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                require(entryCount <= MAX_ARTIFACT_ENTRIES) { "Artifact contains too many entries" }

                if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                    val sourceName = fileName.takeIf { it.isNotBlank() }
                        ?: entry.name.substringAfterLast('/').substringBeforeLast('.', "")
                    val finalName = safeApkFileName(sourceName)
                    val destination = File(apkDir, finalName)
                    require(destination.canonicalFile.parentFile == apkDir.canonicalFile) { "Unsafe APK output path" }

                    val tempFile = File(apkDir, ".${finalName}.${System.nanoTime()}.part")
                    var copiedBytes = 0L
                    try {
                        FileOutputStream(tempFile).use { output ->
                            val prefix = ByteArray(4)
                            var prefixCount = 0
                            while (prefixCount < prefix.size) {
                                val read = zis.read(prefix, prefixCount, prefix.size - prefixCount)
                                if (read < 0) break
                                prefixCount += read
                            }
                            require(prefixCount >= 4 && prefix[0] == 'P'.code.toByte() && prefix[1] == 'K'.code.toByte()) {
                                "Artifact entry is not a valid ZIP-based APK"
                            }
                            output.write(prefix, 0, prefixCount)
                            copiedBytes += prefixCount

                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val read = zis.read(buffer)
                                if (read < 0) break
                                copiedBytes += read
                                require(copiedBytes <= MAX_APK_BYTES) { "APK entry is too large" }
                                output.write(buffer, 0, read)
                            }
                            output.fd.sync()
                        }

                        // Atomic same-filesystem replacement: a failed download never leaves a truncated APK.
                        Os.rename(tempFile.absolutePath, destination.absolutePath)
                        return ApkEntry(destination.name, destination.absolutePath, destination.length(), destination.lastModified())
                    } finally {
                        if (tempFile.exists()) tempFile.delete()
                    }
                }
                zis.closeEntry()
            }
        }
        return null
    }

    /** Добавляет локально собранный APK в хранилище APK атомарно и возвращает запись. */
    fun importApk(source: File, displayName: String, deleteSource: Boolean = false): ApkEntry {
        require(source.isFile && source.length() > 0L) { "Собранный APK не найден: ${source.path}" }
        val finalName = safeApkFileName(displayName)
        val destination = File(apkDir, finalName)
        require(destination.canonicalFile.parentFile == apkDir.canonicalFile) { "Unsafe APK output path" }
        val tempFile = File(apkDir, ".$finalName.${System.nanoTime()}.part")
        try {
            source.inputStream().use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, 64 * 1024)
                    output.fd.sync()
                }
            }
            if (destination.exists()) destination.delete()
            Os.rename(tempFile.absolutePath, destination.absolutePath)
            if (deleteSource) source.delete()
            return ApkEntry(destination.name, destination.absolutePath, destination.length(), destination.lastModified())
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    fun delete(path: String) {
        val candidate = File(path).canonicalFile
        if (candidate.parentFile == apkDir.canonicalFile && candidate.extension.equals("apk", ignoreCase = true)) {
            candidate.delete()
        }
    }

    private fun safeApkFileName(rawName: String): String {
        val leaf = rawName.substringAfterLast('/').substringAfterLast('\\').trim()
        val withoutExtension = if (leaf.endsWith(".apk", ignoreCase = true)) leaf.dropLast(4) else leaf
        val safeBase = withoutExtension
            .replace(Regex("[^\\p{L}\\p{N}._ -]+"), "_")
            .trim()
            .trim('.', ' ', '_', '-')
            .take(MAX_FILE_NAME_LENGTH)
            .ifBlank { "built-apk" }
        return "$safeBase.apk"
    }

    private companion object {
        const val MAX_ARTIFACT_ENTRIES = 20_000
        const val MAX_ARTIFACT_ZIP_BYTES = 256L * 1024L * 1024L
        const val MAX_APK_BYTES = 512L * 1024L * 1024L
        const val MAX_FILE_NAME_LENGTH = 90
    }
}
