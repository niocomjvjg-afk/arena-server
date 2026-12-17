package com.apktrial.app.data

import org.json.JSONObject
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID


object ApkServerClient {

    const val BASE_URL = ""

    data class UsageResult(val costApk: BigDecimal, val balanceApk: BigDecimal)

    val enabled: Boolean get() = BASE_URL.startsWith("https://")


    fun balance(token: String): BigDecimal? {
        val json = request("GET", "/v1/balance", token, null) ?: return null
        return try { BigDecimal(json.getString("balance_apk")) } catch (e: Exception) { null }
    }


    fun usage(token: String, model: String, prompt: Long, completion: Long, cacheHit: Long): UsageResult? {
        val body = JSONObject()
            .put("request_id", UUID.randomUUID().toString())
            .put("model", model)
            .put("prompt_tokens", prompt)
            .put("completion_tokens", completion)
            .put("cache_hit_tokens", cacheHit)
        val json = request("POST", "/v1/usage", token, body) ?: return null
        return try {
            UsageResult(BigDecimal(json.getString("cost_apk")), BigDecimal(json.getString("balance_apk")))
        } catch (e: Exception) {
            null
        }
    }

    private fun request(method: String, path: String, token: String, body: JSONObject?): JSONObject? {
        if (!enabled || token.isBlank()) return null
        val conn = (URL(BASE_URL + path).openConnection() as HttpURLConnection)
        return try {
            conn.requestMethod = method
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/json")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            if (conn.responseCode !in 200..299) {
                null
            } else {
                JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            }
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }
}
