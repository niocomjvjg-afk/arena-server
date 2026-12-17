package com.apktrial.app.ai

import java.io.File


object AiMicroFixer {
    private val invisible = Regex("[\u200B\u200C\u200D\u2060\uFEFF]")
    private val identifier = Regex("\\b[A-Za-z_][A-Za-z0-9_]*\\b")

    private val unresolved = Regex("""([A-Za-z0-9_./-]+\.kt):(\d+)\s+—\s+Unresolved reference:\s*([A-Za-z_][A-Za-z0-9_]*)""")


    fun fix(projectDir: File, buildResult: String): List<String> {
        val done = mutableListOf<String>()
        val sources = projectDir.walkTopDown()
            .onEnter { it.name != "build" && it.name != ".gradle" }
            .filter { it.isFile && it.extension in setOf("kt", "java", "xml") }
            .toList()

        for (f in sources) {
            val text = f.readText(Charsets.UTF_8)
            val cleaned = invisible.replace(text, "")
            if (cleaned != text) {
                f.writeText(cleaned, Charsets.UTF_8)
                done += "${f.name}: удалены невидимые символы"
            }
        }

        for (m in unresolved.findAll(buildResult)) {
            val fileName = m.groupValues[1].substringAfterLast('/')
            val line = m.groupValues[2].toIntOrNull() ?: continue
            val wrong = m.groupValues[3]
            if (wrong.length < 4) continue
            val matches = sources.filter { it.name == fileName }
            if (matches.size != 1) continue
            val file = matches.first()
            val lines = file.readText(Charsets.UTF_8).split("\n").toMutableList()
            if (line < 1 || line > lines.size) continue
            val known = identifier.findAll(file.readText(Charsets.UTF_8)).map { it.value }.toSet()
            val candidates = known.filter { it != wrong && distance(it, wrong) in 1..2 }
            val best = candidates.singleOrNull() ?: continue
            lines[line - 1] = lines[line - 1].replace(Regex("\\b${Regex.escape(wrong)}\\b"), best)
            file.writeText(lines.joinToString("\n"), Charsets.UTF_8)
            done += "$fileName:$line: «$wrong» → «$best»"
        }
        return done
    }


    private fun distance(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }
}
