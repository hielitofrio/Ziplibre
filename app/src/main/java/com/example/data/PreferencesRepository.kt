package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.archive.ArchiveFormat
import com.example.archive.CompressionStrength
import com.example.archive.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.zipLibrePrefs by preferencesDataStore(name = "ziplibre_settings")

data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val defaultFormat: ArchiveFormat = ArchiveFormat.ZIP,
    val defaultStrength: CompressionStrength = CompressionStrength.NORMAL
)

class PreferencesRepository(private val context: Context) {
    private val themeKey = stringPreferencesKey("theme_mode")
    private val formatKey = stringPreferencesKey("default_format")
    private val strengthKey = stringPreferencesKey("default_strength")

    val preferences: Flow<UserPreferences> = context.zipLibrePrefs.data.map { prefs ->
        val theme = prefs[themeKey]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM
        val format = prefs[formatKey]?.let { runCatching { ArchiveFormat.valueOf(it) }.getOrNull() }
            ?: ArchiveFormat.ZIP
        val strength = prefs[strengthKey]?.let { runCatching { CompressionStrength.valueOf(it) }.getOrNull() }
            ?: CompressionStrength.NORMAL
        UserPreferences(
            themeMode = theme,
            defaultFormat = format,
            defaultStrength = strength
        )
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.zipLibrePrefs.edit { it[themeKey] = mode.name }
    }

    suspend fun setDefaultFormat(format: ArchiveFormat) {
        context.zipLibrePrefs.edit { it[formatKey] = format.name }
    }

    suspend fun setDefaultStrength(strength: CompressionStrength) {
        context.zipLibrePrefs.edit { it[strengthKey] = strength.name }
    }
}
