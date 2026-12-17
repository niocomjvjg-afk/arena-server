package com.apktrial.app.data

import android.content.Context
import java.io.File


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


    fun listProjects(): List<WorkspaceProject> {
        return projectsDir.listFiles { f -> f.isFile && f.extension.equals("zip", ignoreCase = true) }
            ?.map { WorkspaceProject(it.nameWithoutExtension, it.absolutePath, it.length(), it.lastModified()) }
            ?.sortedByDescending { it.updatedAt }
            ?: emptyList()
    }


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
