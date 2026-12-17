package com.apktrial.app.data

data class ApkEntry(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val createdAt: Long,
    val isLatest: Boolean = false,
    val hasBeenShared: Boolean = false
)

data class ProjectItem(
    val id: String,
    val zipUri: String,
    val createdAt: Long
)

enum class BuildStatus {
    IDLE,
    UPLOADING,
    BUILDING,
    DOWNLOADING,
    SUCCESS,
    FAILED
}

enum class BuildStageStatus { PENDING, RUNNING, DONE, SKIPPED, FAILED }

data class BuildStageProgress(
    val name: String,
    val status: BuildStageStatus = BuildStageStatus.PENDING,
    val detail: String = ""
)

data class BuildState(
    val status: BuildStatus = BuildStatus.IDLE,
    val message: String = "",
    val elapsedSeconds: Long = 0L,
    /** Реальный прогресс 0..100. -1 означает, что процент неизвестен. */
    val progress: Int = -1,
    /** Реальные этапы локальной сборки. Пустой список для облачной сборки. */
    val stages: List<BuildStageProgress> = emptyList()
)

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}


data class SnapshotEntry(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val createdAt: Long
)

/** Где собирается APK: в облаке GitHub Actions или локально на устройстве. */
enum class BuildMode {
    GITHUB,
    LOCAL
}

/** Проект, сохранённый в локальной папке ApkTrial Workspace. */
data class WorkspaceProject(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val updatedAt: Long
)
