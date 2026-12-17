package com.apktrial.app.ai

/**
 * Выполняет команды модели. Запись и удаление сначала спрашивают подтверждение пользователя.
 * Результат каждой команды возвращается текстом, чтобы его можно было передать модели.
 */
class AiCommandRunner(
    private val workspace: AiWorkspace,
    private val requestConfirm: suspend (String) -> Boolean,
    private val startBuild: suspend () -> String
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
            is AiCommand.DeleteFile ->
                if (requestConfirm("Удалить ${cmd.path}")) {
                    workspace.delete(cmd.path)
                } else {
                    "CANCELLED: удаление отклонено пользователем: ${cmd.path}"
                }
            // Передача файла пользователю делает интерфейс по этой метке.
            is AiCommand.ShareFile -> "SHARE: ${cmd.path}"
            AiCommand.StartBuild -> startBuild()
        }
    }
}
