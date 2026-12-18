package com.apktrial.app.data.toolchain

import android.content.Context
import java.io.File
import java.security.MessageDigest

object BuildCache {
    private fun cacheDir(context: Context): File = File(context.filesDir, "build-cache").apply { mkdirs() }
    private fun depsFile(context: Context): File = File(cacheDir(context), "dependencies.json")
    private fun structureFile(context: Context): File = File(cacheDir(context), "structure.map")
    private fun historyDir(context: Context): File = File(cacheDir(context), "build_history").apply { mkdirs() }

    fun sha256(file: File): String {
        if (!file.isFile) return ""
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun writeDependencies(context: Context, files: List<File>) {
        val sb = StringBuilder()
        sb.append("{\n")
        files.forEachIndexed { index, f ->
            sb.append("  \"${f.name}\": \"${sha256(f)}\"")
            if (index < files.lastIndex) sb.append(",")
            sb.append("\n")
        }
        sb.append("}\n")
        depsFile(context).writeText(sb.toString(), Charsets.UTF_8)
    }

    fun writeStructure(context: Context, projectDir: File) {
        val lines = projectDir.walkTopDown()
            .filter { it.isFile && !it.path.contains("/build/") && !it.path.contains("/.gradle/") }
            .map { "${it.relativeTo(projectDir).invariantSeparatorsPath}=${sha256(it)}" }
            .sorted()
        structureFile(context).writeText(lines.joinToString("\n"), Charsets.UTF_8)
    }

    fun changedFiles(context: Context, projectDir: File): List<String> {
        val previous = structureFile(context).takeIf { it.isFile }?.readLines().orEmpty()
            .associate { line -> val p = line.substringBefore("="); p to line.substringAfter("=", "") }
        val current = projectDir.walkTopDown()
            .filter { it.isFile && !it.path.contains("/build/") && !it.path.contains("/.gradle/") }
            .associate { it.relativeTo(projectDir).invariantSeparatorsPath to sha256(it) }
        val changed = mutableListOf<String>()
        for ((path, hash) in current) {
            if (previous[path] != hash) changed.add(path)
        }
        for (path in previous.keys) {
            if (path !in current) changed.add(path)
        }
        return changed
    }

    fun saveBuildHistory(context: Context, logText: String) {
        val dir = historyDir(context)
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() }?.toMutableList() ?: mutableListOf()
        val next = File(dir, "build_${System.currentTimeMillis()}.log")
        next.writeText(logText, Charsets.UTF_8)
        val all = (listOf(next) + files).sortedByDescending { it.lastModified() }
        all.drop(5).forEach { it.delete() }
    }
}