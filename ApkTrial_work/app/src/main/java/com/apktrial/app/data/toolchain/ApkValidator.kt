package com.apktrial.app.data.toolchain

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/**
 * Structural APK validation used after APK assembly and after signing.
 * Checks required entries, DEX magic, multidex numbering and ZIP alignment
 * from the real central directory and local file headers.
 */
object ApkValidator {

    data class Report(
        val entries: List<String>,
        val hasManifest: Boolean,
        val hasResourcesArsc: Boolean,
        val dexFiles: List<String>,
        val multidex: Boolean,
        val alignmentErrors: List<String>,
        val errors: List<String>
    ) {
        val valid: Boolean get() = errors.isEmpty() && alignmentErrors.isEmpty()
    }

    private val dexName = Regex("""classes(\d*)\.dex""")

    fun validate(apk: File, requireDex: Boolean = true): Report {
        val errors = ArrayList<String>()
        val entries = ArrayList<String>()
        if (!apk.isFile || apk.length() == 0L) {
            return Report(emptyList(), false, false, emptyList(), false, emptyList(), listOf("APK отсутствует или пуст"))
        }
        try {
            ZipFile(apk).use { zip ->
                val names = HashSet<String>()
                val iterator = zip.entries()
                while (iterator.hasMoreElements()) {
                    val entry = iterator.nextElement()
                    entries += entry.name
                    if (!names.add(entry.name)) errors += "Повторяющаяся запись ZIP: ${entry.name}"
                }
                val dex = entries.filter { dexName.matches(it) }.sortedBy { dexIndex(it) }
                if (requireDex && "classes.dex" !in dex) errors += "В APK нет classes.dex"
                if (dex.isNotEmpty() && dex.first() != "classes.dex") errors += "Нет classes.dex при наличии ${dex.first()}"
                // Multidex numbering must be contiguous: classes.dex, classes2.dex, classes3.dex...
                val expected = (0 until dex.size).map { index ->
                    if (index == 0) "classes.dex" else "classes${index + 1}.dex"
                }
                if (dex != expected) errors += "Некорректная нумерация multidex: ${dex.joinToString()}"
                for (name in dex) {
                    val entry = zip.getEntry(name)!!
                    zip.getInputStream(entry).use { input ->
                        val magic = ByteArray(8)
                        var read = 0
                        while (read < magic.size) {
                            val count = input.read(magic, read, magic.size - read)
                            if (count < 0) break
                            read += count
                        }
                        if (!isDexMagic(magic, read)) errors += "Некорректный DEX magic: $name"
                    }
                }
                if (zip.getEntry("AndroidManifest.xml") == null) errors += "В APK нет AndroidManifest.xml"
                if (zip.getEntry("resources.arsc") == null) errors += "В APK нет resources.arsc"
                return Report(
                    entries = entries,
                    hasManifest = "AndroidManifest.xml" in entries,
                    hasResourcesArsc = "resources.arsc" in entries,
                    dexFiles = dex,
                    multidex = dex.size > 1,
                    alignmentErrors = checkAlignment(apk),
                    errors = errors
                )
            }
        } catch (error: Exception) {
            errors += "APK повреждён: ${error.javaClass.simpleName}: ${error.message}"
        }
        return Report(entries, false, false, emptyList(), false, emptyList(), errors)
    }

    /** Returns alignment problems for stored resources.arsc (4 bytes) and .so (16384 bytes). */
    fun checkAlignment(apk: File): List<String> {
        val problems = ArrayList<String>()
        try {
            RandomAccessFile(apk, "r").use { file ->
                val length = file.length()
                if (length < 22) return listOf("APK слишком мал для ZIP")
                val tailSize = minOf(length, 65_557L).toInt()
                val tail = ByteArray(tailSize)
                file.seek(length - tailSize)
                file.readFully(tail)
                var eocd = -1
                for (index in tailSize - 22 downTo 0) {
                    if (le32(tail, index) == 0x06054b50) {
                        val commentLength = le16(tail, index + 20)
                        if (index + 22 + commentLength == tailSize) {
                            eocd = index
                            break
                        }
                    }
                }
                if (eocd < 0) return listOf("Не найден EOCD ZIP")
                val entryCount = le16(tail, eocd + 10)
                val cdSize = le32(tail, eocd + 12).toLong() and 0xffffffffL
                val cdOffset = le32(tail, eocd + 16).toLong() and 0xffffffffL
                if (entryCount == 0xffff || cdOffset == 0xffffffffL || cdSize == 0xffffffffL) {
                    return listOf("ZIP64 не поддерживается")
                }
                file.seek(cdOffset)
                val central = ByteArray(cdSize.toInt())
                file.readFully(central)
                var position = 0
                for (entryIndex in 0 until entryCount) {
                    if (position + 46 > central.size || le32(central, position) != 0x02014b50) {
                        problems += "Повреждён central directory"
                        return problems
                    }
                    val method = le16(central, position + 10)
                    val nameLength = le16(central, position + 28)
                    val extraLength = le16(central, position + 30)
                    val commentLength = le16(central, position + 32)
                    val localOffset = le32(central, position + 42).toLong() and 0xffffffffL
                    val name = String(central, position + 46, nameLength, Charsets.UTF_8)
                    position += 46 + nameLength + extraLength + commentLength
                    if (method != 0) continue
                    if (name != "resources.arsc" && !name.endsWith(".so")) continue
                    val localHeader = ByteArray(30)
                    file.seek(localOffset)
                    file.readFully(localHeader)
                    if (le32(localHeader, 0) != 0x04034b50) {
                        problems += "Повреждён local header: $name"
                        continue
                    }
                    val localName = le16(localHeader, 26)
                    val localExtra = le16(localHeader, 28)
                    val dataOffset = localOffset + 30L + localName + localExtra
                    val alignment = if (name.endsWith(".so")) 16_384L else 4L
                    if (dataOffset % alignment != 0L) {
                        problems += "$name не выровнен на $alignment (offset=$dataOffset)"
                    }
                }
            }
        } catch (error: Exception) {
            problems += "Ошибка проверки выравнивания: ${error.message}"
        }
        return problems
    }

    fun isDexMagic(magic: ByteArray, read: Int): Boolean =
        read >= 8 && magic[0] == 'd'.code.toByte() && magic[1] == 'e'.code.toByte() &&
            magic[2] == 'x'.code.toByte() && magic[3] == '\n'.code.toByte() &&
            magic[4] == '0'.code.toByte() && (magic[5] == '3'.code.toByte() || magic[5] == '4'.code.toByte()) &&
            magic[6] in '5'.code.toByte()..'9'.code.toByte() && magic[7] == 0.toByte()

    private fun dexIndex(name: String): Int =
        dexName.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun le16(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

    private fun le32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)
}
