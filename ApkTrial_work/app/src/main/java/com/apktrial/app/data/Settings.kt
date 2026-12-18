package com.apktrial.app.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

val Context.dataStore by preferencesDataStore(name = "settings")

object Keys {
    val GITHUB_TOKEN = stringPreferencesKey("github_token")
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val GITHUB_USERNAME = stringPreferencesKey("github_username")
    val LANGUAGE = stringPreferencesKey("language")
    val ANIMATIONS_ENABLED = androidx.datastore.preferences.core.booleanPreferencesKey("animations_enabled")
    val SMART_LOG_FILTER = androidx.datastore.preferences.core.booleanPreferencesKey("smart_log_filter")
    val BUILD_MODE = stringPreferencesKey("build_mode")
    val AUTO_SNAPSHOTS = androidx.datastore.preferences.core.booleanPreferencesKey("auto_snapshots")
}

class SettingsRepository(private val context: Context) {
    val token: Flow<String> = context.dataStore.data.map { it[Keys.GITHUB_TOKEN] ?: "" }
    val themeMode: Flow<ThemeMode> = context.dataStore.data.map {
        val raw = it[Keys.THEME_MODE] ?: "SYSTEM"
        try { ThemeMode.valueOf(raw) } catch (_: Exception) { ThemeMode.SYSTEM }
    }
    val username: Flow<String> = context.dataStore.data.map { it[Keys.GITHUB_USERNAME] ?: "" }
    val language: Flow<Language> = context.dataStore.data.map {
        val raw = it[Keys.LANGUAGE] ?: ""
        Language.values().firstOrNull { lang -> lang.name == raw || lang.code == raw } ?: Language.RU
    }
    val animationsEnabled: Flow<Boolean> = context.dataStore.data.map { it[Keys.ANIMATIONS_ENABLED] ?: true }
    val smartLogFilterEnabled: Flow<Boolean> = context.dataStore.data.map { it[Keys.SMART_LOG_FILTER] ?: true }
    val autoSnapshotsEnabled: Flow<Boolean> = context.dataStore.data.map { it[Keys.AUTO_SNAPSHOTS] ?: true }

    val buildMode: Flow<BuildMode> = context.dataStore.data.map {
        val raw = it[Keys.BUILD_MODE] ?: BuildMode.GITHUB.name
        try { BuildMode.valueOf(raw) } catch (_: Exception) { BuildMode.GITHUB }
    }
    val isFirstRun: Flow<Boolean> = context.dataStore.data.map { prefs ->
        val langRaw = prefs[Keys.LANGUAGE]
        langRaw == null || langRaw.isEmpty()
    }

    suspend fun saveToken(v: String) = context.dataStore.edit { it[Keys.GITHUB_TOKEN] = v }
    suspend fun saveLanguage(v: Language) = context.dataStore.edit { it[Keys.LANGUAGE] = v.name }
    suspend fun saveAnimationsEnabled(v: Boolean) = context.dataStore.edit { it[Keys.ANIMATIONS_ENABLED] = v }
    suspend fun saveSmartLogFilterEnabled(v: Boolean) = context.dataStore.edit { it[Keys.SMART_LOG_FILTER] = v }
    suspend fun saveAutoSnapshotsEnabled(v: Boolean) = context.dataStore.edit { it[Keys.AUTO_SNAPSHOTS] = v }
    suspend fun saveBuildMode(v: BuildMode) = context.dataStore.edit { it[Keys.BUILD_MODE] = v.name }
    suspend fun saveTheme(v: ThemeMode) = context.dataStore.edit { it[Keys.THEME_MODE] = v.name }
    suspend fun saveUsername(v: String) = context.dataStore.edit { it[Keys.GITHUB_USERNAME] = v }
    suspend fun getUsername(): String = context.dataStore.data.first()[Keys.GITHUB_USERNAME] ?: ""
    suspend fun getToken(): String = context.dataStore.data.first()[Keys.GITHUB_TOKEN] ?: ""
}
