package io.github.agaruppa.minissync.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.agaruppa.minissync.BuildConfig
import io.github.agaruppa.minissync.data.SyncConfig
import io.github.agaruppa.minissync.mcp.SyncMcpServer
import io.github.agaruppa.minissync.ui.settings.MinisBottomSheet
import io.github.agaruppa.minissync.ui.settings.PickerOptionRow
import io.github.agaruppa.minissync.ui.settings.SectionHeader
import io.github.agaruppa.minissync.ui.settings.SettingsAction
import io.github.agaruppa.minissync.ui.settings.SettingsCategoryRow
import io.github.agaruppa.minissync.ui.settings.SettingsFooter
import io.github.agaruppa.minissync.ui.settings.SettingsSliderRow
import io.github.agaruppa.minissync.ui.settings.SettingsToggle
import io.github.agaruppa.minissync.ui.settings.SettingsTopBar
import io.github.agaruppa.minissync.update.FolderUpdateCandidate

private enum class SyncSettingsCategory(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
) {
    APPEARANCE("Оформление", "Тема Minis Launcher, масштаб шрифта", Icons.Filled.Palette),
    SYNC("Синхронизация", "Расписание, rclone, импорт конфигурации", Icons.Filled.CloudSync),
    MCP("MCP-сервер (Minis AI)", "Доступ для ИИ, порт, сеть и токен", Icons.Filled.Hub),
    SECURITY("Безопасность", "Вход по отпечатку, доступ к файлам", Icons.Filled.Fingerprint),
    UPDATES("Обновления", "Самообновление из папки, версия", Icons.Filled.SystemUpdate),
}

private val THEME_MODES = listOf(
    "launcher" to "Как в Minis Launcher",
    "system" to "Системная",
    "light" to "Светлая",
    "dark" to "Тёмная",
)

private val SYNC_INTERVALS = listOf(
    0 to "Выключено (только вручную / MCP)",
    15 to "Каждые 15 минут",
    30 to "Каждые 30 минут",
    60 to "Каждый час",
    180 to "Каждые 3 часа",
)

