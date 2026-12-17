package com.apktrial.app.data.toolchain

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Проверка офлайн-пакета инструментов. Пакет ставится один раз; при каждом запуске
 * сборки SHA-256 каждого файла сверяется с PACK_MANIFEST.json, и повреждённый файл
 * не используется (вместо тихой ошибки компиляции).
 */
object OfflineBundle {
    const val DIR_NAME = "kotlin-toolchain"
    const val MANIFEST = "PACK_MANIFEST.json"

    data class Problem(val file: String, val reason: String)

    fun dir(context: Context): File = File(context.filesDir, DIR_NAME)

    /** Пустой список — пакет целый. Иначе перечислены файлы с проблемами. */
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
}
