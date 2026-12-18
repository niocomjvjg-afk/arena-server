package com.apktrial.app.ai

import java.io.File


class AiWorkspace(root: File) {
    private val rootDir: File = root.apply { mkdirs() }.canonicalFile


    fun resolve(relative: String): File? {
        val clean = relative.trim().replace('\\', '/').trimEnd('/')
        if (clean.startsWith("/") || clean.contains('\u0000')) return null
        if (clean.split('/').any { it == ".." }) return null
        val file = if (clean.isEmpty() || clean == ".") rootDir else File(rootDir, clean)
        val canonical = file.canonicalFile
        val inside = canonical == rootDir || canonical.path.startsWith(rootDir.path + File.separator)
        return if (inside) canonical else null
    }

    fun read(relative: String, maxChars: Int = 20_000): String {
        val f = resolve(relative) ?: return "ERROR: недопустимый путь: $relative"
        if (!f.isFile) return "ERROR: файла нет: $relative"
        val text = f.readText(Charsets.UTF_8)
        return if (text.length > maxChars) text.take(maxChars) + "\n...[обрезано]" else text
    }

    fun list(relative: String): String {
        val dir = resolve(relative) ?: return "ERROR: недопустимый путь: $relative"
        if (!dir.isDirectory) return "ERROR: папки нет: $relative"
        val entries = dir.walkTopDown()
            .maxDepth(3)
            .filter { it != dir }
            .sortedBy { it.path }
            .map { f ->
                val rel = f.relativeTo(rootDir).path
                if (f.isDirectory) "$rel/" else rel
            }
            .toList()
        return if (entries.isEmpty()) "(пусто)" else entries.joinToString("\n")
    }

    fun write(relative: String, content: String): String {
        val f = resolve(relative) ?: return "ERROR: недопустимый путь: $relative"
        if (f == rootDir) return "ERROR: нельзя записать в корень папки"
        f.parentFile?.mkdirs()
        f.writeText(content, Charsets.UTF_8)
        return "OK: записано ${f.relativeTo(rootDir).path} (${content.length} симв.)"
    }

    fun patch(relative: String, search: String, replace: String): String {
        val f = resolve(relative) ?: return "ERROR: недопустимый путь: $relative"
        if (!f.isFile) return "ERROR: файла нет: $relative"
        val text = f.readText(Charsets.UTF_8)
        if (!text.contains(search)) return "ERROR: фрагмент не найден в $relative"
        f.writeText(text.replace(search, replace), Charsets.UTF_8)
        return "OK: файл ${f.relativeTo(rootDir).path} обновлён (patch)"
    }

    fun delete(relative: String): String {
        val f = resolve(relative) ?: return "ERROR: недопустимый путь: $relative"
        if (f == rootDir) return "ERROR: нельзя удалить корень папки"
        if (!f.exists()) return "ERROR: нет такого файла: $relative"
        return if (f.deleteRecursively()) "OK: удалено $relative" else "ERROR: не удалось удалить $relative"
    }


    fun hasProject(folder: String = "project"): Boolean = resolve(folder)?.isDirectory == true


    fun unpackZip(zipBytes: ByteArray, folder: String): Boolean {
        val target = resolve(folder) ?: return false
        if (target == rootDir) return false
        target.deleteRecursively()
        target.mkdirs()
        java.util.zip.ZipInputStream(zipBytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val out = resolve("$folder/${entry.name}")
                if (out != null && !entry.isDirectory && out.path.startsWith(target.path + File.separator)) {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zip.copyTo(it) }
                }
                zip.closeEntry()
            }
        }
        return true
    }


    fun packZip(folder: String): ByteArray? {
        val dir = resolve(folder)?.takeIf { it.isDirectory } ?: return null
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            dir.walkTopDown()
                .onEnter { d -> d.name != "build" && d.name != ".gradle" }
                .filter { it.isFile }
                .forEach { f ->
                    zip.putNextEntry(java.util.zip.ZipEntry(f.relativeTo(dir).path.replace('\\', '/')))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
        }
        return bytes.toByteArray()
    }
}
