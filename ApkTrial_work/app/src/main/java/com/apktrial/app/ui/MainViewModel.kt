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
import com.apktrial.app.network.GitHubClient
import com.apktrial.app.network.WorkflowTemplate
import com.apktrial.app.updateBuildNotification
import kotlinx.coroutines.Dispatchers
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

    /** Локальная рабочая среда ApkTrial Workspace: проекты и распакованные APK. */
    private val workspace = LocalWorkspace(application)

    private val _workspaceProjects = MutableStateFlow<List<WorkspaceProject>>(emptyList())
    val workspaceProjects: StateFlow<List<WorkspaceProject>> = _workspaceProjects.asStateFlow()

    private val _workspaceStatus = MutableStateFlow("")
    val workspaceStatus: StateFlow<String> = _workspaceStatus.asStateFlow()

    private val _apks = MutableStateFlow<List<ApkEntry>>(emptyList())
    val apks: StateFlow<List<ApkEntry>> = _apks.asStateFlow()

    // Состояние сборки общее для процесса (см. BuildSession): закрытие экрана его не сбрасывает.
    private val _buildState = BuildSession.state
    val buildState: StateFlow<BuildState> = _buildState.asStateFlow()

    // Таймер вынесен в отдельный StateFlow: раньше он раз в секунду обновлял
    // весь BuildState целиком, что триггерило recomposition всего экрана
    // (списка APK, шапки и т.д.) и вызывало подлагивание анимаций во время сборки.
    // Теперь recomposition затрагивает только сам текст с таймером.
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

    private val _trashProjects = MutableStateFlow<List<GitHubClient.WorkspaceTrashItem>>(emptyList())
    val trashProjects: StateFlow<List<GitHubClient.WorkspaceTrashItem>> = _trashProjects.asStateFlow()

    private val _trashStatus = MutableStateFlow("")
    val trashStatus: StateFlow<String> = _trashStatus.asStateFlow()

    // Track which APKs have been shared/downloaded
    private val _interactedApks = MutableStateFlow<Set<String>>(emptySet())
    val interactedApks: StateFlow<Set<String>> = _interactedApks.asStateFlow()

    private var autoLoaded = false

    private val _offlineToolsReady = MutableStateFlow(false)
    val offlineToolsReady: StateFlow<Boolean> = _offlineToolsReady.asStateFlow()

    private val _offlineToolsStatus = MutableStateFlow("Подготовка встроенных инструментов…")
    val offlineToolsStatus: StateFlow<String> = _offlineToolsStatus.asStateFlow()

    init {
        // Базовые DEX-инструменты и переданные Kotlin/AndroidX-артефакты уже лежат в APK.
        // Копирование и SHA-256-проверка выполняются в IO, без сети и без блокировки UI.
        // Kotlin JAR сохраняются как исходные JVM-артефакты: Android runner и Compose plugin
        // ещё не готовы, поэтому эти файлы не выдаются за рабочий компилятор.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                ToolchainStore.ensureInstalled(application)
                val artifactReport = OfflineArtifactStore.ensureInstalled(application)
                _offlineToolsReady.value = true
                _offlineToolsStatus.value = "Базовые инструменты готовы офлайн. ${artifactReport.message}"
            } catch (error: Exception) {
                _offlineToolsReady.value = false
                _offlineToolsStatus.value = "Не удалось подготовить встроенные инструменты: ${error.message ?: error.javaClass.simpleName}"
            }
        }

        // Workspace читается сразу: список проектов появляется на главном экране
        // без ожидания сети (локальная папка, обычный listFiles).
        // Чтение файлов в фоне: первый кадр не ждёт диск.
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
        // Помечаем самый свежий APK как "isLatest", чтобы бейдж "NEW" в списке
        // вообще имел шанс появиться (раньше ApkEntry.isLatest всегда оставался
        // false по умолчанию и никогда не выставлялся здесь).
        _apks.value = list.mapIndexed { index, apk -> apk.copy(isLatest = index == 0) }
    }

    // Статус подтягивания списка APK с GitHub — отдельно от buildState, чтобы
    // фоновая загрузка списка никогда не задевала консоль/кнопку сборки.
    private val _remoteStatus = MutableStateFlow("")
    val remoteStatus: StateFlow<String> = _remoteStatus.asStateFlow()

    /**
     * Загрузить APK с GitHub артефактов.
     * ВАЖНО: раньше эта функция писала прогресс в тот же _buildState, которым
     * управляется кнопка "Собрать APK" и консольная панель под списком.
     * Из-за этого фоновое обновление списка (например, автозагрузка при
     * старте) переключало buildState в UPLOADING — кнопка теряла свой
     * фиолетовый вид/иконку и превращалась в "занятую" (как при реальной
     * сборке), а внизу вылезала консоль с текстом загрузки. Кнопка "Собрать
     * APK" должна оставаться собой всегда, кроме случая настоящей сборки —
     * поэтому здесь используется только loadingRemote/_remoteStatus,
     * buildState вообще не трогаем.
     */
    fun loadRemoteApks() {
        viewModelScope.launch(Dispatchers.IO) {
            val token = settings.token.first()
            if (token.isBlank()) {
                // Без токена не показываем длинную строку под списком на главном экране:
                // подсказка про токен есть в настройках (раздел GitHub-токена и корзины).
                _remoteStatus.value = ""
                return@launch
            }

            _loadingRemote.value = true
            _remoteStatus.value = "i18n:loading_remote"
            val client = GitHubClient(token)

            // Сначала получаем username
            // Never trust a previously cached login after a token change.
            val username = client.getUserLogin()
            if (username.isNotBlank()) settings.saveUsername(username)
            val fullName = "$username/APKTrial-Workspace"

            when (val result = client.getMyApks(fullName)) {
                is GitHubClient.Result.Err -> {
                    _loadingRemote.value = false
                    _remoteStatus.value = "i18n:error_load_failed|${result.message}"
                }
                is GitHubClient.Result.Ok -> {
                    // Скачиваем каждый удалённый APK и сохраняем локально.
                    // РАНЬШЕ: каждый скачанный с GitHub файл сразу добавлялся в
                    // _interactedApks — это гасило бейдж "NEW" для абсолютно
                    // любого APK, даже если пользователь его толком не видел.
                    // Из-за этого бейдж "новый APK" никогда не появлялся после
                    // автозагрузки с GitHub (то, что было описано как "липа
                    // для появления новых сломана"). Теперь простое скачивание
                    // списка с GitHub НЕ считается "взаимодействием" —
                    // взаимодействием считается только осознанное действие
                    // пользователя: установка, "поделиться" или скачивание в
                    // Downloads через markAsInteracted().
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

    /** Автоматически сохраняет проект в ApkTrial Workspace и обновляет список. */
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

    /** Открыть проект из ApkTrial Workspace: тот же путь, что и выбор ZIP из файлов. */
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

    /** Распаковывает APK из списка в папку Workspace/Unpacked (см. ApkImporter). */
    fun importApkToWorkspace(entry: ApkEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = ApkImporter.unpack(java.io.File(entry.path), workspace.unpackedDir)
                // Декомпиляция в smali: если инструменты недоступны, распаковка всё равно остаётся.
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
                // A recovery point is always written before changing source files.
                val snapshotFile = saveLocalSnapshot(current, pendingZipBaseName)
                refreshLocalSnapshots()
                val configured = ProjectArchiveManager.configure(current, config)
                val validation = ProjectArchiveManager.validate(configured)
                require(validation.valid) { validation.message }
                pendingZipBytes = configured
                _projectMetadata.value = ProjectArchiveManager.readMetadata(configured)
                saveToWorkspace(configured, pendingZipBaseName)
                _snapshotStatus.value = com.apktrial.app.data.I18n.getf("snapshot_saved", snapshotFile.name)
                setIdleStatusUnlessBuilding(BuildStatus.IDLE, com.apktrial.app.data.I18n.getf("zip_selected", _selectedZipName.value ?: "project.zip"))
            } catch (e: Exception) {
                _buildState.value = BuildState(BuildStatus.FAILED, e.message ?: com.apktrial.app.data.I18n.get("error_generic"))
            }
        }
    }

    fun loadTrashProjects() {
        viewModelScope.launch(Dispatchers.IO) {
            val token = settings.token.first()
            if (token.isBlank()) {
                _trashProjects.value = emptyList()
                _trashStatus.value = com.apktrial.app.data.I18n.get("error_no_token")
                return@launch
            }
            _trashStatus.value = com.apktrial.app.data.I18n.get("trash_status_loading")
            val client = GitHubClient(token)
            val repo = when (val result = client.createRepo("APKTrial-Workspace")) {
                is GitHubClient.Result.Ok -> result.value
                is GitHubClient.Result.Err -> {
                    _trashStatus.value = com.apktrial.app.data.I18n.getf("trash_status_error", result.message)
                    return@launch
                }
            }
            when (val result = client.listWorkspaceTrash(repo)) {
                is GitHubClient.Result.Ok -> {
                    _trashProjects.value = result.value
                    _trashStatus.value = if (result.value.isEmpty()) com.apktrial.app.data.I18n.get("trash_empty") else ""
                }
                is GitHubClient.Result.Err -> _trashStatus.value = com.apktrial.app.data.I18n.getf("trash_status_error", result.message)
            }
        }
    }

    fun moveSelectedProjectToTrash() {
        viewModelScope.launch(Dispatchers.IO) {
            val bytes = pendingZipBytes ?: return@launch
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
            when (val result = client.moveProjectToTrash(repo, bytes, pendingZipBaseName)) {
                is GitHubClient.Result.Ok -> {
                    pendingZipBytes = null
                    _selectedZipName.value = null
                    _projectMetadata.value = null
                    if (!BuildSession.isRunning) _buildState.value = BuildState()
                    loadTrashProjects()
                }
                is GitHubClient.Result.Err -> _trashStatus.value = result.message
            }
        }
    }

    fun permanentlyDeleteTrashProject(item: GitHubClient.WorkspaceTrashItem) {
        viewModelScope.launch(Dispatchers.IO) {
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
            when (val result = client.permanentlyDeleteTrashItem(repo, item)) {
                is GitHubClient.Result.Ok -> loadTrashProjects()
                is GitHubClient.Result.Err -> _trashStatus.value = result.message
            }
        }
    }

    fun restoreTrashProject(item: GitHubClient.WorkspaceTrashItem) {
        viewModelScope.launch(Dispatchers.IO) {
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
            when (val result = client.restoreWorkspaceProject(repo, item)) {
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
        apkStore.delete(entry.path)
        _interactedApks.value = _interactedApks.value - entry.path
        refreshApkList()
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
        // File copy can be tens or hundreds of megabytes; never run it on the UI thread.
        viewModelScope.launch(Dispatchers.IO) {
            val file = File(entry.path)
            if (!file.isFile) return@launch

            try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    val resolver = context.contentResolver
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                        put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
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
                    if (!downloadsDir.exists() && !downloadsDir.mkdirs()) {
                        throw IllegalStateException("Downloads directory is unavailable")
                    }
                    val destination = File(downloadsDir, file.name)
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
                // MediaStore fallback is available on Android 10+ only.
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
                        put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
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

    /**
     * Полная локальная сборка без сети: все этапы идут на устройстве, реальный
     * прогресс и ошибки показываются в BuildState.stages. APK не уходит в GitHub.
     */
    private fun runLocalBuild(zipBytes: ByteArray) {
        val context = getApplication<Application>()
        val stageOrder = LocalApkBuilder.Stage.values()
        val stageMap = LinkedHashMap<LocalApkBuilder.Stage, BuildStageProgress>()
        fun snapshot(): List<BuildStageProgress> = stageOrder.map { stage ->
            stageMap[stage] ?: BuildStageProgress(stage.title)
        }
        _buildState.value = BuildState(
            BuildStatus.BUILDING,
            "Подготовка локальных инструментов…",
            _elapsedSeconds.value,
            progress = 0,
            stages = snapshot()
        )
        var projectDir: File? = null
        var workDir: File? = null
        try {
            // Повторный вызов безопасен: повреждённый toolchain восстанавливается из assets.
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
                            LocalApkBuilder.StageStatus.DONE -> "${update.stage.title}: готово"
                            LocalApkBuilder.StageStatus.SKIPPED -> "${update.stage.title}: пропущено"
                            LocalApkBuilder.StageStatus.FAILED -> "Ошибка этапа «${update.stage.title}»: ${update.detail.take(1200)}"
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
                "Локальная сборка завершена: ${entry.name}",
                _elapsedSeconds.value,
                progress = 100,
                stages = snapshot()
            )
        } catch (error: Throwable) {
            val reason = error.message ?: error.javaClass.simpleName
            _buildState.value = BuildState(
                BuildStatus.FAILED,
                "Локальная сборка не удалась: $reason",
                _elapsedSeconds.value,
                progress = -1,
                stages = snapshot()
            )
        } finally {
            projectDir?.deleteRecursively()
            workDir?.deleteRecursively()
        }
    }

    /** Статус «выбран ZIP» и т.п. не должен затирать сборку, которая идёт в фоне. */
    private fun setIdleStatusUnlessBuilding(status: BuildStatus, message: String) {
        if (!BuildSession.isRunning) _buildState.value = BuildState(status, message)
    }

    private fun startTimer() = BuildSession.startTimer()

    private fun stopTimer() = BuildSession.stopTimer()

    /** Полная сборка: токен → репо → workflow → ZIP → сборка → APK */
    /** Замена выбранного проекта на исправленный архив (после подтверждения человека). */
    fun replaceProject(bytes: ByteArray, displayName: String) {
        applySelectedZip(bytes, displayName)
    }

    /** Байты выбранного архива проекта: экран ИИ распаковывает их в папку агента. */
    fun currentProjectBytes(): ByteArray? = pendingZipBytes

    /** Сборка из чата: подменяем архив проекта на собранный из папки агента и запускаем обычную сборку. */
    fun startBuildWith(bytes: ByteArray) {
        pendingZipBytes = bytes
        startBuild()
    }

    fun startBuild() {
        if (BuildSession.isRunning) return  // сборка уже идёт: не запускаем вторую параллельно
        val zipBytes = pendingZipBytes
        val buildBaseName = pendingZipBaseName
        if (zipBytes == null) {
            _buildState.value = BuildState(BuildStatus.FAILED, com.apktrial.app.data.I18n.get("error_select_zip_first"))
            return
        }

        BuildSession.begin(getApplication())
        startTimer()  // таймер идёт с момента нажатия «Собрать APK»
        BuildSession.scope.launch {
          try {
            val validation = ProjectArchiveManager.validate(zipBytes)
            if (!validation.valid) {
                _buildState.value = BuildState(BuildStatus.FAILED, com.apktrial.app.data.I18n.getf("invalid_project_zip", validation.message))
                stopTimer(); return@launch
            }
            // В локальном режиме исходники не должны уходить в GitHub автоматически.
            // Пока полный Kotlin/Compose toolchain на устройстве отсутствует,
            // завершаем операцию понятным сообщением и сохраняем выбранный режим.
            if (settings.buildMode.first() == BuildMode.LOCAL) {
                runLocalBuild(zipBytes)
                stopTimer()
                return@launch
            }

            // Облачный режим GitHub Actions.
            val token = settings.token.first()
            if (token.isBlank()) {
                _buildState.value = BuildState(BuildStatus.FAILED, com.apktrial.app.data.I18n.get("error_no_token"))
                stopTimer(); return@launch
            }

            val client = GitHubClient(token)

            // Шаг 0: Проверка совместимости токена/прав — чтобы явная и понятная
            // ошибка показалась сразу, а не после нескольких минут ожидания сборки.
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

            // Шаг 1: Создаём/находим репозиторий
            _buildState.value = BuildState(BuildStatus.UPLOADING, "i18n:preparing_repo")
            val repoResult = client.createRepo()
            val fullName = when (repoResult) {
                is GitHubClient.Result.Err -> {
                    _buildState.value = BuildState(BuildStatus.FAILED, repoResult.message)
                    stopTimer(); return@launch
                }
                is GitHubClient.Result.Ok -> repoResult.value
            }

            // Шаг 2: Кладём workflow
            _buildState.value = BuildState(BuildStatus.UPLOADING, "i18n:configuring_build")
            val workflowContent = WorkflowTemplate.getYml(getApplication())
            when (val wfResult = client.putWorkflow(fullName, workflowContent)) {
                is GitHubClient.Result.Err -> {
                    _buildState.value = BuildState(BuildStatus.FAILED, wfResult.message)
                    stopTimer(); return@launch
                }
                is GitHubClient.Result.Ok -> {}
            }

            // Шаг 3: Автоматический облачный бэкап и хранение актуального проекта.
            // Отдельные пути Backups/ и Projects/ не запускают сборку: workflow слушает project.zip.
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

            // Шаг 4: Загружаем ZIP в корень. Только этот путь запускает workflow.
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

            // Шаг 4: Отмечаем время начала сборки (загрузка ZIP на шаге 3
            // уже сама запустила workflow через push-триггер).
            // Время берём с сервера GitHub, а не с часов телефона: если часы
            // устройства спешат/отстают, сравнение по локальному времени может
            // "потерять" только что созданный run — это и была причина ошибки
            // "Не удалось найти запущенную сборку".
            _buildState.value = BuildState(BuildStatus.UPLOADING, "i18n:starting_build")
            val clockSkewMargin = 15000L // запас на случай, если серверное время всё же недоступно
            val buildStartTime = (client.getServerTimeMillis() ?: System.currentTimeMillis()) - clockSkewMargin

            // Шаг 5: Ждём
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

            // Шаг 6: Скачиваем APK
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

            // Шаг 7: Сохраняем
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
            // Любая неожиданная ошибка (сеть, файлы) должна закончить сборку, иначе статус и уведомление зависнут.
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
