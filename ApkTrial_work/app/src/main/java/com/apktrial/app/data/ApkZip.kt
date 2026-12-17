package com.apktrial.app.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipFile

/** Один элемент будущего APK. Источником может быть массив или файл. */
class ZipItem private constructor(
    val name: String,
    val bytes: ByteArray?,
    val sourceFile: File?,
    val stored: Boolean,
    val align: Int
) {
    constructor(name: String, bytes: ByteArray, stored: Boolean, align: Int = 4) :
        this(name, bytes, null, stored, align)

    constructor(name: String, sourceFile: File, stored: Boolean, align: Int = 4) :
        this(name, null, sourceFile, stored, align)

    init {
        require((bytes == null) xor (sourceFile == null)) { "ZIP item must have exactly one data source" }
        require(name.isNotBlank() && !name.startsWith('/') && !name.contains('\\')) { "Unsafe ZIP entry name: $name" }
        require(name.split('/').none { it == ".." || it == "." || it.isEmpty() }) { "Unsafe ZIP entry name: $name" }
        require(align in 1..32_768) { "Unsupported ZIP alignment: $align" }
        require(sourceFile == null || sourceFile.isFile) { "ZIP source file does not exist: ${sourceFile?.path}" }
    }

    val size: Long get() = bytes?.size?.toLong() ?: sourceFile!!.length()

    fun openInput() = bytes?.let(::ByteArrayInputStream) ?: sourceFile!!.inputStream()
}

/** Потоковый ZIP-писатель с выравниванием ресурсов и native-библиотек APK. */
object ApkZip {
    private const val DOS_DATE_1980 = 0x0021
    private const val ALIGN_EXTRA_ID = 0xD935
    private const val MAX_U32 = 0xFFFF_FFFFL

    private data class CentralEntry(
        val name: ByteArray,
        val method: Int,
        val crc: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val offset: Long
    )

    private data class PreparedEntry(
        val item: ZipItem,
        val nameBytes: ByteArray,
        val crc: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val dataFile: File?,
        val method: Int
    )

