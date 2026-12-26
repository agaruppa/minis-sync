package io.github.agaruppa.minissync

import android.app.Application
import io.github.agaruppa.minissync.data.SyncSettingsStore
import io.github.agaruppa.minissync.data.SyncTaskStore
import io.github.agaruppa.minissync.mcp.SyncMcpService
import io.github.agaruppa.minissync.rclone.RcloneConfigManager
import io.github.agaruppa.minissync.rclone.RcloneEngine
import io.github.agaruppa.minissync.theme.ThemeRepository
import io.github.agaruppa.minissync.worker.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class App : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var settings: SyncSettingsStore
        private set
    lateinit var themeRepository: ThemeRepository
        private set
    lateinit var configManager: RcloneConfigManager
        private set
    lateinit var taskStore: SyncTaskStore
        private set
    lateinit var rcloneEngine: RcloneEngine
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SyncSettingsStore(this)
        themeRepository = ThemeRepository(this, settings, appScope).apply { start() }
        configManager = RcloneConfigManager(this)
        taskStore = SyncTaskStore(this)
        rcloneEngine = RcloneEngine(this, configManager, taskStore)

        appScope.launch {
            val cfg = settings.config.first()
            settings.ensureMcpToken()
            if (cfg.mcpEnabled) {
                runCatching { SyncMcpService.start(this@App) }
            }
            if (cfg.autoSyncIntervalMin > 0) {
                runCatching { SyncScheduler.schedule(this@App, cfg.autoSyncIntervalMin) }
            }
        }
    }
}
