package com.apktrial.app.ai


sealed class AiCommand {
    data class WriteFile(val path: String, val content: String) : AiCommand()
    data class PatchFile(val path: String, val search: String, val replace: String) : AiCommand()
    data class ReadFile(val path: String) : AiCommand()
    data class ListFiles(val path: String) : AiCommand()
    data class DeleteFile(val path: String) : AiCommand()
    data class ShareFile(val path: String) : AiCommand()
    data class ReadLogTail(val lines: Int) : AiCommand()
    object GetBuildErrors : AiCommand()
    data class GetProjectTree(val path: String = "") : AiCommand()
    data class SearchInFiles(val query: String) : AiCommand()
    object AnalyzeDependencies : AiCommand()
    object GetDeviceInfo : AiCommand()
    data class SetEnvVariable(val key: String, val value: String) : AiCommand()
    data class CreateCheckpoint(val name: String) : AiCommand()
    data class RestoreCheckpoint(val name: String) : AiCommand()
    data class DefineCommand(val name: String, val body: String) : AiCommand()
    object ListMyCommands : AiCommand()
    data class RunShell(val command: String) : AiCommand()
    object CheckUILayout : AiCommand()
    object StartBuild : AiCommand()
    object BuildLog : AiCommand()
    data class Custom(val name: String) : AiCommand()
}


object AiCommandParser {
    private val writeRegex =
        Regex("""\[\[write_file\s+path="([^"]+)"\s*\]\]([\s\S]*?)\[\[/write_file\]\]""")
    private val patchBodyRegex =
        Regex("""\[\[patch_file\s+path="([^"]+)"\s*\]\]([\s\S]*?)\[\[/patch_file\]\]""")
    private val patchAttrRegex =
        Regex("""\[\[patch_file\s+path="([^"]+)"\s+search="([\s\S]*?)"\s+replace="([\s\S]*?)"\s*\]\]""")
    private val simpleRegex =
        Regex("""\[\[(read_file|list_files|delete_file|share_file)\s+path="([^"]*)"\s*\]\]""")
    private val buildRegex = Regex("""\[\[start_build\s*\]\]""")
    private val logRegex = Regex("""\[\[build_log\s*\]\]""")
    private val readLogTailRegex = Regex("""\[\[read_log_tail\s+lines=(\d+)\s*\]\]""")
    private val getBuildErrorsRegex = Regex("""\[\[get_build_errors\s*\]\]""")
    private val getProjectTreeRegex = Regex("""\[\[get_project_tree(?:\s+path="([^"]*)")?\s*\]\]""")
    private val searchInFilesRegex = Regex("""\[\[search_in_files\s+query="([^"]*)"\s*\]\]""")
    private val analyzeDepsRegex = Regex("""\[\[analyze_dependencies\s*\]\]""")
    private val getDeviceInfoRegex = Regex("""\[\[get_device_info\s*\]\]""")
    private val setEnvRegex = Regex("""\[\[set_env_variable\s+key="([^"]*)"\s+value="([^"]*)"\s*\]\]""")
    private val createCkptRegex = Regex("""\[\[create_checkpoint(?:\s+name="([^"]*)")?\s*\]\]""")
    private val restoreCkptRegex = Regex("""\[\[restore_checkpoint\s+name="([^"]*)"\s*\]\]""")
    private val defineCmdBodyRegex = Regex("""\[\[define_command\s+name="([^"]+)"\s*\]\]([\s\S]*?)\[\[/define_command\]\]""")
    private val defineCmdAttrRegex = Regex("""\[\[define_command\s+name="([^"]+)"\s+body="([^"]*)"\s*\]\]""")
    private val listMyCommandsRegex = Regex("""\[\[list_my_commands\s*\]\]""")
    private val runShellRegex = Regex("""\[\[run_shell\s+command="([^"]*)"\s*\]\]""")
    private val checkUILayoutRegex = Regex("""\[\[check_ui_layout\s*\]\]""")

