package com.apktrial.app.network


object BuildLogFilter {


    const val MAX_ERROR_LINES = 8


    const val MAX_LINE_LENGTH = 220

    private val ansi = Regex("\u001B\\[[0-9;]*[A-Za-z]")
    private val timestamp = Regex("^\\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z\\s?")
    private val kotlinError = Regex("^e: (?:file:///|file:)?(?:.*/)?([^/:]+\\.kt):(\\d+):(\\d+)\\s+(.*)$")
    private val javaError = Regex("^(?:.*\\.(?:java|kt|xml)):\\d+: error: (.*)$|^(?:ERROR|error):\\s*(.*)$")
    private val wrongMarker = Regex("^\\*?\\s*What went wrong", RegexOption.IGNORE_CASE)
    private val execFailed = Regex("^Execution failed for task '([^']+)'\\.?\\s*(.*)$")
    private val noise = listOf(
        Regex("^\\s*at\\s"),
        Regex("^\\.\\.\\. \\d+ more"),
        Regex("^w: "),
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


    private val errorWord = Regex("error|failed|failure|exception|ошибк", RegexOption.IGNORE_CASE)


    fun summarize(raw: String): String {
        val lines = raw.lines()
            .map { cleanLine(it) }
            .filter { it.isNotBlank() }
        if (lines.isEmpty()) return ""

        val result = LinkedHashSet<String>()


        plainLines(raw).firstOrNull { it.startsWith("Caused by:") }?.let { cause ->
            val name = cause.removePrefix("Caused by:").trim().substringBefore(':').substringAfterLast('.').trim()
            if (name.isNotBlank()) result += "Ошибка: $name"
        }


        for (line in lines) {
            val m = kotlinError.matchEntire(line) ?: continue
            result += "${m.groupValues[1]}:${m.groupValues[2]} — ${m.groupValues[4].trim()}"
        }


        for (line in lines) {
            val m = javaError.matchEntire(line) ?: continue
            val text = m.groupValues[1].ifBlank { m.groupValues[2] }
            if (text.isNotBlank()) result += text.trim()
        }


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


        for (line in lines) {
            val m = execFailed.matchEntire(line) ?: continue
            val reason = m.groupValues[2].trim()
            result += if (reason.isBlank()) "Задача ${m.groupValues[1]}" else "${m.groupValues[1]}: $reason"
        }


        if (result.isEmpty()) {
            val tail = lines.filter { l -> noise.none { it.containsMatchIn(l) } && errorWord.containsMatchIn(l) }.takeLast(4)
            tail.forEach { result += it }
        }

        val all = result.map { it.take(MAX_LINE_LENGTH) }
        val shown = all.take(MAX_ERROR_LINES)
        val extra = all.size - shown.size
        return if (extra > 0) shown.joinToString("\n") + "\n… и ещё $extra" else shown.joinToString("\n")
    }


    private fun plainLines(raw: String): List<String> = raw.lines()
        .map { ansi.replace(it, "").trim() }
        .map { timestamp.replace(it, "").trim() }
        .filter { it.isNotBlank() }

    private fun cleanLine(raw: String): String {
        var s = ansi.replace(raw, "").trimEnd()
        s = timestamp.replace(s, "")
        s = s.replace("##[error]", "")
        s = s.trim()
        if (noise.any { it.containsMatchIn(s) } && !s.startsWith("What went wrong")) {


            if (!s.startsWith("Execution failed")) return ""
        }
        return s
    }
}
