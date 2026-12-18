package com.apktrial.app.ui

import android.content.Context
import java.io.File
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MonetizationOn
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.apktrial.app.data.AiProviderCatalog
import com.apktrial.app.data.BuildState
import com.apktrial.app.data.BuildStatus
import com.apktrial.app.data.I18n
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private val BUILD_ACTIVE = setOf(BuildStatus.UPLOADING, BuildStatus.BUILDING, BuildStatus.DOWNLOADING)
private val BUILD_DONE = setOf(BuildStatus.SUCCESS, BuildStatus.FAILED)
private const val GITHUB_MODELS_BASE = "https://models.github.ai/inference"
private const val GITHUB_DEFAULT_MODEL = "openai/gpt-4o-mini"

private fun githubFallbackKey(token: String): AiProviderKey? =
    token.takeIf { it.isNotBlank() }?.let {
        AiProviderKey("github", "GitHub Models", GITHUB_MODELS_BASE, it, GITHUB_DEFAULT_MODEL)
    }
private val DARK_LOGO_VENDORS = setOf("moonshot", "zai", "xai", "perplexity", "openrouter")
private val LOCAL_PROVIDERS = setOf("ollama_local", "lmstudio")

data class AiProviderOption(val id: String, val label: String, val baseUrl: String, val defaultModel: String, val description: String)
data class AiProviderKey(val provider: String, val label: String, val baseUrl: String, val apiKey: String, val model: String)
data class AiChatMessage(val role: String, val content: String, val shown: String? = null, val exportPath: String? = null)

private data class AiAttachment(val uri: Uri, val name: String, val mimeType: String, val textContent: String = "", val base64: String = "", val sizeBytes: Long = 0L)

