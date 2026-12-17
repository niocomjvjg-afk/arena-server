package com.apktrial.app.data

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.apktrial.app.BuildForegroundService
import com.apktrial.app.updateBuildNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch


object BuildSession {
    private val supervisor = SupervisorJob()


    val scope: CoroutineScope = CoroutineScope(supervisor + Dispatchers.IO)

    val state = MutableStateFlow(BuildState())
    val elapsedSeconds = MutableStateFlow(0L)

    private val lock = Any()
    private var appContext: Context? = null
    private var active = false
    private var startMillis = 0L
    private var timerJob: Job? = null


    fun attach(context: Context) {
        synchronized(lock) {
            if (appContext != null) return
            appContext = context.applicationContext
        }
        scope.launch { state.collect { onStateChanged(it) } }
    }


    fun begin(context: Context) {
        attach(context)
        active = true
        val app = context.applicationContext
        ContextCompat.startForegroundService(
            app,
            Intent(app, BuildForegroundService::class.java).setAction(BuildForegroundService.ACTION_START)
        )
    }


    val isRunning: Boolean
        get() = state.value.status == BuildStatus.UPLOADING ||
            state.value.status == BuildStatus.BUILDING ||
            state.value.status == BuildStatus.DOWNLOADING

    fun startTimer() {
        startMillis = System.currentTimeMillis()
        elapsedSeconds.value = 0L
        timerJob?.cancel()
        timerJob = scope.launch {
            while (true) {
                elapsedSeconds.value = (System.currentTimeMillis() - startMillis) / 1000
                delay(1000L)
            }
        }
    }

    fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    private fun onStateChanged(s: BuildState) {
        val ctx = appContext ?: return
        if (!active) return
        try {
            if (s.status == BuildStatus.SUCCESS || s.status == BuildStatus.FAILED) {
                active = false
                ctx.startService(Intent(ctx, BuildForegroundService::class.java).setAction(BuildForegroundService.ACTION_STOP))
            } else {
                ctx.startService(
                    Intent(ctx, BuildForegroundService::class.java).updateBuildNotification(
                        I18n.get("build_notification_title"),
                        localize(s.message.ifBlank { I18n.get("build_compiling") }),
                        if (s.progress >= 0) s.progress else -1
                    )
                )
            }
        } catch (_: Exception) {

        }
    }


    fun localize(message: String): String {
        if (!message.startsWith("i18n:")) return message
        val raw = message.removePrefix("i18n:")
        val parts = raw.split('|', limit = 2)
        return if (parts.size == 2) I18n.getf(parts[0], parts[1]) else I18n.get(parts[0])
    }
}
