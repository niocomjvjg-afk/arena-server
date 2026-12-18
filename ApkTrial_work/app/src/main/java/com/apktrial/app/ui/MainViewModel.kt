package com.apktrial.app.ui

import com.apktrial.app.data.BuildSession
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.apktrial.app.data.ApkEntry
import com.apktrial.app.data.ApkStore
import com.apktrial.app.data.BuildState
import com.apktrial.app.data.BuildStatus
import com.apktrial.app.data.SettingsRepository
import com.apktrial.app.data.ProjectArchiveManager
import com.apktrial.app.data.SnapshotEntry
import com.apktrial.app.data.BuildMode
import com.apktrial.app.data.LocalBuildEngine
import com.apktrial.app.data.toolchain.ToolchainStore
import com.apktrial.app.data.toolchain.OfflineArtifactStore
import com.apktrial.app.data.toolchain.LocalApkBuilder
import com.apktrial.app.data.BuildStageProgress
import com.apktrial.app.data.BuildStageStatus
import com.apktrial.app.data.LocalWorkspace
import com.apktrial.app.data.WorkspaceProject
import com.apktrial.app.data.ApkImporter
import com.apktrial.app.data.TrashItem
import com.apktrial.app.data.TrashKind
import com.apktrial.app.data.TrashStore
import com.apktrial.app.network.GitHubClient
import com.apktrial.app.network.WorkflowTemplate
import com.apktrial.app.updateBuildNotification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val apkStore = ApkStore(application)
    val settings = SettingsRepository(application)
    private val trashStore = TrashStore(application)


    private val workspace = LocalWorkspace(application)

    private val _workspaceProjects = MutableStateFlow<List<WorkspaceProject>>(emptyList())
    val workspaceProjects: StateFlow<List<WorkspaceProject>> = _workspaceProjects.asStateFlow()

    private val _workspaceStatus = MutableStateFlow("")
    val workspaceStatus: StateFlow<String> = _workspaceStatus.asStateFlow()

    private val _apks = MutableStateFlow<List<ApkEntry>>(emptyList())
    val apks: StateFlow<List<ApkEntry>> = _apks.asStateFlow()


    private val _buildState = BuildSession.state
    val buildState: StateFlow<BuildState> = _buildState.asStateFlow()


    private val _elapsedSeconds = BuildSession.elapsedSeconds
    val elapsedSeconds: StateFlow<Long> = _elapsedSeconds.asStateFlow()

    private val _selectedZipName = MutableStateFlow<String?>(null)
    val selectedZipName: StateFlow<String?> = _selectedZipName.asStateFlow()

    private val _loadingRemote = MutableStateFlow(false)
    val loadingRemote: StateFlow<Boolean> = _loadingRemote.asStateFlow()

    private var pendingZipBytes: ByteArray? = null
    private var pendingZipBaseName: String = "project"

    private val _projectMetadata = MutableStateFlow<ProjectArchiveManager.Metadata?>(null)
    val projectMetadata: StateFlow<ProjectArchiveManager.Metadata?> = _projectMetadata.asStateFlow()

    private val _snapshotStatus = MutableStateFlow("")
    val snapshotStatus: StateFlow<String> = _snapshotStatus.asStateFlow()

    private val _localSnapshots = MutableStateFlow<List<SnapshotEntry>>(emptyList())
    val localSnapshots: StateFlow<List<SnapshotEntry>> = _localSnapshots.asStateFlow()

    private val _trashProjects = MutableStateFlow<List<TrashItem>>(emptyList())
    val trashProjects: StateFlow<List<TrashItem>> = _trashProjects.asStateFlow()

    private val _trashStatus = MutableStateFlow("")
    val trashStatus: StateFlow<String> = _trashStatus.asStateFlow()


    private val _interactedApks = MutableStateFlow<Set<String>>(emptySet())
    val interactedApks: StateFlow<Set<String>> = _interactedApks.asStateFlow()

    private var autoLoaded = false

    private val _offlineToolsReady = MutableStateFlow(false)
    val offlineToolsReady: StateFlow<Boolean> = _offlineToolsReady.asStateFlow()

    private val _offlineToolsStatus = MutableStateFlow("Подготовка встроенных инструментов…")
    val offlineToolsStatus: StateFlow<String> = _offlineToolsStatus.asStateFlow()

    init {


        viewModelScope.launch(Dispatchers.IO) {
            try {
                val artifactReport = kotlinx.coroutines.coroutineScope {
                    val toolchain = async { ToolchainStore.ensureInstalled(application) }
                    val artifacts = async { OfflineArtifactStore.ensureInstalled(application) }
                    val bundle = async { com.apktrial.app.data.toolchain.OfflineBundle.ensureInstalled(application) }
                    toolchain.await()
                    bundle.await()
                    artifacts.await()
                }
                _offlineToolsReady.value = true
                _offlineToolsStatus.value = com.apktrial.app.data.I18n.get("build_preparing") + " " + artifactReport.message
            } catch (error: Exception) {
                _offlineToolsReady.value = false
                _offlineToolsStatus.value = "${com.apktrial.app.data.I18n.get("error_generic")}: ${error.message ?: error.javaClass.simpleName}"
            }
        }


        viewModelScope.launch(Dispatchers.IO) {
            refreshWorkspaceProjects()
            refreshApkList()
            refreshLocalSnapshots()
        }
        BuildSession.attach(application)
    }

    fun autoLoadRemoteApks() {
        if (autoLoaded) return
        autoLoaded = true
        loadRemoteApks()
    }

    fun refreshApkList() {
        val list = apkStore.listApks().sortedByDescending { apk -> apk.createdAt }


        _apks.value = list.mapIndexed { index, apk -> apk.copy(isLatest = index == 0) }
    }


    private val _remoteStatus = MutableStateFlow("")
    val remoteStatus: StateFlow<String> = _remoteStatus.asStateFlow()


    fun loadRemoteApks() {
        viewModelScope.launch(Dispatchers.IO) {
            val token = settings.token.first()
            if (token.isBlank()) {


                _remoteStatus.value = ""
                return@launch
            }

            _loadingRemote.value = true
            _remoteStatus.value = "i18n:loading_remote"
            val client = GitHubClient(token)


            val username = client.getUserLogin()
            if (username.isNotBlank()) settings.saveUsername(username)
            val fullName = "$username/APKTrial-Workspace"

            when (val result = client.getMyApks(fullName)) {
                is GitHubClient.Result.Err -> {
                    _loadingRemote.value = false
                    _remoteStatus.value = "i18n:error_load_failed|${result.message}"
                }
                is GitHubClient.Result.Ok -> {


                    for (remote in result.value) {
                        try {
                            val dlResp = client.downloadArtifactZipDirect(remote.downloadUrl)
                            if (dlResp != null) {
                                apkStore.extractApkFromArtifactZip(dlResp, remote.name)
                            }
                        } catch (_: Exception) { }
                    }
                    refreshApkList()
                    _loadingRemote.value = false
                    _remoteStatus.value = if (result.value.isEmpty()) {
                        "i18n:no_remote_apks"
                    } else {
                        "i18n:loaded_from_github|${result.value.size}"
                    }
                }
            }
        }
    }

    fun onZipSelected(uri: Uri, displayName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val bytes = getApplication<Application>().contentResolver
                    .openInputStream(uri)?.use { it.readBytes() }
                if (bytes == null) {
                    pendingZipBytes = null
                    _selectedZipName.value = null
                    _projectMetadata.value = null
                    _buildState.value = BuildState(BuildStatus.FAILED, com.apktrial.app.data.I18n.get("error_read_zip_failed"))
                    return@launch
                }
                val validation = ProjectArchiveManager.validate(bytes)
                if (!validation.valid) {
                    pendingZipBytes = null
                    _selectedZipName.value = null
                    _projectMetadata.value = null
                    _buildState.value = BuildState(BuildStatus.FAILED, com.apktrial.app.data.I18n.getf("invalid_project_zip", validation.message))
                    return@launch
                }
                applySelectedZip(bytes, displayName)
                saveToWorkspace(bytes, displayName)
            } catch (e: Exception) {
                pendingZipBytes = null
                _selectedZipName.value = null
                _projectMetadata.value = null
                _buildState.value = BuildState(BuildStatus.FAILED, com.apktrial.app.data.I18n.getf("error_read_zip", e.message ?: ""))
            }
        }
    }

    private fun applySelectedZip(bytes: ByteArray, displayName: String) {
        pendingZipBytes = bytes
        pendingZipBaseName = displayName.removeSuffix(".zip").removeSuffix(".ZIP").ifBlank { "project" }
        _selectedZipName.value = displayName
        _projectMetadata.value = ProjectArchiveManager.readMetadata(bytes)
        _snapshotStatus.value = ""
        setIdleStatusUnlessBuilding(BuildStatus.IDLE, com.apktrial.app.data.I18n.getf("zip_selected", displayName))
    }


    private fun saveToWorkspace(bytes: ByteArray, displayName: String) {
        try {
            val saved = workspace.saveProject(bytes, displayName)
            _workspaceStatus.value = com.apktrial.app.data.I18n.getf("workspace_saved_local", saved.name)
        } catch (e: Exception) {
            _workspaceStatus.value = com.apktrial.app.data.I18n.getf("workspace_save_failed", e.message ?: "")
        }
        refreshWorkspaceProjects()
    }

    fun refreshWorkspaceProjects() {
        _workspaceProjects.value = workspace.listProjects()
    }


    fun selectWorkspaceProject(project: WorkspaceProject) {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = workspace.readProject(project)
            if (bytes == null) {
                refreshWorkspaceProjects()
                _workspaceStatus.value = com.apktrial.app.data.I18n.get("error_read_zip_failed")
                return@launch
            }
            val validation = ProjectArchiveManager.validate(bytes)
            if (!validation.valid) {
                _workspaceStatus.value = com.apktrial.app.data.I18n.getf("invalid_project_zip", validation.message)
                return@launch
            }
            applySelectedZip(bytes, project.name + ".zip")
        }
    }


    fun importApkToWorkspace(entry: ApkEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = ApkImporter.unpack(java.io.File(entry.path), workspace.unpackedDir)

                val decompileNote = try {
                    val count = com.apktrial.app.data.toolchain.ApkDecompiler.decompile(getApplication(), result.projectDir)
                    com.apktrial.app.data.I18n.getf("decompile_done", count.toString())
                } catch (e: Exception) {
                    com.apktrial.app.data.I18n.getf("decompile_unavailable", e.message ?: "")
                }
                _workspaceStatus.value = com.apktrial.app.data.I18n.getf("apk_import_done", result.projectDir.name) + " · " + decompileNote
            } catch (e: Exception) {
                _workspaceStatus.value = com.apktrial.app.data.I18n.getf("apk_import_failed", e.message ?: "")
            }
        }
    }

    fun clearSelectedZip() {
        pendingZipBytes = null
        _selectedZipName.value = null
        _projectMetadata.value = null
        _snapshotStatus.value = ""
        if (!BuildSession.isRunning) {
            stopTimer()
            _buildState.value = BuildState()
        }
    }

    private fun saveLocalSnapshot(bytes: ByteArray, projectName: String): File {
        val snapshotDir = File(getApplication<Application>().filesDir, "snapshots").apply { mkdirs() }
        val safeName = projectName.substringAfterLast('/').substringAfterLast('\\')
            .removeSuffix(".zip").replace(Regex("[^A-Za-z0-9._-]+"), "_").take(70).ifBlank { "project" }
        val time = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val file = File(snapshotDir, "${time}__${safeName}.zip")
        file.writeBytes(bytes)
        return file
    }

    fun refreshLocalSnapshots() {
        val snapshotDir = File(getApplication<Application>().filesDir, "snapshots")
        _localSnapshots.value = snapshotDir.listFiles { file -> file.isFile && file.extension.equals("zip", ignoreCase = true) }
            ?.map { SnapshotEntry(it.name, it.absolutePath, it.length(), it.lastModified()) }
            ?.sortedByDescending { it.createdAt }
            ?: emptyList()
    }

    fun deleteLocalSnapshot(snapshot: SnapshotEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            val file = File(snapshot.path)
            val deleted = !file.exists() || (file.isFile && file.delete())
            withContext(Dispatchers.Main) {
                refreshLocalSnapshots()
                _snapshotStatus.value = if (deleted) {
                    com.apktrial.app.data.I18n.get("snapshot_deleted")
                } else {
                    com.apktrial.app.data.I18n.get("snapshot_delete_failed")
                }
            }
        }
    }

    fun restoreLocalSnapshot(snapshot: SnapshotEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val file = File(snapshot.path)
                require(file.exists() && file.isFile) { "Snapshot file no longer exists." }
                val bytes = file.readBytes()
                val validation = ProjectArchiveManager.validate(bytes)
                require(validation.valid) { validation.message }
                pendingZipBytes = bytes
                pendingZipBaseName = snapshot.name.removeSuffix(".zip").substringAfter("__", "snapshot")
                _selectedZipName.value = snapshot.name
                _projectMetadata.value = ProjectArchiveManager.readMetadata(bytes)
                _snapshotStatus.value = com.apktrial.app.data.I18n.getf("snapshot_restored", snapshot.name)
                setIdleStatusUnlessBuilding(BuildStatus.IDLE, com.apktrial.app.data.I18n.getf("zip_selected", snapshot.name))
            } catch (e: Exception) {
                _snapshotStatus.value = e.message ?: com.apktrial.app.data.I18n.get("error_generic")
            }
        }
    }

    fun createLocalSnapshot() {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = pendingZipBytes ?: run {
                _snapshotStatus.value = com.apktrial.app.data.I18n.get("error_select_zip_first")
                return@launch
            }
            try {
                val file = saveLocalSnapshot(bytes, pendingZipBaseName)
                refreshLocalSnapshots()
                _snapshotStatus.value = com.apktrial.app.data.I18n.getf("snapshot_saved", file.name)
            } catch (e: Exception) {
                _snapshotStatus.value = com.apktrial.app.data.I18n.getf("error_read_zip", e.message ?: "")
            }
        }
    }

    fun configureSelectedProject(config: ProjectArchiveManager.Configuration) {
        viewModelScope.launch(Dispatchers.IO) {
            val current = pendingZipBytes ?: return@launch
            try {

                val autoSnapshot = settings.autoSnapshotsEnabled.first()
                val snapshotFile = if (autoSnapshot) saveLocalSnapshot(current, pendingZipBaseName) else null
                refreshLocalSnapshots()
                val configured = ProjectArchiveManager.configure(current, config)
                val validation = ProjectArchiveManager.validate(configured)
                require(validation.valid) { validation.message }
                pendingZipBytes = configured
                _projectMetadata.value = ProjectArchiveManager.readMetadata(configured)
                saveToWorkspace(configured, pendingZipBaseName)
                _snapshotStatus.value = snapshotFile?.let { com.apktrial.app.data.I18n.getf("snapshot_saved", it.name) } ?: ""
                setIdleStatusUnlessBuilding(BuildStatus.IDLE, com.apktrial.app.data.I18n.getf("zip_selected", _selectedZipName.value ?: "project.zip"))
            } catch (e: Exception) {
                _buildState.value = BuildState(BuildStatus.FAILED, e.message ?: com.apktrial.app.data.I18n.get("error_generic"))
            }
        }
    }

    fun loadTrashProjects() {
        viewModelScope.launch(Dispatchers.IO) {
            val local = trashStore.list()
            val token = settings.token.first()
            if (token.isBlank()) {
                _trashProjects.value = local
                _trashStatus.value = if (local.isEmpty()) com.apktrial.app.data.I18n.get("trash_empty") else ""
                return@launch
            }
            val client = GitHubClient(token)
            val repo = when (val result = client.createRepo("APKTrial-Workspace")) {
                is GitHubClient.Result.Ok -> result.value
                is GitHubClient.Result.Err -> {
                    _trashProjects.value = local
                    _trashStatus.value = if (local.isEmpty()) com.apktrial.app.data.I18n.getf("trash_status_error", result.message) else ""
                    return@launch
                }
            }
            when (val result = client.listWorkspaceTrash(repo)) {
                is GitHubClient.Result.Ok -> {
                    val remote = result.value.map { item ->
                        TrashItem(
                            id = "github:${item.path}",
                            name = item.originalName,
                            kind = TrashKind.PROJECT,
                            deletedAtMillis = item.deletedAtMillis,
                            githubPath = item.path,
                            githubSha = item.sha,
                            downloadUrl = item.downloadUrl,
                            isRemote = true
                        )
                    }
                    val all = (local + remote).sortedByDescending { it.deletedAtMillis }
                    _trashProjects.value = all
                    _trashStatus.value = if (all.isEmpty()) com.apktrial.app.data.I18n.get("trash_empty") else ""
                }
                is GitHubClient.Result.Err -> {
                    _trashProjects.value = local
                    _trashStatus.value = if (local.isEmpty()) com.apktrial.app.data.I18n.getf("trash_status_error", result.message) else ""
                }
            }
        }
    }

    fun moveSelectedProjectToTrash() {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = pendingZipBytes ?: return@launch
            val name = pendingZipBaseName
            val localItem = trashStore.moveProject(bytes, name)
            pendingZipBytes = null
            _selectedZipName.value = null
            _projectMetadata.value = null
            if (!BuildSession.isRunning) _buildState.value = BuildState()
            val token = settings.token.first()
            if (token.isNotBlank()) {
                val client = GitHubClient(token)
                val repo = when (val result = client.createRepo("APKTrial-Workspace")) {
                    is GitHubClient.Result.Ok -> result.value
                    is GitHubClient.Result.Err -> null
                }
                if (repo != null) client.moveProjectToTrash(repo, bytes, name)
            }
            loadTrashProjects()
            _trashStatus.value = if (localItem != null) com.apktrial.app.data.I18n.get("trash_moved") else com.apktrial.app.data.I18n.get("error_generic")
        }
    }

    fun permanentlyDeleteTrashProject(item: TrashItem) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!item.isRemote) {
                trashStore.delete(item)
                loadTrashProjects()
                return@launch
            }
            val token = settings.token.first()
            if (token.isBlank()) {
                _trashStatus.value = com.apktrial.app.data.I18n.get("error_no_token")
                return@launch
            }
            val client = GitHubClient(token)
            val repo = when (val result = client.createRepo("APKTrial-Workspace")) {
                is GitHubClient.Result.Ok -> result.value
                is GitHubClient.Result.Err -> {
                    _trashStatus.value = result.message
                    return@launch
                }
            }
            when (val result = client.permanentlyDeleteTrashItem(repo, GitHubClient.WorkspaceTrashItem(item.name, item.name, item.githubPath, item.githubSha, item.deletedAtMillis, item.downloadUrl))) {
                is GitHubClient.Result.Ok -> loadTrashProjects()
                is GitHubClient.Result.Err -> _trashStatus.value = result.message
            }
        }
    }

    fun restoreTrashProject(item: TrashItem) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!item.isRemote) {
                if (item.kind == TrashKind.APK) {
                    val restored = trashStore.restoreApk(item, apkStore.directory)
                    if (restored != null) {
                        refreshApkList()
                        loadTrashProjects()
                    } else {
                        _trashStatus.value = com.apktrial.app.data.I18n.get("error_generic")
                    }
                } else {
                    val bytes = trashStore.readProject(item)
                    if (bytes == null) {
                        _trashStatus.value = com.apktrial.app.data.I18n.get("error_read_zip_failed")
                        return@launch
                    }
                    val validation = ProjectArchiveManager.validate(bytes)
                    if (!validation.valid) {
                        _trashStatus.value = com.apktrial.app.data.I18n.getf("invalid_project_zip", validation.message)
                    } else {
                        trashStore.delete(item)
                        val name = item.name.removeSuffix(".zip") + ".zip"
                        applySelectedZip(bytes, name)
                        saveToWorkspace(bytes, name)
                        loadTrashProjects()
                    }
                }
                return@launch
            }
            val token = settings.token.first()
            if (token.isBlank()) {
                _trashStatus.value = com.apktrial.app.data.I18n.get("error_no_token")
                return@launch
            }
            val client = GitHubClient(token)
            val repo = when (val result = client.createRepo("APKTrial-Workspace")) {
                is GitHubClient.Result.Ok -> result.value
                is GitHubClient.Result.Err -> {
                    _trashStatus.value = result.message
                    return@launch
                }
            }
            when (val result = client.restoreWorkspaceProject(repo, GitHubClient.WorkspaceTrashItem(item.name, item.name, item.githubPath, item.githubSha, item.deletedAtMillis, item.downloadUrl))) {
                is GitHubClient.Result.Err -> _trashStatus.value = result.message
                is GitHubClient.Result.Ok -> {
                    val bytes = result.value.zipBytes
                    val validation = ProjectArchiveManager.validate(bytes)
                    if (!validation.valid) {
                        _trashStatus.value = com.apktrial.app.data.I18n.getf("invalid_project_zip", validation.message)
                    } else {
                        pendingZipBytes = bytes
                        pendingZipBaseName = result.value.name.removeSuffix(".zip")
                        _selectedZipName.value = result.value.name
                        _projectMetadata.value = ProjectArchiveManager.readMetadata(bytes)
                        setIdleStatusUnlessBuilding(BuildStatus.IDLE, com.apktrial.app.data.I18n.getf("zip_selected", result.value.name))
                        loadTrashProjects()
                    }
                }
            }
        }
    }

    fun deleteApk(entry: ApkEntry) {
        val moved = trashStore.moveApk(File(entry.path), entry.name)
        if (moved == null) apkStore.delete(entry.path)
        _interactedApks.value = _interactedApks.value - entry.path
        refreshApkList()
        loadTrashProjects()
    }

    fun markAsInteracted(path: String) {
        _interactedApks.value = _interactedApks.value + path
    }

    fun installApk(context: Context, entry: ApkEntry) {
        try {
            val file = File(entry.path)
            if (!file.exists()) return
            val uri = FileProvider.getUriForFile(context, "com.apktrial.app.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) == null) {
                throw IllegalStateException(com.apktrial.app.data.I18n.get("error_no_installer"))
            }
            context.startActivity(intent)
            markAsInteracted(entry.path)
        } catch (e: Exception) {
            setIdleStatusUnlessBuilding(BuildStatus.FAILED, com.apktrial.app.data.I18n.getf("error_install", e.message ?: ""))
        }
    }

    fun shareApk(context: Context, entry: ApkEntry) {
        try {
            val file = File(entry.path)
            if (!file.exists()) return
            val uri = FileProvider.getUriForFile(context, "com.apktrial.app.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/vnd.android.package-archive"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, com.apktrial.app.data.I18n.get("share_chooser_title")))
            markAsInteracted(entry.path)
        } catch (e: Exception) {
            setIdleStatusUnlessBuilding(BuildStatus.FAILED, com.apktrial.app.data.I18n.getf("error_share", e.message ?: ""))
        }
    }

    fun downloadApk(context: Context, entry: ApkEntry) {

        viewModelScope.launch(Dispatchers.IO) {
            val file = File(entry.path)
            if (!file.isFile) return@launch

            try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    val resolver = context.contentResolver
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/ApkTrial")
                        put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("MediaStore insert returned null")
                    try {
                        resolver.openOutputStream(uri)?.use { output ->
                            file.inputStream().use { input -> input.copyTo(output, 64 * 1024) }
                        } ?: throw IllegalStateException("MediaStore output stream unavailable")
                        val published = resolver.update(uri, android.content.ContentValues().apply {
                            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                        }, null, null)
                        if (published <= 0) throw IllegalStateException("Downloaded APK could not be published")
                    } catch (e: Exception) {
                        resolver.delete(uri, null, null)
                        throw e
                    }
                } else {
                    val downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                    val apkTrialDir = File(downloadsDir, "ApkTrial")
                    if (!apkTrialDir.exists() && !apkTrialDir.mkdirs()) {
                        throw IllegalStateException("Downloads directory is unavailable")
                    }
                    val destination = File(apkTrialDir, file.name)
                    file.inputStream().use { input ->
                        destination.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                    }
                }

                markAsInteracted(entry.path)
                setIdleStatusUnlessBuilding(
                    BuildStatus.SUCCESS,
                    com.apktrial.app.data.I18n.getf("saved_to_downloads", file.name)
                )
            } catch (primaryError: Exception) {

                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
                    setIdleStatusUnlessBuilding(
                        BuildStatus.FAILED,
                        com.apktrial.app.data.I18n.getf("error_download", primaryError.message ?: "")
                    )
                    return@launch
                }

                try {
                    val resolver = context.contentResolver
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/ApkTrial")
                        put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("MediaStore insert returned null")
                    try {
                        resolver.openOutputStream(uri)?.use { output ->
                            file.inputStream().use { input -> input.copyTo(output, 64 * 1024) }
                        } ?: throw IllegalStateException("MediaStore output stream unavailable")
                        val published = resolver.update(uri, android.content.ContentValues().apply {
                            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                        }, null, null)
                        if (published <= 0) throw IllegalStateException("Downloaded APK could not be published")
                    } catch (e: Exception) {
                        resolver.delete(uri, null, null)
                        throw e
                    }

                    markAsInteracted(entry.path)
                    setIdleStatusUnlessBuilding(
                        BuildStatus.SUCCESS,
                        com.apktrial.app.data.I18n.getf("saved_to_downloads", file.name)
                    )
                } catch (fallbackError: Exception) {
                    setIdleStatusUnlessBuilding(
                        BuildStatus.FAILED,
                        com.apktrial.app.data.I18n.getf("error_download", fallbackError.message ?: primaryError.message ?: "")
                    )
                }
            }
        }
    }


    private fun runLocalBuild(zipBytes: ByteArray) {
        val context = getApplication<Application>()
        val stageOrder = LocalApkBuilder.Stage.values()
        val stageMap = LinkedHashMap<LocalApkBuilder.Stage, BuildStageProgress>()
        fun snapshot(): List<BuildStageProgress> = stageOrder.map { stage ->
            stageMap[stage] ?: BuildStageProgress(stage.title)
        }
        _buildState.value = BuildState(
            BuildStatus.BUILDING,
            com.apktrial.app.data.I18n.get("build_preparing"),
            _elapsedSeconds.value,
            progress = 0,
            stages = snapshot()
        )
        var projectDir: File? = null
        var workDir: File? = null
        try {

            ToolchainStore.ensureInstalled(context)
            OfflineArtifactStore.ensureInstalled(context)
            projectDir = LocalBuildEngine.unpackProjectZip(zipBytes, context.cacheDir)
            workDir = File(context.cacheDir, "apk-build-${System.nanoTime()}").apply { mkdirs() }
            val result = LocalApkBuilder.build(
                context = context,
                projectDirectory = projectDir,
                workDir = workDir,
                callbacks = LocalApkBuilder.Callbacks(
                    onStage = { update ->
                        val mapped = when (update.status) {
                            LocalApkBuilder.StageStatus.PENDING -> BuildStageStatus.PENDING
                            LocalApkBuilder.StageStatus.RUNNING -> BuildStageStatus.RUNNING
                            LocalApkBuilder.StageStatus.DONE -> BuildStageStatus.DONE
                            LocalApkBuilder.StageStatus.SKIPPED -> BuildStageStatus.SKIPPED
                            LocalApkBuilder.StageStatus.FAILED -> BuildStageStatus.FAILED
                        }
                        stageMap[update.stage] = BuildStageProgress(update.stage.title, mapped, update.detail)
                        val text = when (update.status) {
                            LocalApkBuilder.StageStatus.RUNNING -> "${update.stage.title}…"
                            LocalApkBuilder.StageStatus.DONE -> "${update.stage.title}: ✓"
                            LocalApkBuilder.StageStatus.SKIPPED -> "${update.stage.title}: –"
                            LocalApkBuilder.StageStatus.FAILED -> com.apktrial.app.data.I18n.getf2("stage_failed", update.stage.title, update.detail.take(600))
                            LocalApkBuilder.StageStatus.PENDING -> update.stage.title
                        }
                        _buildState.value = BuildState(
                            status = if (update.status == LocalApkBuilder.StageStatus.FAILED) BuildStatus.FAILED else BuildStatus.BUILDING,
                            message = text,
                            elapsedSeconds = _elapsedSeconds.value,
                            progress = _buildState.value.progress,
                            stages = snapshot()
                        )
                    },
                    onProgress = { percent, message ->
                        _buildState.value = _buildState.value.copy(
                            progress = percent,
                            message = message.ifBlank { _buildState.value.message }
                        )
                    },
                    onLog = { line -> android.util.Log.d("ApkTrialLocalBuild", line) }
                )
            )
            val entry = apkStore.importApk(result.signedApk, result.signedApk.name, deleteSource = true)
            _apks.value = apkStore.listApks()
            _buildState.value = BuildState(
                BuildStatus.SUCCESS,
                com.apktrial.app.data.I18n.getf("local_build_done", entry.name),
                _elapsedSeconds.value,
                progress = 100,
                stages = snapshot()
            )
        } catch (error: Throwable) {
            val reason = LocalApkBuilder.describeError(error)
            _buildState.value = BuildState(
                BuildStatus.FAILED,
                com.apktrial.app.data.I18n.getf("local_build_failed", reason),
                _elapsedSeconds.value,
                progress = -1,
                stages = snapshot()
            )
        } finally {
            projectDir?.deleteRecursively()
            workDir?.deleteRecursively()
        }
    }


    private fun setIdleStatusUnlessBuilding(status: BuildStatus, message: String) {
        if (!BuildSession.isRunning) _buildState.value = BuildState(status, message)
    }

    private fun startTimer() = BuildSession.startTimer()

    private fun stopTimer() = BuildSession.stopTimer()


    fun replaceProject(bytes: ByteArray, displayName: String) {
        applySelectedZip(bytes, displayName)
    }


    fun currentProjectBytes(): ByteArray? = pendingZipBytes


    fun startBuildWith(bytes: ByteArray) {
        pendingZipBytes = bytes
        startBuild()
    }

    fun startBuild() {
        if (BuildSession.isRunning) return
        val zipBytes = pendingZipBytes
        val buildBaseName = pendingZipBaseName
        if (zipBytes == null) {
            _buildState.value = BuildState(BuildStatus.FAILED, com.apktrial.app.data.I18n.get("error_select_zip_first"))
            return
        }

        BuildSession.begin(getApplication())
        startTimer()
        BuildSession.scope.launch {
          try {
            val validation = ProjectArchiveManager.validate(zipBytes)
            if (!validation.valid) {
                _buildState.value = BuildState(BuildStatus.FAILED, com.apktrial.app.data.I18n.getf("invalid_project_zip", validation.message))
                stopTimer(); return@launch
            }
            if (settings.autoSnapshotsEnabled.first()) {
                runCatching {
                    saveLocalSnapshot(zipBytes, buildBaseName)
                    refreshLocalSnapshots()
                }
            }


            if (settings.buildMode.first() == BuildMode.LOCAL) {
                runLocalBuild(zipBytes)
                stopTimer()
                return@launch
            }


            val token = settings.token.first()
            if (token.isBlank()) {
                _buildState.value = BuildState(BuildStatus.FAILED, com.apktrial.app.data.I18n.get("error_no_token"))
                stopTimer(); return@launch
            }

            val client = GitHubClient(token)


            _buildState.value = BuildState(BuildStatus.UPLOADING, "i18n:checking_token")
            when (val check = client.checkTokenCompatibility()) {
                is GitHubClient.Result.Err -> {
                    _buildState.value = BuildState(BuildStatus.FAILED, check.message)
                    stopTimer(); return@launch
                }
                is GitHubClient.Result.Ok -> {
                    if (check.value.isNotBlank()) settings.saveUsername(check.value)
                }
            }


            _buildState.value = BuildState(BuildStatus.UPLOADING, "i18n:preparing_repo")
            val repoResult = client.createRepo()
            val fullName = when (repoResult) {
                is GitHubClient.Result.Err -> {
                    _buildState.value = BuildState(BuildStatus.FAILED, repoResult.message)
                    stopTimer(); return@launch
                }
                is GitHubClient.Result.Ok -> repoResult.value
            }


            _buildState.value = BuildState(BuildStatus.UPLOADING, "i18n:configuring_build")
            val workflowContent = WorkflowTemplate.getYml(getApplication())
            when (val wfResult = client.putWorkflow(fullName, workflowContent)) {
                is GitHubClient.Result.Err -> {
                    _buildState.value = BuildState(BuildStatus.FAILED, wfResult.message)
                    stopTimer(); return@launch
                }
                is GitHubClient.Result.Ok -> {}
            }


            _buildState.value = BuildState(BuildStatus.UPLOADING, "i18n:backup_sources")
            when (val backupResult = client.backupWorkspaceProject(fullName, zipBytes, buildBaseName)) {
                is GitHubClient.Result.Err -> {
                    _buildState.value = BuildState(BuildStatus.FAILED, backupResult.message)
                    stopTimer(); return@launch
                }
                is GitHubClient.Result.Ok -> {}
            }
            when (val projectResult = client.storeWorkspaceProject(fullName, zipBytes, buildBaseName)) {
                is GitHubClient.Result.Err -> {
                    _buildState.value = BuildState(BuildStatus.FAILED, projectResult.message)
                    stopTimer(); return@launch
                }
                is GitHubClient.Result.Ok -> {}
            }


            _buildState.value = BuildState(BuildStatus.UPLOADING, "i18n:uploading_project")
            when (val uploadResult = client.uploadZipToRepo(
                fullName,
                zipBytes,
                onBytes = { f ->
                    _buildState.value = _buildState.value.copy(
                        status = BuildStatus.UPLOADING,
                        progress = (100 * f.coerceIn(0f, 1f)).toInt()
                    )
                }
            )) {
                is GitHubClient.Result.Err -> {
                    _buildState.value = BuildState(BuildStatus.FAILED, uploadResult.message)
                    stopTimer(); return@launch
                }
                is GitHubClient.Result.Ok -> {}
            }


            _buildState.value = BuildState(BuildStatus.UPLOADING, "i18n:starting_build")
            val clockSkewMargin = 15000L
            val buildStartTime = (client.getServerTimeMillis() ?: System.currentTimeMillis()) - clockSkewMargin


            _buildState.value = _buildState.value.copy(status = BuildStatus.BUILDING, message = "i18n:waiting_for_start")
            val smartLogFilter = settings.smartLogFilterEnabled.first()
            val runId = when (val runResult = client.waitForRunCompletion(fullName, buildStartTime, smartLogFilter) { msg, _ ->
                _buildState.value = _buildState.value.copy(status = BuildStatus.BUILDING, message = msg)
            }) {
                is GitHubClient.Result.Err -> {
                    stopTimer()
                    _buildState.value = BuildState(BuildStatus.FAILED, runResult.message, _elapsedSeconds.value)
                    stopTimer(); return@launch
                }
                is GitHubClient.Result.Ok -> runResult.value
            }


            _buildState.value = _buildState.value.copy(status = BuildStatus.DOWNLOADING, message = "i18n:downloading_apk")
            val artifactResult = client.downloadArtifactZip(
                fullName,
                runId,
                onBytes = { f ->
                    _buildState.value = _buildState.value.copy(
                        status = BuildStatus.DOWNLOADING,
                        progress = (100 * f.coerceIn(0f, 1f)).toInt()
                    )
                }
            ) { msg ->
                _buildState.value = _buildState.value.copy(status = BuildStatus.DOWNLOADING, message = msg)
            }
            val artifactBytes = when (artifactResult) {
                is GitHubClient.Result.Err -> {
                    stopTimer()
                    _buildState.value = BuildState(BuildStatus.FAILED, artifactResult.message, _elapsedSeconds.value)
                    stopTimer(); return@launch
                }
                is GitHubClient.Result.Ok -> artifactResult.value
            }


            val saved = withContext(Dispatchers.IO) {
                apkStore.extractApkFromArtifactZip(artifactBytes, buildBaseName)
            }

            if (saved == null) {
                stopTimer()
                _buildState.value = BuildState(BuildStatus.FAILED, com.apktrial.app.data.I18n.get("error_no_apk_in_artifact"), _elapsedSeconds.value)
                stopTimer(); return@launch
            }

            stopTimer()
            refreshApkList()
            if (pendingZipBytes === zipBytes) {
                pendingZipBytes = null
                _selectedZipName.value = null
                _projectMetadata.value = null
            }
            _buildState.value = BuildState(
                BuildStatus.SUCCESS,
                "i18n:build_done|${saved.name}",
                _elapsedSeconds.value,
                progress = 100
            )
          } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
          } catch (e: Exception) {

            stopTimer()
            _buildState.value = BuildState(
                BuildStatus.FAILED,
                e.message ?: com.apktrial.app.data.I18n.get("error_generic"),
                _elapsedSeconds.value
            )
          }
        }
    }
}
