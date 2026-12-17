package com.apktrial.app.ai

/**
 * Команда, которую модель написала прямо в тексте ответа.
 * Работает у любой модели, даже без нативного вызова инструментов.
 */
sealed class AiCommand {
    data class WriteFile(val path: String, val content: String) : AiCommand()
    data class ReadFile(val path: String) : AiCommand()
    data class ListFiles(val path: String) : AiCommand()
    data class DeleteFile(val path: String) : AiCommand()
    data class ShareFile(val path: String) : AiCommand()
    object StartBuild : AiCommand()
}

/** Разбирает ответ модели и достаёт команды в порядке их появления в тексте. */
object AiCommandParser {
    private val writeRegex =
        Regex("""\[\[write_file\s+path="([^"]+)"\s*\]\]([\s\S]*?)\[\[/write_file\]\]""")
    private val simpleRegex =
        Regex("""\[\[(read_file|list_files|delete_file|share_file)\s+path="([^"]*)"\s*\]\]""")
    private val buildRegex = Regex("""\[\[start_build\s*\]\]""")

    fun parse(text: String): List<AiCommand> {
        val found = mutableListOf<Pair<Int, AiCommand>>()
        val writeRanges = mutableListOf<IntRange>()

        // Сначала содержимое файлов: команды, написанные внутри файла, не должны выполняться.
        for (m in writeRegex.findAll(text)) {
            writeRanges += m.range
            val body = m.groupValues[2].removePrefix("\n").removeSuffix("\n")
            found += m.range.first to AiCommand.WriteFile(m.groupValues[1], body)
        }

        fun insideWrite(index: Int) = writeRanges.any { index in it }

        for (m in simpleRegex.findAll(text)) {
            if (insideWrite(m.range.first)) continue
            val path = m.groupValues[2]
            val cmd = when (m.groupValues[1]) {
                "read_file" -> AiCommand.ReadFile(path)
                "list_files" -> AiCommand.ListFiles(path)
                "delete_file" -> AiCommand.DeleteFile(path)
                else -> AiCommand.ShareFile(path)
            }
            found += m.range.first to cmd
        }

        for (m in buildRegex.findAll(text)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.StartBuild
        }

        return found.sortedBy { it.first }.map { it.second }
    }

    /** Текст ответа без команд: пользователь видит результат, а не код. */
    fun stripCommands(text: String): String {
        var out = writeRegex.replace(text, "")
        out = simpleRegex.replace(out, "")
        out = buildRegex.replace(out, "")
        return out.replace(Regex("\\n{3,}"), "\n\n").trim()
    }

    /** Короткая строка о результате команды для чата. */
    fun describe(result: String): String {
        val first = result.lineSequence().firstOrNull { it.isNotBlank() } ?: return ""
        val failed = listOf("ERROR", "CANCELLED", "FAILED", "TIMEOUT").any { first.startsWith(it) }
        val mark = when {
            first.startsWith("SHARE") -> "📄"
            failed -> "✗"
            else -> "✓"
        }
        return "$mark ${first.take(200)}"
    }
}

/** Решает, считать ли ошибку сборки мелкой: её можно исправить автоматически. */
object AiBuildErrorClassifier {
    /** Неизвестный идентификатор, синтаксис, пропущенный символ или импорт. */
    private val smallMarkers = listOf(
        "Unresolved reference",
        "Expecting",
        "Syntax error",
        "Cannot find symbol",
        "Missing"
    )

    fun isSmall(buildResult: String): Boolean =
        smallMarkers.any { buildResult.contains(it, ignoreCase = true) }

    /** Ошибка в коде проекта (компиляция, ссылки, синтаксис). Ошибки сети и токена сюда не попадают. */
    fun isCodeError(buildResult: String): Boolean =
        buildResult.contains("e: file:") ||
            buildResult.contains("Unresolved reference") ||
            buildResult.contains("CompilationErrorException") ||
            buildResult.contains(".kt:") ||
            buildResult.contains("error:", ignoreCase = true)
}
