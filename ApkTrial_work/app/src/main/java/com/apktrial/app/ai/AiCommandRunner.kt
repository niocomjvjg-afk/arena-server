package com.apktrial.app.ai


class AiCommandRunner(
    private val workspace: AiWorkspace,
    private val requestConfirm: suspend (String) -> Boolean,
    private val startBuild: suspend () -> String,
    private val buildLog: suspend () -> String = { "ERROR: статус сборки недоступен" },
    private val toolHandler: suspend (AiCommand) -> String = { "ERROR: инструмент не поддерживается" }
) {
    suspend fun run(commands: List<AiCommand>): List<String> = commands.map { cmd ->
        when (cmd) {
            is AiCommand.ReadFile -> "read_file ${cmd.path}:\n" + workspace.read(cmd.path)
            is AiCommand.ListFiles -> "list_files ${cmd.path}:\n" + workspace.list(cmd.path)
            is AiCommand.WriteFile ->
                if (requestConfirm("Записать файл ${cmd.path} (${cmd.content.length} симв.)")) {
                    workspace.write(cmd.path, cmd.content)
                } else {
                    "CANCELLED: запись отклонена пользователем: ${cmd.path}"
                }
            is AiCommand.PatchFile -> {
                if (requestConfirm("Применить патч к ${cmd.path}")) {
                    workspace.patch(cmd.path, cmd.search, cmd.replace)
                } else {
                    "CANCELLED: патч отклонён пользователем: ${cmd.path}"
                }
            }
            is AiCommand.DeleteFile ->
                if (requestConfirm("Удалить ${cmd.path}")) {
                    workspace.delete(cmd.path)
                } else {
                    "CANCELLED: удаление отклонено пользователем: ${cmd.path}"
                }
            is AiCommand.ShareFile -> "SHARE: ${cmd.path}"
            AiCommand.StartBuild -> startBuild()
            AiCommand.BuildLog -> "build_log:\n" + buildLog()
            else -> toolHandler(cmd)
        }
    }
}