@Composable
fun SettingsScreen(
    config: SyncConfig,
    ui: SyncUiState,
    mcpRunningPort: Int?,
    mcpRunningBindHost: String?,
    mcpLastError: String?,
    mcpSuggestedPort: Int?,
    hasStorageAccess: Boolean,
    canUseBiometrics: Boolean,
    onBack: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onThemeModeChange: (String) -> Unit,
    onFontScaleChange: (Float) -> Unit,
    onAutoSyncIntervalChange: (Int) -> Unit,
    onImportRcloneConfig: () -> Unit,
    onBiometricLockChange: (Boolean) -> Unit,
    onMcpEnabledChange: (Boolean) -> Unit,
    onMcpPortChange: (Int) -> Unit,
    onPickFreeMcpPort: () -> Unit,
    onMcpBindModeChange: (String) -> Unit,
    onMcpAllowWriteChange: (Boolean) -> Unit,
    onRegenerateMcpToken: () -> Unit,
    onUpdatesDirChange: (String) -> Unit,
    onCheckUpdate: () -> Unit,
    onInstallUpdate: (FolderUpdateCandidate) -> Unit,
    onCopyText: (String, String) -> Unit,
) {
    var selectedCategory by rememberSaveable { mutableStateOf<SyncSettingsCategory?>(null) }
    BackHandler(enabled = selectedCategory != null) { selectedCategory = null }

    var showThemeSheet by remember { mutableStateOf(false) }
    var showIntervalSheet by remember { mutableStateOf(false) }
    var showBindModeSheet by remember { mutableStateOf(false) }
    var showMcpPortSheet by remember { mutableStateOf(false) }
    var showUpdatesDirSheet by remember { mutableStateOf(false) }

    val reachableUrls = remember(mcpRunningPort, mcpRunningBindHost, config.mcpPort, config.bindHost) {
        SyncMcpServer.detectReachableUrls(
            port = mcpRunningPort ?: config.mcpPort,
            bindHost = mcpRunningBindHost ?: config.bindHost,
        )
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            SettingsTopBar(
                title = selectedCategory?.title ?: "Настройки",
                onBack = { if (selectedCategory != null) selectedCategory = null else onBack() },
                modifier = Modifier.padding(start = 12.dp, end = 20.dp, top = 8.dp, bottom = 4.dp),
            )

            AnimatedContent(
                targetState = selectedCategory,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                transitionSpec = {
                    val entering = initialState == null && targetState != null
                    val offsetSpec = tween<IntOffset>(200)
                    val fadeSpec = tween<Float>(200)
                    if (entering) {
                        (slideInHorizontally(offsetSpec) { it / 4 } + fadeIn(fadeSpec)) togetherWith
                            (slideOutHorizontally(offsetSpec) { -it / 4 } + fadeOut(fadeSpec))
                    } else {
                        (slideInHorizontally(offsetSpec) { -it / 4 } + fadeIn(fadeSpec)) togetherWith
                            (slideOutHorizontally(offsetSpec) { it / 4 } + fadeOut(fadeSpec))
                    }
                },
                label = "sync_settings_category",
            ) { category ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    when (category) {
                        null -> {
                            SyncSettingsCategory.entries.forEach { cat ->
                                val attention = when (cat) {
                                    SyncSettingsCategory.MCP -> mcpLastError != null
                                    SyncSettingsCategory.SECURITY -> !hasStorageAccess
                                    SyncSettingsCategory.UPDATES -> ui.pendingUpdate != null
                                    else -> false
                                }
                                SettingsCategoryRow(
                                    icon = cat.icon,
                                    title = cat.title,
                                    subtitle = cat.subtitle,
                                    showAttentionDot = attention,
                                    onClick = { selectedCategory = cat },
                                )
                            }
                            SettingsFooter(
                                appName = "Minis Sync",
                                versionLabel = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                repoUrl = "https://github.com/agaruppa/minis-sync",
                            )
                        }

                        SyncSettingsCategory.APPEARANCE -> {
                            SectionHeader("Внешний вид")
                            SettingsAction(
                                title = "Тема оформления",
                                subtitle = THEME_MODES.firstOrNull { it.first == config.themeMode }?.second ?: "Системная",
                                onClick = { showThemeSheet = true },
                            )
                            Spacer(Modifier.height(12.dp))
                            SectionHeader("Типографика")
                            SettingsSliderRow(
                                title = "Масштаб шрифта",
                                valueLabel = "${(config.fontScale * 100).toInt()}%",
                                value = config.fontScale,
                                onValueChange = onFontScaleChange,
                                valueRange = 0.85f..1.35f,
                            )
                        }

                        SyncSettingsCategory.SYNC -> {
                            SectionHeader("Расписание")
                            SettingsAction(
                                title = "Автосинхронизация",
                                subtitle = SYNC_INTERVALS.firstOrNull { it.first == config.autoSyncIntervalMin }?.second
                                    ?: "Каждые ${config.autoSyncIntervalMin} мин",
                                onClick = { showIntervalSheet = true },
                            )
                            Spacer(Modifier.height(12.dp))
                            SectionHeader("Движок rclone")
                            SettingsAction(
                                title = "Версия встроенного rclone",
                                subtitle = ui.rcloneVersion.ifBlank { "Проверка…" },
                                onClick = {},
                            )
                            SettingsAction(
                                title = "Импортировать rclone.conf",
                                subtitle = "Добавить подключения из готового файла конфигурации",
                                onClick = onImportRcloneConfig,
                            )
                        }

                        SyncSettingsCategory.MCP -> {
                            SectionHeader("MCP-сервер для Minis AI")
                            SettingsToggle(
                                title = "Включить MCP-сервер",
                                subtitle = if (mcpRunningPort != null) {
                                    "Запущен на порту $mcpRunningPort"
                                } else {
                                    mcpLastError ?: "Остановлен"
                                },
                                checked = config.mcpEnabled,
                                onCheckedChange = onMcpEnabledChange,
                            )
                            if (mcpSuggestedPort != null) {
                                SettingsAction(
                                    title = "Выбрать свободный порт ($mcpSuggestedPort)",
                                    subtitle = "Текущий порт занят другим приложением",
                                    titleColor = MaterialTheme.colorScheme.error,
                                    onClick = onPickFreeMcpPort,
                                )
                            }
                            SettingsAction(
                                title = "Порт сервера",
                                subtitle = "${config.mcpPort}",
                                onClick = { showMcpPortSheet = true },
                            )
                            SettingsAction(
                                title = "Сетевой интерфейс",
                                subtitle = if (config.mcpBindMode == SyncConfig.BIND_LOCALHOST) "Только 127.0.0.1" else "Локально + Tailscale/LAN",
                                onClick = { showBindModeSheet = true },
                            )
                            SettingsToggle(
                                title = "Разрешить запись и запуск синка",
                                subtitle = "Позволяет Minis AI запускать синхронизацию и копировать файлы",
                                checked = config.mcpAllowWrite,
                                onCheckedChange = onMcpAllowWriteChange,
                            )
                            Spacer(Modifier.height(12.dp))
                            SectionHeader("Подключение Minis AI")
                            val primaryUrl = reachableUrls.firstOrNull() ?: "http://127.0.0.1:${config.mcpPort}/mcp"
                            SettingsAction(
                                title = "URL MCP-сервера",
                                subtitle = primaryUrl,
                                onClick = { onCopyText("MCP URL", primaryUrl) },
                            )
                            SettingsAction(
                                title = "Bearer-токен",
                                subtitle = if (config.mcpToken.isBlank()) "Не создан" else "••••${config.mcpToken.takeLast(8)} (нажмите, чтобы скопировать)",
                                onClick = { onCopyText("MCP токен", config.mcpToken) },
                            )
                            SettingsAction(
                                title = "Перегенерировать токен",
                                subtitle = "Заменить текущий Bearer-токен",
                                onClick = onRegenerateMcpToken,
                            )
                        }

                        SyncSettingsCategory.SECURITY -> {
                            if (!hasStorageAccess) {
                                SettingsAction(
                                    title = "Выдать доступ ко всем файлам",
                                    subtitle = "Требуется для чтения и записи папок на устройстве",
                                    titleColor = MaterialTheme.colorScheme.error,
                                    onClick = onRequestStorageAccess,
                                )
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                            SectionHeader("Защита входа")
                            SettingsToggle(
                                title = "Вход по отпечатку пальца",
                                subtitle = if (canUseBiometrics) {
                                    "Защищает интерфейс; MCP-сервер для Minis AI продолжает работать без ограничений"
                                } else {
                                    "Отпечаток или PIN не настроены в Android"
                                },
                                checked = config.biometricLockEnabled,
                                onCheckedChange = onBiometricLockChange,
                            )
                        }

                        SyncSettingsCategory.UPDATES -> {
                            SectionHeader("Самообновление из папки")
                            SettingsAction(
                                title = "Папка обновлений APK",
                                subtitle = config.updatesDir.ifBlank { "Не задана" },
                                onClick = { showUpdatesDirSheet = true },
                            )
                            SettingsAction(
                                title = "Проверить обновления",
                                subtitle = "Текущая версия: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                onClick = onCheckUpdate,
                            )
                            ui.pendingUpdate?.let { cand ->
                                SettingsAction(
                                    title = "Установить обновление ${cand.versionName}",
                                    subtitle = "Нажмите для запуска установки APK",
                                    titleColor = MaterialTheme.colorScheme.primary,
                                    onClick = { onInstallUpdate(cand) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showThemeSheet) {
        MinisBottomSheet(title = "Тема оформления", onDismiss = { showThemeSheet = false }) {
            THEME_MODES.forEach { (id, label) ->
                PickerOptionRow(
                    title = label,
                    selected = config.themeMode == id,
                    onClick = { onThemeModeChange(id); showThemeSheet = false },
                )
            }
        }
    }

    if (showIntervalSheet) {
        MinisBottomSheet(title = "Интервал автосинхронизации", onDismiss = { showIntervalSheet = false }) {
            SYNC_INTERVALS.forEach { (min, label) ->
                PickerOptionRow(
                    title = label,
                    selected = config.autoSyncIntervalMin == min,
                    onClick = { onAutoSyncIntervalChange(min); showIntervalSheet = false },
                )
            }
        }
    }

    if (showBindModeSheet) {
        MinisBottomSheet(title = "Доступ к MCP-серверу", onDismiss = { showBindModeSheet = false }) {
            PickerOptionRow(
                title = "Локально + Tailscale/LAN",
                subtitle = "Доступ с этого устройства и из VPN/локальной сети",
                selected = config.mcpBindMode == SyncConfig.BIND_ALL,
                onClick = { onMcpBindModeChange(SyncConfig.BIND_ALL); showBindModeSheet = false },
            )
            PickerOptionRow(
                title = "Только 127.0.0.1",
                subtitle = "Только локальные клиенты на этом телефоне",
                selected = config.mcpBindMode == SyncConfig.BIND_LOCALHOST,
                onClick = { onMcpBindModeChange(SyncConfig.BIND_LOCALHOST); showBindModeSheet = false },
            )
        }
    }

    if (showMcpPortSheet) {
        var portInput by remember(config.mcpPort) { mutableStateOf(config.mcpPort.toString()) }
        MinisBottomSheet(title = "Порт MCP-сервера", onDismiss = { showMcpPortSheet = false }) {
            OutlinedTextField(
                value = portInput,
                onValueChange = { portInput = it.filter(Char::isDigit) },
                label = { Text("Порт (1024–65535)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { onPickFreeMcpPort(); showMcpPortSheet = false },
                    modifier = Modifier.weight(1f),
                ) { Text("Свободный") }
                Button(
                    onClick = {
                        portInput.toIntOrNull()?.let(onMcpPortChange)
                        showMcpPortSheet = false
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Сохранить") }
            }
        }
    }

    if (showUpdatesDirSheet) {
        var dirInput by remember(config.updatesDir) { mutableStateOf(config.updatesDir) }
        MinisBottomSheet(title = "Папка обновлений APK", onDismiss = { showUpdatesDirSheet = false }) {
            OutlinedTextField(
                value = dirInput,
                onValueChange = { dirInput = it },
                label = { Text("Путь к папке") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { onUpdatesDirChange(dirInput); showUpdatesDirSheet = false },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Сохранить") }
        }
    }
}
