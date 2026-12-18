package com.apktrial.app.ui

import androidx.compose.foundation.layout.heightIn
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apktrial.app.data.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Screen { LIST, SETTINGS, TRASH, SNAPSHOTS }

private fun localizeRemoteStatus(value: String): String {
    if (!value.startsWith("i18n:")) return value
    val parts = value.removePrefix("i18n:").split("|", limit = 2)
    return if (parts.size == 2) I18n.getf(parts[0], parts[1]) else I18n.get(parts[0])
}

@Composable
fun MainScreen(vm: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val language by vm.settings.language.collectAsState(initial = null)
    val themeMode by vm.settings.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
    val animationsEnabled by vm.settings.animationsEnabled.collectAsState(initial = true)


    val savedLanguage = language ?: Language.RU
    I18n.setLanguage(savedLanguage)

    var screenState by remember { mutableStateOf(Screen.LIST) }
    var showAiAssistant by remember { mutableStateOf(false) }

    val apks by vm.apks.collectAsState()
    val buildState by vm.buildState.collectAsState()
    val selectedZip by vm.selectedZipName.collectAsState()
    val currentToken by vm.settings.token.collectAsState(initial = "")
    val projectMetadata by vm.projectMetadata.collectAsState()
    val snapshotStatus by vm.snapshotStatus.collectAsState()
    var showSourceSettings by remember { mutableStateOf(false) }
    val interacted by vm.interactedApks.collectAsState()
    val loadingRemote by vm.loadingRemote.collectAsState()
    val remoteStatus by vm.remoteStatus.collectAsState()
    val workspaceProjects by vm.workspaceProjects.collectAsState()
    val workspaceStatus by vm.workspaceStatus.collectAsState()

    LaunchedEffect(Unit) {
        vm.autoLoadRemoteApks()
    }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = queryFileName(context, uri) ?: "project.zip"
            vm.onZipSelected(uri, name)
        }
    }

    val isLight = when (themeMode) {
        ThemeMode.LIGHT -> true
        ThemeMode.DARK -> false
        ThemeMode.SYSTEM -> {
            val config = context.resources.configuration
            config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                android.content.res.Configuration.UI_MODE_NIGHT_NO
        }
    }

    val txPrimary = if (isLight) TextPrimaryLight else TextPrimary
    val txSecondary = if (isLight) TextSecondaryLight else TextSecondary
    val surfaceElevated = if (isLight) SurfaceElevatedLight else SurfaceElevated
    val cardBg = if (isLight) SurfaceLight else SurfaceElevated
    val bg = if (isLight) BgLight else BgDark

    Box(modifier = Modifier.fillMaxSize().background(bg)) {


        AnimatedContent(
            modifier = Modifier.fillMaxSize().background(bg),
            targetState = screenState,
            transitionSpec = { AppTransitions.screen(animationsEnabled) },
            label = "ScreenTransition"
        ) { targetScreen ->
            when (targetScreen) {
                Screen.LIST -> ListScreenContent(
                    vm = vm,
                    apks = apks,
                    buildState = buildState,
                    selectedZip = selectedZip,
                    interactedApks = interacted,
                    isLight = isLight,
                    textPrimary = txPrimary,
                    textSecondary = txSecondary,
                    surfaceElevated = surfaceElevated,
                    cardBg = cardBg,
                    loadingRemote = loadingRemote,
                    remoteStatus = localizeRemoteStatus(remoteStatus),
                    animationsEnabled = animationsEnabled,
                    githubToken = currentToken,
                    onOpenSettings = { screenState = Screen.SETTINGS },
                    onPickZip = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed")) },
                    onClearZip = { vm.clearSelectedZip() },
                    snapshotStatus = snapshotStatus,
                    onCreateSnapshot = { vm.createLocalSnapshot() },
                    onConfigureSource = { showSourceSettings = true },
                    onDelete = { vm.deleteApk(it) },
                    onInstall = { vm.installApk(context, it) },
                    onShare = { vm.shareApk(context, it) },
                    onDownload = { vm.downloadApk(context, it) },
                    onCreateApk = { vm.startBuild() },
                    onRefreshVersions = { vm.refreshApkList(); vm.loadRemoteApks() },
                    workspaceProjects = workspaceProjects,
                    workspaceStatus = workspaceStatus,
                    onSelectWorkspaceProject = { vm.selectWorkspaceProject(it) },
                    onUnpack = { vm.importApkToWorkspace(it) },
                    onOpenAi = { showAiAssistant = true }
                )
                Screen.SETTINGS -> SettingsScreenContent(
                    vm = vm,
                    isLight = isLight,
                    textPrimary = txPrimary,
                    textSecondary = txSecondary,
                    surfaceElevated = surfaceElevated,
                    animationsEnabled = animationsEnabled,
                    selectedZipName = selectedZip,
                    onBack = { screenState = Screen.LIST },
                    onOpenTrash = { screenState = Screen.TRASH },
                    onOpenSnapshots = { screenState = Screen.SNAPSHOTS }
                )
                Screen.SNAPSHOTS -> SnapshotsScreenContent(
                    vm = vm,
                    isLight = isLight,
                    textPrimary = txPrimary,
                    textSecondary = txSecondary,
                    surfaceElevated = surfaceElevated,
                    selectedZipName = selectedZip,
                    animationsEnabled = animationsEnabled,
                    onBack = { screenState = Screen.SETTINGS }
                )
                Screen.TRASH -> TrashScreenContent(
                    vm = vm,
                    bg = bg,
                    textPrimary = txPrimary,
                    textSecondary = txSecondary,
                    surfaceElevated = surfaceElevated,
                    onBack = { screenState = Screen.SETTINGS }
                )
            }
        }
        val sourceMeta = projectMetadata
        if (showSourceSettings && selectedZip != null && sourceMeta != null) {
            SourceSettingsDialog(
                metadata = sourceMeta,
                surfaceElevated = surfaceElevated,
                textPrimary = txPrimary,
                textSecondary = txSecondary,
                animationsEnabled = animationsEnabled,
                onDismiss = { showSourceSettings = false },
                onApply = { config ->
                    vm.configureSelectedProject(config)
                    showSourceSettings = false
                }
            )
        }
        if (showAiAssistant) {
            AiAssistantSheet(
                textPrimary = txPrimary,
                textSecondary = txSecondary,
                surfaceElevated = surfaceElevated,
                githubToken = currentToken,
                animationsEnabled = animationsEnabled,
                onStartBuild = { vm.startBuild() },
                buildStates = vm.buildState,
                onStartBuildWith = { bytes -> vm.startBuildWith(bytes) },
                projectBytes = { vm.currentProjectBytes() },
                onReplaceProject = { bytes, name -> vm.replaceProject(bytes, name) },
                onDismiss = { showAiAssistant = false }
            )
        }
    }
}

