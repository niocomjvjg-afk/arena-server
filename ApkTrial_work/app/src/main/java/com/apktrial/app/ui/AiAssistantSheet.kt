package com.apktrial.app.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.MonetizationOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import com.apktrial.app.data.BuildState
import com.apktrial.app.data.BuildStatus
import com.apktrial.app.data.AiProviderCatalog
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.apktrial.app.ai.AiBuildErrorClassifier
import com.apktrial.app.ai.AiCommand
import com.apktrial.app.ai.AiCommandParser
import com.apktrial.app.ai.AiMicroFixer
import com.apktrial.app.ai.AiCommandProtocol
import com.apktrial.app.ai.AiCommandRunner
import com.apktrial.app.ai.AiWorkspace
import kotlinx.coroutines.CompletableDeferred
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.WindowManager
import com.apktrial.app.data.I18n
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val GITHUB_PROVIDER = "GitHub"
private const val GITHUB_BASE_URL = "https://models.inference.ai.azure.com"
private const val GITHUB_DEFAULT_MODEL = "gpt-4o-mini"

/** Пакует папку проекта агента в zip в cacheDir (его разрешает FileProvider) и возвращает путь. */
private fun exportWorkspaceZip(context: Context, workspace: AiWorkspace): String? {
    val bytes = workspace.packZip("project") ?: return null
    val dir = java.io.File(context.cacheDir, "ai_export").apply { mkdirs() }
    val file = java.io.File(dir, "ApkTrial_fixed_source.zip")
    file.writeBytes(bytes)
    return file.absolutePath
}

/** Открывает системное меню «Поделиться»: там пользователь сохраняет файл в Загрузки или другое место. */
private fun shareExport(context: Context, path: String) {
    val file = java.io.File(path)
    if (!file.exists()) return
    val uri = androidx.core.content.FileProvider.getUriForFile(context, "com.apktrial.app.fileprovider", file)
    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "application/zip"
        putExtra(android.content.Intent.EXTRA_STREAM, uri)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(android.content.Intent.createChooser(intent, I18n.get("ai_share_fixed_title")))
}

private fun wantsFix(text: String): Boolean =
    listOf("почини", "чини", "исправ", "fix").any { text.contains(it, ignoreCase = true) }

private val BUILD_ACTIVE = setOf(BuildStatus.UPLOADING, BuildStatus.BUILDING, BuildStatus.DOWNLOADING)
private val BUILD_DONE = setOf(BuildStatus.SUCCESS, BuildStatus.FAILED)

private val aiProviders: List<AiProviderOption> = AiProviderCatalog.all.map { spec ->
    AiProviderOption(spec.id, spec.name, spec.baseUrl, "", "")
}

data class AiProviderOption(val id: String, val label: String, val baseUrl: String, val defaultModel: String, val description: String)
data class AiProviderKey(val provider: String, val label: String, val baseUrl: String, val apiKey: String, val model: String)
data class AiChatMessage(val role: String, val content: String, val shown: String? = null, val exportPath: String? = null)
private data class AiAttachment(val uri: Uri, val name: String, val mimeType: String, val textContent: String = "", val base64: String = "")
private object AiBackgroundScope { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

private fun aiPrefs(context: Context) = context.getSharedPreferences("apktrial_ai", Context.MODE_PRIVATE)

/** Активный провайдер. Если пользователь ничего не выбирал — это встроенный GitHub Copilot / Models. */
private fun activeProviderId(context: Context): String =
    aiPrefs(context).getString("active_provider", "")?.takeIf { it.isNotBlank() }
        ?: readAiKeys(context).firstOrNull()?.provider
        ?: ""

private fun readAiKeys(context: Context): List<AiProviderKey> {
    val raw = aiPrefs(context).getString("keys", "[]") ?: "[]"
    return try { Gson().fromJson(raw, object : TypeToken<List<AiProviderKey>>() {}.type) ?: emptyList() } catch (_: Exception) { emptyList() }
}

private fun persistAiKeys(context: Context, keys: List<AiProviderKey>) {
    aiPrefs(context).edit().putString("keys", Gson().toJson(keys)).apply()
}

private fun readAiHistory(context: Context): List<AiChatMessage> {
    val raw = aiPrefs(context).getString("history", "[]") ?: "[]"
    return try { Gson().fromJson(raw, object : TypeToken<List<AiChatMessage>>() {}.type) ?: emptyList() } catch (_: Exception) { emptyList() }
}

private fun saveAiHistory(context: Context, messages: List<AiChatMessage>) {
    aiPrefs(context).edit().putString("history", Gson().toJson(messages.takeLast(100))).apply()
}

private fun aiHttp(url: String, key: String, method: String = "GET", body: String? = null): Pair<Int, String> {
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 15000
        readTimeout = 45000
        setRequestProperty("Authorization", "Bearer $key")
        setRequestProperty("Content-Type", "application/json")
        if (method == "POST") doOutput = true
    }
    try {
        if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        return code to (stream?.bufferedReader()?.use { it.readText() } ?: "")
    } finally {
        connection.disconnect()
    }
}

/** Разбирает ответ /models: поддерживает массив и объект с полем data или models. */
private fun parseModelIds(body: String): List<String> {
    return try {
        val json = org.json.JSONTokener(body).nextValue()
        val array = when (json) {
            is JSONArray -> json
            is JSONObject -> json.optJSONArray("data") ?: json.optJSONArray("models") ?: JSONArray()
            else -> JSONArray()
        }
        (0 until array.length())
            .mapNotNull { index ->
                val item = array.optJSONObject(index)
                if (item != null) item.optString("id").ifBlank { item.optString("name") }
                else array.optString(index)
            }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()
    } catch (_: Exception) {
        emptyList()
    }
}

