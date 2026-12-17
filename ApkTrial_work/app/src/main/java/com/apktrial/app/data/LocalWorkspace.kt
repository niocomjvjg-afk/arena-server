package com.apktrial.app.data

import android.content.Context
import java.io.File

/**
 * Локальная рабочая среда «ApkTrial Workspace».
 *
 * Структура на устройстве:
 *   <external files>/ApkTrial Workspace/
 *       Projects/      — исходные ZIP-проекты, которые пользователь выбрал или собрал
 *       Unpacked/      — проекты, распакованные из APK (см. ApkImporter)
 *
 * Папка лежит во внешнем хранилище приложения, поэтому не требует разрешений
 * на чтение/запись всего хранилища. Если внешнее хранилище недоступно, используется
 * внутреннее (filesDir). Чтение списка — это обычный listFiles(), поэтому
 * главный экран получает проекты мгновенно, без сети.
 */
class LocalWorkspace(context: Context) {

    val root: File = run {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        File(base, FOLDER_NAME)
    }

    val projectsDir: File = File(root, "Projects")
    val unpackedDir: File = File(root, "Unpacked")

    init {
        projectsDir.mkdirs()
        unpackedDir.mkdirs()
    }

    /** Список проектов из Projects/, самые свежие — первыми. Работает без сети. */
    fun listProjects(): List<WorkspaceProject> {
        return projectsDir.listFiles { f -> f.isFile && f.extension.equals("zip", ignoreCase = true) }
            ?.map { WorkspaceProject(it.nameWithoutExtension, it.absolutePath, it.length(), it.lastModified()) }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()
    }

    /**
     * Сохраняет ZIP проекта в Projects/. Одноимённый проект перезаписывается:
     * в workspace храниться одна актуальная версия проекта, а историю даёт
     * отдельный механизм точек восстановления.
     */
    fun saveProject(bytes: ByteArray, displayName: String): WorkspaceProject {
        projectsDir.mkdirs()
        val file = File(projectsDir, "${safeName(displayName)}.zip")
        file.writeBytes(bytes)
        return WorkspaceProject(file.nameWithoutExtension, file.absolutePath, file.length(), file.lastModified())
    }

    fun readProject(project: WorkspaceProject): ByteArray? {
        val file = File(project.path)
        return if (file.isFile) file.readBytes() else null
    }

    fun deleteProject(project: WorkspaceProject): Boolean {
        val file = File(project.path)
        return !file.exists() || file.delete()
    }

    companion object {
        const val FOLDER_NAME = "ApkTrial Workspace"

        /** Безопасное имя файла: буквы, цифры, точка, подчёркивание, дефис и пробел. */
        fun safeName(raw: String): String {
            return raw.substringAfterLast('/')
                .substringAfterLast('\\')
                .removeSuffix(".zip")
                .removeSuffix(".ZIP")
                .replace(Regex("[^\\p{L}\\p{N}._ -]+"), "_")
                .trim()
                .take(70)
                .ifBlank { "project" }
        }
    }
}
