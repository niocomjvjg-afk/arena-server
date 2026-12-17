package com.apktrial.app.network

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class GitHubClient(private val token: String) {
    private val gson = Gson()
    private val apiBase = "https://api.github.com"

    private companion object {
        const val MAX_ARTIFACT_DOWNLOAD_BYTES = 256L * 1024L * 1024L
        const val MAX_INITIAL_BUFFER_BYTES = 1024L * 1024L
        const val DEFAULT_DOWNLOAD_BUFFER_BYTES = 64 * 1024
    }

    sealed class Result<out T> {
        data class Ok<T>(val value: T) : Result<T>()
        data class Err(val message: String) : Result<Nothing>()
    }

    private fun request(
        method: String,
        path: String,
        body: String? = null,
        onWriteBytes: ((Float) -> Unit)? = null
    ): Result<String> {
        var connection: HttpURLConnection? = null
        return try {
            val conn = URL(if (path.startsWith("http")) path else "$apiBase$path")
                .openConnection() as HttpURLConnection
            connection = conn
            conn.requestMethod = method
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "ApkTrial-App")
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            if (body != null) {
                conn.doOutput = true
                val bytes = body.toByteArray()
                // Фиксированная длина + куски по 16 КБ: процент отражает реально отправленные байты.
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { out ->
                    var sent = 0
                    val chunk = 16 * 1024
                    while (sent < bytes.size) {
                        val n = minOf(chunk, bytes.size - sent)
                        out.write(bytes, sent, n)
                        sent += n
                        onWriteBytes?.invoke(sent.toFloat() / bytes.size)
                    }
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code in 200..299) Result.Ok(responseText) else Result.Err("HTTP $code: $responseText")
        } catch (e: Exception) {
            Result.Err(e.message ?: com.apktrial.app.data.I18n.get("net_generic_error"))
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Возвращает текущее время СЕРВЕРА GitHub (из заголовка Date ответа), а не
     * телефона. Раньше waitForRunCompletion сравнивал created_at запусков с
     * System.currentTimeMillis() телефона, и если часы устройства спешили или
     * отставали (даже на минуту — обычное дело у части Android-прошивок с
     * выключенной автосинхронизацией времени), свежесозданный run считался
     * "слишком старым" и терялся — та самая ошибка "Не удалось найти
     * запущенную сборку". Используя время самого GitHub, рассинхрон часов
     * телефона больше ни на что не влияет.
     */
    fun getServerTimeMillis(): Long? {
        return try {
            val conn = URL("$apiBase/rate_limit").openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("User-Agent", "ApkTrial-App")
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.responseCode // triggers connection, headers become available
            val dateHeader = conn.getHeaderField("Date")
            conn.disconnect()
            if (dateHeader != null) {
                java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US)
                    .apply { timeZone = java.util.TimeZone.getTimeZone("GMT") }
                    .parse(dateHeader)?.time
            } else null
        } catch (_: Exception) {
            null
        }
    }

    fun getUserLogin(): String {
        val resp = request("GET", "/user")
        return when (resp) {
            is Result.Ok -> try {
                gson.fromJson(resp.value, JsonObject::class.java).get("login")?.asString ?: ""
            } catch (_: Exception) { "" }
            is Result.Err -> ""
        }
    }

    /**
     * Проверка совместимости токена перед стартом сборки: валиден ли токен,
     * есть ли права на repo и на Actions (workflow). Возвращает понятную
     * причину, если что-то не так, чтобы показать её сразу, не тратя время
     * на долгую сборку, которая всё равно упадёт на первом шаге.
     */
    fun checkTokenCompatibility(): Result<String> {
        val conn = try {
            URL("$apiBase/user").openConnection() as HttpURLConnection
        } catch (e: Exception) {
            return Result.Err(com.apktrial.app.data.I18n.getf("net_no_network", e.message ?: ""))
        }
        conn.requestMethod = "GET"
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "ApkTrial-App")
        conn.connectTimeout = 15000
        conn.readTimeout = 15000

        val code = try { conn.responseCode } catch (e: Exception) {
            return Result.Err(com.apktrial.app.data.I18n.getf("net_no_github_connection", e.message ?: ""))
        }
        val scopes = conn.getHeaderField("X-OAuth-Scopes") ?: ""
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText() ?: ""
        conn.disconnect()

        if (code == 401) return Result.Err(com.apktrial.app.data.I18n.get("net_token_invalid"))
        if (code !in 200..299) return Result.Err(com.apktrial.app.data.I18n.getf("net_token_check_failed", code))

        val username = try { gson.fromJson(body, JsonObject::class.java).get("login")?.asString ?: "" } catch (_: Exception) { "" }
        if (username.isBlank()) return Result.Err(com.apktrial.app.data.I18n.get("net_username_unknown"))

        // Fine-grained токены не всегда отдают X-OAuth-Scopes — в этом случае
        // просто пропускаем проверку скоупов и полагаемся на реальные вызовы API,
        // которые дадут понятную ошибку 403/404, если прав не хватает.
        if (scopes.isNotBlank() && !scopes.contains("repo") && !scopes.contains("workflow")) {
            return Result.Err(com.apktrial.app.data.I18n.getf("net_no_scopes", scopes))
        }

        return Result.Ok(username)
    }

    data class RemoteApk(val name: String, val downloadUrl: String)

    fun getMyApks(repo: String): Result<List<RemoteApk>> {
        return when (val resp = request("GET", "/repos/$repo/actions/artifacts")) {
            is Result.Err -> resp
            is Result.Ok -> try {
                val obj = gson.fromJson(resp.value, JsonObject::class.java)
                val list = obj.getAsJsonArray("artifacts").map {
                    val art = it.asJsonObject
                    RemoteApk(art.get("name").asString, art.get("archive_download_url").asString)
                }
                Result.Ok(list)
            } catch (e: Exception) {
                Result.Err(e.message ?: "Parse error")
            }
        }
    }

    fun downloadArtifactZipDirect(url: String, onBytes: (Float) -> Unit = {}): ByteArray? {
        return try {
            var currentUrl = URL(url)
            if (currentUrl.protocol != "https") return null
            val originalHost = currentUrl.host.lowercase(java.util.Locale.ROOT)
            var currentToken = token

            for (redirectIndex in 0..5) {
                if (currentUrl.protocol != "https") return null
                if (!currentUrl.host.equals(originalHost, ignoreCase = true)) currentToken = ""
                val conn = currentUrl.openConnection() as HttpURLConnection
                try {
                    if (currentToken.isNotBlank()) {
                        conn.setRequestProperty("Authorization", "Bearer $currentToken")
                    }
                    conn.setRequestProperty("User-Agent", "ApkTrial-App")
                    conn.connectTimeout = 15000
                    conn.readTimeout = 60000
                    conn.instanceFollowRedirects = false

                    val code = conn.responseCode
                    if (code in 300..399) {
                        val location = conn.getHeaderField("Location") ?: return null
                        currentUrl = URL(currentUrl, location)
                        if (currentUrl.protocol != "https") return null
                        if (!currentUrl.host.equals(originalHost, ignoreCase = true)) currentToken = ""
                        if (redirectIndex == 5) return null
                        continue
                    }
                    if (code !in 200..299) return null

                    val contentLength = conn.contentLengthLong
                    if (contentLength > MAX_ARTIFACT_DOWNLOAD_BYTES) return null
                    val initialCapacity = if (contentLength in 1..MAX_INITIAL_BUFFER_BYTES) {
                        contentLength.toInt()
                    } else {
                        DEFAULT_DOWNLOAD_BUFFER_BYTES
                    }
                    val output = java.io.ByteArrayOutputStream(initialCapacity)
                    conn.inputStream.use { input ->
                        val buffer = ByteArray(64 * 1024)
                        var totalRead = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            totalRead += read
                            if (totalRead > MAX_ARTIFACT_DOWNLOAD_BYTES) {
                                throw java.io.IOException("Artifact download exceeds the 256 MiB limit")
                            }
                            output.write(buffer, 0, read)
                            if (contentLength > 0L) {
                                onBytes((totalRead.toFloat() / contentLength.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                    onBytes(1f)
                    return output.toByteArray()
                } finally {
                    conn.disconnect()
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    /** Создаёт (или переиспользует, если уже есть) репозиторий для сборки. Возвращает full_name "owner/repo". */
    fun createRepo(name: String = "APKTrial-Workspace"): Result<String> {
        val username = getUserLogin()
        if (username.isBlank()) return Result.Err(com.apktrial.app.data.I18n.get("net_username_unknown_check_token"))
        val fullName = "$username/$name"

        // Проверяем, существует ли репозиторий
        val existing = request("GET", "/repos/$fullName")
        if (existing is Result.Ok) return Result.Ok(fullName)

        // Создаём новый приватный репозиторий
        val body = """{"name":"$name","private":true,"auto_init":true}"""
        return when (val created = request("POST", "/user/repos", body)) {
            is Result.Ok -> Result.Ok(fullName)
            is Result.Err -> Result.Err(com.apktrial.app.data.I18n.getf("net_repo_create_failed", created.message))
        }
    }

    /** Кладёт (или обновляет) workflow-файл .github/workflows/build.yml */
    fun putWorkflow(repo: String, yml: String): Result<Unit> {
        val path = "/repos/$repo/contents/.github/workflows/build.yml"
        val contentB64 = android.util.Base64.encodeToString(yml.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)

        // Узнаём sha текущего файла, если он уже есть (для обновления обязателен sha)
        val existingSha = when (val existing = request("GET", path)) {
            is Result.Ok -> try {
                gson.fromJson(existing.value, JsonObject::class.java).get("sha")?.takeIf { !it.isJsonNull }?.asString
            } catch (_: Exception) { null }
            is Result.Err -> null
        }

        val bodyJson = JsonObject().apply {
            addProperty("message", "Update build workflow")
            addProperty("content", contentB64)
            if (existingSha != null) addProperty("sha", existingSha)
        }
        return when (val result = request("PUT", path, gson.toJson(bodyJson))) {
            is Result.Ok -> Result.Ok(Unit)
            is Result.Err -> Result.Err(com.apktrial.app.data.I18n.getf("net_workflow_upload_failed", result.message))
        }
    }

    /** Загружает ZIP проекта в репозиторий как project.zip (в base64, через Contents API) */
    fun uploadZipToRepo(repo: String, zipBytes: ByteArray, onBytes: ((Float) -> Unit)? = null): Result<Unit> {
        val path = "/repos/$repo/contents/project.zip"
        val contentB64 = android.util.Base64.encodeToString(zipBytes, android.util.Base64.NO_WRAP)

        val existingSha = when (val existing = request("GET", path)) {
            is Result.Ok -> try {
                gson.fromJson(existing.value, JsonObject::class.java).get("sha")?.takeIf { !it.isJsonNull }?.asString
            } catch (_: Exception) { null }
            is Result.Err -> null
        }

        val bodyJson = JsonObject().apply {
            addProperty("message", "Upload project for build")
            addProperty("content", contentB64)
            if (existingSha != null) addProperty("sha", existingSha)
        }
        return when (val result = request("PUT", path, gson.toJson(bodyJson), onBytes)) {
            is Result.Ok -> Result.Ok(Unit)
            is Result.Err -> Result.Err(com.apktrial.app.data.I18n.getf("net_project_upload_failed", result.message))
        }
    }


    data class WorkspaceTrashItem(
        val name: String,
        val originalName: String,
        val path: String,
        val sha: String,
        val deletedAtMillis: Long,
        val downloadUrl: String
    )

    data class RestoredProject(val name: String, val zipBytes: ByteArray)

    private fun safeProjectFileName(displayName: String): String {
        val base = displayName.substringAfterLast('/').substringAfterLast('\\')
            .removeSuffix(".zip").removeSuffix(".ZIP").trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('.', '_', '-')
            .take(90)
            .ifBlank { "project" }
        return "$base.zip"
    }

    /** Uploads a source project into the shared workspace Projects directory. */
    fun storeWorkspaceProject(repo: String, zipBytes: ByteArray, displayName: String): Result<String> {
        val fileName = safeProjectFileName(displayName)
        return when (val result = uploadFileToRepo(repo, "Projects/$fileName", zipBytes, "Store source project: $fileName")) {
            is Result.Ok -> Result.Ok(fileName)
            is Result.Err -> result
        }
    }

    /** Writes a unique source backup before every build. */
    fun backupWorkspaceProject(repo: String, zipBytes: ByteArray, displayName: String, timestampMillis: Long = System.currentTimeMillis()): Result<Unit> {
        val fileName = "${timestampMillis}__${safeProjectFileName(displayName)}"
        return uploadFileToRepo(repo, "Backups/$fileName", zipBytes, "Backup sources before build: $fileName")
    }

    /** Stores a project archive under Delete/<timestamp>__<original-name>.zip. */
    fun moveProjectToTrash(
        repo: String,
        zipBytes: ByteArray,
        displayName: String,
        deletedAtMillis: Long = System.currentTimeMillis()
    ): Result<WorkspaceTrashItem> {
        val originalFileName = safeProjectFileName(displayName)
        val trashPath = "Delete/${deletedAtMillis}__$originalFileName"
        return when (val upload = uploadFileToRepo(repo, trashPath, zipBytes, "Move project to trash: $originalFileName")) {
            is Result.Err -> upload
            is Result.Ok -> {
                // A project may not have been stored in Projects yet; deleting a missing file is harmless.
                when (val delete = deleteRepoFile(repo, "Projects/$originalFileName")) {
                    is Result.Err -> Result.Err(delete.message)
                    is Result.Ok -> Result.Ok(WorkspaceTrashItem(
                        name = originalFileName,
                        originalName = originalFileName,
                        path = trashPath,
                        sha = "",
                        deletedAtMillis = deletedAtMillis,
                        downloadUrl = ""
                    ))
                }
            }
        }
    }

    /** Lists Trash and permanently removes ZIPs older than five days. */
    fun listWorkspaceTrash(repo: String, nowMillis: Long = System.currentTimeMillis()): Result<List<WorkspaceTrashItem>> {
        val response = request("GET", "/repos/$repo/contents/Delete")
        if (response is Result.Err) {
            return if (response.message.contains("404")) Result.Ok(emptyList()) else response
        }
        return try {
            val files = gson.fromJson((response as Result.Ok).value, com.google.gson.JsonArray::class.java)
            val keep = ArrayList<WorkspaceTrashItem>()
            val expirationMillis = 5L * 24L * 60L * 60L * 1000L
            files.forEach { element ->
                val obj = element.asJsonObject
                val path = obj.get("path")?.asString ?: return@forEach
                val name = obj.get("name")?.asString ?: return@forEach
                if (!path.startsWith("Delete/") || !name.endsWith(".zip", ignoreCase = true)) return@forEach
                val timestamp = name.substringBefore("__").toLongOrNull() ?: 0L
                val originalName = name.substringAfter("__", name)
                val item = WorkspaceTrashItem(
                    name = originalName,
                    originalName = originalName,
                    path = path,
                    sha = obj.get("sha")?.asString ?: "",
                    deletedAtMillis = timestamp,
                    downloadUrl = obj.get("download_url")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                )
                if (timestamp <= 0L || nowMillis - timestamp >= expirationMillis) {
                    when (val removed = deleteRepoFile(repo, path)) {
                        is Result.Err -> return Result.Err(String.format(com.apktrial.app.data.I18n.get("trash_perm_remove_failed"), path, removed.message))
                        is Result.Ok -> Unit
                    }
                } else {
                    keep.add(item)
                }
            }
            Result.Ok(keep.sortedByDescending { it.deletedAtMillis })
        } catch (e: Exception) {
            Result.Err(String.format(com.apktrial.app.data.I18n.get("trash_parse_failed"), e.message ?: "parse error"))
        }
    }

    fun permanentlyDeleteTrashItem(repo: String, item: WorkspaceTrashItem): Result<Unit> = deleteRepoFile(repo, item.path)

    /** Restores a ZIP to Projects, deletes its trash entry, and returns bytes for immediate build use. */
    fun restoreWorkspaceProject(repo: String, item: WorkspaceTrashItem): Result<RestoredProject> {
        val bytes = when (val content = request("GET", "/repos/$repo/contents/${item.path}")) {
            is Result.Err -> return content
            is Result.Ok -> try {
                val obj = gson.fromJson(content.value, JsonObject::class.java)
                val encoded = obj.get("content")?.asString.orEmpty().replace("\n", "").replace("\r", "")
                if (encoded.isNotBlank()) android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                else {
                    val downloadUrl = obj.get("download_url")?.asString.orEmpty()
                    downloadArtifactZipDirect(downloadUrl) ?: return Result.Err(com.apktrial.app.data.I18n.get("trash_download_failed"))
                }
            } catch (e: Exception) {
                return Result.Err(String.format(com.apktrial.app.data.I18n.get("trash_read_failed"), e.message ?: "read error"))
            }
        }
        val fileName = safeProjectFileName(item.originalName)
        when (val upload = uploadFileToRepo(repo, "Projects/$fileName", bytes, "Restore project: $fileName")) {
            is Result.Err -> return upload
            is Result.Ok -> Unit
        }
        when (val deleted = deleteRepoFile(repo, item.path)) {
            is Result.Err -> return deleted
            is Result.Ok -> Unit
        }
        return Result.Ok(RestoredProject(fileName, bytes))
    }

    /** Contents API upload helper. File sizes are subject to GitHub's API payload limits. */
    fun uploadFileToRepo(repo: String, path: String, bytes: ByteArray, commitMessage: String): Result<Unit> {
        val encoded = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val filePath = path.split('/').joinToString("/") { segment ->
            java.net.URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }
        val existingSha = when (val existing = request("GET", "/repos/$repo/contents/$filePath")) {
            is Result.Ok -> try { gson.fromJson(existing.value, JsonObject::class.java).get("sha")?.asString } catch (_: Exception) { null }
            is Result.Err -> null
        }
        val body = JsonObject().apply {
            addProperty("message", commitMessage)
            addProperty("content", encoded)
            if (!existingSha.isNullOrBlank()) addProperty("sha", existingSha)
        }
        return when (val result = request("PUT", "/repos/$repo/contents/$filePath", gson.toJson(body))) {
            is Result.Ok -> Result.Ok(Unit)
            is Result.Err -> Result.Err(String.format(com.apktrial.app.data.I18n.get("store_failed"), path, result.message))
        }
    }

    /** Deletes a single Contents API file; a 404 means that it was already absent. */
    fun deleteRepoFile(repo: String, path: String): Result<Unit> {
        val filePath = path.split('/').joinToString("/") { segment ->
            java.net.URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        }
        val existing = when (val response = request("GET", "/repos/$repo/contents/$filePath")) {
            is Result.Ok -> response.value
            is Result.Err -> return if (response.message.contains("404")) Result.Ok(Unit) else response
        }
        val sha = try { gson.fromJson(existing, JsonObject::class.java).get("sha")?.asString.orEmpty() }
        catch (_: Exception) { "" }
        if (sha.isBlank()) return Result.Ok(Unit)
        val body = JsonObject().apply {
            addProperty("message", "Delete $path")
            addProperty("sha", sha)
        }
        return when (val result = request("DELETE", "/repos/$repo/contents/$filePath", gson.toJson(body))) {
            is Result.Ok -> Result.Ok(Unit)
            is Result.Err -> Result.Err(String.format(com.apktrial.app.data.I18n.get("delete_failed"), path, result.message))
        }
    }


    /** Запускает workflow_dispatch для build.yml */
    fun dispatchWorkflow(repo: String): Result<Unit> {
        val branch = try {
            when (val repoResp = request("GET", "/repos/$repo")) {
                is Result.Ok -> gson.fromJson(repoResp.value, JsonObject::class.java)
                    .get("default_branch")?.takeIf { !it.isJsonNull }?.asString ?: "main"
                is Result.Err -> "main"
            }
        } catch (_: Exception) { "main" }
        val body = JsonObject().apply { addProperty("ref", branch) }.toString()
        return when (val result = request("POST", "/repos/$repo/actions/workflows/build.yml/dispatches", body)) {
            is Result.Ok -> Result.Ok(Unit)
            is Result.Err -> Result.Err(com.apktrial.app.data.I18n.getf("net_build_start_failed", result.message))
        }
    }

    /**
     * Собирает предположительную причину, почему после push не появился новый
     * workflow run, и показывает её пользователю вместо голого "не найдено".
     * Проверяет по порядку самые частые причины: Actions выключены в репо,
     * workflow-файл отсутствует/битый, workflow есть но ни разу не запускался,
     * или запуск есть но был раньше startTime (гонка времени с сервером).
     */
    private fun diagnoseNoRunFound(repo: String, startTime: Long): String {
        // 1. Есть ли вообще workflow-файл в репозитории
        val workflowExists = when (request("GET", "/repos/$repo/contents/.github/workflows/build.yml")) {
            is Result.Ok -> true
            is Result.Err -> false
        }
        if (!workflowExists) {
            return com.apktrial.app.data.I18n.get("net_no_workflow_file")
        }

        // 2. Включены ли GitHub Actions в этом репозитории
        val actionsPermission = when (val resp = request("GET", "/repos/$repo/actions/permissions")) {
            is Result.Ok -> try {
                gson.fromJson(resp.value, JsonObject::class.java).get("enabled")?.asBoolean
            } catch (_: Exception) { null }
            is Result.Err -> null
        }
        if (actionsPermission == false) {
            return com.apktrial.app.data.I18n.get("net_actions_disabled")
        }

        // 3. Есть ли вообще какие-то runs (и когда был последний)
        val runsInfo = when (val resp = request("GET", "/repos/$repo/actions/runs?per_page=5")) {
            is Result.Ok -> try {
                val obj = gson.fromJson(resp.value, JsonObject::class.java)
                val runs = obj.getAsJsonArray("workflow_runs")
                if (runs.size() == 0) {
                    com.apktrial.app.data.I18n.get("net_no_runs_at_all")
                } else {
                    val latest = runs[0].asJsonObject
                    val createdAt = latest.get("created_at")?.asString ?: "?"
                    val status = latest.get("status")?.takeIf { !it.isJsonNull }?.asString ?: "?"
                    String.format(com.apktrial.app.data.I18n.get("net_run_too_old"), createdAt, status)
                }
            } catch (_: Exception) { com.apktrial.app.data.I18n.get("net_cant_read_runs") }
            is Result.Err -> com.apktrial.app.data.I18n.getf("net_cant_get_runs", resp.message)
        }

        return String.format(com.apktrial.app.data.I18n.get("net_run_not_found"), runsInfo)
    }

    /** Парсит поле created_at из ответа GitHub API (формат ISO-8601 UTC) в миллисекунды. */
    private fun parseGitHubTimestamp(isoDate: String): Long {
        return try {
            java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                .parse(isoDate)?.time ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    /** Ищет среди последних запусков workflow тот, что был создан не раньше startTime. */
    private fun findRunCreatedAfter(repo: String, startTime: Long): Result<Long?> {
        return when (val resp = request("GET", "/repos/$repo/actions/runs?per_page=10")) {
            is Result.Err -> Result.Err(com.apktrial.app.data.I18n.getf("net_run_search_error", resp.message))
            is Result.Ok -> try {
                val runs = gson.fromJson(resp.value, JsonObject::class.java).getAsJsonArray("workflow_runs")
                val match = runs.firstOrNull { run ->
                    val createdAt = run.asJsonObject.get("created_at").asString
                    parseGitHubTimestamp(createdAt) >= startTime
                }
                Result.Ok(match?.asJsonObject?.get("id")?.asLong)
            } catch (_: Exception) {
                Result.Ok(null) // не смогли распарсить ответ — считаем, что подходящего run пока нет, попробуем ещё раз
            }
        }
    }

    /** Ждёт завершения самого свежего запуска workflow, запущенного после startTime (millis). Возвращает run_id. */
    data class StepStatus(val current: Int, val total: Int, val name: String)

    /** Реальный счётчик шагов запуска: номер текущего шага, их общее число и название шага. */
    private fun runStepStatus(repo: String, runId: Long): StepStatus? {
        return try {
            val resp = request("GET", "/repos/$repo/actions/runs/$runId/jobs?per_page=100")
            if (resp !is Result.Ok) return null
            val jobs = gson.fromJson(resp.value, JsonObject::class.java).getAsJsonArray("jobs") ?: return null
            var total = 0
            var completed = 0
            var currentName = ""
            var hasCurrent = false
            for (job in jobs) {
                val steps = job.asJsonObject.getAsJsonArray("steps") ?: continue
                for (step in steps) {
                    val obj = step.asJsonObject
                    total++
                    val st = obj.get("status")?.takeIf { !it.isJsonNull }?.asString
                    if (st == "completed") {
                        completed++
                    } else if (st == "in_progress" && !hasCurrent) {
                        hasCurrent = true
                        currentName = obj.get("name")?.takeIf { !it.isJsonNull }?.asString ?: ""
                    }
                }
            }
            if (total == 0) null
            else StepStatus(
                current = minOf(completed + (if (hasCurrent) 1 else 0), total),
                total = total,
                name = currentName
            )
        } catch (_: Exception) {
            null
        }
    }

    fun waitForRunCompletion(
        repo: String,
        startTime: Long,
        smartLogFilter: Boolean = true,
        onProgress: (String, Float) -> Unit
    ): Result<Long> {
        val maxAttempts = 90 // ~7.5 минут при паузе 5с
        val maxSearchAttempts = 15

        // Шаг 1: находим run, который мы только что запустили.
        // startTime уже приходит посчитанным по времени СЕРВЕРА GitHub
        // (см. getServerTimeMillis), поэтому рассинхрон часов телефона
        // здесь больше ни на что не влияет.
        var runId: Long? = null
        var searchAttempt = 0
        var dispatched = false
        while (runId == null && searchAttempt < maxSearchAttempts) {
            searchAttempt++
            onProgress("i18n:net_searching_run", 0f)

            when (val found = findRunCreatedAfter(repo, startTime)) {
                is Result.Err -> return found
                is Result.Ok -> runId = found.value
            }

            // push не запускает workflow, если project.zip не изменился (нового commit нет).
            // Тогда запускаем workflow вручную один раз, а не ждём впустую.
            if (runId == null && !dispatched && searchAttempt == 4) {
                dispatched = true
                when (val d = dispatchWorkflow(repo)) {
                    is Result.Err -> return Result.Err(d.message)
                    is Result.Ok -> {}
                }
            }

            if (runId == null) Thread.sleep(2000)
        }

        val finalRunId = runId ?: return Result.Err(diagnoseNoRunFound(repo, startTime))

        // Шаг 2: ждём, пока статус запуска станет completed
        var attempts = 0
        while (attempts < maxAttempts) {
            attempts++
            when (val resp = request("GET", "/repos/$repo/actions/runs/$finalRunId")) {
                is Result.Ok -> try {
                    val obj = gson.fromJson(resp.value, JsonObject::class.java)
                    val status = obj.get("status")?.takeIf { !it.isJsonNull }?.asString ?: ""
                    val conclusion = obj.get("conclusion")?.takeIf { !it.isJsonNull }?.asString

                    val stepInfo = if (status == "in_progress") runStepStatus(repo, finalRunId) else null
                    val progress = 0f
                    onProgress(
                        when (status) {
                            "queued" -> com.apktrial.app.data.I18n.get("net_status_queued")
                            "in_progress" -> stepInfo?.takeIf { it.name.isNotBlank() }?.let {
                                String.format(com.apktrial.app.data.I18n.get("build_step_counter"), it.current, it.total, it.name)
                            } ?: com.apktrial.app.data.I18n.get("net_status_in_progress")
                            else -> com.apktrial.app.data.I18n.getf("net_status_other", status)
                        },
                        progress
                    )

                    if (status == "completed") {
                        return if (conclusion == "success") {
                            Result.Ok(finalRunId)
                        } else {
                            val log = fetchFailedStepLog(repo, finalRunId, smartLogFilter)
                            val detail = if (log.isNotBlank()) "\n\n$log" else ""
                            Result.Err(String.format(com.apktrial.app.data.I18n.get("net_build_failed"), conclusion ?: "", detail))
                        }
                    }
                } catch (e: Exception) {
                    return Result.Err(com.apktrial.app.data.I18n.getf("net_status_check_error", e.message ?: ""))
                }
                is Result.Err -> return Result.Err(com.apktrial.app.data.I18n.getf("net_status_check_error", resp.message))
            }
            Thread.sleep(5000)
        }
        return Result.Err(com.apktrial.app.data.I18n.get("net_build_timeout"))
    }

    /**
     * Находит упавший job в run'е, скачивает его текстовый лог и возвращает
     * содержательный хвост (последние строки, где обычно и есть текст ошибки),
     * чтобы показать его прямо в приложении без похода на сайт GitHub.
     */
    private fun fetchFailedStepLog(repo: String, runId: Long, smartFilter: Boolean): String {
        val failedJob = try {
            when (val jobsResp = request("GET", "/repos/$repo/actions/runs/$runId/jobs")) {
                is Result.Ok -> {
                    val obj = gson.fromJson(jobsResp.value, JsonObject::class.java)
                    val jobs = obj.getAsJsonArray("jobs")
                    jobs.map { it.asJsonObject }.firstOrNull { job ->
                        job.get("conclusion")?.takeIf { !it.isJsonNull }?.asString == "failure"
                    }
                }
                is Result.Err -> null
            }
        } catch (_: Exception) { null } ?: return ""

        val jobId = try { failedJob.get("id").asLong } catch (_: Exception) { return "" }
        val jobName = try { failedJob.get("name").asString } catch (_: Exception) { "job" }

        val logText = try {
            // Use the redirect-safe downloader: GitHub often redirects this endpoint to a
            // signed temporary URL on another host, which must not receive the API token.
            val bytes = downloadArtifactZipDirect("$apiBase/repos/$repo/actions/jobs/$jobId/logs") ?: byteArrayOf()
            if (bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) {
                val textParts = mutableListOf<String>()
                ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (!entry.isDirectory) {
                            val text = zip.readBytes().toString(Charsets.UTF_8)
                            if (text.isNotBlank()) textParts += "--- ${entry.name} ---\n$text"
                        }
                        zip.closeEntry()
                    }
                }
                textParts.joinToString("\n")
            } else {
                bytes.toString(Charsets.UTF_8)
            }
        } catch (_: Exception) { "" }

        if (logText.isBlank()) return com.apktrial.app.data.I18n.getf("net_log_unavailable", jobName)

        val lines = logText.lines().filter { it.isNotBlank() }
        // Умные логи включены: только причина ошибки (см. BuildLogFilter).
        // Выключены: полный лог целиком, без обрезки.
        val tail = (if (smartFilter) BuildLogFilter.summarize(logText) else logText.trimEnd())
            .ifBlank { lines.takeLast(5).joinToString("\n") }
        return String.format(com.apktrial.app.data.I18n.get("net_log_tail"), jobName, tail)
    }

    /** Скачивает артефакт (APK) готовой сборки по run_id */
    fun downloadArtifactZip(repo: String, runId: Long, onBytes: (Float) -> Unit = {}, onProgress: (String) -> Unit): Result<ByteArray> {
        onProgress(com.apktrial.app.data.I18n.get("net_searching_artifact"))
        val artifactUrl = when (val resp = request("GET", "/repos/$repo/actions/runs/$runId/artifacts")) {
            is Result.Ok -> try {
                val obj = gson.fromJson(resp.value, JsonObject::class.java)
                val artifacts = obj.getAsJsonArray("artifacts")
                if (artifacts.size() == 0) return Result.Err(com.apktrial.app.data.I18n.get("net_no_artifacts_in_build"))
                artifacts[0].asJsonObject.get("archive_download_url").asString
            } catch (e: Exception) {
                return Result.Err(com.apktrial.app.data.I18n.getf("net_artifact_read_error", e.message ?: ""))
            }
            is Result.Err -> return Result.Err(com.apktrial.app.data.I18n.getf("net_artifacts_fetch_failed", resp.message))
        }

        onProgress(com.apktrial.app.data.I18n.get("net_downloading_apk_short"))
        val bytes = downloadArtifactZipDirect(artifactUrl, onBytes)
            ?: return Result.Err(com.apktrial.app.data.I18n.get("net_artifact_download_failed"))
        return Result.Ok(bytes)
    }

    fun getWorkflowRunStatus(repo: String, runId: Long): String {
        return when (val resp = request("GET", "/repos/$repo/actions/runs/$runId")) {
            is Result.Ok -> try {
                gson.fromJson(resp.value, JsonObject::class.java).get("status")?.takeIf { !it.isJsonNull }?.asString ?: "unknown"
            } catch (_: Exception) { "unknown" }
            is Result.Err -> "unknown"
        }
    }

    fun getWorkflowArtifacts(repo: String, runId: Long): List<RemoteApk> {
        return when (val resp = request("GET", "/repos/$repo/actions/runs/$runId/artifacts")) {
            is Result.Ok -> try {
                val obj = gson.fromJson(resp.value, JsonObject::class.java)
                obj.getAsJsonArray("artifacts").map {
                    val art = it.asJsonObject
                    RemoteApk(art.get("name").asString, art.get("archive_download_url").asString)
                }
            } catch (_: Exception) { emptyList() }
            is Result.Err -> emptyList()
        }
    }
}
