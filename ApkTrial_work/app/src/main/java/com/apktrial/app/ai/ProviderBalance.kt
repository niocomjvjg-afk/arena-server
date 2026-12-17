package com.apktrial.app.ai

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Остаток у провайдера, если он отдаёт баланс обычным ключом.
 * Сейчас подключён только DeepSeek: GET https://api.deepseek.com/user/balance, поле is_available.
 * OpenRouter отдаёт баланс только по management-ключу, поэтому пока не подключён.
 */
object ProviderBalance {
    /**
     * true — у провайдера есть баланс; false — баланса нет; null — провайдер не даёт баланс
     * или запрос не удался. При ошибке сети запрос не блокируем: решает сам провайдер.
     */
    fun canSpend(baseUrl: String, apiKey: String): Boolean? {
        if (!baseUrl.contains("api.deepseek.com")) return null
        return try {
            val conn = (URL("https://api.deepseek.com/user/balance").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Authorization", "Bearer $apiKey")
                connectTimeout = 15000
                readTimeout = 15000
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(body).optBoolean("is_available", true)
        } catch (_: Exception) {
            null
        }
    }
}
