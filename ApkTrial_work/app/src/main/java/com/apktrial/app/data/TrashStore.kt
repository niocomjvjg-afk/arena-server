package com.apktrial.app.data

import android.content.Context
import java.io.File

class TrashStore(context: Context) {
    val dir: File = File(context.filesDir, "trash").apply { mkdirs() }
    private val retentionMillis = 5L * 24L * 60L * 60L * 1000L

    fun list(): List<TrashItem> {
        purgeExpired()
        return dir.listFiles { file -> file.isFile }
            ?.mapNotNull { file ->
                val parsed = parseName(file.name) ?: return@mapNotNull null
                TrashItem(
                    id = file.name,
                    name = parsed.second,
                    kind = parsed.first,
                    deletedAtMillis = parsed.third,
                    sizeBytes = file.length(),
                    localPath = file.absolutePath
                )
            }
            ?.sortedByDescending { it.deletedAtMillis }
            ?: emptyList()
    }

    fun moveApk(file: File, displayName: String): TrashItem? {
        if (!file.isFile) return null
        val target = File(dir, encodeName(TrashKind.APK, displayName))
        if (target.exists()) target.delete()
        val moved = file.renameTo(target) || runCatching {
            file.copyTo(target, overwrite = true)
            file.delete()
        }.isSuccess
        if (!moved || !target.isFile) return null
        val parsed = parseName(target.name) ?: return null
        return TrashItem(target.name, parsed.second, TrashKind.APK, parsed.third, target.length(), target.absolutePath)
    }

    fun moveProject(bytes: ByteArray, displayName: String): TrashItem? {
        val name = if (displayName.endsWith(".zip", true)) displayName else "$displayName.zip"
        val target = File(dir, encodeName(TrashKind.PROJECT, name))
        return runCatching {
            target.writeBytes(bytes)
            val parsed = parseName(target.name) ?: return null
            TrashItem(target.name, parsed.second, TrashKind.PROJECT, parsed.third, target.length(), target.absolutePath)
        }.getOrNull()
    }

    fun restoreApk(item: TrashItem, destinationDir: File): File? {
        val source = File(item.localPath)
        if (!source.isFile) return null
        destinationDir.mkdirs()
        val destination = File(destinationDir, item.name.substringAfterLast('/').substringAfterLast('\\'))
        if (destination.exists()) destination.delete()
        val moved = source.renameTo(destination) || runCatching {
            source.copyTo(destination, overwrite = true)
            source.delete()
        }.isSuccess
        return if (moved && destination.isFile) destination else null
    }

    fun readProject(item: TrashItem): ByteArray? {
        val file = File(item.localPath)
        return if (file.isFile) file.readBytes() else null
    }

    fun delete(item: TrashItem) {
        val file = File(item.localPath)
        if (file.isFile) file.delete()
    }

    fun purgeExpired() {
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { file ->
            val parsed = parseName(file.name)
            if (parsed == null || now - parsed.third >= retentionMillis) file.delete()
        }
    }

    private fun encodeName(kind: TrashKind, name: String): String {
        val leaf = name.substringAfterLast('/').substringAfterLast('\\').trim()
        val safe = leaf.replace(Regex("[^\\p{L}\\p{N}._ -]+"), "_").take(80).ifBlank { "item" }
        return "${kind.name.lowercase()}_${System.currentTimeMillis()}__$safe"
    }

    private fun parseName(fileName: String): Triple<TrashKind, String, Long>? {
        val kind = when {
            fileName.startsWith("apk_") -> TrashKind.APK
            fileName.startsWith("project_") -> TrashKind.PROJECT
            else -> return null
        }
        val rest = fileName.substringAfter('_')
        val timestamp = rest.substringBefore("__").toLongOrNull() ?: return null
        val name = rest.substringAfter("__", rest)
        return Triple(kind, name, timestamp)
    }
}
