package com.apktrial.app.data

import com.google.gson.GsonBuilder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Распаковка APK в папку проекта внутри ApkTrial Workspace/Unpacked.
 *
 * Что делает:
 *  - сохраняет все файлы APK без изменений в original/ (включая classes*.dex и res/);
 *  - декодирует бинарный AndroidManifest.xml в обычный текстовый XML;
 *  - пишет SHA256SUMS.txt и provenance.json — хэши каждого файла и APK целиком,
 *    чтобы позже можно было проверить, что проект соответствует исходному APK.
 *
 * Чего НЕ делает: не превращает classes*.dex в smali или Java. Такое декомпилирование
 * требует отдельного движка (baksmali / jadx) и отдельной проверки повторной сборки.
 * Поэтому результат — это точная распаковка и основа для анализа, а не готовый
 * исходный код, который гарантированно соберётся в тот же APK.
 */
object ApkImporter {

    data class UnpackResult(
        val projectDir: File,
        val entryCount: Int,
        val manifestDecoded: Boolean
    )

    fun unpack(apk: File, outRoot: File): UnpackResult {
        require(apk.isFile) { "APK not found: ${apk.name}" }
        outRoot.mkdirs()
        val rootCanonical = outRoot.canonicalFile
        val projectDir = File(rootCanonical, LocalWorkspace.safeName(apk.nameWithoutExtension))
        require(projectDir.canonicalPath.startsWith(rootCanonical.path + File.separator)) { "Unsafe project path" }
        val stagingDir = File(rootCanonical, ".${projectDir.name}.importing-${System.nanoTime()}")
        require(stagingDir.canonicalPath.startsWith(rootCanonical.path + File.separator)) { "Unsafe staging path" }
        check(stagingDir.mkdirs()) { "Cannot create temporary import directory" }
        val originalDir = File(stagingDir, "original").apply { mkdirs() }

        try {
            val sums = StringBuilder()
            var entryCount = 0
            var totalUnpackedBytes = 0L
            var manifestDecoded = false
            val entries = ArrayList<Map<String, Any>>()
            val seenPaths = HashSet<String>()

            ZipFile(apk).use { zip ->
                val all = zip.entries()
                while (all.hasMoreElements()) {
                    val entry = all.nextElement()
                    entryCount++
                    require(entryCount <= MAX_ENTRIES) { "APK contains too many entries" }
                    val normalizedName = entry.name.replace('\\', '/').split('/')
                        .filter { it.isNotEmpty() && it != "." }.joinToString("/")
                    require(seenPaths.add(normalizedName)) { "APK contains a duplicate path: $normalizedName" }
                    val target = safeChild(originalDir, entry.name)
                        ?: throw IllegalArgumentException("APK contains an unsafe path: ${entry.name}")
                    if (entry.isDirectory) continue
                    if (entry.size > MAX_ENTRY_BYTES) throw IllegalArgumentException("APK entry is too large: ${entry.name}")
                    target.parentFile?.mkdirs()
                    var entryBytes = 0L
                    val entryDigest = MessageDigest.getInstance("SHA-256")
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                entryBytes += read
                                totalUnpackedBytes += read
                                require(entryBytes <= MAX_ENTRY_BYTES) { "APK entry is too large: ${entry.name}" }
                                require(totalUnpackedBytes <= MAX_TOTAL_UNPACKED_BYTES) { "APK expands beyond the allowed size" }
                                entryDigest.update(buffer, 0, read)
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                    
                    val hash = entryDigest.digest().joinToString("") { "%02x".format(it) }
                    sums.append(hash).append("  ").append(entry.name).append('\n')
                    entries.add(mapOf("path" to entry.name, "size" to target.length(), "sha256" to hash))

                    if (entry.name == "AndroidManifest.xml") {
                        manifestDecoded = runCatching {
                            File(stagingDir, "AndroidManifest.xml").writeText(AxmlDecoder.decode(target.readBytes()))
                        }.isSuccess
                    }
                }
            }

            File(stagingDir, "SHA256SUMS.txt").writeText(sums.toString())

            val provenance = mapOf(
                "source_apk" to apk.name,
                "source_size" to apk.length(),
                "source_sha256" to sha256(apk),
                "entry_count" to entryCount,
                "manifest_decoded" to manifestDecoded,
                "entries" to entries
            )
            File(stagingDir, "provenance.json").writeText(GsonBuilder().setPrettyPrinting().create().toJson(provenance))

            File(stagingDir, "README-UNPACK.txt").writeText(
                """
                ApkTrial — распаковка APK
                =========================
                Исходный файл: ${apk.name}
                Файлы APK лежат в original/ без изменений.
                AndroidManifest.xml декодирован в текст (если декодирование прошло — см. provenance.json).
                classes*.dex НЕ декомпилированы в smali/Java: это отдельный шаг.
                Повторная сборка и проверка совпадения с исходным APK на устройстве пока не реализованы.
                """.trimIndent() + "\n"
            )

            // Publish the new directory only after every file and checksum was written.
            // Keep the previous import until the replacement directory is ready.
            val backupDir = File(rootCanonical, ".${projectDir.name}.previous-${System.nanoTime()}")
            val hadPrevious = projectDir.exists()
            if (hadPrevious && !projectDir.renameTo(backupDir)) {
                throw IllegalStateException("Cannot preserve the previous APK import")
            }
            if (!stagingDir.renameTo(projectDir)) {
                if (hadPrevious) backupDir.renameTo(projectDir)
                throw IllegalStateException("Cannot publish the completed APK import")
            }
            if (hadPrevious) backupDir.deleteRecursively()
            return UnpackResult(projectDir, entryCount, manifestDecoded)
        } catch (e: Exception) {
            stagingDir.deleteRecursively()
            throw e
        }
    }