    /**
     * Не держит весь APK в RAM: каждый элемент копируется/сжимается через буфер 64 КБ,
     * центральный каталог хранит только метаданные. Результат публикуется атомарно.
     */
    fun write(items: List<ZipItem>, out: File) {
        require(items.isNotEmpty()) { "APK has no entries" }
        require(items.size < 65_535) { "Too many ZIP entries" }
        val parent = out.absoluteFile.parentFile ?: throw IllegalArgumentException("Output directory is unavailable")
        parent.mkdirs()
        val tempOutput = File.createTempFile("apktrial-apk-", ".tmp", parent)
        val preparedFiles = mutableListOf<File>()
        val centralEntries = ArrayList<CentralEntry>(items.size)

        try {
            val uniqueNames = HashSet<String>(items.size)
            val prepared = items.map { item ->
                require(uniqueNames.add(item.name)) { "Duplicate ZIP entry: ${item.name}" }
                val nameBytes = item.name.toByteArray(Charsets.UTF_8)
                require(nameBytes.size <= 65_535) { "ZIP entry name is too long" }
                val uncompressedSize = item.size
                require(uncompressedSize <= MAX_U32) { "ZIP64 entry is not supported: ${item.name}" }

                if (item.stored) {
                    val crc = CRC32()
                    var actualSize = 0L
                    item.openInput().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            actualSize += count
                            crc.update(buffer, 0, count)
                        }
                    }
                    require(actualSize == uncompressedSize) { "ZIP source changed while reading: ${item.name}" }
                    PreparedEntry(item, nameBytes, crc.value, actualSize, actualSize, item.sourceFile, 0)
                } else {
                    val compressed = File.createTempFile("apktrial-entry-", ".deflate", parent)
                    preparedFiles += compressed
                    val crc = CRC32()
                    var actualSize = 0L
                    val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
                    try {
                        item.openInput().use { input ->
                            compressed.outputStream().buffered(64 * 1024).use { raw ->
                                DeflaterOutputStream(raw, deflater, 64 * 1024).use { deflated ->
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        actualSize += count
                                        crc.update(buffer, 0, count)
                                        deflated.write(buffer, 0, count)
                                    }
                                }
                            }
                        }
                    } finally {
                        deflater.end()
                    }
                    require(actualSize == uncompressedSize) { "ZIP source changed while reading: ${item.name}" }
                    val compressedSize = compressed.length()
                    require(compressedSize <= MAX_U32) { "ZIP64 entry is not supported: ${item.name}" }
                    PreparedEntry(item, nameBytes, crc.value, compressedSize, actualSize, compressed, 8)
                }
            }

            RandomAccessFile(tempOutput, "rw").use { file ->
                file.setLength(0L)
                for (entry in prepared) {
                    val offset = file.filePointer
                    require(offset <= MAX_U32) { "ZIP64 archive is not supported" }
                    val alignment = if (entry.method == 0) entry.item.align.coerceAtLeast(1) else 1
                    val extraLength = if (alignment > 1) {
                        val base = offset + 30L + entry.nameBytes.size
                        val padding = ((alignment - ((base + 4L) % alignment)) % alignment).toInt()
                        4 + padding
                    } else 0

                    file.le32(0x04034b50L)
                    file.le16(20)
                    file.le16(0x0800)
                    file.le16(entry.method)
                    file.le16(0)
                    file.le16(DOS_DATE_1980)
                    file.le32(entry.crc)
                    file.le32(entry.compressedSize)
                    file.le32(entry.uncompressedSize)
                    file.le16(entry.nameBytes.size)
                    file.le16(extraLength)
                    file.write(entry.nameBytes)
                    if (extraLength > 0) {
                        file.le16(ALIGN_EXTRA_ID)
                        file.le16(extraLength - 4)
                        repeat(extraLength - 4) { file.write(0) }
                    }

                    val data = entry.dataFile
                    if (data != null) {
                        data.inputStream().use { input -> input.copyToRandomAccess(file) }
                    } else {
                        entry.item.openInput().use { input -> input.copyToRandomAccess(file) }
                    }
                    centralEntries += CentralEntry(
                        entry.nameBytes, entry.method, entry.crc,
                        entry.compressedSize, entry.uncompressedSize, offset
                    )
                }

                val centralOffset = file.filePointer
                val centralBuffer = ByteArrayOutputStream(centralEntries.size * 64)
                for (entry in centralEntries) {
                    centralBuffer.le32(0x02014b50L)
                    centralBuffer.le16(20)
                    centralBuffer.le16(20)
                    centralBuffer.le16(0x0800)
                    centralBuffer.le16(entry.method)
                    centralBuffer.le16(0)
                    centralBuffer.le16(DOS_DATE_1980)
                    centralBuffer.le32(entry.crc)
                    centralBuffer.le32(entry.compressedSize)
                    centralBuffer.le32(entry.uncompressedSize)
                    centralBuffer.le16(entry.name.size)
                    centralBuffer.le16(0)
                    centralBuffer.le16(0)
                    centralBuffer.le16(0)
                    centralBuffer.le16(0)
                    centralBuffer.le32(0)
                    centralBuffer.le32(entry.offset)
                    centralBuffer.write(entry.name)
                }
                val centralBytes = centralBuffer.toByteArray()
                require(centralOffset <= MAX_U32 && centralBytes.size.toLong() <= MAX_U32) { "ZIP64 archive is not supported" }
                file.write(centralBytes)
                file.le32(0x06054b50L)
                file.le16(0)
                file.le16(0)
                file.le16(centralEntries.size)
                file.le16(centralEntries.size)
                file.le32(centralBytes.size.toLong())
                file.le32(centralOffset)
                file.le16(0)
                file.fd.sync()
            }

            val backup = if (out.exists()) File.createTempFile("apktrial-old-", ".apk", parent).also {
                if (!it.delete() || !out.renameTo(it)) throw IllegalStateException("Cannot preserve previous APK: ${out.path}")
            } else null
            if (!tempOutput.renameTo(out)) {
                backup?.renameTo(out)
                throw IllegalStateException("Cannot publish output APK: ${out.path}")
            }
            backup?.delete()
        } catch (error: Throwable) {
            tempOutput.delete()
            throw error
        } finally {
            preparedFiles.forEach { it.delete() }
        }
    }

    /** Читает ZIP в память — используется только для небольших архивов настроек/метаданных. */
    fun readAll(file: File): LinkedHashMap<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                result[entry.name] = zip.getInputStream(entry).use { it.readBytes() }
            }
        }
        return result
    }

    private fun java.io.InputStream.copyToRandomAccess(target: RandomAccessFile) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            target.write(buffer, 0, count)
        }
    }

    private fun RandomAccessFile.le16(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
    }

    private fun RandomAccessFile.le32(value: Long) {
        for (index in 0..3) write(((value ushr (8 * index)) and 0xFF).toInt())
    }

    private fun ByteArrayOutputStream.le16(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
    }

    private fun ByteArrayOutputStream.le32(value: Long) {
        for (index in 0..3) write(((value ushr (8 * index)) and 0xFF).toInt())
    }
}
