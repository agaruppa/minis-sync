package io.github.agaruppa.minissync.data

import android.content.Context
import android.os.Environment
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.agaruppa.minissync.theme.MinisPalette
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.security.SecureRandom

private val Context.syncDataStore by preferencesDataStore(name = "minis_sync_settings")

data class SyncConfig(
    val updatesDir: String,
    val themeMode: String = "launcher",
    val cachedLauncherPalette: String = "",
    val fontScale: Float = 1.0f,
    val mcpEnabled: Boolean = true,
    val mcpPort: Int = DEFAULT_MCP_PORT,
    val mcpBindMode: String = BIND_ALL,
    val mcpAllowWrite: Boolean = true,
    val mcpToken: String = "",
    val biometricLockEnabled: Boolean = false,
    val autoSyncIntervalMin: Int = 30, // 0 = off, else minutes (15, 30, 60, 180)
) {
    val bindHost: String
        get() = if (mcpBindMode == BIND_LOCALHOST) "127.0.0.1" else "0.0.0.0"

    companion object {
        const val DEFAULT_MCP_PORT = 8798
        const val BIND_ALL = "all"
        const val BIND_LOCALHOST = "localhost"
    }
}

class SyncSettingsStore(private val context: Context) {

    private object Keys {
        val UPDATES_DIR = stringPreferencesKey("updates_dir")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LAUNCHER_PALETTE = stringPreferencesKey("launcher_palette")
        val FONT_SCALE = floatPreferencesKey("font_scale")
        val MCP_ENABLED = booleanPreferencesKey("mcp_enabled")
        val MCP_PORT = intPreferencesKey("mcp_port")
        val MCP_BIND_MODE = stringPreferencesKey("mcp_bind_mode")
        val MCP_ALLOW_WRITE = booleanPreferencesKey("mcp_allow_write")
        val MCP_TOKEN = stringPreferencesKey("mcp_token")
        val BIOMETRIC_LOCK_ENABLED = booleanPreferencesKey("biometric_lock_enabled")
        val AUTO_SYNC_INTERVAL_MIN = intPreferencesKey("auto_sync_interval_min")
    }

    val defaultUpdatesDir: String by lazy {
        File(Environment.getExternalStorageDirectory(), "Minis/updates").absolutePath
    }

    val config: Flow<SyncConfig> = context.syncDataStore.data.map { p -> toConfig(p) }

    private fun toConfig(p: Preferences): SyncConfig = SyncConfig(
        updatesDir = p[Keys.UPDATES_DIR]?.takeIf { it.isNotBlank() } ?: defaultUpdatesDir,
        themeMode = p[Keys.THEME_MODE] ?: "launcher",
        cachedLauncherPalette = p[Keys.LAUNCHER_PALETTE] ?: "",
        fontScale = (p[Keys.FONT_SCALE] ?: 1.0f).coerceIn(0.8f, 1.5f),
        mcpEnabled = p[Keys.MCP_ENABLED] ?: true,
        mcpPort = (p[Keys.MCP_PORT] ?: SyncConfig.DEFAULT_MCP_PORT).coerceIn(1024, 65535),
        mcpBindMode = p[Keys.MCP_BIND_MODE]?.takeIf {
            it == SyncConfig.BIND_ALL || it == SyncConfig.BIND_LOCALHOST
        } ?: SyncConfig.BIND_ALL,
        mcpAllowWrite = p[Keys.MCP_ALLOW_WRITE] ?: true,
        mcpToken = p[Keys.MCP_TOKEN] ?: "",
        biometricLockEnabled = p[Keys.BIOMETRIC_LOCK_ENABLED] ?: false,
        autoSyncIntervalMin = (p[Keys.AUTO_SYNC_INTERVAL_MIN] ?: 30).coerceIn(0, 1440),
    )

    suspend fun setUpdatesDir(path: String) {
        context.syncDataStore.edit { it[Keys.UPDATES_DIR] = path.trim() }
    }

    suspend fun setThemeMode(mode: String) {
        context.syncDataStore.edit { it[Keys.THEME_MODE] = mode }
    }

    suspend fun saveLauncherPalette(palette: MinisPalette) {
        context.syncDataStore.edit { it[Keys.LAUNCHER_PALETTE] = palette.encode() }
    }

    suspend fun setFontScale(scale: Float) {
        context.syncDataStore.edit { it[Keys.FONT_SCALE] = scale.coerceIn(0.8f, 1.5f) }
    }

    suspend fun setMcpEnabled(enabled: Boolean) {
        context.syncDataStore.edit { it[Keys.MCP_ENABLED] = enabled }
    }

    suspend fun setMcpPort(port: Int) {
        context.syncDataStore.edit { it[Keys.MCP_PORT] = port.coerceIn(1024, 65535) }
    }

    suspend fun setMcpBindMode(mode: String) {
        val valid = if (mode == SyncConfig.BIND_LOCALHOST) SyncConfig.BIND_LOCALHOST else SyncConfig.BIND_ALL
        context.syncDataStore.edit { it[Keys.MCP_BIND_MODE] = valid }
    }

    suspend fun setMcpAllowWrite(allow: Boolean) {
        context.syncDataStore.edit { it[Keys.MCP_ALLOW_WRITE] = allow }
    }

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        context.syncDataStore.edit { it[Keys.BIOMETRIC_LOCK_ENABLED] = enabled }
    }

    suspend fun setAutoSyncIntervalMin(minutes: Int) {
        context.syncDataStore.edit { it[Keys.AUTO_SYNC_INTERVAL_MIN] = minutes.coerceIn(0, 1440) }
    }

    suspend fun ensureMcpToken(): String {
        var result = ""
        context.syncDataStore.edit { prefs ->
            val existing = prefs[Keys.MCP_TOKEN].orEmpty()
            result = if (existing.length >= 16) existing else generateToken()
            prefs[Keys.MCP_TOKEN] = result
        }
        return result
    }

    suspend fun regenerateMcpToken(): String {
        val fresh = generateToken()
        context.syncDataStore.edit { it[Keys.MCP_TOKEN] = fresh }
        return fresh
    }

    private fun generateToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