@Composable
fun HammerLogo(color: Color, size: Float = 24f) {
    Icon(
        painter = androidx.compose.ui.res.painterResource(id = com.apktrial.app.R.drawable.ic_launcher_improved),
        contentDescription = "APKTrial",
        tint = Color.Unspecified,
        modifier = Modifier.size(size.dp)
    )
}

@Composable
fun AnimatedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    animationsEnabled: Boolean = true,
    containerColor: Color = PurplePrimary,
    contentColor: Color = Color.White,
    content: @Composable RowScope.() -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(CornerLarge),
        colors = ButtonDefaults.buttonColors(containerColor = containerColor, contentColor = contentColor),
        content = content
    )
}

@Composable
fun AnimatedIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    animationsEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        content = content
    )
}

@Composable
fun AnimatedSurfaceButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(CornerMedium),
    color: Color = Color.Unspecified,
    contentColor: Color = Color.Unspecified,
    shadowElevation: androidx.compose.ui.unit.Dp = 0.dp,
    animationsEnabled: Boolean = true,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    Surface(
        modifier = modifier
            .clip(shape)
            .clickable(
                enabled = enabled,
                onClick = onClick
            ),
        shape = shape,
        color = color,
        contentColor = contentColor,
        shadowElevation = shadowElevation
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun LanguagePicker(onLanguageSelected: (Language) -> Unit, animationsEnabled: Boolean, textPrimary: Color) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(I18n.get("select_lang"), color = textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(32.dp))
        listOf(Language.EN, Language.RU, Language.FR, Language.DE, Language.ES, Language.ZH).forEach { lang ->
            AnimatedButton(
                onClick = { onLanguageSelected(lang) },
                animationsEnabled = animationsEnabled,
                modifier = Modifier.fillMaxWidth().height(60.dp).padding(vertical = 6.dp)
            ) {
                Text(lang.label, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

private enum class ListPhase { LOADING, EMPTY, LIST }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListScreenContent(
    vm: MainViewModel,
    apks: List<ApkEntry>,
    buildState: com.apktrial.app.data.BuildState,
    selectedZip: String?,
    interactedApks: Set<String>,
    isLight: Boolean,
    textPrimary: Color,
    textSecondary: Color,
    surfaceElevated: Color,
    cardBg: Color,
    loadingRemote: Boolean,
    remoteStatus: String,
    animationsEnabled: Boolean,
    githubToken: String,
    snapshotStatus: String,
    onOpenSettings: () -> Unit,
    onPickZip: () -> Unit,
    onClearZip: () -> Unit,
    onCreateSnapshot: () -> Unit,
    onConfigureSource: () -> Unit,
    onDelete: (ApkEntry) -> Unit,
    onInstall: (ApkEntry) -> Unit,
    onShare: (ApkEntry) -> Unit,
    onDownload: (ApkEntry) -> Unit,
    onCreateApk: () -> Unit,
    onRefreshVersions: () -> Unit,
    workspaceProjects: List<WorkspaceProject>,
    workspaceStatus: String,
    onSelectWorkspaceProject: (WorkspaceProject) -> Unit,
    onUnpack: (ApkEntry) -> Unit,
    onOpenAi: () -> Unit
) {
    var deleteTarget by remember { mutableStateOf<ApkEntry?>(null) }
    var deleteConfirm by remember { mutableStateOf(false) }
    val offlineReady by vm.offlineToolsReady.collectAsState()

    Column(modifier = Modifier.fillMaxSize().background(if (isLight) BgLight else BgDark)) {

        Row(
            modifier = Modifier
                .fillMaxWidth()


                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(androidx.compose.ui.res.stringResource(com.apktrial.app.R.string.app_name), color = textPrimary, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {


                val refreshRotation = remember { Animatable(0f) }
                LaunchedEffect(loadingRemote, animationsEnabled) {
                    if (loadingRemote && animationsEnabled) {
                        refreshRotation.snapTo(0f)
                        refreshRotation.animateTo(
                            targetValue = 360f,
                            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                                animation = androidx.compose.animation.core.tween(800, easing = androidx.compose.animation.core.LinearEasing)
                            )
                        )
                    } else {
                        refreshRotation.stop()
                        refreshRotation.snapTo(0f)
                    }
                }
                AnimatedSurfaceButton(
                    onClick = onRefreshVersions,
                    modifier = Modifier.size(44.dp),
                    shape = RoundedCornerShape(CornerMedium),
                    color = surfaceElevated,
                    animationsEnabled = animationsEnabled,
                    enabled = !loadingRemote
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.Refresh,
                            contentDescription = I18n.get("update_versions"),
                            tint = if (loadingRemote) textSecondary else PurpleAccent,
                            modifier = Modifier.size(22.dp)
                                .graphicsLayer { rotationZ = if (loadingRemote) refreshRotation.value else 0f }
                        )
                    }
                }


                AnimatedSurfaceButton(
                    onClick = onOpenAi,
                    modifier = Modifier.size(44.dp),
                    shape = RoundedCornerShape(CornerMedium),
                    color = surfaceElevated,
                    animationsEnabled = animationsEnabled
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("AI", color = PurpleAccent, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    }
                }

                AnimatedSurfaceButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.size(44.dp),
                    shape = RoundedCornerShape(CornerMedium),
                    color = surfaceElevated,
                    animationsEnabled = animationsEnabled
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Settings, contentDescription = I18n.get("settings"), tint = PurpleAccent, modifier = Modifier.size(24.dp))
                    }
                }
            }
        }


        AnimatedVisibility(
            visible = !offlineReady,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val prepTransition = androidx.compose.animation.core.rememberInfiniteTransition(label = "prepTools")
                val prepAngle by prepTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                        animation = androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)
                    ),
                    label = "prepAngle"
                )
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp).graphicsLayer { rotationZ = if (animationsEnabled) prepAngle else 0f },
                    color = PurpleAccent,
                    strokeWidth = 2.dp,
                    trackColor = textSecondary.copy(alpha = .2f)
                )
                Text(I18n.get("build_preparing"), color = textSecondary, fontSize = 12.sp)
            }
        }

        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            AnimatedSurfaceButton(
                onClick = onPickZip,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(CornerLarge),
                color = PurpleDeep,
                animationsEnabled = animationsEnabled
            ) {
                Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null, tint = Color.White)
                    Spacer(Modifier.width(12.dp))
                    Text(I18n.get("select_zip"), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
        }


        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (workspaceProjects.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(workspaceProjects, key = { it.path }) { project ->
                        WorkspaceProjectChip(
                            project = project,
                            selected = selectedZip == project.name + ".zip",
                            textPrimary = textPrimary,
                            surfaceElevated = surfaceElevated,
                            animationsEnabled = animationsEnabled,
                            onClick = { onSelectWorkspaceProject(project) }
                        )
                    }
                }
            }
        }

        if (selectedZip != null) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onConfigureSource,
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                    shape = RoundedCornerShape(CornerMedium),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Filled.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    AutoSizeButtonText(I18n.get("configure_source"), 12.sp, 9.sp, true)
                }
            }
            if (snapshotStatus.isNotBlank()) {
                Text(
                    snapshotStatus,
                    color = textSecondary,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))


        if (remoteStatus.isNotBlank() && buildState.status == BuildStatus.IDLE) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.size(6.dp).clip(RoundedCornerShape(3.dp)).background(PurpleAccent))
                Spacer(Modifier.width(8.dp))
                Text(remoteStatus, color = textSecondary, fontSize = 12.sp, maxLines = 1)
            }
        }


        if (loadingRemote) {
            androidx.compose.material3.LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
                color = PurpleAccent,
                trackColor = textSecondary.copy(alpha = 0.16f)
            )
        }


        val listPhase = when {
            apks.isEmpty() && loadingRemote -> ListPhase.LOADING
            apks.isEmpty() -> ListPhase.EMPTY
            else -> ListPhase.LIST
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = listPhase,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    if (animationsEnabled) {
                        fadeIn(MotionStd).togetherWith(fadeOut(MotionFast))
                    } else {
                        fadeIn(androidx.compose.animation.core.snap()).togetherWith(fadeOut(androidx.compose.animation.core.snap()))
                    }
                },
                label = "apkListPhase"
            ) { phase ->
                when (phase) {
                    ListPhase.LOADING -> LoadingState(textSecondary, animationsEnabled)
                    ListPhase.EMPTY -> EmptyState(textSecondary)
                    ListPhase.LIST -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(apks, key = { it.path }) { apk ->
                            Box {
                                ApkCard(
                                    apk = apk,
                                    isLatest = apk.isLatest && apk.path !in interactedApks,
                                    isLight = isLight,
                                    textPrimary = textPrimary,
                                    textSecondary = textSecondary,
                                    surfaceElevated = surfaceElevated,
                                    cardBg = cardBg,
                                    animationsEnabled = animationsEnabled,
                                    onDelete = { deleteTarget = apk; deleteConfirm = true },
                                    onInstall = { onInstall(apk) },
                                    onShare = { onShare(apk) },
                                    onDownload = { onDownload(apk) },
                                    onUnpack = { onUnpack(apk) }
                                )
                            }
                        }
                    }
                }
            }
            Box(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                ConsolePanel(vm, buildState, selectedZip, onClearZip, textPrimary, textSecondary, surfaceElevated, animationsEnabled)
            }
        }


        AnimatedButton(
            onClick = onCreateApk,
            enabled = buildState.status in listOf(BuildStatus.IDLE, BuildStatus.FAILED, BuildStatus.SUCCESS),
            animationsEnabled = animationsEnabled,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .height(60.dp)
        ) {
            if (buildState.status !in listOf(BuildStatus.IDLE, BuildStatus.FAILED, BuildStatus.SUCCESS)) {
                BuildingButtonLabel(vm = vm, message = localizeRemoteStatus(buildState.message.ifBlank { I18n.get("building") }))
            } else {
                Icon(Icons.Filled.Build, contentDescription = null)
                Spacer(Modifier.width(12.dp))
                Text(I18n.get("build_apk"), fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
            }
        }
    }

    AppToastHost()

    val pendingDelete = deleteTarget
    if (deleteConfirm && pendingDelete != null) {
        DeleteDialog(pendingDelete, textPrimary, textSecondary, surfaceElevated, animationsEnabled, onDelete = { onDelete(it); deleteConfirm = false }, onDismiss = { deleteConfirm = false })
    }
}


