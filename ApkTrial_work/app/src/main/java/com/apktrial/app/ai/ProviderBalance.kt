package com.apktrial.app.ai

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL


object ProviderBalance {

    private fun getJson(url: String, apiKey: String): JSONObject? {
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Authorization", "Bearer $apiKey")
                connectTimeout = 8000
                readTimeout = 8000
            }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(body)
        } catch (_: Exception) {
            null
        }
    }

    fun canSpend(baseUrl: String, apiKey: String): Boolean? {
        if (!baseUrl.contains("api.deepseek.com")) return null
        return getJson("https://api.deepseek.com/user/balance", apiKey)?.optBoolean("is_available", true)
    }

    /**
     * Real provider balance converted to ApkTrial tokens, or null when the provider
     * does not expose a balance API (the UI then shows "?").
     */
    fun tokens(baseUrl: String, apiKey: String): Double? {
        if (apiKey.isBlank()) return null
        if (baseUrl.contains("api.deepseek.com")) {
            val json = getJson("https://api.deepseek.com/user/balance", apiKey) ?: return null
            val infos = json.optJSONArray("balance_infos") ?: return null
            var usd = 0.0
            var found = false
            for (i in 0 until infos.length()) {
                val item = infos.optJSONObject(i) ?: continue
                var amount = item.optString("total_balance").toDoubleOrNull() ?: continue
                val currency = item.optString("currency").uppercase()
                if (currency == "CNY") amount *= 0.14 else if (currency != "USD" && currency.isNotBlank()) continue
                usd += amount
                found = true
            }
            if (!found) return null
            return usd / ApkPricing.APK_TOKEN_USD
        }
        if (baseUrl.contains("moonshot.ai") || baseUrl.contains("moonshot.cn")) {
            val json = getJson("https://api.moonshot.ai/v1/users/me/balance", apiKey) ?: return null
            val data = json.optJSONObject("data") ?: return null
            val balance = data.optDouble("available_balance", Double.NaN)
            if (balance.isNaN()) return null
            return balance / ApkPricing.APK_TOKEN_USD
        }
        if (baseUrl.contains("openrouter.ai")) {
            val json = getJson("https://openrouter.ai/api/v1/credits", apiKey) ?: return null
            val data = json.optJSONObject("data") ?: return null
            val total = data.optDouble("total_credits", Double.NaN)
            val used = data.optDouble("total_usage", Double.NaN)
            if (total.isNaN() || used.isNaN()) return null
            return ((total - used).coerceAtLeast(0.0)) / ApkPricing.APK_TOKEN_USD
        }
        return null
    }
}
