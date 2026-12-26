package io.github.agaruppa.minissync.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.agaruppa.minissync.App
import io.github.agaruppa.minissync.data.RemoteEntry
import io.github.agaruppa.minissync.data.SyncConfig
import io.github.agaruppa.minissync.data.SyncLogEntry
import io.github.agaruppa.minissync.data.SyncTask
import io.github.agaruppa.minissync.mcp.SyncMcpServer
import io.github.agaruppa.minissync.mcp.SyncMcpService
import io.github.agaruppa.minissync.theme.MinisPalette
import io.github.agaruppa.minissync.update.FolderApkUpdater
import io.github.agaruppa.minissync.update.FolderUpdateCandidate
import io.github.agaruppa.minissync.worker.SyncScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SyncTab(val label: String) {
    TASKS("Задачи"),
    REMOTES("Облака"),
    LOGS("Журнал"),
}

data class SyncUiState(
    val selectedTab: SyncTab = SyncTab.TASKS,
    val rcloneVersion: String = "",
    val rcloneAvailable: Boolean = false,
    val runningTaskIds: Set<String> = emptySet(),
    val oauthInProgress: Boolean = false,
    val pendingUpdate: FolderUpdateCandidate? = null,
    val statusBanner: String? = null,
)

class SyncViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as App
    private val settings = app.settings
    private val configManager = app.configManager
    private val taskStore = app.taskStore
    private val engine = app.rcloneEngine

    val config: StateFlow<SyncConfig> = settings.config.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SyncConfig(updatesDir = settings.defaultUpdatesDir),
    )

    val remotes: StateFlow<List<RemoteEntry>> = configManager.remotes
    val tasks: StateFlow<List<SyncTask>> = taskStore.tasks
    val logs: StateFlow<List<SyncLogEntry>> = taskStore.logs
    val launcherPalette: StateFlow<MinisPalette?> = app.themeRepository.launcherPalette

    val mcpRunningPort: StateFlow<Int?> = SyncMcpService.runningPort
    val mcpRunningBindHost: StateFlow<String?> = SyncMcpService.runningBindHost
    val mcpLastError: StateFlow<String?> = SyncMcpService.lastError
    val mcpSuggestedPort: StateFlow<Int?> = SyncMcpService.suggestedPort

    private val _ui = MutableStateFlow(SyncUiState())
    val ui: StateFlow<SyncUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            val avail = engine.isBinaryAvailable()
            val ver = engine.version()
            _ui.update { it.copy(rcloneAvailable = avail, rcloneVersion = ver) }
        }
    }

    fun selectTab(tab: SyncTab) {
        _ui.update { it.copy(selectedTab = tab) }
    }

    fun clearBanner() {
        _ui.update { it.copy(statusBanner = null) }
    }

    // ---------- REMOTES & GOOGLE DRIVE OAUTH ----------

    fun startGoogleDriveSignIn(
        remoteName: String,
        folderUrlOrId: String,
        sharedWithMe: Boolean,
        clientId: String = "",
        clientSecret: String = "",
        onOpenBrowser: (String) -> Unit,
    ) {
        viewModelScope.launch {
            _ui.update { it.copy(oauthInProgress = true, statusBanner = "Открываю вход в Google Drive…") }
            val authRes = engine.authorizeGoogleDrive(
                clientId = clientId,
                clientSecret = clientSecret,
            ) { url ->
                viewModelScope.launch(Dispatchers.Main) { onOpenBrowser(url) }
            }
            authRes.onSuccess { tokenJson ->
                runCatching {
                    configManager.upsertGoogleDriveRemote(
                        name = remoteName,
                        tokenJson = tokenJson,
                        folderUrlOrId = folderUrlOrId,
                        sharedWithMe = sharedWithMe,
                        clientId = clientId,
                        clientSecret = clientSecret,
                    )
                }.onSuccess { entry ->
                    _ui.update {
                        it.copy(
                            oauthInProgress = false,
                            statusBanner = "Google Drive подключён: ${entry.name}",
                        )
                    }
                }.onFailure { e ->
                    _ui.update { it.copy(oauthInProgress = false, statusBanner = "Ошибка сохранения: ${e.message}") }
                }
            }.onFailure { e ->
                _ui.update { it.copy(oauthInProgress = false, statusBanner = "Ошибка входа: ${e.message}") }
            }
        }
    }

    fun importGoogleServiceAccountUri(
        remoteName: String,
        folderUrlOrId: String,
        uri: Uri,
    ) {
        viewModelScope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: error("Не удалось прочитать JSON-файл")
                }
                configManager.upsertGoogleDriveServiceAccount(
                    name = remoteName,
                    serviceAccountJson = text,
                    folderUrlOrId = folderUrlOrId,
                )
            }.onSuccess { entry ->
                _ui.update { it.copy(statusBanner = "Google Drive подключён по Service Account: ${entry.name}") }
            }.onFailure { e ->
                _ui.update { it.copy(statusBanner = "Ошибка Service Account: ${e.message}") }
            }
        }
    }

    fun cancelGoogleDriveSignIn() {
        engine.cancelActiveAuth()
        _ui.update { it.copy(oauthInProgress = false, statusBanner = "Вход отменён") }
    }

    fun importRcloneConfigUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val text = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: error("Не удалось прочитать файл")
                }
                configManager.importRawConfig(text, replaceAll = false)
            }.onSuccess { count ->
                _ui.update { it.copy(statusBanner = "Импортировано подключений: $count") }
            }.onFailure { e ->
                _ui.update { it.copy(statusBanner = "Ошибка импорта rclone.conf: ${e.message}") }
            }
        }
    }

    fun deleteRemote(name: String) {
        viewModelScope.launch {
            configManager.deleteRemote(name)
            _ui.update { it.copy(statusBanner = "Подключение удалено: $name") }
        }
    }

    // ---------- TASKS ----------

    fun saveTask(task: SyncTask) {
        viewModelScope.launch {
            runCatching { taskStore.upsertTask(task) }
                .onSuccess { saved -> _ui.update { it.copy(statusBanner = "Задача сохранена: ${saved.name}") } }
                .onFailure { e -> _ui.update { it.copy(statusBanner = "Ошибка: ${e.message}") } }
        }
    }

    fun deleteTask(id: String) {
        viewModelScope.launch {
            taskStore.deleteTask(id)
            _ui.update { it.copy(statusBanner = "Задача удалена") }
        }
    }

    fun runTask(taskId: String, forceResync: Boolean = false) {
        viewModelScope.launch {
            _ui.update { it.copy(runningTaskIds = it.runningTaskIds + taskId) }
            try {
                engine.runTask(taskId, forceResync)
                    .onSuccess { log ->
                        _ui.update { it.copy(statusBanner = "Готово (${log.taskName}): ${log.summary}") }
                    }
                    .onFailure { e ->
                        _ui.update { it.copy(statusBanner = "Ошибка синка: ${e.message}") }
                    }
            } finally {
                _ui.update { it.copy(runningTaskIds = it.runningTaskIds - taskId) }
            }
        }
    }

    fun runAllTasks() {
        viewModelScope.launch {
            val enabled = taskStore.listTasks().filter { it.enabled }
            if (enabled.isEmpty()) {
                _ui.update { it.copy(statusBanner = "Нет активных задач синхронизации") }
                return@launch
            }
            val ids = enabled.map { it.id }.toSet()
            _ui.update { it.copy(runningTaskIds = it.runningTaskIds + ids) }
            try {
                val results = engine.runAllEnabled()
                val ok = results.count { it.second.isSuccess }
                val fail = results.size - ok
                val msg = if (fail == 0) {
                    "Синхронизировано задач: $ok"
                } else {
                    "Успешно: $ok, с ошибками: $fail"
                }
                _ui.update { it.copy(statusBanner = msg) }
            } finally {
                _ui.update { it.copy(runningTaskIds = it.runningTaskIds - ids) }
            }
        }
    }

    // ---------- SETTINGS & MCP ----------

    fun setThemeMode(mode: String) {
        viewModelScope.launch { settings.setThemeMode(mode) }
    }

    fun setFontScale(scale: Float) {
        viewModelScope.launch { settings.setFontScale(scale) }
    }

    fun setUpdatesDir(path: String) {
        viewModelScope.launch { settings.setUpdatesDir(path) }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setBiometricLockEnabled(enabled) }
    }

    fun setAutoSyncIntervalMin(minutes: Int) {
        viewModelScope.launch {
            settings.setAutoSyncIntervalMin(minutes)
            if (minutes > 0) {
                SyncScheduler.schedule(app, minutes)
            } else {
                SyncScheduler.cancel(app)
            }
        }
    }

    fun setMcpEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settings.setMcpEnabled(enabled)
            if (enabled) {
                settings.ensureMcpToken()
                SyncMcpService.start(app)
            } else {
                SyncMcpService.stop(app)
            }
        }
    }

    fun setMcpPort(port: Int) {
        viewModelScope.launch {
            settings.setMcpPort(port)
            if (settings.config.first().mcpEnabled) {
                SyncMcpService.start(app)
            }
        }
    }

    fun pickFreeMcpPort() {
        viewModelScope.launch {
            val cfg = settings.config.first()
            val free = withContext(Dispatchers.IO) {
                SyncMcpServer.findFreePort(cfg.mcpPort + 1, cfg.bindHost)
            }
            settings.setMcpPort(free)
            if (cfg.mcpEnabled) {
                SyncMcpService.start(app)
            }
            _ui.update { it.copy(statusBanner = "Выбран свободный порт: $free") }
        }
    }

    fun setMcpBindMode(mode: String) {
        viewModelScope.launch {
            settings.setMcpBindMode(mode)
            if (settings.config.first().mcpEnabled) {
                SyncMcpService.start(app)
            }
        }
    }

    fun setMcpAllowWrite(allow: Boolean) {
        viewModelScope.launch { settings.setMcpAllowWrite(allow) }
    }

    fun regenerateMcpToken() {
        viewModelScope.launch {
            settings.regenerateMcpToken()
            if (settings.config.first().mcpEnabled) {
                SyncMcpService.start(app)
            }
            _ui.update { it.copy(statusBanner = "Токен MCP обновлён") }
        }
    }

    fun checkFolderUpdate(updatesDir: String, silent: Boolean = true) {
        viewModelScope.launch {
            val cand = FolderApkUpdater.findUpdate(app, updatesDir)
            _ui.update {
                it.copy(
                    pendingUpdate = cand,
                    statusBanner = if (!silent && cand == null) "Обновлений в папке не найдено" else it.statusBanner,
                )
            }
        }
    }
}
