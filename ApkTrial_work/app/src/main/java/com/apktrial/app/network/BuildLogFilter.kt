package com.apktrial.app.network

/**
 * «Умные логи»: сжимает лог упавшего job до причины ошибки.
 *
 * Что оставляем, по приоритету:
 *  1. Ошибки Kotlin: строки `e: file:///…/Name.kt:12:3 текст`.
 *  2. Ошибки Java и ресурсов: `…error: текст`, `ERROR: текст`.
 *  3. Блок Gradle «What went wrong» (сама причина, без трассировки).
 *  4. «Execution failed for task …».
 *  5. Если ничего не нашли: последние содержательные строки.
 *
 * Что выбрасываем: шум GitHub (таймстемпы, группы), стек-трассы, предупреждения,
 * загрузки зависимостей, строки «Task …» и «BUILD FAILED», подробности Caused by.
 *
 * Модуль без Android-импортов, поэтому его можно проверить на компьютере.
 */
object BuildLogFilter {

    /** Сколько строк ошибок показываем максимум. Остальное заменяется счётчиком. */
    const val MAX_ERROR_LINES = 8

    /** Длина одной строки в символах. Длиннее — обрезаем. */
    const val MAX_LINE_LENGTH = 220

    private val ansi = Regex("\u001B\\[[0-9;]*[A-Za-z]")
    private val timestamp = Regex("^\\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z\\s?")
    private val kotlinError = Regex("^e: (?:file:///|file:)?(?:.*/)?([^/:]+\\.kt):(\\d+):(\\d+)\\s+(.*)$")
    private val javaError = Regex("^(?:.*\\.(?:java|kt|xml)):\\d+: error: (.*)$|^(?:ERROR|error):\\s*(.*)$")
    private val wrongMarker = Regex("^\\*?\\s*What went wrong", RegexOption.IGNORE_CASE)
    private val execFailed = Regex("^Execution failed for task '([^']+)'\\.?\\s*(.*)$")
    private val noise = listOf(
        Regex("^\\s*at\\s"),                    // кадры стек-трассы
        Regex("^\\.\\.\\. \\d+ more"),
        Regex("^w: "),                          // предупреждения компилятора
        Regex("^Picked up "),
        Regex("^(Download|Downloading|Downloaded)\\b", RegexOption.IGNORE_CASE),
        Regex("^> Task "),
        Regex("^Task :"),
        Regex("^BUILD (FAILED|SUCCESSFUL)"),
        Regex("^##\\[(group|endgroup)\\]"),
        Regex("^Starting a Gradle Daemon"),
        Regex("^Deprecated Gradle features"),
        Regex("^\\*\\s*(Try|Get more help|Learn more)"),
        Regex("^>?\\s*Run with --"),
        Regex("^Process completed with exit code"),
    )

    /** Признак строки про ошибку: используется, только если точных маркеров в логе не нашлось. */
    private val errorWord = Regex("error|failed|failure|exception|ошибк", RegexOption.IGNORE_CASE)

    /** Возвращает короткий текст: причина ошибки и ничего лишнего. Пустая строка, если лог пуст. */
    fun summarize(raw: String): String {
        val lines = raw.lines()
            .map { cleanLine(it) }
            .filter { it.isNotBlank() }
        if (lines.isEmpty()) return ""

        val result = LinkedHashSet<String>()

        // 0. Код ошибки: тип исключения из первой строки «Caused by» (например, CompilationErrorException).
        plainLines(raw).firstOrNull { it.startsWith("Caused by:") }?.let { cause ->
            val name = cause.removePrefix("Caused by:").trim().substringBefore(':').substringAfterLast('.').trim()
            if (name.isNotBlank()) result += "Ошибка: $name"
        }

        // 1. Ошибки Kotlin: имя файла, строка и текст без пути.
        for (line in lines) {
            val m = kotlinError.matchEntire(line) ?: continue
            result += "${m.groupValues[1]}:${m.groupValues[2]} — ${m.groupValues[4].trim()}"
        }

        // 2. Ошибки Java, ресурсов и aapt.
        for (line in lines) {
            val m = javaError.matchEntire(line) ?: continue
            val text = m.groupValues[1].ifBlank { m.groupValues[2] }
            if (text.isNotBlank()) result += text.trim()
        }

        // 3. Причина из блока «What went wrong» (до маркера «* Try» или «Caused by»).
        //    Маркеры ищем в исходных строках, потому что шумовой фильтр их бы стёр.
        val plain = plainLines(raw)
        val wrongIndex = plain.indexOfFirst { wrongMarker.containsMatchIn(it) }
        if (wrongIndex >= 0) {
            var taken = 0
            for (i in wrongIndex + 1 until plain.size) {
                val line = plain[i]
                if (line.startsWith("*") || line.startsWith("Caused by") || line.startsWith("Execution failed")) break
                if (line.startsWith("Run with") || line.startsWith("> Run with")) continue
                result += line
                taken++
                if (taken >= 2) break
            }
        }

        // 4. «Execution failed for task …» — задача и причина.
        for (line in lines) {
            val m = execFailed.matchEntire(line) ?: continue
            val reason = m.groupValues[2].trim()
            result += if (reason.isBlank()) "Задача ${m.groupValues[1]}" else "${m.groupValues[1]}: $reason"
        }

        // 5. Если ошибок не нашли — последние значимые строки.
        if (result.isEmpty()) {
            val tail = lines.filter { l -> noise.none { it.containsMatchIn(l) } && errorWord.containsMatchIn(l) }.takeLast(4)
            tail.forEach { result += it }
        }

        val all = result.map { it.take(MAX_LINE_LENGTH) }
        val shown = all.take(MAX_ERROR_LINES)
        val extra = all.size - shown.size
        return if (extra > 0) shown.joinToString("\n") + "\n… и ещё $extra" else shown.joinToString("\n")
    }

    /** Строки без шумового фильтра: только убраны ANSI, таймстемпы и пустые строки. */
    private fun plainLines(raw: String): List<String> = raw.lines()
        .map { ansi.replace(it, "").trim() }
        .map { timestamp.replace(it, "").trim() }
        .filter { it.isNotBlank() }

    private fun cleanLine(raw: String): String {
        var s = ansi.replace(raw, "").trimEnd()
        s = timestamp.replace(s, "")
        s = s.replace("##[error]", "")  // маркер GitHub, сам текст сохраняем
        s = s.trim()
        if (noise.any { it.containsMatchIn(s) } && !s.startsWith("What went wrong")) {
            // шум: строка сохраняется как пустая и отфильтровывается выше
            // (но «What went wrong» и «Execution failed» обрабатываются отдельно)
            if (!s.startsWith("Execution failed")) return ""
        }
        return s
    }
}