/** Бренд модели по её ID — для значка рядом с моделью. */
private fun vendorOf(modelId: String): String {
    val id = modelId.lowercase()
    return when {
        id.contains("gpt") || id.contains("openai") || Regex("^o[134]").containsMatchIn(id) -> "openai"
        id.contains("claude") || id.contains("anthropic") -> "anthropic"
        id.contains("gemini") || id.contains("gemma") || id.contains("google") -> "google"
        id.contains("llama") || id.contains("meta") -> "meta"
        id.contains("mistral") || id.contains("mixtral") -> "mistral"
        id.contains("deepseek") -> "deepseek"
        id.contains("grok") || id.contains("xai") -> "xai"
        id.contains("qwen") -> "qwen"
        id.contains("phi") || id.contains("microsoft") -> "microsoft"
        id.contains("cohere") || id.contains("command") -> "cohere"
        else -> "other"
    }
}

/**
 * Значок провайдера/модели: цветная плашка с монограммой фирменного цвета.
 * Официальные векторные логотипы брендов не входят в проект — их можно положить
 * в res/drawable и подставить сюда вместо монограммы.
 */
@Composable
private fun ProviderBadge(vendor: String, size: androidx.compose.ui.unit.Dp = 34.dp) {
    // Настоящий логотип: файл res/drawable/logo_<vendor>.png (или .xml). Если его нет, показываем заглушку.
    val logoContext = LocalContext.current
    val logoId = remember(vendor) {
        logoContext.resources.getIdentifier("logo_$vendor", "drawable", logoContext.packageName)
    }
    if (logoId != 0) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(logoId),
            contentDescription = null,
            modifier = Modifier.size(size).clip(RoundedCornerShape(10.dp))
        )
        return
    }
    val (color, letters) = when (vendor) {
        "openai" -> Color(0xFF10A37F) to "OAI"
        "anthropic" -> Color(0xFFD97757) to "AN"
        "google" -> Color(0xFF4285F4) to "G"
        "meta" -> Color(0xFF0866FF) to "M"
        "mistral" -> Color(0xFFFA520F) to "Mi"
        "deepseek" -> Color(0xFF4D6BFE) to "DS"
        "xai" -> Color(0xFF111111) to "X"
        "qwen" -> Color(0xFF615CED) to "Qw"
        "microsoft" -> Color(0xFF00A4EF) to "MS"
        "cohere" -> Color(0xFF39594D) to "Co"
        "github" -> Color(0xFF24292F) to "GH"
        "groq" -> Color(0xFFF55036) to "Gq"
        "openrouter" -> Color(0xFF6467F2) to "OR"
        else -> Color(0xFF6B7280) to "?"
    }
    Box(
        modifier = Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(color),
        contentAlignment = Alignment.Center
    ) {
        Text(letters, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.36f).sp)
    }
}

private fun providerVendor(id: String): String = when (id) {
    "GitHub" -> "github"
    "OpenAI" -> "openai"
    "Groq" -> "groq"
    "OpenRouter" -> "openrouter"
    // Идентификаторы справочника уже совпадают с именами логотипов (logo_<id>).
    else -> id.lowercase()
}

private fun providerDescription(option: AiProviderOption): String = when (option.id) {
    "GitHub" -> I18n.get("ai_desc_github")
    "OpenAI" -> I18n.get("ai_desc_openai")
    "Groq" -> I18n.get("ai_desc_groq")
    "OpenRouter" -> I18n.get("ai_desc_openrouter")
    "Cursor AI" -> I18n.get("ai_desc_cursor")
    // Вместо одинакового текста показываем адрес API провайдера, а для своего адреса — общий текст.
    else -> option.description.ifBlank {
        option.baseUrl.removePrefix("https://").substringBefore("/").ifBlank { I18n.get("ai_desc_custom") }
    }
}

private fun providerLabel(option: AiProviderOption): String =
    if (option.id == GITHUB_PROVIDER) I18n.get("ai_label_github") else option.label

private fun displayName(context: Context, uri: Uri): String {
    val cursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
    cursor?.use { if (it.moveToFirst()) return it.getString(0) ?: "attachment" }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
}

private fun readAttachment(context: Context, uri: Uri): AiAttachment {
    val name = displayName(context, uri)
    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count <= 0) break
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    } ?: byteArrayOf()
    val text = if (mime.startsWith("text/") || name.endsWith(".kt", true) || name.endsWith(".java", true) || name.endsWith(".xml", true) || name.endsWith(".gradle", true) || name.endsWith(".json", true) || name.endsWith(".log", true)) {
        bytes.toString(Charsets.UTF_8)
    } else ""
    val encoded = if (mime.startsWith("image/")) Base64.encodeToString(bytes, Base64.NO_WRAP) else ""
    return AiAttachment(uri, name, mime, text, encoded)
}

