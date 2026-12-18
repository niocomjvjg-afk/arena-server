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

    val progress: Int = -1,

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


enum class BuildMode {
    GITHUB,
    LOCAL
}


data class WorkspaceProject(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val updatedAt: Long
)

enum class TrashKind { APK, PROJECT }

data class TrashItem(
    val id: String,
    val name: String,
    val kind: TrashKind,
    val deletedAtMillis: Long,
    val sizeBytes: Long = 0L,
    val localPath: String = "",
    val githubPath: String = "",
    val githubSha: String = "",
    val downloadUrl: String = "",
    val isRemote: Boolean = false
)