    fun parse(text: String, customCommands: Map<String, String> = emptyMap()): List<AiCommand> {
        var expanded = text
        for ((name, body) in customCommands) {
            expanded = expanded.replace(Regex("""\[\[$name\s*\]\]"""), body)
        }
        val found = mutableListOf<Pair<Int, AiCommand>>()
        val writeRanges = mutableListOf<IntRange>()

        for (m in writeRegex.findAll(expanded)) {
            writeRanges += m.range
            val body = m.groupValues[2].removePrefix("\n").removeSuffix("\n")
            found += m.range.first to AiCommand.WriteFile(m.groupValues[1], body)
        }
        for (m in patchBodyRegex.findAll(expanded)) {
            val body = m.groupValues[2]
            val parts = body.split(Regex("""\n={3,}\n"""), limit = 2)
            if (parts.size == 2) {
                val search = parts[0].removePrefix("<<<<<<< SEARCH\n").removeSuffix("\n").trimEnd('\n')
                val replace = parts[1].removePrefix("").removeSuffix(">>>>>>> REPLACE").trimEnd('\n')
                found += m.range.first to AiCommand.PatchFile(m.groupValues[1], search, replace)
            }
        }
        for (m in patchAttrRegex.findAll(expanded)) {
            found += m.range.first to AiCommand.PatchFile(m.groupValues[1], m.groupValues[2], m.groupValues[3])
        }

        fun insideWrite(index: Int) = writeRanges.any { index in it }

        for (m in simpleRegex.findAll(expanded)) {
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

        for (m in buildRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.StartBuild
        }
        for (m in logRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.BuildLog
        }
        for (m in readLogTailRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.ReadLogTail(m.groupValues[1].toIntOrNull() ?: 50)
        }
        for (m in getBuildErrorsRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.GetBuildErrors
        }
        for (m in getProjectTreeRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.GetProjectTree(m.groupValues[1])
        }
        for (m in searchInFilesRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.SearchInFiles(m.groupValues[1])
        }
        for (m in analyzeDepsRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.AnalyzeDependencies
        }
        for (m in getDeviceInfoRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.GetDeviceInfo
        }
        for (m in setEnvRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.SetEnvVariable(m.groupValues[1], m.groupValues[2])
        }
        for (m in createCkptRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.CreateCheckpoint(m.groupValues[1].ifBlank { "checkpoint" })
        }
        for (m in restoreCkptRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.RestoreCheckpoint(m.groupValues[1])
        }
        for (m in defineCmdBodyRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.DefineCommand(m.groupValues[1], m.groupValues[2].trim())
        }
        for (m in defineCmdAttrRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.DefineCommand(m.groupValues[1], m.groupValues[2])
        }
        for (m in listMyCommandsRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.ListMyCommands
        }
        for (m in runShellRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.RunShell(m.groupValues[1])
        }
        for (m in checkUILayoutRegex.findAll(expanded)) {
            if (insideWrite(m.range.first)) continue
            found += m.range.first to AiCommand.CheckUILayout
        }

        return found.sortedBy { it.first }.map { it.second }
    }


    fun stripCommands(text: String): String {
        var out = writeRegex.replace(text, "")
        out = patchBodyRegex.replace(out, "")
        out = patchAttrRegex.replace(out, "")
        out = simpleRegex.replace(out, "")
        out = buildRegex.replace(out, "")
        out = logRegex.replace(out, "")
        out = readLogTailRegex.replace(out, "")
        out = getBuildErrorsRegex.replace(out, "")
        out = getProjectTreeRegex.replace(out, "")
        out = searchInFilesRegex.replace(out, "")
        out = analyzeDepsRegex.replace(out, "")
        out = getDeviceInfoRegex.replace(out, "")
        out = setEnvRegex.replace(out, "")
        out = createCkptRegex.replace(out, "")
        out = restoreCkptRegex.replace(out, "")
        out = defineCmdBodyRegex.replace(out, "")
        out = defineCmdAttrRegex.replace(out, "")
        out = listMyCommandsRegex.replace(out, "")
        out = runShellRegex.replace(out, "")
        out = checkUILayoutRegex.replace(out, "")
        return out.replace(Regex("\\n{3,}"), "\n\n").trim()
    }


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


object AiBuildErrorClassifier {

    private val smallMarkers = listOf(
        "Unresolved reference",
        "Expecting",
        "Syntax error",
        "Cannot find symbol",
        "Missing"
    )

    fun isSmall(buildResult: String): Boolean =
        smallMarkers.any { buildResult.contains(it, ignoreCase = true) }


    fun isCodeError(buildResult: String): Boolean =
        buildResult.contains("e: file:") ||
            buildResult.contains("Unresolved reference") ||
            buildResult.contains("CompilationErrorException") ||
            buildResult.contains(".kt:") ||
            buildResult.contains("error:", ignoreCase = true)
}