@Composable
fun AiAssistantSheet(textPrimary: Color, textSecondary: Color, surfaceElevated: Color, githubToken: String = "", animationsEnabled: Boolean = true, onStartBuild: () -> Unit = {}, onStartBuildWith: (ByteArray) -> Unit = {}, projectBytes: () -> ByteArray? = { null }, buildStates: StateFlow<BuildState>? = null, onReplaceProject: (ByteArray, String) -> Unit = { _, _ -> }, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = AiBackgroundScope.scope
    val uiScope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<AiChatMessage>() }
    val aiWorkspace = remember { AiWorkspace(java.io.File(context.filesDir, "ai_workspace")) }
    LaunchedEffect(Unit) {
        // История и хеш архива читаются в фоне, а не на главном потоке при открытии экрана.
        val loaded = withContext(Dispatchers.IO) { readAiHistory(context) }
        messages.addAll(loaded)
        withContext(Dispatchers.IO) {
            // Проект распаковывается в папку агента, если там его нет или выбран другой архив.
            projectBytes()?.let { bytes ->
                val stamp = java.util.Arrays.hashCode(bytes).toString()
                val marker = java.io.File(context.filesDir, "ai_project.hash")
                if (!aiWorkspace.hasProject() || marker.takeIf { it.exists() }?.readText() != stamp) {
                    aiWorkspace.unpackZip(bytes, "project")
                    marker.writeText(stamp)
                }
            }
        }
    }
    var pendingConfirm by remember { mutableStateOf<Pair<String, CompletableDeferred<Boolean>>?>(null) }
    val autoApproveWrites = remember { mutableStateOf(false) }
    var apkRemaining by remember { mutableStateOf(com.apktrial.app.ai.ApkTokenStore.remaining(context)) }
    val aiRunner = remember {
        AiCommandRunner(
            workspace = aiWorkspace,
            requestConfirm = { description ->
                if (autoApproveWrites.value) {
                    true
                } else {
                    val answer = CompletableDeferred<Boolean>()
                    pendingConfirm = description to answer
                    answer.await()
                }
            },
            startBuild = {
                val zip = aiWorkspace.packZip("project")
                val states = buildStates
                if (zip == null) {
                    "ERROR: проект не найден в папке агента. Выберите ZIP на главном экране."
                } else if (states == null) {
                    "ERROR: статус сборки недоступен"
                } else {
                    onStartBuildWith(zip)
                    val started = withTimeoutOrNull(10_000) { states.first { it.status in BUILD_ACTIVE } }
                    if (started == null) {
                        "FAILED: сборка не запустилась. ${states.value.message}"
                    } else {
                        val done = withTimeoutOrNull(60L * 60_000L) { states.first { it.status in BUILD_DONE } }
                        when {
                            done == null -> "TIMEOUT: сборка не завершилась за час"
                            done.status == BuildStatus.SUCCESS -> "OK: сборка успешна. ${done.message}"
                            else -> "FAILED: сборка упала. ${done.message}"
                        }
                    }
                }
            }
        )
    }
    var prompt by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var sheetVisible by remember { mutableStateOf(false) }
    var keys by remember { mutableStateOf(readAiKeys(context)) }
    var chatModelsOpen by remember { mutableStateOf(false) }
    var chatModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var attachments by remember { mutableStateOf<List<AiAttachment>>(emptyList()) }
    var showAttachmentMenu by rememberSaveable { mutableStateOf(false) }
    var dragDistance by remember { mutableStateOf(0f) }
    val clipboard = LocalClipboardManager.current

    // Закрытие: сначала плавно уезжаем вверх, потом снимаем диалог.
    val requestClose: () -> Unit = {
        sheetVisible = false
        uiScope.launch {
            delay(260)
            onDismiss()
        }
    }
    LaunchedEffect(Unit) { sheetVisible = true }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val loaded = withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri ->
                        runCatching { readAttachment(context, uri) }.getOrElse {
                            withContext(Dispatchers.Main) { AppToast.show(it.message ?: I18n.get("ai_read_failed")) }
                            null
                        }
                    }
                }
                attachments = attachments + loaded
            }
        }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val loaded = withContext(Dispatchers.IO) { runCatching { readAttachment(context, uri) }.getOrNull() }
            if (loaded != null) attachments = attachments + loaded
            else AppToast.show(I18n.get("ai_photo_failed"))
        }
    }

    val canSend = !busy && (prompt.isNotBlank() || attachments.isNotEmpty())

    /** Замена исходника в приложении на исправленный — только после подтверждения человека. */
    fun replaceFromExport(path: String) {
        scope.launch {
            val answer = CompletableDeferred<Boolean>()
            pendingConfirm = I18n.get("ai_confirm_replace") to answer
            if (answer.await()) {
                val bytes = withContext(Dispatchers.IO) { java.io.File(path).takeIf { it.exists() }?.readBytes() }
                if (bytes != null) onReplaceProject(bytes, "ApkTrial_fixed_source.zip")
            }
        }
    }

    /** Один ход агента: запрос к модели, команды, затем исправления и пересборка по результату сборки. */
    fun runAgentTurn(autoApprove: Boolean, attemptsLeft: Int, images: List<AiAttachment>) {
        autoApproveWrites.value = autoApprove
        scope.launch {
            val historySnapshot = messages.toList()
            val serverToken = aiPrefs(context).getString("apk_token", "") ?: ""
            if (com.apktrial.app.data.ApkServerClient.enabled && serverToken.isNotBlank()) {
                val bal = withContext(Dispatchers.IO) { com.apktrial.app.data.ApkServerClient.balance(serverToken) }
                if (bal != null) apkRemaining = bal.toDouble()
                if (bal != null && bal.signum() <= 0) {
                    val stop = I18n.get("ai_tokens_out")
                    messages.add(AiChatMessage("assistant", stop, stop))
                    saveAiHistory(context, messages.toList())
                    autoApproveWrites.value = false
                    busy = false
                    return@launch
                }
            }
            com.apktrial.app.ai.AiUsageTracker.reset()
            val answer = withContext(Dispatchers.IO) {
                sendAiMessage(effectiveKeys(context, keys, githubToken), historySnapshot, images)
            }
            if (com.apktrial.app.ai.AiUsageTracker.model.isNotEmpty()) {
                val u = com.apktrial.app.ai.AiUsageTracker
                if (com.apktrial.app.data.ApkServerClient.enabled && serverToken.isNotBlank()) {
                    val res = withContext(Dispatchers.IO) {
                        com.apktrial.app.data.ApkServerClient.usage(serverToken, u.model, u.prompt, u.completion, u.hit)
                    }
                    if (res != null) apkRemaining = res.balanceApk.toDouble()
                } else {
                    val apkCost = com.apktrial.app.ai.ApkTokens.cost(u.model, u.prompt, u.completion, u.hit)
                    com.apktrial.app.ai.ApkUsageLog.append(context, u.model, u.prompt, u.completion, apkCost)
                    apkRemaining = com.apktrial.app.ai.ApkTokenStore.remaining(context)
                }
            }
            val commands = AiCommandParser.parse(answer)
            val results = if (commands.isNotEmpty()) aiRunner.run(commands) else emptyList()
            val changedProject = results.any { it.startsWith("OK: записано project/") }
            val shownText = listOf(
                AiCommandParser.stripCommands(answer),
                results.map { AiCommandParser.describe(it) }.filter { it.isNotBlank() }.joinToString("\n")
            ).filter { it.isNotBlank() }.joinToString("\n\n")
            val fullForModel = if (results.isEmpty()) answer
                else answer + "\n\n[Результаты команд приложения]\n" + results.joinToString("\n\n")
            val modelExport = if (changedProject) withContext(Dispatchers.IO) { exportWorkspaceZip(context, aiWorkspace) } else null
            messages.add(AiChatMessage("assistant", fullForModel, shownText, modelExport))
            saveAiHistory(context, messages.toList())

            var attempts = attemptsLeft
            var buildFailed = results.firstOrNull { it.startsWith("FAILED: сборка упала") }
            // Мелкие ошибки исправляет приложение без ИИ, после каждой правки — пересборка.
            while (buildFailed != null && attempts > 0) {
                val projectDir = aiWorkspace.resolve("project") ?: break
                val failed: String = buildFailed
                val micro = withContext(Dispatchers.IO) { AiMicroFixer.fix(projectDir, failed) }
                if (micro.isEmpty()) break
                val note = I18n.get("ai_micro_fixed") + "\n" + micro.joinToString("\n")
                val exportPath = withContext(Dispatchers.IO) { exportWorkspaceZip(context, aiWorkspace) }
                messages.add(AiChatMessage("assistant", note, note, exportPath))
                val rebuild = aiRunner.run(listOf(AiCommand.StartBuild)).first()
                messages.add(AiChatMessage("assistant", rebuild, AiCommandParser.describe(rebuild)))
                saveAiHistory(context, messages.toList())
                attempts--
                buildFailed = rebuild.takeIf { it.startsWith("FAILED: сборка упала") }
            }

            // Ошибки кода, которые приложение не исправило, показываются человеку в результате сборки.
            // Модель сама в цикле их не правит: писать и исправлять код по своей инициативе она не будет.
            autoApproveWrites.value = false
            busy = false
        }
    }

    fun send() {
        val text = prompt.trim()
        if (!canSend || (text.isEmpty() && attachments.isEmpty())) return
        if (com.apktrial.app.ai.ApkTokenStore.remaining(context) <= 0.0) {
            val stop = I18n.get("ai_tokens_out")
            messages.add(AiChatMessage("assistant", stop, stop))
            saveAiHistory(context, messages.toList())
            return
        }
        val sentAttachments = attachments
        val messageText = buildString {
            append(text)
            sentAttachments.forEach { file ->
                append("\n\n[${I18n.get("ai_attach")}: ${file.name}; MIME: ${file.mimeType}]")
                if (file.textContent.isNotBlank()) append("\n").append(file.textContent)
                else if (!file.mimeType.startsWith("image/")) append("\n").append(I18n.get("ai_read_failed"))
            }
        }
        prompt = ""
        attachments = emptyList()
        messages.add(AiChatMessage("user", messageText))
        saveAiHistory(context, messages.toList())
        busy = true
        runAgentTurn(autoApprove = wantsFix(text), attemptsLeft = 3, images = sentAttachments.filter { it.base64.isNotBlank() })
    }

    AppToastHost()
    if (chatModelsOpen) {
        val chatKey = keys.firstOrNull { it.provider == activeProviderId(context) } ?: keys.firstOrNull()
        LaunchedEffect(chatModelsOpen, chatKey?.provider) {
            chatModels = emptyList()
            if (chatKey != null) {
                chatModels = withContext(Dispatchers.IO) {
                    runCatching { aiHttp("${chatKey.baseUrl}/models", chatKey.apiKey) }
                        .getOrNull()
                        ?.takeIf { it.first in 200..299 }
                        ?.second
                        ?.let { parseModelIds(it) }
                        ?: emptyList()
                }
            }
        }
        Dialog(onDismissRequest = { chatModelsOpen = false }) {
            Surface(shape = RoundedCornerShape(22.dp), color = surfaceElevated) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(I18n.get("ai_pick_model"), color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    if (chatKey == null) {
                        Text(I18n.get("ai_subtitle_none"), color = textSecondary, fontSize = 13.sp)
                    }
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(chatModels) { id ->
                            val active = chatKey?.model == id
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    chatKey?.let { current ->
                                        val updated = current.copy(model = id)
                                        keys = keys.filterNot { it.provider == current.provider && it.apiKey == current.apiKey } + updated
                                        persistAiKeys(context, keys)
                                    }
                                    chatModelsOpen = false
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = if (active) PurplePrimary.copy(alpha = .18f) else Color.Transparent,
                                border = if (active) BorderStroke(1.dp, PurpleAccent) else null
                            ) {
                                Text(id, color = textPrimary, fontSize = 14.sp, modifier = Modifier.padding(12.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    pendingConfirm?.let { (description, answer) ->
        AlertDialog(
            onDismissRequest = { answer.complete(false); pendingConfirm = null },
            containerColor = surfaceElevated,
            title = { Text(I18n.get("ai_confirm_title"), color = textPrimary, fontWeight = FontWeight.Bold) },
            text = { Text(description, color = textSecondary) },
            confirmButton = {
                TextButton(onClick = { answer.complete(true); pendingConfirm = null }) {
                    Text(I18n.get("ai_allow"), color = PurpleAccent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { answer.complete(false); pendingConfirm = null }) {
                    Text(I18n.get("ai_deny"), color = textSecondary)
                }
            }
        )
    }

    Dialog(onDismissRequest = requestClose, properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        FullScreenDialogWindow()
        val scrim by animateColorAsState(
            targetValue = if (sheetVisible) Color.Black.copy(alpha = .42f) else Color.Transparent,
            animationSpec = motion(animationsEnabled, ColorChange),
            label = "aiScrim"
        )
        Box(Modifier.fillMaxSize().background(scrim), contentAlignment = Alignment.BottomCenter) {
            AnimatedVisibility(
                visible = sheetVisible,
                enter = AppTransitions.sheetEnter(animationsEnabled),
                exit = AppTransitions.sheetExit(animationsEnabled)
            ) {
                Column(
                    Modifier.fillMaxSize()
                        .background(surfaceElevated)
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragEnd = {
                                    if (dragDistance < -size.height * .15f) requestClose()
                                    dragDistance = 0f
                                },
                                onVerticalDrag = { change, amount ->
                                    change.consume()
                                    dragDistance += amount
                                }
                            )
                        }
                        .windowInsetsPadding(WindowInsets.displayCutout)
                        .navigationBarsPadding()
                        .imePadding()
                        // Нижний отступ компактнее: поле ввода ближе к краю экрана,
                        // при этом navigationBarsPadding/imePadding сохраняют системную безопасную зону.
                        .padding(start = 17.dp, end = 17.dp, top = 6.dp, bottom = 3.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(shape = RoundedCornerShape(13.dp), color = PurplePrimary.copy(alpha = .22f)) {
                            Icon(Icons.Filled.MonetizationOn, contentDescription = null, tint = PurpleAccent, modifier = Modifier.padding(10.dp).size(22.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(I18n.get("ai_title"), color = textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Surface(shape = RoundedCornerShape(50), color = PurplePrimary.copy(alpha = .22f)) {
                Row(
                    Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(Icons.Filled.MonetizationOn, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(14.dp))
                    Text(
                        "${com.apktrial.app.ai.ApkNumberFormat.format(apkRemaining)} APK",
                        color = textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
                            val connected = keys.map { it.provider }.distinct()
                            Text(
                                if (connected.isEmpty()) I18n.get("ai_subtitle_none") else I18n.getf("ai_subtitle_keys", connected.size.toString()),
                                modifier = Modifier.clickable { chatModelsOpen = true },
                                color = textSecondary,
                                fontSize = 12.sp
                            )
                        }
                        IconButton(onClick = { showSettings = true }) {
                            Icon(Icons.Filled.Settings, contentDescription = I18n.get("ai_settings_open"), tint = PurpleAccent)
                        }
                        IconButton(onClick = requestClose) {
                            Icon(Icons.Filled.Close, contentDescription = I18n.get("ai_close"), tint = textSecondary)
                        }
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (messages.isEmpty()) item {
                            Surface(color = PurplePrimary.copy(alpha = .10f), shape = RoundedCornerShape(16.dp)) {
                                Text(I18n.get("ai_empty_hint"), color = textSecondary, modifier = Modifier.padding(14.dp), fontSize = 13.sp, lineHeight = 18.sp)
                            }
                        }
                        items(messages) { message ->
                            Surface(color = if (message.role == "user") PurplePrimary.copy(alpha = .19f) else Color.Black.copy(alpha = .13f), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(if (message.role == "user") I18n.get("ai_you") else I18n.get("ai_title"), color = PurpleAccent, fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                        IconButton(onClick = {
                                            clipboard.setText(AnnotatedString(message.shown ?: message.content))
                                            AppToast.show(I18n.get("ai_copied"))
                                        }, modifier = Modifier.size(30.dp)) {
                                            Icon(Icons.Filled.ContentCopy, contentDescription = I18n.get("ai_copy_message"), tint = textSecondary, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    SelectionContainer { ChatMarkdown(message.shown ?: message.content, textPrimary) }
                    message.exportPath?.let { path ->
                        Text(
                            I18n.get("ai_download_fixed"),
                            color = PurpleAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 6.dp).clickable { shareExport(context, path) }
                        )
                        Text(
                            I18n.get("ai_replace_project"),
                            color = PurpleAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 6.dp).clickable { replaceFromExport(path) }
                        )
                    }
                                }
                            }
                        }
                    }
                    if (attachments.isNotEmpty()) {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 72.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            items(attachments) { attachment ->
                                Row(Modifier.fillMaxWidth().background(PurplePrimary.copy(alpha = .10f), RoundedCornerShape(10.dp)).padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.AttachFile, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(15.dp))
                                    Text(attachment.name, color = textPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton(onClick = { attachments = attachments - attachment }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Filled.Close, contentDescription = I18n.get("ai_remove_attachment"), tint = textSecondary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(contentAlignment = Alignment.BottomStart) {
                            val plusRotation by androidx.compose.animation.core.animateFloatAsState(
                                targetValue = if (showAttachmentMenu) 45f else 0f,
                                animationSpec = motion(animationsEnabled, MotionStd),
                                label = "plusToClose"
                            )
                            // Всплывающее меню не участвует в раскладке и не сдвигает поле ввода.
                            androidx.compose.material3.DropdownMenu(
                                expanded = showAttachmentMenu,
                                onDismissRequest = { showAttachmentMenu = false },
                                modifier = Modifier.background(surfaceElevated).width(190.dp)
                            ) {
                                AttachmentMenuItem(Icons.Filled.InsertDriveFile, I18n.get("ai_attach_files"), textPrimary, PurpleAccent) {
                                    showAttachmentMenu = false
                                    filePicker.launch(arrayOf("*/*"))
                                }
                                AttachmentMenuItem(Icons.Filled.Image, I18n.get("ai_attach_photo"), textPrimary, PurpleAccent) {
                                    showAttachmentMenu = false
                                    photoPicker.launch("image/*")
                                }
                            }
                            IconButton(
                                onClick = { showAttachmentMenu = !showAttachmentMenu },
                                modifier = Modifier.size(50.dp).background(PurplePrimary.copy(alpha = .15f), RoundedCornerShape(15.dp))
                            ) {
                                Icon(
                                    Icons.Filled.Add,
                                    contentDescription = I18n.get("ai_attach"),
                                    tint = PurpleAccent,
                                    modifier = Modifier.graphicsLayer { rotationZ = plusRotation }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = prompt,
                            onValueChange = { prompt = it },
                            modifier = Modifier.weight(1f).heightIn(min = 50.dp, max = 112.dp),
                            // Подсказка в одну строку: иначе она переносится и поле растягивается до трёх строк.
                            placeholder = {
                                Text(
                                    I18n.get("ai_input_placeholder"),
                                    color = textSecondary,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                            },
                            maxLines = 4,
                            shape = RoundedCornerShape(17.dp),
                            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = textPrimary, unfocusedTextColor = textPrimary, focusedBorderColor = PurpleAccent, unfocusedBorderColor = textSecondary.copy(alpha = .35f), cursorColor = PurpleAccent)
                        )
                        // Кнопка отправки не использует Material Button: у disabled-кнопки Material
                        // гасит фон почти до чёрного и прячет иконку. Здесь цвет меняется явно:
                        // пустое поле — приглушённый фиолетовый, но иконка всегда видна.
                        val sendBackground by animateColorAsState(
                            targetValue = if (canSend) PurplePrimary else PurplePrimary.copy(alpha = .16f),
                            animationSpec = motion(animationsEnabled, ColorChange),
                            label = "sendBackground"
                        )
                        Box(
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(15.dp))
                                .background(sendBackground)
                                .clickable(enabled = canSend, onClick = { send() }),
                            contentAlignment = Alignment.Center
                        ) {
                            if (busy) {
                                CircularProgressIndicator(Modifier.size(19.dp), color = Color.White, strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.Send, contentDescription = I18n.get("ai_send"), tint = if (canSend) Color.White else Color.White.copy(alpha = .35f), modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(8.dp), contentAlignment = Alignment.Center) {
                        Surface(Modifier.width(38.dp).height(3.dp), shape = RoundedCornerShape(99.dp), color = textSecondary.copy(alpha = .48f)) {}
                    }
                }
            }
        }
    }

    if (showSettings) {
        AiSettingsDialog(
            textPrimary = textPrimary,
            textSecondary = textSecondary,
            surfaceElevated = surfaceElevated,
            animationsEnabled = animationsEnabled,
            keys = keys,
            onKeysChanged = { updated ->
                keys = updated
                persistAiKeys(context, updated)
            },
            onDismiss = { showSettings = false }
        )
    }
}

@Composable
private fun AttachmentMenuItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, textColor: Color, iconTint: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
        Text(label, color = textColor, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

/** Ключ текущего провайдера тоже нужен, если пользователь не выбирал провайдер явно: тогда используется GitHub. */
private fun effectiveKeys(context: Context, keys: List<AiProviderKey>, githubToken: String): List<AiProviderKey> {
    // GitHub Models закрыт: GitHub-токен не используется как ключ ИИ. Ключи берутся только из списка провайдеров.
    val withFallback = keys
    val active = activeProviderId(context)
    // sendAiMessage пробует ключи с конца списка, поэтому активный провайдер ставим в конец.
    return withFallback.sortedBy { if (it.provider == active) 1 else 0 }
}

@Composable
private fun AiSettingsDialog(
    textPrimary: Color,
    textSecondary: Color,
    surfaceElevated: Color,
    animationsEnabled: Boolean,
    keys: List<AiProviderKey>,
    onKeysChanged: (List<AiProviderKey>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var provider by rememberSaveable { mutableStateOf(activeProviderId(context)) }
    val selectedOption = aiProviders.firstOrNull { it.id == provider } ?: aiProviders.first()
    val savedForProvider = keys.lastOrNull { it.provider == provider }

    var keyField by remember(provider) { mutableStateOf("") }
    var keyVisible by remember { mutableStateOf(false) }
    var baseUrlField by remember(provider) {
        mutableStateOf(savedForProvider?.baseUrl ?: aiPrefs(context).getString("base_url_$provider", selectedOption.baseUrl) ?: selectedOption.baseUrl)
    }
    var status by remember(provider) { mutableStateOf("") }
    var checking by remember(provider) { mutableStateOf(false) }
    var models by remember(provider) { mutableStateOf<List<String>>(emptyList()) }
    var modelsLoading by remember(provider) { mutableStateOf(false) }
    var modelsOpen by remember(provider) { mutableStateOf(false) }
    var providerPickerOpen by remember { mutableStateOf(false) }
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    var shownStatus by remember { mutableStateOf("") }
    if (status.isNotBlank()) shownStatus = status

    // Общая кривая для всех переходов этого экрана: быстрый приход, мягкий уход.
    val enterSpec = tween<Float>(240, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f))
    val exitSpec = tween<Float>(170, easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f))

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        FullScreenDialogWindow()
        Column(
            Modifier.fillMaxSize().background(surfaceElevated).windowInsetsPadding(WindowInsets.displayCutout)
                .windowInsetsPadding(WindowInsets.navigationBars).imePadding().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Шапка: назад, заголовок и подпись.
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = I18n.get("ai_back"), tint = textPrimary)
                }
                Column(Modifier.weight(1f)) {
                    Text(I18n.get("ai_settings_title"), color = textPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Text(I18n.get("ai_settings_hint"), color = textSecondary, fontSize = 12.sp)
                }
            }

            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Кнопка «Добавить ИИ» раскрывает каталог провайдеров.
                val addInteraction = remember { MutableInteractionSource() }
                val addPressed by addInteraction.collectIsPressedAsState()
                val addScale by animateFloatAsState(if (addPressed) 0.975f else 1f, tween(120), label = "addScale")
                val chevronTurn by animateFloatAsState(if (providerPickerOpen) 180f else 0f, tween(260), label = "chevron")
                Surface(
                    modifier = Modifier.fillMaxWidth().graphicsLayer { scaleX = addScale; scaleY = addScale }
                        .clickable(interactionSource = addInteraction, indication = null) { providerPickerOpen = !providerPickerOpen },
                    shape = RoundedCornerShape(18.dp),
                    color = PurplePrimary.copy(alpha = .16f),
                    border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .7f))
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Add, contentDescription = null, tint = PurpleAccent)
                        Spacer(Modifier.width(10.dp))
                        Text(I18n.get("ai_add_provider"), color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = PurpleAccent,
                            modifier = Modifier.graphicsLayer { rotationZ = chevronTurn })
                    }
                }

                // Каталог провайдеров: появляется плавно, выбранный подсвечивается.
                AnimatedVisibility(
                    visible = providerPickerOpen,
                    enter = fadeIn(enterSpec) + expandVertically(motion(animationsEnabled, SizeStd)),
                    exit = fadeOut(exitSpec) + shrinkVertically(motion(animationsEnabled, SizeStd))
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        aiProviders.forEach { option ->
                            val selected = provider == option.id
                            val rowBorder by animateColorAsState(
                                if (selected) PurpleAccent else textSecondary.copy(alpha = .16f), tween(240), label = "rowBorder"
                            )
                            val rowFill by animateColorAsState(
                                if (selected) PurplePrimary.copy(alpha = .16f) else Color.Transparent, tween(240), label = "rowFill"
                            )
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    provider = option.id
                                    modelsOpen = false
                                    providerPickerOpen = false
                                },
                                shape = RoundedCornerShape(16.dp),
                                color = rowFill,
                                border = BorderStroke(1.dp, rowBorder)
                            ) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    ProviderBadge(providerVendor(option.id), size = 38.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text(providerLabel(option), color = textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(providerDescription(option), color = textSecondary, fontSize = 12.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    AnimatedVisibility(visible = selected, enter = fadeIn(enterSpec), exit = fadeOut(exitSpec)) {
                                        Icon(Icons.Filled.CheckCircle, contentDescription = I18n.get("ai_selected"), tint = PurpleAccent)
                                    }
                                }
                            }
                        }
                    }
                }

                // Карточка выбранного провайдера: ключ, проверка, модели.
                Surface(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = Color.Black.copy(alpha = .07f),
                    border = BorderStroke(1.dp, textSecondary.copy(alpha = .16f))
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ProviderBadge(providerVendor(selectedOption.id), size = 30.dp)
                            Text(I18n.getf("ai_provider_section", providerLabel(selectedOption)), color = textPrimary,
                                fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        // Поле ключа с переключателем видимости и подсказкой.
                        OutlinedTextField(
                            value = keyField,
                            onValueChange = { keyField = it; status = "" },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(I18n.get("ai_key_label")) },
                            supportingText = { Text(I18n.get("ai_key_hint"), fontSize = 12.sp, color = textSecondary) },
                            singleLine = true,
                            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { keyVisible = !keyVisible }) {
                                    Icon(
                                        if (keyVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        contentDescription = null,
                                        tint = textSecondary
                                    )
                                }
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = textPrimary, unfocusedTextColor = textPrimary,
                                focusedBorderColor = PurpleAccent, unfocusedBorderColor = textSecondary.copy(alpha = .35f),
                                cursorColor = PurpleAccent
                            )
                        )

                        // Кнопка проверки: при работе показывает индикатор и не нажимается повторно.
                        val verifyInteraction = remember { MutableInteractionSource() }
                        val verifyPressed by verifyInteraction.collectIsPressedAsState()
                        val verifyScale by animateFloatAsState(if (verifyPressed) 0.975f else 1f, tween(120), label = "verifyScale")
                        Button(
                            enabled = !checking && keyField.isNotBlank(),
                            interactionSource = verifyInteraction,
                            modifier = Modifier.fillMaxWidth().graphicsLayer { scaleX = verifyScale; scaleY = verifyScale },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PurplePrimary, disabledContainerColor = PurplePrimary.copy(alpha = .28f), disabledContentColor = textSecondary),
                            onClick = {
                                checking = true
                                status = ""
                                val base = baseUrlField.trim().trimEnd('/').ifBlank { selectedOption.baseUrl }
                                val key = keyField.trim()
                                scope.launch {
                                    val check = withContext(Dispatchers.IO) {
                                        runCatching { aiHttp("$base/models", key) }
                                            .getOrElse { -1 to (it.message ?: I18n.get("ai_connection_error")) }
                                    }
                                    if (check.first in 200..299) {
                                        val model = savedForProvider?.model?.takeIf { it.isNotBlank() } ?: selectedOption.defaultModel
                                        val entry = AiProviderKey(selectedOption.id, providerLabel(selectedOption), base, key, model)
                                        onKeysChanged(keys.filterNot { it.provider == entry.provider && it.apiKey == entry.apiKey } + entry)
                                        keyField = ""
                                        status = I18n.get("ai_key_saved")
                                        models = parseModelIds(check.second)
                                    } else {
                                        status = I18n.getf("ai_check_failed", check.first.toString()) + ": " + check.second.take(200)
                                    }
                                    checking = false
                                }
                            }
                        ) {
                            AnimatedVisibility(visible = checking, enter = fadeIn(enterSpec), exit = fadeOut(exitSpec)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                            }
                            Text(I18n.get("ai_verify_key"))
                        }

                        // Статус: плавно появляется и уходит, держит последний текст во время ухода.
                        AnimatedVisibility(
                            visible = status.isNotBlank(),
                            enter = fadeIn(enterSpec) + expandVertically(motion(animationsEnabled, SizeStd)),
                            exit = fadeOut(exitSpec) + shrinkVertically(motion(animationsEnabled, SizeStd))
                        ) {
                            Text(
                                shownStatus,
                                color = if (shownStatus == I18n.get("ai_key_saved")) PurpleAccent else textSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }

                        // Модели: доступны только после сохранённого ключа.
                        if (savedForProvider != null) {
                            OutlinedButton(
                                enabled = !modelsLoading,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                onClick = {
                                    modelsLoading = true
                                    val base = savedForProvider.baseUrl
                                    val key = savedForProvider.apiKey
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            runCatching { aiHttp("$base/models", key) }.getOrNull()
                                        }
                                        if (result != null && result.first in 200..299) {
                                            val parsed = parseModelIds(result.second)
                                            if (parsed.isNotEmpty()) models = parsed
                                            modelsOpen = true
                                        }
                                        modelsLoading = false
                                    }
                                }
                            ) {
                                if (modelsLoading) {
                                    CircularProgressIndicator(Modifier.size(14.dp), color = PurpleAccent, strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                } else {
                                    Icon(Icons.Filled.Refresh, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(I18n.get("ai_load_models"), color = PurpleAccent)
                            }
                        }

                        // Расширенные настройки: адрес API, по умолчанию скрыт.
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { advancedOpen = !advancedOpen }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(I18n.get("ai_advanced"), color = PurpleAccent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = PurpleAccent,
                                modifier = Modifier.graphicsLayer { rotationZ = if (advancedOpen) 180f else 0f })
                        }
                        AnimatedVisibility(
                            visible = advancedOpen,
                            enter = fadeIn(enterSpec) + expandVertically(motion(animationsEnabled, SizeStd)),
                            exit = fadeOut(exitSpec) + shrinkVertically(motion(animationsEnabled, SizeStd))
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = baseUrlField,
                                    onValueChange = { baseUrlField = it.trim() },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text(I18n.get("ai_base_url")) },
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = textPrimary, unfocusedTextColor = textPrimary,
                                        focusedBorderColor = PurpleAccent, unfocusedBorderColor = textSecondary.copy(alpha = .35f),
                                        cursorColor = PurpleAccent
                                    )
                                )
                                TextButton(
                                    enabled = savedForProvider != null,
                                    onClick = {
                                        val clean = baseUrlField.trim().trimEnd('/')
                                        aiPrefs(context).edit().putString("base_url_$provider", clean).apply()
                                        val current = keys.lastOrNull { it.provider == provider }
                                        if (current != null) {
                                            onKeysChanged(keys.filterNot { it.provider == provider && it.apiKey == current.apiKey } + current.copy(baseUrl = clean))
                                        }
                                    }
                                ) { Text(I18n.get("ai_verify_key"), color = PurpleAccent) }
                            }
                        }
                    }
                }

                // Список моделей с сервера.
                AnimatedVisibility(
                    visible = modelsOpen && models.isNotEmpty(),
                    enter = fadeIn(enterSpec) + expandVertically(motion(animationsEnabled, SizeStd)),
                    exit = fadeOut(exitSpec) + shrinkVertically(motion(animationsEnabled, SizeStd))
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(I18n.getf("ai_models_loaded", models.size.toString()), color = textSecondary, fontSize = 12.sp)
                        models.forEach { modelId ->
                            val active = savedForProvider?.model == modelId
                            val modelFill by animateColorAsState(
                                if (active) PurplePrimary.copy(alpha = .16f) else Color.Black.copy(alpha = .05f), tween(220), label = "modelFill"
                            )
                            val modelBorder by animateColorAsState(
                                if (active) PurpleAccent else Color.Transparent, tween(220), label = "modelBorder"
                            )
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    val current = keys.lastOrNull { it.provider == provider } ?: return@clickable
                                    onKeysChanged(keys.filterNot { it.provider == provider && it.apiKey == current.apiKey } + current.copy(model = modelId))
                                    aiPrefs(context).edit().putString("active_provider", provider).apply()
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = modelFill,
                                border = BorderStroke(1.dp, modelBorder)
                            ) {
                                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    ProviderBadge(vendorOf(modelId), size = 30.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text(modelId, color = textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(I18n.get("ai_model_id"), color = textSecondary, fontSize = 10.sp)
                                    }
                                    AnimatedVisibility(visible = active, enter = fadeIn(enterSpec), exit = fadeOut(exitSpec)) {
                                        Icon(Icons.Filled.CheckCircle, contentDescription = I18n.get("ai_selected"), tint = PurpleAccent, modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                // Итог по выбранной модели.
                val current = savedForProvider
                if (current != null) {
                    Text(I18n.get("ai_model_selected").format(current.model), color = textSecondary, fontSize = 12.sp)
                } else if (keys.isNotEmpty()) {
                    Text(I18n.get("ai_pick_model_first"), color = textSecondary, fontSize = 12.sp)
                }

                // Сохранённые ключи: заголовок только когда ключи есть.
                if (keys.isNotEmpty()) {
                    Text(I18n.get("ai_saved_keys"), color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
                keys.forEach { saved ->
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp), color = Color.Black.copy(alpha = .06f)) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ProviderBadge(providerVendor(saved.provider), size = 36.dp)
                            Column(Modifier.weight(1f)) {
                                Text(saved.label, color = textPrimary, fontWeight = FontWeight.SemiBold)
                                Text("${saved.model} • ••••${saved.apiKey.takeLast(4)}", color = textSecondary, fontSize = 11.sp)
                            }
                            TextButton(onClick = { onKeysChanged(keys - saved) }) {
                                Text(I18n.get("ai_remove"), color = textSecondary)
                            }
                        }
                    }
                }
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PurplePrimary),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(I18n.get("ai_done"), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun sendAiMessage(keys: List<AiProviderKey>, history: List<AiChatMessage>, images: List<AiAttachment>): String {
    if (keys.isEmpty()) return I18n.get("ai_no_provider")
    val orderedKeys = keys.asReversed()
    var lastFailure = ""
    for (key in orderedKeys) {
        if (com.apktrial.app.ai.ProviderBalance.canSpend(key.baseUrl, key.apiKey) == false) {
            lastFailure = "${key.label}: ${I18n.get("ai_no_balance")}"
            continue
        }
        if (!com.apktrial.app.ai.ApkPricing.isVerified(key.model)) {
            lastFailure = "${key.label}: ${I18n.get("ai_model_unpriced")} (${key.model})"
            continue
        }
        try {
            val messagesJson = JSONArray()
            messagesJson.put(JSONObject().put("role", "system").put("content", AiCommandProtocol.SYSTEM_PROMPT))
            history.takeLast(24).forEachIndexed { index, message ->
                val role = if (message.role == "assistant") "assistant" else "user"
                if (index == history.takeLast(24).lastIndex && role == "user" && images.isNotEmpty()) {
                    val content = JSONArray().put(JSONObject().put("type", "text").put("text", message.content))
                    images.forEach { attachment ->
                        content.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:${attachment.mimeType};base64,${attachment.base64}")))
                    }
                    messagesJson.put(JSONObject().put("role", role).put("content", content))
                } else {
                    messagesJson.put(JSONObject().put("role", role).put("content", message.content))
                }
            }
            val body = JSONObject().put("model", key.model).put("messages", messagesJson).put("temperature", 0.2).toString()
            val (code, response) = aiHttp("${key.baseUrl}/chat/completions", key.apiKey, "POST", body)
            if (code in 200..299) {
                val json = JSONObject(response)
                val usage = json.optJSONObject("usage")
                com.apktrial.app.ai.AiUsageTracker.record(
                    key.model,
                    usage?.optLong("prompt_tokens", 0L) ?: 0L,
                    usage?.optLong("completion_tokens", 0L) ?: 0L,
                    usage?.optLong("prompt_cache_hit_tokens", 0L) ?: 0L
                )
                return json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
            }
            lastFailure = "${key.label}: HTTP $code — ${response.take(300)}"
        } catch (e: Exception) {
            lastFailure = "${key.label}: ${e.message ?: I18n.get("ai_connection_error")}"
        }
    }
    return I18n.get("ai_all_failed") + if (lastFailure.isNotBlank()) "\n$lastFailure" else ""
}
