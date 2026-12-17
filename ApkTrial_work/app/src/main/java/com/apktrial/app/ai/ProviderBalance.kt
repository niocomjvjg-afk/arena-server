package com.apktrial.app.ai

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL


object ProviderBalance {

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