private object AiBackgroundScope { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

private fun aiPrefs(context: Context) = context.getSharedPreferences("apktrial_ai", Context.MODE_PRIVATE)

private fun activeProviderId(context: Context): String =
    aiPrefs(context).getString("active_provider", "")?.takeIf { it.isNotBlank() }
        ?: readAiKeys(context).firstOrNull()?.provider
        ?: ""

private fun setActiveProvider(context: Context, provider: String) {
    aiPrefs(context).edit().putString("active_provider", provider).apply()
}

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

private fun aiHttp(url: String, key: String, method: String = "GET", body: String? = null, timeoutMs: Int = 45000, headers: Map<String, String> = emptyMap()): Pair<Int, String> {
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 15000
        readTimeout = timeoutMs
        if (key.isNotBlank() && headers.keys.none { it.equals("x-api-key", true) }) {
            setRequestProperty("Authorization", "Bearer $key")
        }
        headers.forEach { (name, value) -> setRequestProperty(name, value) }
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

private fun providerHeaders(providerId: String, apiKey: String): Map<String, String> =
    if (providerId == "anthropic") mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01")
    else emptyMap()

private fun fetchModels(providerId: String, baseUrl: String, apiKey: String): Pair<Int, String> {
    val base = baseUrl.trim().trimEnd('/')
    return aiHttp("$base/models", apiKey, headers = providerHeaders(providerId, apiKey))
}

private fun settingSuffix(provider: String, apiKey: String): String? =
    apiKey.takeIf { it.isNotBlank() }?.let { "${provider}_${it.takeLast(8).hashCode().toUInt().toString(16)}" }

private fun readPref(prefs: android.content.SharedPreferences, name: String, provider: String, apiKey: String, fallback: String = ""): String {
    settingSuffix(provider, apiKey)?.let { suffix ->
        prefs.getString("${name}_$suffix", null)?.let { return it }
    }
    return prefs.getString("${name}_$provider", fallback) ?: fallback
}

private fun keyAutoApprove(context: Context, key: AiProviderKey?): Boolean {
    if (key == null) return false
    return readPref(aiPrefs(context), "auto_approve", key.provider, key.apiKey, "0") == "1"
}

private fun parseModelIds(body: String): List<String> {
    return try {
        val json = org.json.JSONTokener(body).nextValue()
        val array = when (json) {
            is JSONArray -> json
            is JSONObject -> json.optJSONArray("data") ?: json.optJSONArray("models")
            else -> null
        }
        val result = mutableListOf<String>()
        if (array != null) {
            for (i in 0 until array.length()) {
                val item = array.opt(i)
                when (item) {
                    is String -> result.add(item)
                    is JSONObject -> {
                        val id = item.optString("id").ifBlank { item.optString("name") }
                        if (id.isNotBlank()) result.add(id)
                    }
                }
            }
        }
        result.distinct()
    } catch (_: Exception) { emptyList() }
}

private fun displayName(context: Context, uri: Uri): String {
    val cursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
    cursor?.use { if (it.moveToFirst()) return it.getString(0) ?: "attachment" }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
}

private fun sizeOf(context: Context, uri: Uri): Long {
    val cursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
    cursor?.use { if (it.moveToFirst() && !it.isNull(0)) return it.getLong(0) }
    return -1L
}

private fun readAttachment(context: Context, uri: Uri, onProgress: (String, Float) -> Unit): AiAttachment {
    val name = displayName(context, uri)
    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
    val total = sizeOf(context, uri)
    val output = java.io.ByteArrayOutputStream()
    var read = 0L
    context.contentResolver.openInputStream(uri)?.use { input ->
        val buffer = ByteArray(16384)
        while (true) {
            val count = input.read(buffer)
            if (count <= 0) break
            output.write(buffer, 0, count)
            read += count
            if (total > 0) onProgress(name, (read.toFloat() / total.toFloat()).coerceIn(0f, 1f))
        }
    }
    val bytes = output.toByteArray()
    onProgress(name, 1f)
    val text = if (mime.startsWith("text/") || name.endsWith(".kt", true) || name.endsWith(".java", true) || name.endsWith(".xml", true) || name.endsWith(".gradle", true) || name.endsWith(".json", true) || name.endsWith(".log", true)) {
        bytes.toString(Charsets.UTF_8)
    } else ""
    val encoded = when {
        mime.startsWith("image/") -> Base64.encodeToString(bytes, Base64.NO_WRAP)
        mime.startsWith("video/") -> try {
            val retriever = android.media.MediaMetadataRetriever()
            retriever.setDataSource(context, uri)
            val frame = retriever.getFrameAtTime(1_000_000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            retriever.release()
            if (frame != null) {
                val out = java.io.ByteArrayOutputStream()
                frame.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out)
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            } else ""
        } catch (_: Exception) { "" }
        else -> ""
    }
    return AiAttachment(uri, name, mime, text, encoded, bytes.size.toLong())
}

private fun exportWorkspaceZip(context: Context, workspace: com.apktrial.app.ai.AiWorkspace): String? {
    val bytes = workspace.packZip("project") ?: return null
    val dir = java.io.File(context.cacheDir, "ai_export").apply { mkdirs() }
    val file = java.io.File(dir, "ApkTrial_fixed_source.zip")
    file.writeBytes(bytes)
    return file.absolutePath
}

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

private val aiProviders: List<AiProviderOption> = AiProviderCatalog.all.map { spec ->
    AiProviderOption(spec.id, spec.name, spec.baseUrl, "", "")
}

private fun providerDescription(option: AiProviderOption): String =
    option.baseUrl.removePrefix("https://").removePrefix("http://").substringBefore("/").ifBlank { I18n.get("ai_desc_custom") }

private fun providerLabel(context: Context, option: AiProviderOption): String {
    val custom = aiPrefs(context).getString("name_${option.id}", "").orEmpty().trim()
    if (custom.isNotBlank()) return custom
    return when (option.id) {
        "github" -> I18n.get("ai_label_github")
        "custom" -> I18n.get("ai_label_custom")
        "ollama_local" -> I18n.get("ai_label_ollama_local")
        "lmstudio" -> I18n.get("ai_label_lmstudio")
        else -> option.label
    }
}

private fun providerVendor(id: String): String {
    val key = id.lowercase()
    return when (key) {
        "github" -> "github"
        "ollama_local" -> "ollama"
        "lmstudio" -> "lmstudio"
        "openai" -> "openai"
        "groq" -> "groq"
        "openrouter" -> "openrouter"
        else -> key
    }
}

private fun vendorOf(modelId: String): String {
    val id = modelId.lowercase()
    return when {
        id.contains("gpt") || id.contains("openai") -> "openai"
        id.contains("claude") || id.contains("anthropic") -> "anthropic"
        id.contains("gemini") || id.contains("google") -> "google"
        id.contains("llama") || id.contains("meta") -> "meta"
        id.contains("mistral") -> "mistral"
        id.contains("deepseek") -> "deepseek"
        id.contains("grok") || id.contains("xai") -> "xai"
        id.contains("qwen") -> "qwen"
        id.contains("phi") || id.contains("microsoft") -> "microsoft"
        id.contains("kimi") || id.contains("moonshot") -> "moonshot"
        id.contains("glm") || id.contains("zai") -> "zai"
        id.contains("cohere") || id.contains("command") -> "cohere"
        else -> "other"
    }
}

private fun fallbackColors(vendor: String): Pair<Color, String> = when (vendor) {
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
    "lmstudio" -> Color(0xFF2B2B33) to "LM"
    "moonshot" -> Color(0xFF111111) to "K"
    "zai" -> Color(0xFF111111) to "Z"
    "perplexity" -> Color(0xFF111111) to "P"
    else -> Color(0xFF6B7280) to "?"
}

@Composable
private fun logoResId(context: Context, vendor: String): Int =
    remember(vendor) { context.resources.getIdentifier("logo_${vendor.lowercase()}", "drawable", context.packageName) }

@Composable
private fun ProviderBadge(vendor: String, size: Dp = 34.dp) {
    val logoContext = LocalContext.current
    val dark = vendor.lowercase() in DARK_LOGO_VENDORS
    val bg = if (dark) Color(0xFF0B0B10) else Color.White
    val borderColor = if (dark) Color.White.copy(alpha = .12f) else Color(0xFFE3E5EA)
    Surface(
        shape = RoundedCornerShape(size * 0.28f),
        color = bg,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.size(size)
    ) {
        AnimatedContent(
            targetState = vendor,
            transitionSpec = {
                (fadeIn(tween(200)) + scaleIn(initialScale = 0.7f, animationSpec = tween(220)))
                    .togetherWith(fadeOut(tween(140)) + scaleOut(targetScale = 0.8f, animationSpec = tween(140)))
            },
            label = "providerBadgeAnimation"
        ) { current ->
            val logoId = logoResId(logoContext, current)
            Box(Modifier.fillMaxSize().padding(size * 0.06f), contentAlignment = Alignment.Center) {
                if (logoId != 0) {
                    Image(
                        painter = androidx.compose.ui.res.painterResource(logoId),
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val (color, letters) = fallbackColors(current)
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(size * 0.16f)).background(color), contentAlignment = Alignment.Center) {
                        Text(letters, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.36f).sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AiAssistantSheet(
    textPrimary: Color,
    textSecondary: Color,
    surfaceElevated: Color,
    githubToken: String = "",
    animationsEnabled: Boolean = true,
    onStartBuild: () -> Unit = {},
    onStartBuildWith: (ByteArray) -> Unit = {},
    projectBytes: () -> ByteArray? = { null },
    buildStates: StateFlow<BuildState>? = null,
    onReplaceProject: (ByteArray, String) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = AiBackgroundScope.scope
    val uiScope = rememberCoroutineScope()
    val isLight = textPrimary.luminance() < 0.5f
    val sheetBg = if (isLight) Color(0xFFFFFFFF) else surfaceElevated
    val cardBg = if (isLight) Color(0xFFF4F5F8) else Color.White.copy(alpha = .06f)
    val messages = remember { mutableStateListOf<AiChatMessage>() }
    val aiWorkspace = remember { com.apktrial.app.ai.AiWorkspace(java.io.File(context.filesDir, "ai_workspace")) }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) { readAiHistory(context) }
        messages.addAll(loaded)
        withContext(Dispatchers.IO) {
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
    var providerTokens by remember { mutableStateOf<Double?>(null) }
    val aiRunner = remember {
        com.apktrial.app.ai.AiCommandRunner(
            workspace = aiWorkspace,
            requestConfirm = { description ->
                if (autoApproveWrites.value) true
                else {
                    val answer = CompletableDeferred<Boolean>()
                    pendingConfirm = description to answer
                    answer.await()
                }
            },
            startBuild = {
                val zip = aiWorkspace.packZip("project")
                val states = buildStates
                if (zip == null) "ERROR: проект не найден в папке агента. Выберите ZIP на главном экране."
                else if (states == null) "ERROR: статус сборки недоступен"
                else {
                    onStartBuildWith(zip)
                    var startedState: BuildState? = null
                    val startedDeadline = System.currentTimeMillis() + 10_000
                    while (System.currentTimeMillis() < startedDeadline) {
                        val s = buildStates?.value
                        if (s != null && s.status in BUILD_ACTIVE) { startedState = s; break }
                        delay(200)
                    }
                    if (startedState == null) "FAILED: сборка не запустилась. ${buildStates?.value?.message ?: ""}"
                    else {
                        var doneState: BuildState? = null
                        val doneDeadline = System.currentTimeMillis() + 60L * 60_000L
                        while (System.currentTimeMillis() < doneDeadline) {
                            val s = buildStates?.value
                            if (s != null && s.status in BUILD_DONE) { doneState = s; break }
                            delay(500)
                        }
                        when {
                            doneState == null -> "TIMEOUT: сборка не завершилась за час"
                            doneState.status == BuildStatus.SUCCESS -> "OK: сборка успешна. APK готов. ${doneState.message}"
                            else -> "FAILED: сборка упала. ${doneState.message}"
                        }
                    }
                }
            },
            buildLog = {
                val s = buildStates?.value
                if (s == null) "ERROR: статус сборки недоступен"
                else "status=${s.status} progress=${s.progress} message=${s.message}\n" + s.stages.joinToString("\n") { "${it.name}: ${it.status} ${it.detail}" }
            },
            toolHandler = handler@ { cmd ->
                when (cmd) {
                    is com.apktrial.app.ai.AiCommand.ReadLogTail -> {
                        val s = buildStates?.value
                        val lines = cmd.lines.coerceIn(1, 200)
                        if (s == null) "ERROR: статус сборки недоступен"
                        else {
                            val all = (listOf(s.message) + s.stages.map { "${it.name}: ${it.status} ${it.detail}" }).filter { it.isNotBlank() }
                            "log_tail ($lines):\n" + all.takeLast(lines).joinToString("\n")
                        }
                    }
                    is com.apktrial.app.ai.AiCommand.GetBuildErrors -> {
                        val s = buildStates?.value
                        if (s == null) "ERROR: статус сборки недоступен"
                        else {
                            val candidates = (listOf(s.message) + s.stages.map { "${it.name}: ${it.status} ${it.detail}" })
                                .flatMap { it.lines() }
                                .filter { line -> listOf("error", "Error", "FAILED", "Exception", "Unresolved", "Cannot", "Missing").any { line.contains(it) } }
                            if (candidates.isEmpty()) "OK: явных ошибок не найдено. Статус=${s.status}, progress=${s.progress}"
                            else "build_errors:\n" + candidates.take(40).joinToString("\n")
                        }
                    }
                    is com.apktrial.app.ai.AiCommand.GetProjectTree -> {
                        val root = aiWorkspace.resolve(cmd.path.ifBlank { "" }) ?: aiWorkspace.resolve(".")
                        if (root == null || !root.isDirectory) "ERROR: папки нет: ${cmd.path}"
                        else org.json.JSONArray().apply {
                            root.walkTopDown().maxDepth(5).filter { it != root }.sortedBy { it.path }.forEach { f ->
                                put(org.json.JSONObject().put("path", f.relativeTo(aiWorkspace.resolve("")!!).path).put("type", if (f.isDirectory) "dir" else "file").put("size", if (f.isFile) f.length() else 0))
                            }
                        }.toString()
                    }
                    is com.apktrial.app.ai.AiCommand.SearchInFiles -> {
                        val root = aiWorkspace.resolve("project") ?: aiWorkspace.resolve("")
                        if (root == null || !root.isDirectory) "ERROR: проект не найден"
                        else {
                            val q = cmd.query
                            val hits = mutableListOf<String>()
                            root.walkTopDown().filter { it.isFile && it.length() < 500_000 }.forEach { f ->
                                f.readLines().forEachIndexed { idx, line ->
                                    if (line.contains(q, ignoreCase = true) && hits.size < 80) {
                                        hits += "${f.relativeTo(root).path}:${idx + 1}: ${line.trim().take(200)}"
                                    }
                                }
                            }
                            if (hits.isEmpty()) "(совпадений нет)" else hits.joinToString("\n")
                        }
                    }
                    is com.apktrial.app.ai.AiCommand.AnalyzeDependencies -> {
                        val root = aiWorkspace.resolve("project") ?: return@handler "ERROR: проект не найден"
                        val gradleFiles = root.walkTopDown().filter { it.isFile && (it.name.endsWith(".gradle") || it.name.endsWith(".gradle.kts")) }.toList()
                        val deps = mutableListOf<String>()
                        val regex = Regex("""(?:implementation|api|compileOnly|runtimeOnly|kapt|ksp)\s*[(\s]+['\"]([^'\"]+)['\"]""")
                        for (f in gradleFiles) {
                            f.readText().lines().forEach { line ->
                                regex.findAll(line).forEach { m -> deps += m.groupValues[1] }
                            }
                        }
                        val groups = deps.groupBy { it.substringBeforeLast(':') }
                        val conflicts = groups.filter { it.value.distinct().size > 1 }
                        buildString {
                            append("dependencies: ${deps.size}, unique: ${deps.distinct().size}\n")
                            if (conflicts.isNotEmpty()) {
                                append("Конфликты версий:\n")
                                conflicts.forEach { (g, v) -> append("  $g -> ${v.distinct().joinToString()}\n") }
                            } else append("Конфликтов версий не найдено.\n")
                            append("Список:\n")
                            deps.distinct().sorted().forEach { append("  $it\n") }
                        }
                    }
                    is com.apktrial.app.ai.AiCommand.GetDeviceInfo -> {
                        "device: model=${android.os.Build.MODEL}, brand=${android.os.Build.BRAND}, sdk=${android.os.Build.VERSION.SDK_INT}, abi=${android.os.Build.SUPPORTED_ABIS.joinToString()}, cores=${Runtime.getRuntime().availableProcessors()}, ramMB=${Runtime.getRuntime().maxMemory() / 1024 / 1024}"
                    }
                    is com.apktrial.app.ai.AiCommand.SetEnvVariable -> {
                        val f = aiWorkspace.resolve(".env.json") ?: return@handler "ERROR: путь недоступен"
                        val map = try { org.json.JSONObject(f.takeIf { it.isFile }?.readText() ?: "{}") } catch (_: Exception) { org.json.JSONObject() }
                        map.put(cmd.key, cmd.value)
                        f.writeText(map.toString(2))
                        "OK: env ${cmd.key} сохранена"
                    }
                    is com.apktrial.app.ai.AiCommand.CreateCheckpoint -> {
                        val projectDir = aiWorkspace.resolve("project") ?: return@handler "ERROR: проект не найден"
                        val cpDir = aiWorkspace.resolve(".checkpoints")!!.apply { mkdirs() }
                        val target = File(cpDir, "${cmd.name}.zip")
                        val bytes = aiWorkspace.packZip("project") ?: return@handler "ERROR: не удалось упаковать проект"
                        target.writeBytes(bytes)
                        "OK: checkpoint ${cmd.name} сохранён (${target.length()} байт)"
                    }
                    is com.apktrial.app.ai.AiCommand.RestoreCheckpoint -> {
                        val cpFile = aiWorkspace.resolve(".checkpoints/${cmd.name}.zip") ?: return@handler "ERROR: путь недоступен"
                        if (!cpFile.isFile) return@handler "ERROR: checkpoint не найден: ${cmd.name}"
                        if (!aiWorkspace.unpackZip(cpFile.readBytes(), "project")) return@handler "ERROR: не удалось восстановить"
                        "OK: проект восстановлен из checkpoint ${cmd.name}"
                    }
                    is com.apktrial.app.ai.AiCommand.DefineCommand -> {
                        val f = aiWorkspace.resolve(".commands.json") ?: return@handler "ERROR: путь недоступен"
                        val map = try { org.json.JSONObject(f.takeIf { it.isFile }?.readText() ?: "{}") } catch (_: Exception) { org.json.JSONObject() }
                        map.put(cmd.name, cmd.body)
                        f.writeText(map.toString(2))
                        "OK: команда ${cmd.name} сохранена"
                    }
                    is com.apktrial.app.ai.AiCommand.ListMyCommands -> {
                        val f = aiWorkspace.resolve(".commands.json")
                        val map = try { org.json.JSONObject(f?.takeIf { it.isFile }?.readText() ?: "{}") } catch (_: Exception) { org.json.JSONObject() }
                        if (map.length() == 0) "(пользовательских команд нет)" else map.keys().asSequence().sorted().joinToString("\n") { "$it: ${map.optString(it).take(80)}" }
                    }
                    is com.apktrial.app.ai.AiCommand.RunShell -> {
                        try {
                            val pb = ProcessBuilder("sh", "-c", cmd.command)
                            pb.directory(aiWorkspace.resolve("")!!)
                            pb.redirectErrorStream(true)
                            val proc = pb.start()
                            val output = proc.inputStream.bufferedReader().readText()
                            val finished = proc.waitFor(15, java.util.concurrent.TimeUnit.SECONDS)
                            if (!finished) { proc.destroyForcibly(); "TIMEOUT: команда не завершилась за 15 сек" }
                            else "exit=${proc.exitValue()}\n${output.take(8000)}"
                        } catch (e: Exception) {
                            "ERROR: ${e.message}"
                        }
                    }
                    is com.apktrial.app.ai.AiCommand.CheckUILayout -> {
                        val root = aiWorkspace.resolve("project") ?: return@handler "ERROR: проект не найден"
                        val xmlFiles = root.walkTopDown().filter { it.isFile && it.extension == "xml" && it.path.contains("/res/") }.toList()
                        val issues = mutableListOf<String>()
                        for (f in xmlFiles) {
                            try {
                                val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                                factory.isNamespaceAware = true
                                val builder = factory.newDocumentBuilder()
                                builder.parse(f)
                            } catch (e: Exception) {
                                issues += "${f.relativeTo(root).path}: XML ошибка: ${e.message?.take(120)}"
                                continue
                            }
                            val text = f.readText()
                            val ids = Regex("""android:id="@+id/(\w+)"""").findAll(text).map { it.groupValues[1] }.toList()
                            val dupes = ids.groupBy { it }.filter { it.value.size > 1 }.keys
                            if (dupes.isNotEmpty()) issues += "${f.relativeTo(root).path}: дубли id: ${dupes.joinToString()}"
                            if (text.contains("<View") || text.contains("<TextView") || text.contains("<Button")) {
                                if (!text.contains("android:layout_width")) issues += "${f.relativeTo(root).path}: нет layout_width"
                                if (!text.contains("android:layout_height")) issues += "${f.relativeTo(root).path}: нет layout_height"
                            }
                        }
                        if (issues.isEmpty()) "OK: проверено XML файлов: ${xmlFiles.size}, проблем не найдено"
                        else "ui_layout_issues:\n" + issues.joinToString("\n")
                    }
                    else -> "ERROR: неизвестный инструмент"
                }
            }
        )
    }

    var prompt by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showTtsSettings by rememberSaveable { mutableStateOf(false) }
    var sheetVisible by remember { mutableStateOf(false) }
    var keys by remember { mutableStateOf(readAiKeys(context)) }
    var chatModelsOpen by remember { mutableStateOf(false) }
    var chatModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var chatModelsLoading by remember { mutableStateOf(false) }
    var attachments by remember { mutableStateOf<List<AiAttachment>>(emptyList()) }
    var attachLoad by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var showAttachmentMenu by rememberSaveable { mutableStateOf(false) }
    val githubFallback = githubFallbackKey(githubToken)
    val activeKey = keys.firstOrNull { it.provider == activeProviderId(context) } ?: keys.firstOrNull() ?: githubFallback
    LaunchedEffect(activeKey?.provider, activeKey?.apiKey, activeKey?.baseUrl) {
        providerTokens = if (activeKey == null) null else withContext(Dispatchers.IO) {
            runCatching { com.apktrial.app.ai.ProviderBalance.tokens(activeKey.baseUrl, activeKey.apiKey) }.getOrNull()
        }
    }
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()
    LaunchedEffect(Unit) { focusManager.clearFocus() }
    LaunchedEffect(showSettings) { if (!showSettings) focusManager.clearFocus() }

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
                var failed = false
                for (uri in uris) {
                    val loaded = withContext(Dispatchers.IO) {
                        runCatching { readAttachment(context, uri) { name, fraction -> attachLoad = name to (fraction * 100).toInt() } }.getOrNull()
                    }
                    if (loaded != null) attachments = attachments + loaded else failed = true
                }
                attachLoad = null
                if (failed) AppToast.show(I18n.get("ai_read_failed"))
            }
        }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                var failed = false
                for (uri in uris) {
                    val loaded = withContext(Dispatchers.IO) {
                        runCatching { readAttachment(context, uri) { name, fraction -> attachLoad = name to (fraction * 100).toInt() } }.getOrNull()
                    }
                    if (loaded != null) attachments = attachments + loaded else failed = true
                }
                attachLoad = null
                if (failed) AppToast.show(I18n.get("ai_photo_failed"))
            }
        }
    }

    val canSend = !busy && attachLoad == null && (prompt.isNotBlank() || attachments.isNotEmpty())

    LaunchedEffect(messages.size, busy) {
        val count = (if (messages.isEmpty()) 1 else 0) + messages.size + (if (busy) 1 else 0)
        if (count > 0) runCatching { listState.animateScrollToItem(count - 1) }
    }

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

    fun runAgentTurn(autoApprove: Boolean, attemptsLeft: Int, images: List<AiAttachment>) {
        autoApproveWrites.value = autoApprove
        scope.launch {
            val historySnapshot = messages.toList()
            val serverToken = aiPrefs(context).getString("apk_token", "") ?: ""
            if (com.apktrial.app.data.ApkServerClient.enabled && serverToken.isNotBlank()) {
                val bal = withContext(Dispatchers.IO) { com.apktrial.app.data.ApkServerClient.balance(serverToken) }
                if (bal != null) apkRemaining = bal.toDouble()
            }
            com.apktrial.app.ai.AiUsageTracker.reset()
            val answer = withContext(Dispatchers.IO) {
                sendAiMessage(context, effectiveKeys(context, keys, githubToken), historySnapshot, images)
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
            val customCommands = readCustomCommands(context, aiWorkspace)
            val commands = com.apktrial.app.ai.AiCommandParser.parse(answer, customCommands)
            val results = if (commands.isNotEmpty()) aiRunner.run(commands) else emptyList()
            val changedProject = results.any { it.startsWith("OK: записано project/") }
            val visibleResults = results.map { com.apktrial.app.ai.AiCommandParser.describe(it) }
                .filter { line -> line.isNotBlank() && (line.startsWith("✗") || line.startsWith("📄") || line.contains("сборка", ignoreCase = true)) }
            val shownText = listOf(
                com.apktrial.app.ai.AiCommandParser.stripCommands(answer),
                visibleResults.joinToString("\n")
            ).filter { it.isNotBlank() }.joinToString("\n\n")
            val fullForModel = if (results.isEmpty()) answer
            else answer + "\n\n[Результаты команд приложения]\n" + results.joinToString("\n\n")
            val modelExport = if (changedProject) withContext(Dispatchers.IO) { exportWorkspaceZip(context, aiWorkspace) } else null
            messages.add(AiChatMessage("assistant", fullForModel, shownText, modelExport))
            saveAiHistory(context, messages.toList())
            if (com.apktrial.app.ai.AiTts.isAuto(context)) {
                com.apktrial.app.ai.AiTts.speak(context, shownText.ifBlank { answer })
            }

            var attempts = attemptsLeft
            var buildFailed = results.firstOrNull { it.startsWith("FAILED: сборка упала") }
            while (buildFailed != null && attempts > 0) {
                val projectDir = aiWorkspace.resolve("project") ?: break
                val failed: String = buildFailed
                val micro = withContext(Dispatchers.IO) { com.apktrial.app.ai.AiMicroFixer.fix(projectDir, failed) }
                if (micro.isEmpty()) break
                val note = I18n.get("ai_micro_fixed") + "\n" + micro.joinToString("\n")
                val exportPath = withContext(Dispatchers.IO) { exportWorkspaceZip(context, aiWorkspace) }
                messages.add(AiChatMessage("assistant", note, note, exportPath))
                val rebuild = aiRunner.run(listOf(com.apktrial.app.ai.AiCommand.StartBuild)).first()
                messages.add(AiChatMessage("assistant", rebuild, com.apktrial.app.ai.AiCommandParser.describe(rebuild)))
                saveAiHistory(context, messages.toList())
                attempts--
                buildFailed = rebuild.takeIf { it.startsWith("FAILED: сборка упала") }
            }
            autoApproveWrites.value = false
            busy = false
        }
    }

    fun send() {
        val text = prompt.trim()
        if (!canSend || (text.isEmpty() && attachments.isEmpty())) return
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
        showAttachmentMenu = false
        messages.add(AiChatMessage("user", messageText))
        saveAiHistory(context, messages.toList())
        busy = true
        val runKey = keys.firstOrNull { it.provider == activeProviderId(context) } ?: keys.firstOrNull() ?: githubFallback
        runAgentTurn(autoApprove = wantsFix(text) || keyAutoApprove(context, runKey), attemptsLeft = 3, images = sentAttachments.filter { it.base64.isNotBlank() })
    }

    AppToastHost()

    if (chatModelsOpen) {
        val chatKey = keys.firstOrNull { it.provider == activeProviderId(context) } ?: keys.firstOrNull() ?: githubFallback
        LaunchedEffect(chatModelsOpen, chatKey?.provider, chatKey?.apiKey, chatKey?.baseUrl) {
            chatModels = emptyList()
            chatModelsLoading = true
            if (chatKey != null) {
                chatModels = withContext(Dispatchers.IO) {
                    runCatching { fetchModels(chatKey.provider, chatKey.baseUrl, chatKey.apiKey) }
                        .getOrNull()
                        ?.takeIf { it.first in 200..299 }
                        ?.second
                        ?.let { parseModelIds(it) }
                        ?: emptyList()
                }
                val hidden = readPref(aiPrefs(context), "hidden_models", chatKey.provider, chatKey.apiKey).split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
                chatModels = chatModels.filterNot { it in hidden }
            }
            chatModelsLoading = false
        }
        Dialog(onDismissRequest = { chatModelsOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                Surface(shape = RoundedCornerShape(22.dp), color = sheetBg, shadowElevation = 0.dp, tonalElevation = 0.dp, border = BorderStroke(1.dp, textSecondary.copy(alpha = .15f))) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(I18n.get("ai_pick_model_title"), color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp, modifier = Modifier.weight(1f))
                            IconButton(onClick = { chatModelsOpen = false }, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Filled.Close, contentDescription = I18n.get("ai_close"), tint = textSecondary, modifier = Modifier.size(20.dp))
                            }
                        }
                        if (chatKey == null) {
                            Text(I18n.get("ai_subtitle_none"), color = textSecondary, fontSize = 13.sp)
                        } else if (chatModelsLoading) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                                CircularProgressIndicator(Modifier.size(16.dp), color = PurpleAccent, strokeWidth = 2.dp)
                                Text(I18n.get("ai_models_loading"), color = textSecondary, fontSize = 13.sp)
                            }
                        } else if (chatModels.isEmpty()) {
                            Text(I18n.get("ai_no_models"), color = textSecondary, fontSize = 13.sp)
                        }
                        LazyColumn(Modifier.heightIn(max = 420.dp)) {
                            items(chatModels) { id ->
                                val active = chatKey?.model == id
                                Surface(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).clickable {
                                        chatKey?.let { current ->
                                            val updated = current.copy(model = id)
                                            keys = keys.filterNot { it.provider == current.provider && it.apiKey == current.apiKey } + updated
                                            persistAiKeys(context, keys)
                                            setActiveProvider(context, current.provider)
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
                        TextButton(onClick = { chatModelsOpen = false }, modifier = Modifier.align(Alignment.End)) {
                            Text(I18n.get("ai_done"), color = PurpleAccent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }

    pendingConfirm?.let { (description, answer) ->
        AlertDialog(
            onDismissRequest = { answer.complete(false); pendingConfirm = null },
            containerColor = sheetBg,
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

    val scrim by animateColorAsState(
        targetValue = if (sheetVisible) Color.Black.copy(alpha = .45f) else Color.Transparent,
        animationSpec = motion(animationsEnabled, ColorChange),
        label = "aiScrim"
    )
    Box(Modifier.fillMaxSize().background(scrim), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            visible = sheetVisible,
            enter = if (animationsEnabled) slideInVertically(initialOffsetY = { -it }, animationSpec = tween(300)) + fadeIn(tween(220)) else androidx.compose.animation.EnterTransition.None,
            exit = if (animationsEnabled) slideOutVertically(targetOffsetY = { -it }, animationSpec = tween(240)) + fadeOut(tween(180)) else androidx.compose.animation.ExitTransition.None
        ) {
            Column(
                Modifier.fillMaxSize()
                    .background(sheetBg)
                    .statusBarsPadding()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Header
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(PurplePrimary.copy(alpha = .16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("AI", color = PurpleAccent, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            I18n.get("ai_title"),
                            color = textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = PurplePrimary.copy(alpha = .18f),
                            border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .6f)),
                            modifier = Modifier.clickable { chatModelsOpen = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    activeKey?.let { "${it.label} • ${it.model}" } ?: I18n.get("ai_pick_model_title"),
                                    color = textPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 170.dp)
                                )
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    Surface(shape = RoundedCornerShape(50), color = PurplePrimary.copy(alpha = .14f), border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .35f))) {
                        Row(modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Filled.MonetizationOn, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(14.dp))
                            Text(
                                (providerTokens ?: apkRemaining)?.let { "${com.apktrial.app.ai.ApkNumberFormat.format(it)} APK" } ?: "?",
                                color = textPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                    IconButton(onClick = { showTtsSettings = true }, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Filled.VolumeUp, contentDescription = "TTS", tint = textPrimary, modifier = Modifier.size(20.dp))
                    }
                    IconButton(onClick = { showSettings = true }, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Filled.Settings, contentDescription = I18n.get("ai_settings_open"), tint = textPrimary, modifier = Modifier.size(21.dp))
                    }
                    IconButton(onClick = { requestClose() }, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = I18n.get("ai_close"), tint = textPrimary, modifier = Modifier.size(21.dp))
                    }
                }

                // Messages
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    if (messages.isEmpty()) {
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(
                                    modifier = Modifier.size(72.dp).clip(CircleShape).background(Brush.radialGradient(listOf(PurplePrimary.copy(alpha = .25f), PurplePrimary.copy(alpha = .04f)))),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("AI", color = PurpleAccent, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                Text(
                                    I18n.get("ai_empty_hint"),
                                    color = textSecondary,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 28.dp)
                                )
                                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 12.dp)) {
                                    listOf(I18n.get("ai_suggest_fix"), I18n.get("ai_suggest_explain"), I18n.get("ai_suggest_feature"), I18n.get("ai_suggest_review")).forEach { suggestion ->
                                        Surface(
                                            shape = RoundedCornerShape(18.dp),
                                            color = PurplePrimary.copy(alpha = .10f),
                                            border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .3f)),
                                            modifier = Modifier.clickable { prompt = suggestion }
                                        ) {
                                            Text(suggestion, color = textPrimary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    itemsIndexed(messages) { _, message ->
                        val isUser = message.role == "user"
                        val enter = if (animationsEnabled) fadeIn(tween(220)) + slideInVertically(tween(240)) { it / 4 } else androidx.compose.animation.EnterTransition.None
                        AnimatedVisibility(visible = true, enter = enter) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                                verticalAlignment = Alignment.Top
                            ) {
                                if (!isUser) {
                                    ProviderBadge(providerVendor(activeProviderId(context).ifBlank { if (githubFallback != null) "github" else "other" }), size = 28.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Surface(
                                    color = if (isUser) PurplePrimary else cardBg,
                                    shape = RoundedCornerShape(
                                        topStart = 18.dp, topEnd = 18.dp,
                                        bottomStart = if (isUser) 18.dp else 4.dp,
                                        bottomEnd = if (isUser) 4.dp else 18.dp
                                    ),
                                    modifier = Modifier.widthIn(max = 320.dp),
                                    border = if (isUser) null else BorderStroke(1.dp, if (isLight) Color(0xFFE3E5EA) else textSecondary.copy(alpha = .14f))
                                ) {
                                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                if (isUser) I18n.get("ai_you") else I18n.get("ai_title"),
                                                color = if (isUser) Color.White.copy(alpha = .85f) else PurpleAccent,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                            IconButton(
                                                onClick = {
                                                    clipboard.setText(AnnotatedString(message.shown ?: message.content))
                                                    AppToast.show(I18n.get("ai_copied"))
                                                },
                                                modifier = Modifier.size(24.dp)
                                            ) {
                                                Icon(
                                                    Icons.Filled.ContentCopy,
                                                    contentDescription = I18n.get("ai_copy_message"),
                                                    tint = if (isUser) Color.White.copy(alpha = .7f) else textSecondary,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                            if (!isUser) {
                                                IconButton(
                                                    onClick = { uiScope.launch { com.apktrial.app.ai.AiTts.speak(context, message.shown ?: message.content) } },
                                                    modifier = Modifier.size(24.dp)
                                                ) {
                                                    Icon(Icons.Filled.VolumeUp, contentDescription = "Speak", tint = textSecondary, modifier = Modifier.size(13.dp))
                                                }
                                            }
                                        }
                                        SelectionContainer {
                                            ChatMarkdown(message.shown ?: message.content, if (isUser) Color.White else textPrimary)
                                        }
                                        message.exportPath?.let { path ->
                                            Spacer(Modifier.height(2.dp))
                                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                Text(
                                                    I18n.get("ai_download_fixed"),
                                                    color = if (isUser) Color.White else PurpleAccent,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.clickable { shareExport(context, path) }
                                                )
                                                Text(
                                                    I18n.get("ai_replace_project"),
                                                    color = if (isUser) Color.White else PurpleAccent,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.clickable { replaceFromExport(path) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (busy) {
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start, verticalAlignment = Alignment.CenterVertically) {
                                ProviderBadge(providerVendor(activeProviderId(context).ifBlank { if (githubFallback != null) "github" else "other" }), size = 28.dp)
                                Spacer(Modifier.width(8.dp))
                                Surface(color = cardBg, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .2f))) {
                                    Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                        val transition = rememberInfiniteTransition(label = "typing")
                                        repeat(3) { i ->
                                            val alpha by transition.animateFloat(
                                                initialValue = 0.25f,
                                                targetValue = 1f,
                                                animationSpec = infiniteRepeatable(tween(600, delayMillis = i * 180), RepeatMode.Reverse),
                                                label = "typingDot$i"
                                            )
                                            Box(Modifier.size(7.dp).clip(CircleShape).background(PurpleAccent.copy(alpha = alpha)))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Attachment loading progress
                if (attachLoad != null) {
                    val (loadName, percent) = attachLoad ?: ("" to 0)
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cardBg).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = PurpleAccent, strokeWidth = 2.dp)
                        Text(
                            I18n.getf("ai_attaching", "$loadName — $percent%"),
                            color = textPrimary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Attachments preview
                AnimatedVisibility(
                    visible = attachments.isNotEmpty(),
                    enter = fadeIn(tween(180)) + expandVertically(tween(200)),
                    exit = fadeOut(tween(140)) + shrinkVertically(tween(160))
                ) {
                    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(attachments) { _, attachment ->
                            AttachmentCard(
                                attachment = attachment,
                                textPrimary = textPrimary,
                                cardBg = cardBg,
                                borderColor = if (isLight) Color(0xFFE3E5EA) else textSecondary.copy(alpha = .16f),
                                onRemove = { attachments = attachments - attachment }
                            )
                        }
                    }
                }

                // Attachment menu (opens above input, never covers it)
                AnimatedVisibility(
                    visible = showAttachmentMenu,
                    enter = fadeIn(tween(160)) + expandVertically(tween(180)),
                    exit = fadeOut(tween(120)) + shrinkVertically(tween(140))
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = cardBg,
                            border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .22f)),
                            modifier = Modifier.weight(1f).clickable {
                                showAttachmentMenu = false
                                filePicker.launch(arrayOf("*/*"))
                            }
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                Icon(Icons.Filled.InsertDriveFile, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(I18n.get("ai_attach_files"), color = textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = cardBg,
                            border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .22f)),
                            modifier = Modifier.weight(1f).clickable {
                                showAttachmentMenu = false
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            }
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                Icon(Icons.Filled.Image, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(I18n.get("ai_attach_photo"), color = textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                // Input pill
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = if (isLight) Color(0xFFF4F5F8) else Color.White.copy(alpha = .07f),
                    border = BorderStroke(1.dp, PurpleAccent.copy(alpha = if (isLight) .28f else .22f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        val plusRotation by androidx.compose.animation.core.animateFloatAsState(
                            targetValue = if (showAttachmentMenu) 45f else 0f,
                            animationSpec = if (animationsEnabled) PressSpring else androidx.compose.animation.core.snap(),
                            label = "attachPlusRotation"
                        )
                        val plusTint by animateColorAsState(
                            targetValue = if (showAttachmentMenu) PurpleAccent else PurpleAccent,
                            animationSpec = motion(animationsEnabled, ColorChange),
                            label = "attachPlusTint"
                        )
                        IconButton(onClick = { showAttachmentMenu = !showAttachmentMenu }, modifier = Modifier.size(40.dp)) {
                            Icon(
                                Icons.Filled.Add,
                                contentDescription = I18n.get("ai_attach"),
                                tint = plusTint,
                                modifier = Modifier.graphicsLayer { rotationZ = plusRotation }
                            )
                        }
                        OutlinedTextField(
                            value = prompt,
                            onValueChange = { prompt = it },
                            modifier = Modifier.weight(1f).heightIn(min = 40.dp, max = 96.dp),
                            placeholder = { Text(I18n.get("ai_input_placeholder"), color = textSecondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            maxLines = 4,
                            shape = RoundedCornerShape(20.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = textPrimary,
                                unfocusedTextColor = textPrimary,
                                focusedBorderColor = Color.Transparent,
                                unfocusedBorderColor = Color.Transparent,
                                cursorColor = PurpleAccent,
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent
                            )
                        )
                        val sendBackground by animateColorAsState(
                            targetValue = if (canSend) PurplePrimary else PurplePrimary.copy(alpha = .18f),
                            animationSpec = motion(animationsEnabled, ColorChange),
                            label = "sendBackground"
                        )
                        Box(
                            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(sendBackground).clickable(enabled = canSend, onClick = { send() }),
                            contentAlignment = Alignment.Center
                        ) {
                            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                            else Icon(Icons.Filled.Send, contentDescription = I18n.get("ai_send"), tint = if (canSend) Color.White else Color.White.copy(alpha = .45f), modifier = Modifier.size(20.dp))
                        }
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
            isLight = isLight,
            animationsEnabled = animationsEnabled,
            keys = keys,
            onKeysChanged = { updated ->
                keys = updated
                persistAiKeys(context, updated)
            },
            onDismiss = { showSettings = false }
        )
    }
    if (showTtsSettings) {
        TtsSettingsDialog(
            textPrimary = textPrimary,
            textSecondary = textSecondary,
            surfaceElevated = surfaceElevated,
            isLight = isLight,
            onDismiss = { showTtsSettings = false }
        )
    }
}

@Composable
private fun TtsSettingsDialog(
    textPrimary: Color,
    textSecondary: Color,
    surfaceElevated: Color,
    isLight: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetBg = if (isLight) Color(0xFFFFFFFF) else surfaceElevated
    val cardBg = if (isLight) Color(0xFFF4F5F8) else Color.White.copy(alpha = .06f)
    val borderColor = if (isLight) Color(0xFFE3E5EA) else textSecondary.copy(alpha = .16f)
    var enabled by remember { mutableStateOf(com.apktrial.app.ai.AiTts.isEnabled(context)) }
    var auto by remember { mutableStateOf(com.apktrial.app.ai.AiTts.isAuto(context)) }
    var engine by remember { mutableStateOf(com.apktrial.app.ai.AiTts.engine(context)) }
    var rate by remember { mutableStateOf(com.apktrial.app.ai.AiTts.rate(context).toString()) }
    var pitch by remember { mutableStateOf(com.apktrial.app.ai.AiTts.pitch(context).toString()) }
    var voice by remember { mutableStateOf(com.apktrial.app.ai.AiTts.voice(context)) }
    var endpoint by remember { mutableStateOf(com.apktrial.app.ai.AiTts.endpoint(context)) }
    var apiKey by remember { mutableStateOf(com.apktrial.app.ai.AiTts.apiKey(context)) }
    var model by remember { mutableStateOf(com.apktrial.app.ai.AiTts.model(context)) }
    var remoteVoice by remember { mutableStateOf(com.apktrial.app.ai.AiTts.remoteVoice(context)) }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(22.dp), color = sheetBg, border = BorderStroke(1.dp, borderColor), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Озвучка ответов (TTS)", color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Включить", color = textPrimary, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Авто-озвучка ответов", color = textPrimary, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Switch(checked = auto, onCheckedChange = { auto = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { engine = "system" }, modifier = Modifier.weight(1f)) { Text("Системный", color = if (engine=="system") PurpleAccent else textSecondary) }
                    OutlinedButton(onClick = { engine = "remote" }, modifier = Modifier.weight(1f)) { Text("Удалённый", color = if (engine=="remote") PurpleAccent else textSecondary) }
                }
                AdvancedField("Скорость (0.5-2)", rate, { rate = it }, textPrimary, textSecondary)
                AdvancedField("Высота (0.5-2)", pitch, { pitch = it }, textPrimary, textSecondary)
                if (engine == "system") {
                    AdvancedField("Голос (имя)", voice, { voice = it }, textPrimary, textSecondary)
                } else {
                    AdvancedField("Endpoint TTS", endpoint, { endpoint = it }, textPrimary, textSecondary)
                    AdvancedField("API key", apiKey, { apiKey = it }, textPrimary, textSecondary)
                    AdvancedField("Модель", model, { model = it }, textPrimary, textSecondary)
                    AdvancedField("Голос", remoteVoice, { remoteVoice = it }, textPrimary, textSecondary)
                }
                Button(onClick = {
                    val p = com.apktrial.app.ai.AiTts.prefs(context)
                    p.edit()
                        .putBoolean("enabled", enabled)
                        .putBoolean("auto", auto)
                        .putString("engine", engine)
                        .putString("rate", rate)
                        .putString("pitch", pitch)
                        .putString("voice", voice)
                        .putString("endpoint", endpoint)
                        .putString("api_key", apiKey)
                        .putString("model", model)
                        .putString("remote_voice", remoteVoice)
                        .apply()
                    onDismiss()
                }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
            }
        }
    }
}


@Composable
private fun EditKeyDialog(
    key: AiProviderKey,
    textPrimary: Color,
    textSecondary: Color,
    surfaceElevated: Color,
    isLight: Boolean,
    onDismiss: () -> Unit,
    onSave: (AiProviderKey) -> Unit
) {
    val context = LocalContext.current
    val prefs = aiPrefs(context)
    val sheetBg = if (isLight) Color(0xFFFFFFFF) else surfaceElevated
    val borderColor = if (isLight) Color(0xFFE3E5EA) else textSecondary.copy(alpha = .16f)
    var name by remember { mutableStateOf(key.label) }
    var apiKey by remember { mutableStateOf(key.apiKey) }
    var baseUrl by remember { mutableStateOf(key.baseUrl) }
    var model by remember { mutableStateOf(key.model) }
    var hiddenModels by remember { mutableStateOf("") }
    var temperature by remember { mutableStateOf(readPref(prefs, "temperature", key.provider, key.apiKey, "0.2")) }
    var maxTokens by remember { mutableStateOf(readPref(prefs, "max_tokens", key.provider, key.apiKey, "")) }
    var topP by remember { mutableStateOf(readPref(prefs, "top_p", key.provider, key.apiKey, "")) }
    var timeout by remember { mutableStateOf(readPref(prefs, "timeout", key.provider, key.apiKey, "45")) }
    var systemPrompt by remember { mutableStateOf(readPref(prefs, "system_prompt", key.provider, key.apiKey, "")) }
    var autoApprove by remember { mutableStateOf(readPref(prefs, "auto_approve", key.provider, key.apiKey, "0") == "1") }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(22.dp), color = sheetBg, border = BorderStroke(1.dp, borderColor), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Редактировать ключ", color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                AdvancedField("Название", name, { name = it }, textPrimary, textSecondary)
                AdvancedField("API-ключ", apiKey, { apiKey = it }, textPrimary, textSecondary)
                AdvancedField("Base URL", baseUrl, { baseUrl = it }, textPrimary, textSecondary)
                AdvancedField("Модель", model, { model = it }, textPrimary, textSecondary)
                AdvancedField("Скрытые модели (через запятую)", hiddenModels, { hiddenModels = it }, textPrimary, textSecondary)
                AdvancedField("Температура", temperature, { temperature = it }, textPrimary, textSecondary)
                AdvancedField("Max tokens", maxTokens, { maxTokens = it }, textPrimary, textSecondary)
                AdvancedField("Top P", topP, { topP = it }, textPrimary, textSecondary)
                AdvancedField("Таймаут, сек", timeout, { timeout = it }, textPrimary, textSecondary)
                OutlinedTextField(value = systemPrompt, onValueChange = { systemPrompt = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Системный промпт", fontSize = 12.sp) }, minLines = 2, maxLines = 4, shape = RoundedCornerShape(12.dp), colors = OutlinedTextFieldDefaults.colors(focusedTextColor = textPrimary, unfocusedTextColor = textPrimary, focusedBorderColor = PurpleAccent, unfocusedBorderColor = textSecondary.copy(alpha = .35f), cursorColor = PurpleAccent))
                Row(Modifier.fillMaxWidth().clickable { autoApprove = !autoApprove }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Разрешить ИИ менять проект без подтверждения", color = textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Switch(checked = autoApprove, onCheckedChange = { autoApprove = it })
                }
                Button(onClick = {
                    val suffix = settingSuffix(key.provider, apiKey.ifBlank { key.apiKey }) ?: key.provider
                    prefs.edit()
                        .putString("base_url_$suffix", baseUrl.trim().trimEnd('/'))
                        .putString("name_$suffix", name.trim())
                        .putString("temperature_$suffix", temperature.trim())
                        .putString("max_tokens_$suffix", maxTokens.trim())
                        .putString("top_p_$suffix", topP.trim())
                        .putString("system_prompt_$suffix", systemPrompt)
                        .putString("timeout_$suffix", timeout.trim())
                        .putString("auto_approve_$suffix", if (autoApprove) "1" else "0")
                        .putString("hidden_models_$suffix", hiddenModels.trim())
                        .apply()
                    onSave(key.copy(label = name.trim().ifBlank { key.label }, apiKey = apiKey.trim().ifBlank { key.apiKey }, baseUrl = baseUrl.trim().trimEnd('/').ifBlank { key.baseUrl }, model = model.trim().ifBlank { key.model }))
                }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить") }
            }
        }
    }
}


@Composable
private fun AttachmentCard(
    attachment: AiAttachment,
    textPrimary: Color,
    cardBg: Color,
    borderColor: Color,
    onRemove: () -> Unit
) {
    val isImage = attachment.mimeType.startsWith("image/") && attachment.base64.isNotBlank()
    Box(contentAlignment = Alignment.TopEnd) {
        if (isImage) {
            val bitmap = remember(attachment.base64) {
                runCatching {
                    val bytes = Base64.decode(attachment.base64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
            Box(
                Modifier.size(76.dp).clip(RoundedCornerShape(14.dp)).background(cardBg).border(1.dp, borderColor, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (bitmap != null) {
                    Image(bitmap = bitmap, contentDescription = attachment.name, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)))
                } else {
                    Icon(Icons.Filled.Image, contentDescription = attachment.name, tint = PurpleAccent)
                }
            }
        } else {
            Row(
                Modifier.height(76.dp).widthIn(max = 200.dp).clip(RoundedCornerShape(14.dp)).background(cardBg).border(1.dp, borderColor, RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Filled.InsertDriveFile, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(20.dp))
                Column {
                    Text(attachment.name, color = textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (attachment.sizeBytes > 0) {
                        val kb = attachment.sizeBytes / 1024.0
                        Text(if (kb >= 1024) String.format(java.util.Locale.US, "%.1f MB", kb / 1024) else String.format(java.util.Locale.US, "%.0f KB", kb), color = textPrimary.copy(alpha = .6f), fontSize = 10.sp)
                    }
                }
            }
        }
        Box(
            modifier = Modifier.padding(top = 2.dp, end = 2.dp).size(22.dp).clip(CircleShape).background(if (cardBg == Color.White) Color(0xFF333333) else Color(0xFFE5E7EB)).clickable(onClick = onRemove),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Filled.Close, contentDescription = I18n.get("ai_remove_attachment"), tint = if (cardBg == Color.White) Color.White else Color(0xFF222222), modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun AiSettingsDialog(
    textPrimary: Color,
    textSecondary: Color,
    surfaceElevated: Color,
    isLight: Boolean,
    animationsEnabled: Boolean,
    keys: List<AiProviderKey>,
    onKeysChanged: (List<AiProviderKey>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetBg = if (isLight) Color(0xFFFFFFFF) else surfaceElevated
    val cardBg = if (isLight) Color(0xFFF4F5F8) else Color.White.copy(alpha = .06f)
    val borderColor = if (isLight) Color(0xFFE3E5EA) else textSecondary.copy(alpha = .16f)
    var provider by rememberSaveable { mutableStateOf(activeProviderId(context).ifBlank { aiProviders.first().id }) }
    val selectedOption = aiProviders.firstOrNull { it.id == provider } ?: aiProviders.first()
    val savedForProvider = keys.lastOrNull { it.provider == provider }
    val prefs = aiPrefs(context)
    val isLocal = provider in LOCAL_PROVIDERS
    val scopeKey = settingSuffix(provider, savedForProvider?.apiKey ?: "") ?: provider
    var activeProviderLocal by remember { mutableStateOf(activeProviderId(context)) }

    var keyField by remember(provider) { mutableStateOf("") }
    var keyVisible by remember { mutableStateOf(false) }
    var baseUrlField by remember(provider, scopeKey) {
        mutableStateOf(savedForProvider?.baseUrl ?: readPref(prefs, "base_url", provider, savedForProvider?.apiKey ?: "").ifBlank { selectedOption.baseUrl })
    }
    var customName by remember(provider, scopeKey) {
        mutableStateOf(readPref(prefs, "name", provider, savedForProvider?.apiKey ?: "").ifBlank { providerLabel(context, aiProviders.firstOrNull { it.id == provider } ?: aiProviders.first()) })
    }
    var temperatureField by remember(provider, scopeKey) { mutableStateOf(readPref(prefs, "temperature", provider, savedForProvider?.apiKey ?: "", "0.2")) }
    var maxTokensField by remember(provider, scopeKey) { mutableStateOf(readPref(prefs, "max_tokens", provider, savedForProvider?.apiKey ?: "", "")) }
    var topPField by remember(provider, scopeKey) { mutableStateOf(readPref(prefs, "top_p", provider, savedForProvider?.apiKey ?: "", "")) }
    var systemPromptField by remember(provider, scopeKey) { mutableStateOf(readPref(prefs, "system_prompt", provider, savedForProvider?.apiKey ?: "", "")) }
    var timeoutField by remember(provider, scopeKey) { mutableStateOf(readPref(prefs, "timeout", provider, savedForProvider?.apiKey ?: "", "45")) }
    var autoApproveField by remember(provider, scopeKey) { mutableStateOf(readPref(prefs, "auto_approve", provider, savedForProvider?.apiKey ?: "", "0") == "1") }

    var status by remember(provider) { mutableStateOf("") }
    var checking by remember(provider) { mutableStateOf(false) }
    var models by remember(provider) { mutableStateOf<List<String>>(emptyList()) }
    var modelsLoading by remember(provider) { mutableStateOf(false) }
    var modelsOpen by remember(provider) { mutableStateOf(false) }
    var modelLimit by remember(provider) { mutableStateOf(20) }
    var providerPickerOpen by remember { mutableStateOf(false) }
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    val providerChevron by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (providerPickerOpen) 180f else 0f,
        animationSpec = motion(animationsEnabled, MotionStd),
        label = "providerChevron"
    )
    val advancedChevron by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (advancedOpen) 180f else 0f,
        animationSpec = motion(animationsEnabled, MotionStd),
        label = "advancedChevron"
    )
    val modelsChevron by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (modelsOpen) 180f else 0f,
        animationSpec = motion(animationsEnabled, MotionStd),
        label = "modelsChevron"
    )

    // Advanced settings save automatically on every edit (per specific key).
    LaunchedEffect(provider, scopeKey, baseUrlField, customName, temperatureField, maxTokensField, topPField, systemPromptField, timeoutField, autoApproveField) {
        prefs.edit()
            .putString("base_url_$scopeKey", baseUrlField.trim().trimEnd('/'))
            .putString("name_$scopeKey", customName.trim())
            .putString("temperature_$scopeKey", temperatureField.trim())
            .putString("max_tokens_$scopeKey", maxTokensField.trim())
            .putString("top_p_$scopeKey", topPField.trim())
            .putString("system_prompt_$scopeKey", systemPromptField)
            .putString("timeout_$scopeKey", timeoutField.trim())
            .putString("auto_approve_$scopeKey", if (autoApproveField) "1" else "0")
            .putString("base_url_$provider", baseUrlField.trim().trimEnd('/'))
            .putString("name_$provider", customName.trim())
            .apply()
        val cleanBase = baseUrlField.trim().trimEnd('/').ifBlank { selectedOption.baseUrl }
        val label = customName.trim().ifBlank { providerLabel(context, selectedOption) }
        val current = keys.lastOrNull { it.provider == provider }
        if (current != null && (current.baseUrl != cleanBase || current.label != label)) {
            onKeysChanged(keys.filterNot { it.provider == provider && it.apiKey == current.apiKey } + current.copy(baseUrl = cleanBase, label = label))
        }
    }

    LaunchedEffect(provider, savedForProvider?.apiKey) {
        if (savedForProvider != null) {
            modelsLoading = true
            val base = savedForProvider.baseUrl
            val key = savedForProvider.apiKey
            val result = withContext(Dispatchers.IO) { runCatching { fetchModels(savedForProvider?.provider ?: provider, base, key) }.getOrNull() }
            if (result != null && result.first in 200..299) {
                val parsed = parseModelIds(result.second)
                if (parsed.isNotEmpty()) models = parsed
            }
            modelsLoading = false
        } else {
            models = emptyList()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true)) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = sheetBg,
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = I18n.get("ai_back"), tint = textPrimary)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(I18n.get("ai_settings_title"), color = textPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text(I18n.get("ai_settings_hint"), color = textSecondary, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }

                Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Key input card
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = cardBg, border = BorderStroke(1.dp, borderColor)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ProviderBadge(providerVendor(selectedOption.id), size = 30.dp)
                                Text(I18n.getf("ai_provider_section", providerLabel(context, selectedOption)), color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            }

                            OutlinedTextField(
                                value = keyField,
                                onValueChange = { keyField = it; status = "" },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(I18n.get(if (isLocal) "ai_key_optional" else "ai_key_label")) },
                                supportingText = { Text(I18n.get("ai_key_hint"), fontSize = 12.sp, color = textSecondary) },
                                singleLine = true,
                                visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { keyVisible = !keyVisible }) {
                                        AnimatedContent(
                                            targetState = keyVisible,
                                            transitionSpec = {
                                                (fadeIn(tween(170)) + scaleIn(initialScale = 0.55f, animationSpec = tween(200)))
                                                    .togetherWith(fadeOut(tween(120)) + scaleOut(targetScale = 0.55f, animationSpec = tween(120)))
                                            },
                                            label = "keyVisibilityEye"
                                        ) { visible ->
                                            Icon(if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = null, tint = textSecondary)
                                        }
                                    }
                                },
                                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = textPrimary, unfocusedTextColor = textPrimary, focusedBorderColor = PurpleAccent, unfocusedBorderColor = textSecondary.copy(alpha = .35f), cursorColor = PurpleAccent)
                            )

                            if (savedForProvider != null) {
                                OutlinedButton(
                                    enabled = !modelsLoading,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .5f)),
                                    onClick = {
                                        modelsLoading = true
                                        modelsOpen = true
                                        val base = savedForProvider.baseUrl
                                        val key = savedForProvider.apiKey
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) { runCatching { fetchModels(savedForProvider.provider, base, key) }.getOrNull() }
                                            if (result != null && result.first in 200..299) {
                                                val parsed = parseModelIds(result.second)
                                                if (parsed.isNotEmpty()) models = parsed
                                                if (parsed.isEmpty()) status = I18n.get("ai_models_empty")
                                            } else {
                                                status = I18n.getf("ai_check_failed", (result?.first ?: -1).toString())
                                            }
                                            modelsLoading = false
                                        }
                                    }
                                ) {
                                    if (modelsLoading) CircularProgressIndicator(Modifier.size(14.dp), color = PurpleAccent, strokeWidth = 2.dp)
                                    else Icon(Icons.Filled.Refresh, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(I18n.get("ai_load_models"), color = PurpleAccent)
                                }
                            }

                            if (modelsOpen && models.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    val activeModel = savedForProvider?.model
                                    val selectedIndex = models.indexOf(activeModel)
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().clickable { modelsOpen = false },
                                        shape = RoundedCornerShape(14.dp),
                                        color = PurplePrimary.copy(alpha = .10f),
                                        border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .35f))
                                    ) {
                                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            ProviderBadge(if (activeModel != null) vendorOf(activeModel) else providerVendor(selectedOption.id), size = 26.dp)
                                            Spacer(Modifier.width(8.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(if (activeModel != null) activeModel else I18n.get("ai_pick_model"), color = textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                if (selectedIndex >= 0) Text("${selectedIndex + 1} / ${models.size}", color = textSecondary, fontSize = 10.sp)
                                            }
                                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = PurpleAccent, modifier = Modifier.graphicsLayer { rotationZ = modelsChevron })
                                        }
                                    }
                                    AnimatedVisibility(visible = modelsOpen, enter = fadeIn(tween(180)) + expandVertically(tween(200)), exit = fadeOut(tween(140)) + shrinkVertically(tween(160))) {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(I18n.get("ai_models_loaded"), color = textSecondary, fontSize = 12.sp)
                                            models.take(modelLimit).forEach { modelId ->
                                                val active = savedForProvider?.model == modelId
                                                Surface(
                                                    modifier = Modifier.fillMaxWidth().clickable {
                                                        val current = keys.lastOrNull { it.provider == provider } ?: return@clickable
                                                        onKeysChanged(keys.filterNot { it.provider == provider && it.apiKey == current.apiKey } + current.copy(model = modelId))
                                                        setActiveProvider(context, provider)
                                                        modelsOpen = false
                                                    },
                                                    shape = RoundedCornerShape(14.dp),
                                                    color = if (active) PurplePrimary.copy(alpha = .16f) else cardBg,
                                                    border = BorderStroke(1.dp, if (active) PurpleAccent else borderColor)
                                                ) {
                                                    Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                        ProviderBadge(vendorOf(modelId), size = 28.dp)
                                                        Text(modelId, color = textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                                        if (active) Icon(Icons.Filled.CheckCircle, contentDescription = I18n.get("ai_selected"), tint = PurpleAccent, modifier = Modifier.size(18.dp))
                                                    }
                                                }
                                            }
                                            if (models.size > modelLimit) {
                                                TextButton(onClick = { modelLimit += 20 }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                                    Text(I18n.getf("ai_show_more", (models.size - modelLimit).toString()), color = PurpleAccent, fontSize = 13.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Verify and save key (outside advanced settings)
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = cardBg, border = BorderStroke(1.dp, borderColor)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !checking && (keyField.isNotBlank() || isLocal),
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = PurplePrimary, disabledContainerColor = PurplePrimary.copy(alpha = .28f), disabledContentColor = textSecondary),
                                onClick = {
                                    checking = true
                                    status = ""
                                    val base = baseUrlField.trim().trimEnd('/').ifBlank { selectedOption.baseUrl }
                                    val key = keyField.trim()
                                    scope.launch {
                                        val check = withContext(Dispatchers.IO) {
                                            runCatching { fetchModels(selectedOption.id, base, key) }.getOrElse { -1 to (it.message ?: I18n.get("ai_connection_error")) }
                                        }
                                        if (check.first in 200..299) {
                                            val parsed = parseModelIds(check.second)
                                            if (parsed.isNotEmpty()) models = parsed
                                            val model = models.firstOrNull()
                                                ?: savedForProvider?.model?.takeIf { it.isNotBlank() }
                                                ?: selectedOption.defaultModel.takeIf { it.isNotBlank() }
                                                ?: "default"
                                            val label = customName.trim().ifBlank { providerLabel(context, selectedOption) }
                                            val entry = AiProviderKey(selectedOption.id, label, base, key, model)
                                            onKeysChanged(keys.filterNot { it.provider == entry.provider && it.apiKey == entry.apiKey } + entry)
                                            setActiveProvider(context, entry.provider)
                                            prefs.edit().putString("base_url_$provider", base).putString("name_$provider", customName.trim()).apply()
                                            keyField = ""
                                            status = I18n.get("ai_key_saved")
                                            modelsOpen = models.isNotEmpty()
                                        } else {
                                            status = I18n.getf("ai_check_failed", check.first.toString()) + ": " + check.second.take(200)
                                        }
                                        checking = false
                                    }
                                }
                            ) {
                                if (checking) {
                                    CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(I18n.get("ai_verify_key"), fontWeight = FontWeight.SemiBold)
                            }

                            if (status.isNotBlank()) {
                                Text(status, color = if (status == I18n.get("ai_key_saved") || status == I18n.get("ai_advanced_saved")) PurpleAccent else textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                            }
                        }
                    }

                    // Advanced settings
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = cardBg, border = BorderStroke(1.dp, borderColor)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth().clickable { advancedOpen = !advancedOpen }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(I18n.get("ai_advanced"), color = PurpleAccent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = PurpleAccent, modifier = Modifier.graphicsLayer { rotationZ = advancedChevron })
                            }
                            AnimatedVisibility(visible = advancedOpen, enter = fadeIn(tween(200)) + expandVertically(), exit = fadeOut(tween(150)) + shrinkVertically()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AdvancedField(I18n.get("ai_custom_name"), customName, { customName = it }, textPrimary, textSecondary)
                                    AdvancedField(I18n.get("ai_base_url"), baseUrlField, { baseUrlField = it }, textPrimary, textSecondary)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        AdvancedField(I18n.get("ai_temperature"), temperatureField, { temperatureField = it }, textPrimary, textSecondary, Modifier.weight(1f))
                                        AdvancedField(I18n.get("ai_top_p"), topPField, { topPField = it }, textPrimary, textSecondary, Modifier.weight(1f))
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        AdvancedField(I18n.get("ai_max_tokens"), maxTokensField, { maxTokensField = it }, textPrimary, textSecondary, Modifier.weight(1f))
                                        AdvancedField(I18n.get("ai_timeout"), timeoutField, { timeoutField = it }, textPrimary, textSecondary, Modifier.weight(1f))
                                    }
                                    OutlinedTextField(
                                        value = systemPromptField,
                                        onValueChange = { systemPromptField = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text(I18n.get("ai_system_prompt"), fontSize = 12.sp) },
                                        minLines = 2,
                                        maxLines = 4,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = textPrimary, unfocusedTextColor = textPrimary, focusedBorderColor = PurpleAccent, unfocusedBorderColor = textSecondary.copy(alpha = .35f), cursorColor = PurpleAccent)
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clickable { autoApproveField = !autoApproveField }.padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(I18n.get("ai_auto_approve"), color = textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            Text(I18n.get("ai_auto_approve_hint"), color = textSecondary, fontSize = 11.sp, lineHeight = 15.sp)
                                        }
                                        androidx.compose.material3.Switch(
                                            checked = autoApproveField,
                                            onCheckedChange = { autoApproveField = it },
                                            colors = androidx.compose.material3.SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PurplePrimary, uncheckedThumbColor = Color.LightGray, uncheckedTrackColor = Color.DarkGray)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val current = savedForProvider
                    if (current != null) {
                        Text(I18n.get("ai_model_selected").format(current.model), color = textSecondary, fontSize = 12.sp)
                    } else if (keys.isNotEmpty()) {
                        Text(I18n.get("ai_pick_model_first"), color = textSecondary, fontSize = 12.sp)
                    }

                    var keyToDelete by remember { mutableStateOf<AiProviderKey?>(null) }
                    var editingKey by remember { mutableStateOf<AiProviderKey?>(null) }
                    // Saved keys
                    if (keys.isNotEmpty()) {
                        Text(I18n.get("ai_saved_keys"), color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        keys.forEach { saved ->
                            val isActive = saved.provider == activeProviderLocal && saved.provider == activeProviderId(context)
                            Surface(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    setActiveProvider(context, saved.provider)
                                    activeProviderLocal = saved.provider
                                    onKeysChanged(keys.toList())
                                },
                                shape = RoundedCornerShape(15.dp),
                                color = cardBg,
                                border = BorderStroke(1.dp, if (isActive) PurpleAccent else borderColor)
                            ) {
                                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    ProviderBadge(providerVendor(saved.provider), size = 34.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text(saved.label, color = textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${saved.model} • ••••${saved.apiKey.takeLast(4)}" + if (isActive) " • " + I18n.get("ai_selected") else "", color = if (isActive) PurpleAccent else textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    TextButton(onClick = { editingKey = saved }) {
                                        Text(I18n.get("ai_edit"), color = PurpleAccent)
                                    }
                                    TextButton(onClick = { keyToDelete = saved }) {
                                        Text(I18n.get("ai_remove"), color = textSecondary)
                                    }
                                }
                            }
                        }
                    }
                    // Key input card
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = cardBg, border = BorderStroke(1.dp, borderColor)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ProviderBadge(providerVendor(selectedOption.id), size = 30.dp)
                                Text(I18n.getf("ai_provider_section", providerLabel(context, selectedOption)), color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            }

                            OutlinedTextField(
                                value = keyField,
                                onValueChange = { keyField = it; status = "" },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(I18n.get(if (isLocal) "ai_key_optional" else "ai_key_label")) },
                                supportingText = { Text(I18n.get("ai_key_hint"), fontSize = 12.sp, color = textSecondary) },
                                singleLine = true,
                                visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { keyVisible = !keyVisible }) {
                                        AnimatedContent(
                                            targetState = keyVisible,
                                            transitionSpec = {
                                                (fadeIn(tween(170)) + scaleIn(initialScale = 0.55f, animationSpec = tween(200)))
                                                    .togetherWith(fadeOut(tween(120)) + scaleOut(targetScale = 0.55f, animationSpec = tween(120)))
                                            },
                                            label = "keyVisibilityEye"
                                        ) { visible ->
                                            Icon(if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = null, tint = textSecondary)
                                        }
                                    }
                                },
                                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = textPrimary, unfocusedTextColor = textPrimary, focusedBorderColor = PurpleAccent, unfocusedBorderColor = textSecondary.copy(alpha = .35f), cursorColor = PurpleAccent)
                            )

                            if (savedForProvider != null) {
                                OutlinedButton(
                                    enabled = !modelsLoading,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .5f)),
                                    onClick = {
                                        modelsLoading = true
                                        modelsOpen = true
                                        val base = savedForProvider.baseUrl
                                        val key = savedForProvider.apiKey
                                        scope.launch {
                                            val result = withContext(Dispatchers.IO) { runCatching { fetchModels(savedForProvider.provider, base, key) }.getOrNull() }
                                            if (result != null && result.first in 200..299) {
                                                val parsed = parseModelIds(result.second)
                                                if (parsed.isNotEmpty()) models = parsed
                                                if (parsed.isEmpty()) status = I18n.get("ai_models_empty")
                                            } else {
                                                status = I18n.getf("ai_check_failed", (result?.first ?: -1).toString())
                                            }
                                            modelsLoading = false
                                        }
                                    }
                                ) {
                                    if (modelsLoading) CircularProgressIndicator(Modifier.size(14.dp), color = PurpleAccent, strokeWidth = 2.dp)
                                    else Icon(Icons.Filled.Refresh, contentDescription = null, tint = PurpleAccent, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(I18n.get("ai_load_models"), color = PurpleAccent)
                                }
                            }

                            if (modelsOpen && models.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    val activeModel = savedForProvider?.model
                                    val selectedIndex = models.indexOf(activeModel)
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().clickable { modelsOpen = false },
                                        shape = RoundedCornerShape(14.dp),
                                        color = PurplePrimary.copy(alpha = .10f),
                                        border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .35f))
                                    ) {
                                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            ProviderBadge(if (activeModel != null) vendorOf(activeModel) else providerVendor(selectedOption.id), size = 26.dp)
                                            Spacer(Modifier.width(8.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(if (activeModel != null) activeModel else I18n.get("ai_pick_model"), color = textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                if (selectedIndex >= 0) Text("${selectedIndex + 1} / ${models.size}", color = textSecondary, fontSize = 10.sp)
                                            }
                                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = PurpleAccent, modifier = Modifier.graphicsLayer { rotationZ = modelsChevron })
                                        }
                                    }
                                    AnimatedVisibility(visible = modelsOpen, enter = fadeIn(tween(180)) + expandVertically(tween(200)), exit = fadeOut(tween(140)) + shrinkVertically(tween(160))) {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(I18n.get("ai_models_loaded"), color = textSecondary, fontSize = 12.sp)
                                            models.take(modelLimit).forEach { modelId ->
                                                val active = savedForProvider?.model == modelId
                                                Surface(
                                                    modifier = Modifier.fillMaxWidth().clickable {
                                                        val current = keys.lastOrNull { it.provider == provider } ?: return@clickable
                                                        onKeysChanged(keys.filterNot { it.provider == provider && it.apiKey == current.apiKey } + current.copy(model = modelId))
                                                        setActiveProvider(context, provider)
                                                        modelsOpen = false
                                                    },
                                                    shape = RoundedCornerShape(14.dp),
                                                    color = if (active) PurplePrimary.copy(alpha = .16f) else cardBg,
                                                    border = BorderStroke(1.dp, if (active) PurpleAccent else borderColor)
                                                ) {
                                                    Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                        ProviderBadge(vendorOf(modelId), size = 28.dp)
                                                        Text(modelId, color = textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                                        if (active) Icon(Icons.Filled.CheckCircle, contentDescription = I18n.get("ai_selected"), tint = PurpleAccent, modifier = Modifier.size(18.dp))
                                                    }
                                                }
                                            }
                                            if (models.size > modelLimit) {
                                                TextButton(onClick = { modelLimit += 20 }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                                    Text(I18n.getf("ai_show_more", (models.size - modelLimit).toString()), color = PurpleAccent, fontSize = 13.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Verify and save key (outside advanced settings)
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = cardBg, border = BorderStroke(1.dp, borderColor)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !checking && (keyField.isNotBlank() || isLocal),
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = PurplePrimary, disabledContainerColor = PurplePrimary.copy(alpha = .28f), disabledContentColor = textSecondary),
                                onClick = {
                                    checking = true
                                    status = ""
                                    val base = baseUrlField.trim().trimEnd('/').ifBlank { selectedOption.baseUrl }
                                    val key = keyField.trim()
                                    scope.launch {
                                        val check = withContext(Dispatchers.IO) {
                                            runCatching { fetchModels(selectedOption.id, base, key) }.getOrElse { -1 to (it.message ?: I18n.get("ai_connection_error")) }
                                        }
                                        if (check.first in 200..299) {
                                            val parsed = parseModelIds(check.second)
                                            if (parsed.isNotEmpty()) models = parsed
                                            val model = models.firstOrNull()
                                                ?: savedForProvider?.model?.takeIf { it.isNotBlank() }
                                                ?: selectedOption.defaultModel.takeIf { it.isNotBlank() }
                                                ?: "default"
                                            val label = customName.trim().ifBlank { providerLabel(context, selectedOption) }
                                            val entry = AiProviderKey(selectedOption.id, label, base, key, model)
                                            onKeysChanged(keys.filterNot { it.provider == entry.provider && it.apiKey == entry.apiKey } + entry)
                                            setActiveProvider(context, entry.provider)
                                            prefs.edit().putString("base_url_$provider", base).putString("name_$provider", customName.trim()).apply()
                                            keyField = ""
                                            status = I18n.get("ai_key_saved")
                                            modelsOpen = models.isNotEmpty()
                                        } else {
                                            status = I18n.getf("ai_check_failed", check.first.toString()) + ": " + check.second.take(200)
                                        }
                                        checking = false
                                    }
                                }
                            ) {
                                if (checking) {
                                    CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(I18n.get("ai_verify_key"), fontWeight = FontWeight.SemiBold)
                            }

                            if (status.isNotBlank()) {
                                Text(status, color = if (status == I18n.get("ai_key_saved") || status == I18n.get("ai_advanced_saved")) PurpleAccent else textSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                            }
                        }
                    }

                    // Advanced settings
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = cardBg, border = BorderStroke(1.dp, borderColor)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth().clickable { advancedOpen = !advancedOpen }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(I18n.get("ai_advanced"), color = PurpleAccent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = PurpleAccent, modifier = Modifier.graphicsLayer { rotationZ = advancedChevron })
                            }
                            AnimatedVisibility(visible = advancedOpen, enter = fadeIn(tween(200)) + expandVertically(), exit = fadeOut(tween(150)) + shrinkVertically()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AdvancedField(I18n.get("ai_custom_name"), customName, { customName = it }, textPrimary, textSecondary)
                                    AdvancedField(I18n.get("ai_base_url"), baseUrlField, { baseUrlField = it }, textPrimary, textSecondary)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        AdvancedField(I18n.get("ai_temperature"), temperatureField, { temperatureField = it }, textPrimary, textSecondary, Modifier.weight(1f))
                                        AdvancedField(I18n.get("ai_top_p"), topPField, { topPField = it }, textPrimary, textSecondary, Modifier.weight(1f))
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        AdvancedField(I18n.get("ai_max_tokens"), maxTokensField, { maxTokensField = it }, textPrimary, textSecondary, Modifier.weight(1f))
                                        AdvancedField(I18n.get("ai_timeout"), timeoutField, { timeoutField = it }, textPrimary, textSecondary, Modifier.weight(1f))
                                    }
                                    OutlinedTextField(
                                        value = systemPromptField,
                                        onValueChange = { systemPromptField = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text(I18n.get("ai_system_prompt"), fontSize = 12.sp) },
                                        minLines = 2,
                                        maxLines = 4,
                                        shape = RoundedCornerShape(12.dp),
                                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = textPrimary, unfocusedTextColor = textPrimary, focusedBorderColor = PurpleAccent, unfocusedBorderColor = textSecondary.copy(alpha = .35f), cursorColor = PurpleAccent)
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clickable { autoApproveField = !autoApproveField }.padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(I18n.get("ai_auto_approve"), color = textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            Text(I18n.get("ai_auto_approve_hint"), color = textSecondary, fontSize = 11.sp, lineHeight = 15.sp)
                                        }
                                        androidx.compose.material3.Switch(
                                            checked = autoApproveField,
                                            onCheckedChange = { autoApproveField = it },
                                            colors = androidx.compose.material3.SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = PurplePrimary, uncheckedThumbColor = Color.LightGray, uncheckedTrackColor = Color.DarkGray)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Provider picker
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { providerPickerOpen = !providerPickerOpen },
                        shape = RoundedCornerShape(18.dp),
                        color = PurplePrimary.copy(alpha = .12f),
                        border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .55f))
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            ProviderBadge(providerVendor(selectedOption.id), size = 36.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(providerLabel(context, selectedOption), color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(
                                Icons.Filled.KeyboardArrowDown,
                                contentDescription = null,
                                tint = PurpleAccent,
                                modifier = Modifier.graphicsLayer { rotationZ = providerChevron }
                            )
                        }
                    }

                    AnimatedVisibility(visible = providerPickerOpen, enter = fadeIn(tween(200)) + expandVertically(), exit = fadeOut(tween(150)) + shrinkVertically()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            aiProviders.forEach { option ->
                                val selected = provider == option.id
                                Surface(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        provider = option.id
                                        providerPickerOpen = false
                                    },
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (selected) PurplePrimary.copy(alpha = .18f) else cardBg,
                                    border = BorderStroke(1.dp, if (selected) PurpleAccent else borderColor)
                                ) {
                                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        ProviderBadge(providerVendor(option.id), size = 40.dp)
                                        Column(Modifier.weight(1f)) {
                                            Text(providerLabel(context, option), color = textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(providerDescription(option), color = textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (selected) Icon(Icons.Filled.CheckCircle, contentDescription = I18n.get("ai_selected"), tint = PurpleAccent)
                                    }
                                }
                            }
                        }
                    }


                    keyToDelete?.let { target ->
                        AlertDialog(
                            onDismissRequest = { keyToDelete = null },
                            containerColor = sheetBg,
                            title = { Text(I18n.get("delete_confirm_title_any"), color = textPrimary, fontWeight = FontWeight.Bold) },
                            text = { Text("${target.label} (${target.provider})", color = textSecondary) },
                            confirmButton = {
                                TextButton(onClick = { onKeysChanged(keys - target); keyToDelete = null }) {
                                    Text(I18n.get("delete"), color = ErrorRed, fontWeight = FontWeight.SemiBold)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { keyToDelete = null }) {
                                    Text(I18n.get("cancel"), color = textSecondary)
                                }
                            }
                        )
                    }
                    editingKey?.let { target ->
                        EditKeyDialog(
                            key = target,
                            textPrimary = textPrimary,
                            textSecondary = textSecondary,
                            surfaceElevated = surfaceElevated,
                            isLight = isLight,
                            onDismiss = { editingKey = null },
                            onSave = { updated ->
                                onKeysChanged(keys.filterNot { it.provider == target.provider && it.apiKey == target.apiKey } + updated)
                                editingKey = null
                            }
                        )
                    }
                }

                    // Provider picker
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { providerPickerOpen = !providerPickerOpen },
                        shape = RoundedCornerShape(18.dp),
                        color = PurplePrimary.copy(alpha = .12f),
                        border = BorderStroke(1.dp, PurpleAccent.copy(alpha = .55f))
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            ProviderBadge(providerVendor(selectedOption.id), size = 36.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(providerLabel(context, selectedOption), color = textPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Icon(
                                Icons.Filled.KeyboardArrowDown,
                                contentDescription = null,
                                tint = PurpleAccent,
                                modifier = Modifier.graphicsLayer { rotationZ = providerChevron }
                            )
                        }
                    }
                    AnimatedVisibility(visible = providerPickerOpen, enter = fadeIn(tween(200)) + expandVertically(), exit = fadeOut(tween(150)) + shrinkVertically()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            aiProviders.forEach { option ->
                                val selected = provider == option.id
                                Surface(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        provider = option.id
                                        providerPickerOpen = false
                                    },
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (selected) PurplePrimary.copy(alpha = .18f) else cardBg,
                                    border = BorderStroke(1.dp, if (selected) PurpleAccent else borderColor)
                                ) {
                                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        ProviderBadge(providerVendor(option.id), size = 40.dp)
                                        Column(Modifier.weight(1f)) {
                                            Text(providerLabel(context, option), color = textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(providerDescription(option), color = textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (selected) Icon(Icons.Filled.CheckCircle, contentDescription = I18n.get("ai_selected"), tint = PurpleAccent)
                                    }
                                }
                            }
                        }
                    }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PurplePrimary),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(I18n.get("ai_done"), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun AdvancedField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    textPrimary: Color,
    textSecondary: Color,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = textPrimary,
            unfocusedTextColor = textPrimary,
            focusedBorderColor = PurpleAccent,
            unfocusedBorderColor = textSecondary.copy(alpha = .35f),
            cursorColor = PurpleAccent
        )
    )
}

private fun effectiveKeys(context: Context, keys: List<AiProviderKey>, githubToken: String): List<AiProviderKey> {
    val active = activeProviderId(context)
    val ordered = keys.sortedBy { if (it.provider == active) 0 else 1 }
    if (ordered.isNotEmpty()) return ordered
    return listOfNotNull(githubFallbackKey(githubToken))
}

private fun sendAiMessage(context: Context, keys: List<AiProviderKey>, history: List<AiChatMessage>, images: List<AiAttachment>): String {
    if (keys.isEmpty()) return I18n.get("ai_no_provider")
    val prefs = aiPrefs(context)
    var lastFailure = ""
    for (key in keys) {
        if (com.apktrial.app.ai.ProviderBalance.canSpend(key.baseUrl, key.apiKey) == false) {
            lastFailure = "${key.label}: ${I18n.get("ai_no_balance")}"
            continue
        }
        try {
            val extraPrompt = readPref(prefs, "system_prompt", key.provider, key.apiKey).trim()
            val systemText = com.apktrial.app.ai.AiCommandProtocol.SYSTEM_PROMPT +
                if (extraPrompt.isNotBlank()) "\n\nДополнительные инструкции пользователя:\n$extraPrompt" else ""
            val temperature = readPref(prefs, "temperature", key.provider, key.apiKey, "0.2").toDoubleOrNull()?.coerceIn(0.0, 2.0) ?: 0.2
            val maxTokens = readPref(prefs, "max_tokens", key.provider, key.apiKey).trim().toIntOrNull()
            val topP = readPref(prefs, "top_p", key.provider, key.apiKey).trim().toDoubleOrNull()?.coerceIn(0.0, 1.0)
            val timeoutSec = (readPref(prefs, "timeout", key.provider, key.apiKey, "45").trim().toIntOrNull() ?: 45).coerceIn(10, 300)
            val base = key.baseUrl.trim().trimEnd('/')
            val recent = history.takeLast(24)
            if (key.provider == "anthropic") {
                val messagesJson = JSONArray()
                recent.forEachIndexed { index, message ->
                    val role = if (message.role == "assistant") "assistant" else "user"
                    val content = JSONArray()
                    content.put(JSONObject().put("type", "text").put("text", message.content))
                    if (index == recent.lastIndex && role == "user") {
                        images.forEach { attachment ->
                            content.put(
                                JSONObject().put("type", "image").put(
                                    "source",
                                    JSONObject().put("type", "base64")
                                        .put("media_type", attachment.mimeType)
                                        .put("data", attachment.base64)
                                )
                            )
                        }
                    }
                    messagesJson.put(JSONObject().put("role", role).put("content", content))
                }
                val body = JSONObject().put("model", key.model).put("messages", messagesJson).put("system", systemText).put("temperature", temperature)
                    .put("max_tokens", maxTokens?.takeIf { it > 0 } ?: 4096)
                if (topP != null) body.put("top_p", topP)
                val (code, response) = aiHttp("$base/messages", key.apiKey, "POST", body.toString(), timeoutSec * 1000, providerHeaders("anthropic", key.apiKey))
                if (code in 200..299) {
                    val json = JSONObject(response)
                    val usage = json.optJSONObject("usage")
                    com.apktrial.app.ai.AiUsageTracker.record(
                        key.model,
                        usage?.optLong("input_tokens", 0L) ?: 0L,
                        usage?.optLong("output_tokens", 0L) ?: 0L,
                        usage?.optLong("cache_read_input_tokens", 0L) ?: 0L
                    )
                    val content = json.optJSONArray("content")
                    val text = buildString {
                        if (content != null) for (i in 0 until content.length()) {
                            val block = content.optJSONObject(i) ?: continue
                            if (block.optString("type") == "text") append(block.optString("text"))
                        }
                    }
                    if (text.isNotBlank()) return text
                }
                lastFailure = "${key.label}: HTTP $code — ${response.take(300)}"
                continue
            }
            val messagesJson = JSONArray()
            messagesJson.put(JSONObject().put("role", "system").put("content", systemText))
            recent.forEachIndexed { index, message ->
                val role = if (message.role == "assistant") "assistant" else "user"
                if (index == recent.lastIndex && role == "user" && images.isNotEmpty()) {
                    val content = JSONArray().put(JSONObject().put("type", "text").put("text", message.content))
                    images.forEach { attachment ->
                        content.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:${attachment.mimeType};base64,${attachment.base64}")))
                    }
                    messagesJson.put(JSONObject().put("role", role).put("content", content))
                } else {
                    messagesJson.put(JSONObject().put("role", role).put("content", message.content))
                }
            }
            val bodyJson = JSONObject().put("model", key.model).put("messages", messagesJson).put("temperature", temperature)
            if (maxTokens != null && maxTokens > 0) bodyJson.put("max_tokens", maxTokens)
            if (topP != null) bodyJson.put("top_p", topP)
            val (code, response) = aiHttp("$base/chat/completions", key.apiKey, "POST", bodyJson.toString(), timeoutSec * 1000)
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

private fun readCustomCommands(context: Context, workspace: com.apktrial.app.ai.AiWorkspace): Map<String, String> {
    val f = workspace.resolve(".commands.json") ?: return emptyMap()
    if (!f.isFile) return emptyMap()
    return try {
        val json = org.json.JSONObject(f.readText(Charsets.UTF_8))
        json.keys().asSequence().associateWith { json.optString(it) }
    } catch (_: Exception) { emptyMap() }
}