    /** Защита от zip-slip: имя записи не может выйти за пределы папки original/. */
    private fun safeChild(dir: File, entryName: String): File? {
        val normalized = entryName.replace('\\', '/')
        if (normalized.isBlank() || normalized.startsWith('/') || Regex("""^[A-Za-z]:""").containsMatchIn(normalized)) return null
        if (normalized.split('/').any { it == ".." }) return null
        val root = dir.canonicalFile
        val target = File(root, normalized).canonicalFile
        return if (target.path.startsWith(root.path + File.separator)) target else null
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private const val MAX_ENTRIES = 30_000
    private const val MAX_ENTRY_BYTES = 512L * 1024L * 1024L
    private const val MAX_TOTAL_UNPACKED_BYTES = 1024L * 1024L * 1024L

    /**
     * Декодер бинарного Android XML (AXML) в текст.
     * Формат: заголовок, таблица строк (UTF-8 или UTF-16), узлы начала/конца
     * пространства имён и элемента, атрибуты с типизированными значениями.
     */
    private object AxmlDecoder {
        private const val RES_XML_TYPE = 0x0003
        private const val RES_STRING_POOL = 0x0001
        private const val START_NAMESPACE = 0x0100
        private const val END_NAMESPACE = 0x0101
        private const val START_ELEMENT = 0x0102
        private const val END_ELEMENT = 0x0103
        private const val TYPE_REFERENCE = 0x01
        private const val TYPE_FLOAT = 0x04
        private const val TYPE_STRING = 0x03
        private const val TYPE_INT_DEC = 0x10
        private const val TYPE_INT_HEX = 0x11
        private const val TYPE_INT_BOOLEAN = 0x12
        private const val TYPE_INT_COLOR_ARGB8 = 0x1c

        fun decode(bytes: ByteArray): String {
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(u16(buf, 0) == RES_XML_TYPE) { "Not a binary XML file" }
            var pos = u16(buf, 2)
            var strings: List<String> = emptyList()
            val pendingNs = ArrayList<Pair<String, String>>()   // prefix to uri, ждут первого элемента
            val activeNs = ArrayList<Pair<String, String>>()    // все открытые пространства имён
            val out = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            var depth = 0
            val names = ArrayList<String>()

            while (pos + 8 <= bytes.size) {
                val type = u16(buf, pos)
                val chunkSize = u32(buf, pos + 4)
                if (chunkSize <= 0 || pos + chunkSize > bytes.size) break
                when (type) {
                    RES_STRING_POOL -> strings = readStringPool(buf, pos)
                    START_NAMESPACE -> {
                        val pair = str(strings, u32(buf, pos + 16)) to str(strings, u32(buf, pos + 20))
                        pendingNs.add(pair)
                        activeNs.add(pair)
                    }
                    END_NAMESPACE -> if (activeNs.isNotEmpty()) activeNs.removeAt(activeNs.size - 1)
                    START_ELEMENT -> {
                        val name = str(strings, u32(buf, pos + 20))
                        val attrStart = u16(buf, pos + 24)
                        val attrSize = u16(buf, pos + 26)
                        val attrCount = u16(buf, pos + 28)
                        val indent = "    ".repeat(depth)
                        out.append(indent).append('<').append(name)
                        for ((prefix, uri) in pendingNs) {
                            out.append(" xmlns:").append(prefix).append("=\"").append(escape(uri)).append('"')
                        }
                        pendingNs.clear()
                        for (i in 0 until attrCount) {
                            val a = pos + 16 + attrStart + i * attrSize
                            val nsUri = u32(buf, a)
                            val attrName = str(strings, u32(buf, a + 4))
                            val raw = u32(buf, a + 8)
                            val dataType = u8(buf, a + 15)
                            val data = u32(buf, a + 16)
                            val prefix = if (nsUri == -1) null else activeNs.lastOrNull { it.second == str(strings, nsUri) }?.first
                            val key = if (prefix.isNullOrEmpty()) attrName else "$prefix:$attrName"
                            out.append(' ').append(key).append("=\"")
                                .append(escape(attrValue(strings, raw, dataType, data))).append('"')
                        }
                        out.append(">\n")
                        names.add(name)
                        depth++
                    }
                    END_ELEMENT -> {
                        depth = (depth - 1).coerceAtLeast(0)
                        val name = if (names.isNotEmpty()) names.removeAt(names.size - 1) else str(strings, u32(buf, pos + 20))
                        out.append("    ".repeat(depth)).append("</").append(name).append(">\n")
                    }
                }
                pos += chunkSize
            }
            return out.toString()
        }

        private fun readStringPool(buf: ByteBuffer, pos: Int): List<String> {
            val count = u32(buf, pos + 8)
            val flags = u32(buf, pos + 16)
            val stringsStart = pos + u32(buf, pos + 20)
            val utf8 = (flags and 0x100) != 0
            return List(count) { i ->
                val offset = stringsStart + u32(buf, pos + 28 + i * 4)
                if (utf8) readUtf8(buf, offset) else readUtf16(buf, offset)
            }
        }

        private fun readUtf16(buf: ByteBuffer, start: Int): String {
            var p = start
            var len = u16(buf, p)
            p += 2
            if ((len and 0x8000) != 0) {
                len = ((len and 0x7FFF) shl 16) or u16(buf, p)
                p += 2
            }
            val chars = CharArray(len) { i -> buf.getChar(p + i * 2) }
            return String(chars)
        }

        private fun readUtf8(buf: ByteBuffer, start: Int): String {
            var p = start
            p = skipLength8(buf, p)            // длина в символах — не нужна для декодирования
            val byteLen = readLength8(buf, p)
            p = skipLength8(buf, p)
            val data = ByteArray(byteLen) { i -> buf.get(p + i) }
            return String(data, Charsets.UTF_8)
        }

        private fun readLength8(buf: ByteBuffer, p: Int): Int {
            val first = u8(buf, p)
            return if ((first and 0x80) != 0) ((first and 0x7F) shl 8) or u8(buf, p + 1) else first
        }

        private fun skipLength8(buf: ByteBuffer, p: Int): Int {
            return if ((u8(buf, p) and 0x80) != 0) p + 2 else p + 1
        }

        private fun attrValue(strings: List<String>, raw: Int, dataType: Int, data: Int): String {
            if (raw != -1) return str(strings, raw)
            return when (dataType) {
                TYPE_STRING -> str(strings, data)
                TYPE_REFERENCE -> String.format("@0x%08x", data)
                TYPE_INT_DEC -> data.toString()
                TYPE_INT_HEX -> String.format("0x%x", data)
                TYPE_INT_BOOLEAN -> if (data != 0) "true" else "false"
                TYPE_FLOAT -> java.lang.Float.intBitsToFloat(data).toString()
                TYPE_INT_COLOR_ARGB8 -> String.format("#%08x", data)
                else -> String.format("0x%x", data)
            }
        }

        private fun str(strings: List<String>, index: Int): String =
            if (index in strings.indices) strings[index] else ""

        private fun escape(value: String): String = value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

        private fun u8(buf: ByteBuffer, i: Int): Int = buf.get(i).toInt() and 0xFF
        private fun u16(buf: ByteBuffer, i: Int): Int = buf.getShort(i).toInt() and 0xFFFF
        private fun u32(buf: ByteBuffer, i: Int): Int = buf.getInt(i)
    }
}
