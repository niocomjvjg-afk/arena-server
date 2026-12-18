package com.apktrial.app.ai

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object AiTts {
    private const val PREFS = "apktrial_tts"
    private var tts: TextToSpeech? = null

    fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean("enabled", false)
    fun isAuto(context: Context): Boolean = prefs(context).getBoolean("auto", false)
    fun engine(context: Context): String = prefs(context).getString("engine", "system") ?: "system"
    fun rate(context: Context): Float = prefs(context).getString("rate", "1.0")?.toFloatOrNull() ?: 1.0f
    fun pitch(context: Context): Float = prefs(context).getString("pitch", "1.0")?.toFloatOrNull() ?: 1.0f
    fun voice(context: Context): String = prefs(context).getString("voice", "") ?: ""
    fun endpoint(context: Context): String = prefs(context).getString("endpoint", "") ?: ""
    fun apiKey(context: Context): String = prefs(context).getString("api_key", "") ?: ""
    fun model(context: Context): String = prefs(context).getString("model", "tts-1") ?: "tts-1"
    fun remoteVoice(context: Context): String = prefs(context).getString("remote_voice", "alloy") ?: "alloy"

    fun init(context: Context) {
        if (tts == null) {
            tts = TextToSpeech(context.applicationContext) { }
        }
    }

    fun stop() {
        tts?.stop()
    }

    fun speakSystem(context: Context, text: String) {
        init(context)
        val t = tts ?: return
        t.setSpeechRate(rate(context))
        t.setPitch(pitch(context))
        val vName = voice(context)
        if (vName.isNotBlank()) {
            val v = t.voices?.firstOrNull { it.name == vName }
            if (v != null) t.voice = v
        }
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "apktrial-tts")
    }

    fun availableVoices(context: Context): List<String> {
        init(context)
        return tts?.voices?.map { it.name }?.sorted() ?: emptyList()
    }

    suspend fun speakRemote(context: Context, text: String): Boolean {
        val ep = endpoint(context).trim().trimEnd('/')
        if (ep.isBlank()) return false
        return try {
            val url = "$ep/audio/speech"
            val body = org.json.JSONObject().put("model", model(context)).put("input", text).put("voice", remoteVoice(context)).toString()
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 60000
                setRequestProperty("Content-Type", "application/json")
                val key = apiKey(context)
                if (key.isNotBlank()) setRequestProperty("Authorization", "Bearer $key")
                doOutput = true
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) { conn.disconnect(); return false }
            val file = File(context.cacheDir, "tts_output.mp3")
            conn.inputStream.use { input -> file.outputStream().use { out -> input.copyTo(out) } }
            conn.disconnect()
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                prepare()
                start()
            }
            mp.setOnCompletionListener { it.release() }
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun speak(context: Context, text: String) {
        if (!isEnabled(context)) return
        val clean = text.replace(Regex("\\[\\[[^]]*\\]\\]"), "").trim().take(3900)
        if (clean.isBlank()) return
        if (engine(context) == "remote" && endpoint(context).isNotBlank()) {
            if (!speakRemote(context, clean)) speakSystem(context, clean)
        } else {
            speakSystem(context, clean)
        }
    }
}
