package com.apktrial.app.data.toolchain

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest


object OfflineBundle {
    const val DIR_NAME = "kotlin-toolchain"
    const val MANIFEST = "PACK_MANIFEST.json"
    private const val ASSET_DIR = "kotlin-toolchain"
    private const val MARKER = ".installed-manifest-sha256"

    data class Problem(val file: String, val reason: String)

    fun dir(context: Context): File = File(context.filesDir, DIR_NAME)

    @Synchronized
    fun ensureInstalled(context: Context): List<Problem> {
        val base = dir(context)
        val manifestBytes = try {
            context.assets.open("$ASSET_DIR/$MANIFEST").use { it.readBytes() }
        } catch (error: Exception) {
            return listOf(Problem(MANIFEST, "встроенный пакет Kotlin toolchain не найден: ${error.message}"))
        }
        val manifestHash = sha256(manifestBytes)
        val marker = File(base, MARKER)
        if (marker.isFile && marker.readText(Charsets.UTF_8).trim() == manifestHash && verifyQuick(context)) {
            return emptyList()
        }
        val parent = context.filesDir
        val staging = File(parent, "kotlin-toolchain-stage-${System.nanoTime()}")
        val backup = File(parent, "kotlin-toolchain-backup-${System.nanoTime()}")
        if (!staging.mkdirs()) return listOf(Problem(MANIFEST, "не удалось создать временную папку"))
        try {
            val json = JSONObject(String(manifestBytes, Charsets.UTF_8))
            val list = json.optJSONArray("artifacts") ?: return listOf(Problem(MANIFEST, "в манифесте нет списка файлов"))
            val stagingRoot = staging.canonicalFile.path + File.separator
            for (index in 0 until list.length()) {
                val item = list.getJSONObject(index)
                val name = item.getString("file")
                val expectedSize = item.getLong("size")
                val expectedHash = item.getString("sha256")
                if (name.isBlank() || name.contains('/') || name.contains('\\') || name.contains("..")) {
                    return listOf(Problem(name, "недопустимое имя файла"))
                }
                val output = File(staging, name)
                if (!output.canonicalPath.startsWith(stagingRoot)) return listOf(Problem(name, "небезопасный путь"))
                var copied = 0L
                val digest = MessageDigest.getInstance("SHA-256")
                context.assets.open("$ASSET_DIR/$name").use { input ->
                    output.outputStream().buffered(64 * 1024).use { stream ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            stream.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            copied += count
                        }
                    }
                }
                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                if (copied != expectedSize) return listOf(Problem(name, "размер $copied ≠ $expectedSize"))
                if (!actualHash.equals(expectedHash, ignoreCase = true)) return listOf(Problem(name, "контрольная сумма не совпала"))
            }
            File(staging, MANIFEST).writeBytes(manifestBytes)
            File(staging, MARKER).writeText(manifestHash, Charsets.UTF_8)
            if (base.exists() && !base.renameTo(backup)) return listOf(Problem(MANIFEST, "не удалось обновить старый пакет"))
            if (!staging.renameTo(base)) {
                if (backup.exists()) backup.renameTo(base)
                return listOf(Problem(MANIFEST, "не удалось установить пакет"))
            }
            backup.deleteRecursively()
            return emptyList()
        } catch (error: Exception) {
            staging.deleteRecursively()
            if (!base.exists() && backup.exists()) backup.renameTo(base)
            return listOf(Problem(MANIFEST, "установка не удалась: ${error.message}"))
        }
    }

    // Fast startup check: sizes only. Full SHA-256 is checked on install or on mismatch.
    private fun verifyQuick(context: Context): Boolean {
        val base = dir(context)
        val manifest = File(base, MANIFEST)
        if (!manifest.isFile) return false
        return try {
            val json = JSONObject(manifest.readText(Charsets.UTF_8))
            val list = json.optJSONArray("artifacts") ?: return false
            for (i in 0 until list.length()) {
                val item = list.getJSONObject(i)
                val file = File(base, item.getString("file"))
                if (!file.isFile || file.length() != item.getLong("size")) return false
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun verify(context: Context): List<Problem> {
        val base = dir(context)
        val manifest = File(base, MANIFEST)
        if (!manifest.isFile) return listOf(Problem(MANIFEST, "пакет не установлен"))
        val problems = mutableListOf<Problem>()
        val json = try {
            JSONObject(manifest.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            return listOf(Problem(MANIFEST, "манифест повреждён: ${e.message}"))
        }
        val list = json.optJSONArray("artifacts") ?: return listOf(Problem(MANIFEST, "в манифесте нет списка файлов"))
        for (i in 0 until list.length()) {
            val item = list.getJSONObject(i)
            val name = item.getString("file")
            val expectedSize = item.getLong("size")
            val expectedHash = item.getString("sha256")
            val file = File(base, name)
            when {
                !file.isFile -> problems += Problem(name, "файл отсутствует")
                file.length() != expectedSize -> problems += Problem(name, "размер ${file.length()} ≠ $expectedSize")
                sha256(file) != expectedHash -> problems += Problem(name, "контрольная сумма не совпала")
            }
        }
        return problems
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