@Composable
private fun BuildingButtonLabel(vm: MainViewModel, message: String) {
    val elapsedSeconds by vm.elapsedSeconds.collectAsState()
    Text(
        "$message ${formatTime(elapsedSeconds)}",
        color = Color.White,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 16.sp,
        lineHeight = 18.sp,
        maxLines = 2,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
    )
}


@Composable
private fun ConsoleTimerText(vm: MainViewModel, textSecondary: Color) {
    val elapsedSeconds by vm.elapsedSeconds.collectAsState()
    if (elapsedSeconds > 0) {
        Text(formatTime(elapsedSeconds), color = textSecondary, fontSize = 12.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConsolePanel(vm: MainViewModel, buildState: com.apktrial.app.data.BuildState, selectedZip: String?, onClearZip: () -> Unit, textPrimary: Color, textSecondary: Color, surfaceElevated: Color, animationsEnabled: Boolean) {
    val context = LocalContext.current
    val status = buildState.status
    val inProgress = status == BuildStatus.UPLOADING || status == BuildStatus.BUILDING || status == BuildStatus.DOWNLOADING
    val targetColor = when (status) {
        BuildStatus.FAILED -> ErrorRed
        BuildStatus.SUCCESS -> SuccessGreen
        else -> PurpleAccent
    }

    val dotColor by androidx.compose.animation.animateColorAsState(
        targetValue = targetColor,
        animationSpec = motion(animationsEnabled, ColorChange),
        label = "consoleDot"
    )
    val showZipRow = selectedZip != null && status == BuildStatus.IDLE
    val statusText = if (status == BuildStatus.IDLE && selectedZip != null) {
        I18n.get("ready_to_build")
    } else {
        localizeRemoteStatus(buildState.message.ifBlank { I18n.get("ready_to_build") })
    }
    val enterFade = fadeIn(animationSpec = motion(animationsEnabled, MotionStd))
    val exitFade = fadeOut(animationSpec = motion(animationsEnabled, MotionFast))

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp)
            .animateContentSize(animationSpec = motion(animationsEnabled, ExpandSpring)),
        shape = RoundedCornerShape(CornerLarge),
        color = surfaceElevated
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            AnimatedVisibility(
                visible = showZipRow,
                enter = enterFade + expandVertically(animationSpec = motion(animationsEnabled, SizeStd)),
                exit = exitFade + shrinkVertically(animationSpec = motion(animationsEnabled, SizeFast))
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(I18n.getf("zip_selected", selectedZip ?: ""), color = textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.weight(1f))
                        AnimatedIconButton(onClick = onClearZip, animationsEnabled = animationsEnabled, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = null, tint = textSecondary)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            Row(verticalAlignment = Alignment.Top) {
                Box(modifier = Modifier.padding(top = 4.dp).size(8.dp).clip(RoundedCornerShape(4.dp)).background(dotColor))
                Spacer(Modifier.width(8.dp))


                if (status == BuildStatus.FAILED) {
                    val clipboard = LocalClipboardManager.current
                    val errorText = localizeRemoteStatus(buildState.message.ifBlank { I18n.get("error_generic") })
                    Text(
                        text = errorText,
                        color = textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 19.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState())
                            .combinedClickable(
                                onClick = { },
                                onLongClick = {
                                    clipboard.setText(AnnotatedString(errorText))
                                    AppToast.show(I18n.get("error_copied"))
                                }
                            )
                    )
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(errorText))
                            AppToast.show(I18n.get("error_copied"))
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = I18n.get("copy_error"),
                            tint = PurpleAccent,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                } else {

                    AnimatedContent(
                        targetState = statusText,
                        modifier = Modifier.weight(1f),
                        transitionSpec = {
                            (fadeIn(animationSpec = motion(animationsEnabled, MotionStd)) +
                                slideInVertically(animationSpec = motion(animationsEnabled, OffsetStd)) { it / 3 })
                                .togetherWith(fadeOut(animationSpec = motion(animationsEnabled, MotionFast)))
                        },
                        label = "consoleStatus"
                    ) { text ->
                        Text(
                            text = text,
                            color = textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 3,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                if (inProgress) {
                    ConsoleTimerText(vm = vm, textSecondary = textSecondary)
                }
            }

            if (buildState.stages.isNotEmpty()) {
                var stagesExpanded by remember { mutableStateOf(false) }
                Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { stagesExpanded = !stagesExpanded }.padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = I18n.get("build_stages"),
                            color = textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (stagesExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = null,
                            tint = textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    AnimatedVisibility(
                        visible = stagesExpanded,
                        enter = expandVertically(animationSpec = motion(animationsEnabled, SizeStd)),
                        exit = shrinkVertically(animationSpec = motion(animationsEnabled, SizeFast))
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            buildState.stages.forEach { stage ->
                                val stageColor = when (stage.status) {
                                    com.apktrial.app.data.BuildStageStatus.DONE -> SuccessGreen
                                    com.apktrial.app.data.BuildStageStatus.RUNNING -> PurpleAccent
                                    com.apktrial.app.data.BuildStageStatus.FAILED -> ErrorRed
                                    com.apktrial.app.data.BuildStageStatus.SKIPPED -> textSecondary
                                    com.apktrial.app.data.BuildStageStatus.PENDING -> textSecondary.copy(alpha = 0.55f)
                                }
                                val marker = when (stage.status) {
                                    com.apktrial.app.data.BuildStageStatus.DONE -> "✓"
                                    com.apktrial.app.data.BuildStageStatus.RUNNING -> "…"
                                    com.apktrial.app.data.BuildStageStatus.FAILED -> "✕"
                                    com.apktrial.app.data.BuildStageStatus.SKIPPED -> "–"
                                    com.apktrial.app.data.BuildStageStatus.PENDING -> "·"
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                                    Text(marker, color = stageColor, fontSize = 12.sp, modifier = Modifier.width(18.dp))
                                    Text(
                                        text = if (stage.detail.isNotBlank()) "${stage.name}: ${stage.detail}" else stage.name,
                                        color = stageColor,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = inProgress,
                enter = enterFade + expandVertically(animationSpec = motion(animationsEnabled, SizeStd)),
                exit = exitFade + shrinkVertically(animationSpec = motion(animationsEnabled, SizeFast))
            ) {
                val pct = buildState.progress
                Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                    if (pct >= 0) {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = pct / 100f,
                            modifier = Modifier.fillMaxWidth(),
                            color = PurpleAccent,
                            trackColor = textSecondary.copy(alpha = 0.16f)
                        )
                        Text(
                            "$pct%",
                            color = textSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.End).padding(top = 4.dp)
                        )
                    } else {
                        androidx.compose.material3.LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = PurpleAccent,
                            trackColor = textSecondary.copy(alpha = 0.16f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ApkCard(
    apk: ApkEntry,
    isLatest: Boolean,
    isLight: Boolean,
    textPrimary: Color,
    textSecondary: Color,
    surfaceElevated: Color,
    cardBg: Color,
    animationsEnabled: Boolean,
    onDelete: () -> Unit,
    onInstall: () -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    onUnpack: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(CornerLarge),
        color = cardBg,
        shadowElevation = if (isLight) 2.dp else 4.dp
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    val apkContext = LocalContext.current
                    val apkIcon = remember(apk.path) {
                        runCatching {
                            val info = apkContext.packageManager.getPackageArchiveInfo(apk.path, 0)
                            info?.applicationInfo?.apply {
                                sourceDir = apk.path
                                publicSourceDir = apk.path
                            }?.loadIcon(apkContext.packageManager)?.toBitmap(96, 96)?.asImageBitmap()
                        }.getOrNull()
                    }
                    if (apkIcon != null) {
                        Image(bitmap = apkIcon, contentDescription = apk.name, modifier = Modifier.size(36.dp))
                    } else {
                        Icon(Icons.Filled.Android, contentDescription = apk.name, tint = Color(0xFF8BC34A), modifier = Modifier.size(36.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(apk.name, color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                            if (isLatest) {
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = SuccessGreen.copy(alpha = 0.15f)
                                ) {
                                    Text("NEW", color = SuccessGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text("${formatSize(apk.sizeBytes)} • ${SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(apk.createdAt))}", color = textSecondary, fontSize = 12.sp)
                    }
                }
                AnimatedIconButton(onClick = onDelete, animationsEnabled = animationsEnabled) {
                    Icon(Icons.Outlined.Delete, contentDescription = I18n.get("delete"), tint = textSecondary)
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnimatedButton(
                    onClick = onInstall,
                    animationsEnabled = animationsEnabled,
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Icon(Icons.Filled.InstallMobile, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    AutoSizeButtonText(I18n.get("install"), maxFontSize = 12.sp, minFontSize = 9.sp, bold = true)
                }

                OutlinedButton(
                    onClick = onShare,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(CornerMedium),
                    border = BorderStroke(1.dp, PurplePrimary),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = textPrimary)
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(12.dp), tint = PurplePrimary)
                    Spacer(Modifier.width(4.dp))
                    AutoSizeButtonText(I18n.get("share"), maxFontSize = 12.sp, minFontSize = 9.sp, bold = false)
                }

                AnimatedSurfaceButton(
                    onClick = onDownload,
                    modifier = Modifier.size(40.dp),
                    shape = RoundedCornerShape(CornerMedium),
                    color = surfaceElevated,
                    animationsEnabled = animationsEnabled
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Download, contentDescription = I18n.get("download"), tint = PurpleAccent, modifier = Modifier.size(20.dp))
                    }
                }

                AnimatedSurfaceButton(
                    onClick = onUnpack,
                    modifier = Modifier.size(40.dp),
                    shape = RoundedCornerShape(CornerMedium),
                    color = surfaceElevated,
                    animationsEnabled = animationsEnabled
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Unarchive, contentDescription = I18n.get("apk_import_action"), tint = PurpleAccent, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun EmptyState(textSecondary: Color) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Outlined.FolderOpen, contentDescription = null, tint = textSecondary, modifier = Modifier.size(64.dp))
        Spacer(Modifier.height(16.dp))
        Text(I18n.get("no_apks"), color = textSecondary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun LoadingState(textSecondary: Color, animationsEnabled: Boolean = true) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "loadingList")
    val pulse by transition.animateFloat(
        initialValue = 0.75f,
        targetValue = 1.05f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(700, easing = FastOutSlowInEasing),
            repeatMode = androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "loadingPulse"
    )
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            animation = androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.LinearEasing)
        ),
        label = "loadingSpin"
    )
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                Icons.Outlined.FolderOpen,
                contentDescription = null,
                tint = PurpleAccent,
                modifier = Modifier.size(64.dp).scale(if (animationsEnabled) pulse else 1f)
            )
            CircularProgressIndicator(
                modifier = Modifier.size(84.dp).graphicsLayer { rotationZ = if (animationsEnabled) spin else 0f; alpha = 0.75f },
                color = PurpleAccent,
                strokeWidth = 2.dp,
                trackColor = Color.Transparent
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(I18n.get("loading_remote"), color = textSecondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SourceSettingsDialog(
    metadata: ProjectArchiveManager.Metadata,
    surfaceElevated: Color,
    textPrimary: Color,
    textSecondary: Color,
    animationsEnabled: Boolean,
    onDismiss: () -> Unit,
    onApply: (ProjectArchiveManager.Configuration) -> Unit
) {
    var appName by remember(metadata) { mutableStateOf(metadata.appName) }
    var appId by remember(metadata) { mutableStateOf(metadata.applicationId) }
    var versionName by remember(metadata) { mutableStateOf(metadata.versionName) }
    var versionCode by remember(metadata) { mutableStateOf(metadata.versionCode) }
    var localError by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surfaceElevated,
        textContentColor = textPrimary,
        titleContentColor = textPrimary,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(CornerLarge),
        title = { Text(I18n.get("source_settings"), color = textPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = textPrimary,
                    unfocusedTextColor = textPrimary,
                    disabledTextColor = textPrimary,
                    errorTextColor = textPrimary,
                    focusedContainerColor = surfaceElevated,
                    unfocusedContainerColor = surfaceElevated,
                    disabledContainerColor = surfaceElevated,
                    errorContainerColor = surfaceElevated,
                    focusedBorderColor = PurpleAccent,
                    unfocusedBorderColor = textSecondary.copy(alpha = .45f),
                    disabledBorderColor = textSecondary.copy(alpha = .25f),
                    cursorColor = PurpleAccent,
                    focusedLabelColor = textSecondary,
                    unfocusedLabelColor = textSecondary,
                    focusedPlaceholderColor = textSecondary,
                    unfocusedPlaceholderColor = textSecondary
                )
                val fieldStyle = androidx.compose.ui.text.TextStyle(color = textPrimary, fontSize = 14.sp)
                Text(I18n.get("project_name"), fontSize = 12.sp, color = textSecondary)
                OutlinedTextField(value = appName, onValueChange = { appName = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, colors = fieldColors, textStyle = fieldStyle, shape = RoundedCornerShape(14.dp))
                Text(I18n.get("application_id"), fontSize = 12.sp, color = textSecondary)
                OutlinedTextField(value = appId, onValueChange = { appId = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, colors = fieldColors, textStyle = fieldStyle, shape = RoundedCornerShape(14.dp))
                Text(I18n.get("version_name"), fontSize = 12.sp, color = textSecondary)
                OutlinedTextField(value = versionName, onValueChange = { versionName = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, colors = fieldColors, textStyle = fieldStyle, shape = RoundedCornerShape(14.dp))
                Text(I18n.get("version_code"), fontSize = 12.sp, color = textSecondary)
                OutlinedTextField(value = versionCode, onValueChange = { versionCode = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, colors = fieldColors, textStyle = fieldStyle, shape = RoundedCornerShape(14.dp))
                if (localError.isNotBlank()) Text(localError, color = ErrorRed, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (appName.isBlank()) {
                    localError = I18n.getf("field_required", I18n.get("project_name"))
                } else if (appId.isNotBlank() && !appId.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+"))) {
                    localError = I18n.get("app_id_invalid")
                } else if (versionCode.isNotBlank() && (versionCode.toLongOrNull() == null || versionCode.toLong() <= 0)) {
                    localError = I18n.get("version_code_invalid")
                } else {
                    onApply(ProjectArchiveManager.Configuration(appName, appId, versionName, versionCode))
                }
            }) { Text(I18n.get("apply_changes")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(I18n.get("cancel")) } }
    )
}

@Composable
fun DeleteDialog(apk: ApkEntry, textPrimary: Color, textSecondary: Color, surfaceElevated: Color, animationsEnabled: Boolean, onDelete: (ApkEntry) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = surfaceElevated,
        title = { Text(I18n.get("delete_confirm_title"), color = textPrimary, fontWeight = FontWeight.Bold) },
        text = { Text(String.format(Locale.getDefault(), I18n.get("delete_confirm_msg"), apk.name), color = textSecondary) },
        confirmButton = {
            AnimatedButton(
                onClick = { onDelete(apk) },
                animationsEnabled = animationsEnabled,
                containerColor = ErrorRed,
                modifier = Modifier.height(36.dp)
            ) {
                Text(I18n.get("delete"), color = Color.White, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(I18n.get("cancel"), color = textPrimary)
            }
        },
        shape = RoundedCornerShape(CornerLarge)
    )
}

@Composable
fun SettingsScreenContent(
    vm: MainViewModel,
    isLight: Boolean,
    textPrimary: Color,
    textSecondary: Color,
    surfaceElevated: Color,
    animationsEnabled: Boolean,
    selectedZipName: String?,
    onBack: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenSnapshots: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val themeMode by vm.settings.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
    val language by vm.settings.language.collectAsState(initial = Language.RU)
    val anims by vm.settings.animationsEnabled.collectAsState(initial = true)
    val smartLogs by vm.settings.smartLogFilterEnabled.collectAsState(initial = true)
    val autoSnapshots by vm.settings.autoSnapshotsEnabled.collectAsState(initial = true)
    val buildMode by vm.settings.buildMode.collectAsState(initial = BuildMode.GITHUB)
    val currentToken by vm.settings.token.collectAsState(initial = "")
    val trashProjects by vm.trashProjects.collectAsState()
    val trashStatus by vm.trashStatus.collectAsState()
    val localSnapshots by vm.localSnapshots.collectAsState()
    LaunchedEffect(Unit) {
        vm.refreshLocalSnapshots()
        vm.loadTrashProjects()
    }
    var selectedTheme by remember(themeMode) { mutableStateOf(themeMode) }
    var selectedLang by remember(language) { mutableStateOf(language) }
    var selectedAnims by remember(anims) { mutableStateOf(anims) }
    var selectedSmartLogs by remember(smartLogs) { mutableStateOf(smartLogs) }
    var selectedAutoSnapshots by remember(autoSnapshots) { mutableStateOf(autoSnapshots) }

    var selectedBuildMode by remember(buildMode) { mutableStateOf(buildMode) }
    var tokenField by remember(currentToken) { mutableStateOf(currentToken) }
    val panel = RoundedCornerShape(22.dp)

    val options = listOf(Language.EN, Language.RU, Language.FR, Language.DE, Language.ES, Language.ZH, Language.JA)

    Column(
        modifier = Modifier.fillMaxSize()
            .background(if (isLight) BgLight else BgDark)

            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))

            .imePadding()
            .padding(horizontal = 18.dp)
    ) {
        Row(


            modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = I18n.get("cancel"), tint = textPrimary)
            }
            Text(I18n.get("settings"), color = textPrimary, fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            AnimatedButton(
                onClick = {
                    scope.launch {
                        vm.settings.saveTheme(selectedTheme)
                        vm.settings.saveLanguage(selectedLang)
                        I18n.setLanguage(selectedLang)
                        vm.settings.saveAnimationsEnabled(selectedAnims)
                        vm.settings.saveSmartLogFilterEnabled(selectedSmartLogs)
                        vm.settings.saveAutoSnapshotsEnabled(selectedAutoSnapshots)
                        vm.settings.saveBuildMode(selectedBuildMode)
                        vm.settings.saveToken(tokenField.trim())
                        onBack()
                    }
                },
                animationsEnabled = animationsEnabled,
                modifier = Modifier.height(42.dp)
            ) { Text(I18n.get("save"), fontWeight = FontWeight.Bold, fontSize = 14.sp) }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                SettingsPanel(surfaceElevated, panel) {
                    SettingsHeading(I18n.get("theme"), textPrimary)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(
                            Triple(I18n.get("theme_system"), ThemeMode.SYSTEM, Icons.Outlined.SettingsSuggest),
                            Triple(I18n.get("theme_light"), ThemeMode.LIGHT, Icons.Outlined.LightMode),
                            Triple(I18n.get("theme_dark"), ThemeMode.DARK, Icons.Outlined.DarkMode)
                        ).forEach { option ->
                            ThemeOption(option.first, selectedTheme == option.second, surfaceElevated, textSecondary, animationsEnabled, Modifier.weight(1f)) {
                                selectedTheme = option.second
                            }
                        }
                    }
                }
            }
            item {
                SettingsPanel(surfaceElevated, panel) {
                    SettingsHeading(I18n.get("language"), textPrimary)
                    Spacer(Modifier.height(12.dp))
                    val languageRows = options.chunked(4)
                    languageRows.forEachIndexed { rowIndex, rowLanguages ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowLanguages.forEach { lang ->
                                ThemeOption(lang.label, selectedLang == lang, surfaceElevated, textSecondary, animationsEnabled, Modifier.weight(1f).heightIn(min = 48.dp)) {
                                    selectedLang = lang
                                }
                            }
                        }
                        if (rowIndex < languageRows.lastIndex) Spacer(Modifier.height(8.dp))
                    }
                }
            }
            item {
                SettingsPanel(surfaceElevated, panel) {
                    SettingsHeading(I18n.get("github_token"), textPrimary)
                    Text(I18n.get("github_token_desc"), color = textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = tokenField,
                        onValueChange = { tokenField = it },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                        placeholder = { Text(I18n.get("token_hint"), color = textSecondary) },
                        visualTransformation = PasswordVisualTransformation(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = textPrimary,
                            unfocusedTextColor = textPrimary,
                            focusedBorderColor = PurpleAccent,
                            unfocusedBorderColor = textSecondary.copy(alpha = .35f),
                            cursorColor = PurpleAccent
                        )
                    )
                }
            }
            item {
                SettingsPanel(surfaceElevated, panel) {
                    SettingsHeading(I18n.get("build_mode"), textPrimary)
                    Spacer(Modifier.height(6.dp))
                    Text(I18n.get("build_mode_hint"), color = textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        ThemeOption(
                            I18n.get("build_mode_github"),
                            selectedBuildMode == BuildMode.GITHUB,
                            surfaceElevated, textSecondary, animationsEnabled,
                            Modifier.weight(1f)
                        ) { selectedBuildMode = BuildMode.GITHUB }
                        ThemeOption(
                            I18n.get("build_mode_local"),
                            selectedBuildMode == BuildMode.LOCAL,
                            surfaceElevated, textSecondary, animationsEnabled,
                            Modifier.weight(1f)
                        ) { selectedBuildMode = BuildMode.LOCAL }
                    }
                }
            }
            item {
                SettingsToggleCard(
                    surfaceElevated, panel, textPrimary, textSecondary,
                    title = I18n.get("animations"),
                    description = I18n.get("animations_desc"),
                    checked = selectedAnims,
                    onCheckedChange = { selectedAnims = it },
                    animationsEnabled = anims
                )
            }
            item {
                SettingsToggleCard(
                    surfaceElevated, panel, textPrimary, textSecondary,
                    title = I18n.get("smart_log_filter"),
                    description = I18n.get("smart_log_filter_hint"),
                    checked = selectedSmartLogs,
                    onCheckedChange = { selectedSmartLogs = it },
                    checkedLabel = I18n.get("short_log_mode"),
                    uncheckedLabel = I18n.get("full_log_mode"),
                    animationsEnabled = anims
                )
            }
            item {
                SettingsToggleCard(
                    surfaceElevated, panel, textPrimary, textSecondary,
                    title = I18n.get("auto_snapshots"),
                    description = I18n.get("auto_snapshots_desc"),
                    checked = selectedAutoSnapshots,
                    onCheckedChange = { selectedAutoSnapshots = it },
                    checkedLabel = I18n.get("on"),
                    uncheckedLabel = I18n.get("off"),
                    animationsEnabled = anims
                )
            }
            item {


                SettingsPanel(surfaceElevated, panel) {
                    SettingsNavRow(
                        icon = Icons.Outlined.DeleteSweep,
                        title = I18n.get("workspace_trash"),
                        subtitle = I18n.getf("trash_count", trashProjects.size.toString()),
                        textPrimary = textPrimary,
                        textSecondary = textSecondary,
                        onClick = onOpenTrash
                    )
                    if (trashStatus.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(trashStatus, color = textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(I18n.get("trash_expiry"), color = textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                }
            }
            item {

                SettingsPanel(surfaceElevated, panel) {
                    SettingsNavRow(
                        icon = Icons.Outlined.History,
                        title = I18n.get("local_snapshots"),
                        subtitle = I18n.getf("snapshots_count", localSnapshots.size.toString()),
                        textPrimary = textPrimary,
                        textSecondary = textSecondary,
                        onClick = onOpenSnapshots
                    )
                }
            }
        }
    }
}


@Composable
private fun SettingsNavRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    textPrimary: Color,
    textSecondary: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(shape = RoundedCornerShape(14.dp), color = PurplePrimary.copy(alpha = .18f)) {
            Icon(icon, contentDescription = null, tint = PurpleAccent, modifier = Modifier.padding(11.dp).size(24.dp))
        }
        Column(Modifier.weight(1f)) {
            SettingsHeading(title, textPrimary)
            Spacer(Modifier.height(3.dp))
            Text(subtitle, color = textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = PurpleAccent)
    }
}


@Composable
private fun SnapshotsScreenContent(
    vm: MainViewModel,
    isLight: Boolean,
    textPrimary: Color,
    textSecondary: Color,
    surfaceElevated: Color,
    selectedZipName: String?,
    animationsEnabled: Boolean,
    onBack: () -> Unit
) {
    val localSnapshots by vm.localSnapshots.collectAsState()
    val snapshotStatus by vm.snapshotStatus.collectAsState()
    LaunchedEffect(Unit) { vm.refreshLocalSnapshots() }

    Column(
        modifier = Modifier.fillMaxSize()
            .background(if (isLight) BgLight else BgDark)

            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = I18n.get("cancel"), tint = textPrimary)
            }
            Text(I18n.get("snapshots_screen_title"), color = textPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }
        Text(I18n.get("snapshots_screen_hint"), color = textSecondary, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        if (snapshotStatus.isNotBlank()) {
            Text(snapshotStatus, color = textSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        }

        if (localSnapshots.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Outlined.History, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(54.dp))
                Spacer(Modifier.height(12.dp))
                Text(I18n.get("snapshot_empty"), color = textSecondary, fontWeight = FontWeight.SemiBold)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(localSnapshots, key = { it.path }) { snapshot ->
                    Surface(shape = RoundedCornerShape(18.dp), color = surfaceElevated, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Surface(shape = RoundedCornerShape(12.dp), color = PurplePrimary.copy(alpha = .16f)) {
                                    Icon(Icons.Outlined.Archive, contentDescription = null, tint = PurpleAccent, modifier = Modifier.padding(10.dp).size(22.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(snapshot.name, color = textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    Text(
                                        "${formatSize(snapshot.sizeBytes)} • ${SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(snapshot.createdAt))}",
                                        color = textSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                                IconButton(onClick = { vm.deleteLocalSnapshot(snapshot) }) {
                                    Icon(Icons.Outlined.Delete, contentDescription = I18n.get("snapshot_delete_desc"), tint = Color(0xFFFF6B81))
                                }
                            }
                            Button(
                                onClick = { vm.restoreLocalSnapshot(snapshot) },
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = PurplePrimary)
                            ) {
                                Text(I18n.get("restore_snapshot"), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Button(
            onClick = { vm.createLocalSnapshot() },
            enabled = selectedZipName != null,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
                .heightIn(min = 52.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = PurplePrimary,
                disabledContainerColor = PurplePrimary.copy(alpha = .28f),
                disabledContentColor = textSecondary
            )
        ) {
            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(I18n.get("create_snapshot_desc"), fontWeight = FontWeight.SemiBold)
        }
    }
}


@Composable
private fun WorkspaceProjectChip(
    project: WorkspaceProject,
    selected: Boolean,
    textPrimary: Color,
    surfaceElevated: Color,
    animationsEnabled: Boolean,
    onClick: () -> Unit
) {
    AnimatedSurfaceButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 40.dp),
        shape = RoundedCornerShape(CornerMedium),
        color = if (selected) PurplePrimary.copy(alpha = .22f) else surfaceElevated,
        animationsEnabled = animationsEnabled
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(Icons.Outlined.Archive, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(16.dp))
            Text(
                project.name,
                color = textPrimary,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 160.dp)
            )
        }
    }
}

@Composable
private fun SettingsPanel(
    surfaceColor: Color,
    shape: RoundedCornerShape,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = surfaceColor,
        border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .10f)),
        shadowElevation = 2.dp
    ) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

@Composable
private fun SettingsHeading(value: String, color: Color) {
    Text(value, color = color, fontSize = 16.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp)
}

@Composable
private fun SettingsToggleCard(
    surfaceElevated: Color,
    shape: RoundedCornerShape,
    textPrimary: Color,
    textSecondary: Color,
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    checkedLabel: String = I18n.get("on"),
    uncheckedLabel: String = I18n.get("off"),
    animationsEnabled: Boolean = true
) {
    val labelText = if (checked) checkedLabel else uncheckedLabel
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = if (animationsEnabled) ExpandSpring else androidx.compose.animation.core.snap()),
        shape = shape,
        color = surfaceElevated,
        border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .10f))
    ) {
        Row(Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SettingsHeading(title, textPrimary)
                Text(description, color = textSecondary, fontSize = 12.sp, lineHeight = 17.sp)

                AnimatedContent(
                    targetState = labelText,
                    transitionSpec = {
                        if (animationsEnabled) {
                            fadeIn(MotionStd).togetherWith(fadeOut(MotionFast))
                        } else {
                            fadeIn(androidx.compose.animation.core.snap()).togetherWith(fadeOut(androidx.compose.animation.core.snap()))
                        }
                    },
                    label = "toggleLabel"
                ) { text ->
                    Text(text, color = PurpleAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PurplePrimary, uncheckedThumbColor = Color.LightGray, uncheckedTrackColor = Color.DarkGray)
            )
        }
    }
}

@Composable
private fun TrashScreenContent(
    vm: MainViewModel,
    bg: Color,
    textPrimary: Color,
    textSecondary: Color,
    surfaceElevated: Color,
    onBack: () -> Unit
) {
    val items by vm.trashProjects.collectAsState()
    val status by vm.trashStatus.collectAsState()
    val context = LocalContext.current
    var deleteTarget by remember { mutableStateOf<com.apktrial.app.data.TrashItem?>(null) }
    LaunchedEffect(Unit) { vm.loadTrashProjects() }
    Column(Modifier.fillMaxSize().background(bg)) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = I18n.get("cancel"), tint = textPrimary) }
            Column(Modifier.weight(1f)) {
                Text(I18n.get("workspace_trash"), color = textPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text(I18n.get("trash_expiry"), color = textSecondary, fontSize = 12.sp)
            }
            IconButton(onClick = { vm.loadTrashProjects() }) { Icon(Icons.Filled.Refresh, contentDescription = I18n.get("update_versions"), tint = PurpleAccent) }
        }

        if (status.isNotBlank() && status != I18n.get("trash_empty")) Text(status, color = textSecondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        if (items.isEmpty()) {
            Column(Modifier.fillMaxWidth().weight(1f).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Outlined.DeleteSweep, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(54.dp))
                Spacer(Modifier.height(12.dp))
                Text(I18n.get("trash_empty"), color = textPrimary, fontWeight = FontWeight.SemiBold)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(items, key = { it.id }) { item ->
                    val remainingMillis = (5L * 24 * 60 * 60 * 1000 - (System.currentTimeMillis() - item.deletedAtMillis)).coerceAtLeast(0L)
                    val remainingDays = (remainingMillis + 86_399_999L) / 86_400_000L
                    Surface(shape = RoundedCornerShape(20.dp), color = surfaceElevated, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Surface(shape = RoundedCornerShape(14.dp), color = PurplePrimary.copy(alpha = 0.16f)) {
                                    if (item.kind == com.apktrial.app.data.TrashKind.APK && item.localPath.isNotBlank()) {
                                        val trashIcon = remember(item.localPath) {
                                            runCatching {
                                                val info = context.packageManager.getPackageArchiveInfo(item.localPath, 0)
                                                info?.applicationInfo?.apply {
                                                    sourceDir = item.localPath
                                                    publicSourceDir = item.localPath
                                                }?.loadIcon(context.packageManager)?.toBitmap(96, 96)?.asImageBitmap()
                                            }.getOrNull()
                                        }
                                        if (trashIcon != null) {
                                            Image(bitmap = trashIcon, contentDescription = item.name, modifier = Modifier.padding(8.dp).size(34.dp))
                                        } else {
                                            Icon(Icons.Filled.Android, contentDescription = null, tint = PurpleAccent, modifier = Modifier.padding(12.dp).size(26.dp))
                                        }
                                    } else {
                                        Icon(if (item.kind == com.apktrial.app.data.TrashKind.APK) Icons.Filled.Android else Icons.Outlined.Archive, contentDescription = null, tint = PurpleAccent, modifier = Modifier.padding(12.dp).size(26.dp))
                                    }
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(item.name, color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 2)
                                    Text(
                                        I18n.get(if (item.kind == com.apktrial.app.data.TrashKind.APK) "trash_kind_apk" else "trash_kind_project") +
                                            if (item.deletedAtMillis > 0L) " • " + SimpleDateFormat("dd.MM.yyyy • HH:mm", Locale.getDefault()).format(Date(item.deletedAtMillis)) else "",
                                        color = textSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                            Surface(shape = RoundedCornerShape(50), color = PurplePrimary.copy(alpha = 0.14f)) {
                                Text(I18n.getf("trash_days_left", remainingDays.toString()), color = PurpleAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = { vm.restoreTrashProject(item) },
                                    modifier = Modifier.weight(1f).height(44.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = PurplePrimary),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                                ) {
                                    Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(5.dp))
                                    AutoSizeButtonText(I18n.get("trash_restore"), 13.sp, 9.sp, true)
                                }
                                OutlinedButton(
                                    onClick = { deleteTarget = item },
                                    modifier = Modifier.weight(1f).height(44.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                                ) {
                                    Icon(Icons.Outlined.DeleteForever, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(5.dp))
                                    AutoSizeButtonText(I18n.get("delete"), 13.sp, 9.sp, false)
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
    val pendingDelete = deleteTarget
    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = surfaceElevated,
            shape = RoundedCornerShape(CornerLarge),
            title = { Text(I18n.get("delete_confirm_title_any"), color = textPrimary, fontWeight = FontWeight.Bold) },
            text = { Text(String.format(Locale.getDefault(), I18n.get("delete_confirm_msg"), pendingDelete.name), color = textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    vm.permanentlyDeleteTrashProject(pendingDelete)
                    deleteTarget = null
                }) { Text(I18n.get("delete"), color = ErrorRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(I18n.get("cancel"), color = textPrimary) }
            }
        )
    }
}


@Composable
fun AutoSizeButtonText(
    text: String,
    maxFontSize: androidx.compose.ui.unit.TextUnit,
    minFontSize: androidx.compose.ui.unit.TextUnit,
    bold: Boolean
) {
    var fontSize by remember(text) { mutableStateOf(maxFontSize) }
    var readyToDraw by remember(text) { mutableStateOf(false) }

    Text(
        text,
        fontSize = fontSize,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1,
        softWrap = false,
        overflow = androidx.compose.ui.text.style.TextOverflow.Clip,

        modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = if (readyToDraw) 1f else 0f },
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        onTextLayout = { result ->
            if (result.didOverflowWidth && fontSize > minFontSize) {
                fontSize = androidx.compose.ui.unit.TextUnit(
                    (fontSize.value - 1f).coerceAtLeast(minFontSize.value),
                    androidx.compose.ui.unit.TextUnitType.Sp
                )
            } else {
                readyToDraw = true
            }
        }
    )
}

@Composable
fun ThemeOption(label: String, selected: Boolean, bg: Color, tx: Color, animationsEnabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(CornerMedium),
        color = if (selected) PurplePrimary else bg,
        contentColor = if (selected) Color.White else tx
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(6.dp))
        }
    }
}

private fun formatSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1) String.format(Locale.getDefault(), "%.1f MB", mb) else String.format(Locale.getDefault(), "%d KB", bytes / 1024)
}

private fun formatTime(seconds: Long): String {
    return String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
}

private fun queryFileName(context: android.content.Context, uri: Uri): String? {
    var name: String? = null
    context.contentResolver.query(uri, null, null, null, null)?.use {
        val idx = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (it.moveToFirst() && idx >= 0) name = it.getString(idx)
    }
    return name
}
