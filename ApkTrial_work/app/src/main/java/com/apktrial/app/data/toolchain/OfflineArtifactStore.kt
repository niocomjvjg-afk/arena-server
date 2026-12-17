package com.apktrial.app.data.toolchain

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Stores the offline artifacts supplied for ApkTrial inside the installed app's private files.
 * Raw JVM JARs and candidate AARs are deliberately kept separate from executable DEX tools.
 * This class does not pretend that a desktop JAR can be loaded directly by Android.
 */
object OfflineArtifactStore {
    private const val ASSET_ROOT = "offline-artifacts"
    private const val MANIFEST_NAME = "ARTIFACT_MANIFEST.json"
    private const val VERSION_MARKER = ".installed-manifest-sha256"

    data class Report(
        val installed: Boolean,
        val rawKotlinCompilerPresent: Boolean,
        val composeCompilerPresent: Boolean,
        val candidateDependencyCount: Int,
        val message: String,
        val candidateComposeCompilerVersion: String? = null
    )

    private data class Artifact(
        val path: String,
        val size: Long,
        val sha256: String,
        val role: String
    )

    fun directory(context: Context): File = File(context.filesDir, "offline-artifacts")

    /** Installs embedded files once, validates SHA-256, and publishes atomically. No network. */
    @Synchronized
    fun ensureInstalled(context: Context): Report {
        val manifestBytes = context.assets.open("$ASSET_ROOT/$MANIFEST_NAME").use { it.readBytes() }
        val manifestHash = sha256(manifestBytes)
        val root = directory(context)
        if (isInstalled(root, manifestHash)) return report(root, true)

        val json = JSONObject(String(manifestBytes, Charsets.UTF_8))
        val artifactsJson = json.optJSONArray("artifacts")
            ?: throw IllegalStateException("В offline-манифесте отсутствует список artifacts")
        val artifacts = ArrayList<Artifact>(artifactsJson.length())
        for (index in 0 until artifactsJson.length()) {
            val item = artifactsJson.getJSONObject(index)
            val relative = item.getString("path")
            require(isSafeRelativePath(relative)) { "Недопустимый путь в offline-манифесте: $relative" }
            artifacts += Artifact(
                path = relative,
                size = item.getLong("size"),
                sha256 = item.getString("sha256"),
                role = item.optString("role")
            )
        }

        val parent = context.filesDir
        val staging = File(parent, "offline-artifacts-stage-${System.nanoTime()}")
        val backup = File(parent, "offline-artifacts-backup-${System.nanoTime()}")
        check(staging.mkdirs()) { "Не удалось создать временную папку offline-artifacts" }
        try {
            for (artifact in artifacts) {
                val output = File(staging, artifact.path)
                val canonicalRoot = staging.canonicalFile.path + File.separator
                check(output.canonicalPath.startsWith(canonicalRoot)) { "Путь выходит за папку offline-artifacts" }
                output.parentFile?.mkdirs()
                val digest = MessageDigest.getInstance("SHA-256")
                var copied = 0L
                context.assets.open("$ASSET_ROOT/${artifact.path}").use { input ->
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
                check(copied == artifact.size) { "Размер ${artifact.path}: $copied, ожидалось ${artifact.size}" }
                check(actualHash.equals(artifact.sha256, ignoreCase = true)) { "SHA-256 не совпал: ${artifact.path}" }
            }
            File(staging, MANIFEST_NAME).writeBytes(manifestBytes)
            File(staging, VERSION_MARKER).writeText(manifestHash, Charsets.UTF_8)
            if (root.exists()) check(root.renameTo(backup)) { "Не удалось сохранить предыдущий offline-пакет" }
            if (!staging.renameTo(root)) {
                if (backup.exists()) backup.renameTo(root)
                error("Не удалось опубликовать offline-пакет")
            }
            backup.deleteRecursively()
            return report(root, true)
        } catch (error: Throwable) {
            staging.deleteRecursively()
            if (!root.exists() && backup.exists()) backup.renameTo(root)
            throw error
        }
    }

    fun inspect(context: Context): Report {
        val root = directory(context)
        val marker = File(root, VERSION_MARKER)
        if (!marker.isFile) return Report(false, false, false, 0, "Офлайн-артефакты ещё не установлены")
        val installed = try {
            val installedManifest = File(root, MANIFEST_NAME)
            installedManifest.isFile && isInstalled(root, sha256(installedManifest.readBytes()))
        } catch (_: Exception) {
            false
        }
        return report(root, installed)
    }

    private fun isInstalled(root: File, manifestHash: String): Boolean {
        val marker = File(root, VERSION_MARKER)
        if (!marker.isFile || marker.readText(Charsets.UTF_8) != manifestHash) return false
        return try {
            val json = JSONObject(File(root, MANIFEST_NAME).readText(Charsets.UTF_8))
            val list = json.getJSONArray("artifacts")
            for (index in 0 until list.length()) {
                val item = list.getJSONObject(index)
                val relative = item.getString("path")
                if (!isSafeRelativePath(relative)) return false
                val file = File(root, relative)
                if (!file.isFile || file.length() != item.getLong("size")) return false
                if (!sha256(file).equals(item.getString("sha256"), ignoreCase = true)) return false
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun report(root: File, installed: Boolean): Report {
        val manifest = File(root, MANIFEST_NAME)
        val json = JSONObject(manifest.readText(Charsets.UTF_8))
        val list = json.optJSONArray("artifacts") ?: return Report(installed, false, false, 0, "Некорректный манифест")
        var compiler = false
        var compose = false
        var candidates = 0
        var composeCandidate: String? = null
        for (index in 0 until list.length()) {
            val item = list.getJSONObject(index)
            val path = item.getString("path")
            val file = File(root, path)
            if (!file.isFile || file.length() != item.getLong("size")) continue
            if (path == "kotlin/kotlin-compiler-embeddable-1.9.0.jar") compiler = true
            if (path == "compose/compiler-1.5.1.jar") compose = true
            when (item.optString("role")) {
                "candidate-dependency" -> candidates++
                "candidate-compose-compiler" -> {
                    composeCandidate = Regex("compiler-(\\d+\\.\\d+\\.\\d+)\\.jar")
                        .find(File(path).name)?.groupValues?.get(1)
                }
            }
        }
        val status = when {
            !installed -> "Офлайн-артефакты не установлены"
            compiler && !compose && composeCandidate != null -> "Kotlin Compiler JAR встроен; Compose Compiler $composeCandidate сохранён как кандидат и не активирован из-за несовпадения версии Kotlin"
            compiler && !compose -> "Kotlin Compiler JAR встроен; Compose Compiler отсутствует, полная сборка исходников не готова"
            compiler && compose -> "Компиляторы найдены; требуется проверка Android runner и classpath"
            else -> "Офлайн-пакет установлен не полностью"
        }
        return Report(installed, compiler, compose, candidates, status, composeCandidate)
    }

    private fun isSafeRelativePath(path: String): Boolean =
        path.isNotBlank() && !path.startsWith("/") && !path.contains('\\') &&
            path.split('/').none { it.isBlank() || it == "." || it == ".." }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
