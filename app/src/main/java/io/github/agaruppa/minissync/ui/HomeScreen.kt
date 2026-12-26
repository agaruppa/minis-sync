package io.github.agaruppa.minissync.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.agaruppa.minissync.data.RemoteEntry
import io.github.agaruppa.minissync.data.SyncLogEntry
import io.github.agaruppa.minissync.data.SyncMode
import io.github.agaruppa.minissync.data.SyncTask
import io.github.agaruppa.minissync.ui.settings.MinisBottomSheet
import io.github.agaruppa.minissync.ui.settings.PickerOptionRow

@Composable
fun HomeScreen(
    ui: SyncUiState,
    remotes: List<RemoteEntry>,
    tasks: List<SyncTask>,
    logs: List<SyncLogEntry>,
    mcpRunningPort: Int?,
    hasStorageAccess: Boolean,
    onSelectTab: (SyncTab) -> Unit,
    onOpenSettings: () -> Unit,
    onRequestStorageAccess: () -> Unit,
    onRunTask: (String, Boolean) -> Unit,
    onRunAll: () -> Unit,
    onSaveTask: (SyncTask) -> Unit,
    onDeleteTask: (String) -> Unit,
    onPickLocalFolder: ((String) -> Unit) -> Unit,
    onStartGoogleDriveSignIn: (name: String, folder: String, sharedWithMe: Boolean, clientId: String, clientSecret: String) -> Unit,
    onPickServiceAccountJson: (name: String, folder: String) -> Unit,
    onCancelGoogleDriveSignIn: () -> Unit,
    onImportRcloneConfig: () -> Unit,
    onDeleteRemote: (String) -> Unit,
    onClearBanner: () -> Unit,
) {
    val snackbarHost = remember { SnackbarHostState() }
    var editingTask by remember { mutableStateOf<SyncTask?>(null) }
    var showGoogleDriveSheet by remember { mutableStateOf(false) }
    var expandedLogId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(ui.statusBanner) {
        val msg = ui.statusBanner ?: return@LaunchedEffect
        snackbarHost.showSnackbar(msg)
        onClearBanner()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHost) },
        floatingActionButton = {
            when (ui.selectedTab) {
                SyncTab.TASKS -> FloatingActionButton(
                    onClick = {
                        editingTask = SyncTask(
                            id = "",
                            name = "",
                            localPath = "/storage/emulated/0/Minis/crm-sync",
                            remoteName = remotes.firstOrNull()?.name.orEmpty(),
                            remotePath = "",
                            mode = SyncMode.BISYNC,
                        )
                    },
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Новая задача")
                }
                SyncTab.REMOTES -> FloatingActionButton(onClick = { showGoogleDriveSheet = true }) {
                    Icon(Icons.Default.Add, contentDescription = "Подключить Google Drive")
                }
                SyncTab.LOGS -> Unit
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 14.dp),
        ) {
            Spacer(Modifier.height(8.dp))

            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Minis Sync",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${tasks.size} задач · ${remotes.size} облак",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (mcpRunningPort != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                text = "MCP :$mcpRunningPort",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    IconButton(
                        onClick = onRunAll,
                        enabled = ui.runningTaskIds.isEmpty() && tasks.isNotEmpty(),
                    ) {
                        if (ui.runningTaskIds.isNotEmpty()) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Sync, contentDescription = "Синхронизировать все")
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Настройки")
                    }
                }
            }

            if (!hasStorageAccess) {
                Spacer(Modifier.height(8.dp))
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onRequestStorageAccess() },
                ) {
                    Text(
                        text = "Нужен доступ ко всем файлам для синхронизации папок на телефоне — нажмите, чтобы выдать",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Tabs
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SyncTab.entries.forEach { tab ->
                    FilterChip(
                        selected = ui.selectedTab == tab,
                        onClick = { onSelectTab(tab) },
                        label = { Text(tab.label) },
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            when (ui.selectedTab) {
                SyncTab.TASKS -> {
                    if (tasks.isEmpty()) {
                        EmptyStateCard(
                            title = "Нет задач синхронизации",
                            body = if (remotes.isEmpty()) {
                                "Сначала подключите Google Drive во вкладке «Облака», затем создайте задачу синхронизации."
                            } else {
                                "Нажмите «+», чтобы связать локальную папку (например Minis/crm-sync) с расшаренной папкой Google Drive."
                            },
                            actionLabel = if (remotes.isEmpty()) "Подключить Google Drive" else "Создать задачу",
                            onAction = {
                                if (remotes.isEmpty()) {
                                    showGoogleDriveSheet = true
                                } else {
                                    editingTask = SyncTask(
                                        id = "",
                                        name = "Minis CRM",
                                        localPath = "/storage/emulated/0/Minis/crm-sync",
                                        remoteName = remotes.first().name,
                                        remotePath = "",
                                        mode = SyncMode.BISYNC,
                                    )
                                }
                            },
                        )
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(bottom = 88.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(tasks, key = { it.id }) { task ->
                                val isRunning = task.id in ui.runningTaskIds
                                TaskCard(
                                    task = task,
                                    isRunning = isRunning,
                                    onRun = { onRunTask(task.id, false) },
                                    onEdit = { editingTask = task },
                                    onDelete = { onDeleteTask(task.id) },
                                )
                            }
                        }
                    }
                }

                SyncTab.REMOTES -> {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 88.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = { showGoogleDriveSheet = true },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Default.Cloud, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Google Drive")
                                }
                                OutlinedButton(
                                    onClick = onImportRcloneConfig,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("rclone.conf")
                                }
                            }
                        }
                        if (remotes.isEmpty()) {
                            item {
                                EmptyStateCard(
                                    title = "Нет подключённых облаков",
                                    body = "Нажмите «Google Drive» — откроется обычный вход в Google, затем можно указать ссылку на расшаренную папку. Или импортируйте готовый rclone.conf (SFTP, WebDAV, S3 и др.).",
                                    actionLabel = "Войти в Google Drive",
                                    onAction = { showGoogleDriveSheet = true },
                                )
                            }
                        } else {
                            items(remotes, key = { it.name }) { remote ->
                                Card(
                                    shape = RoundedCornerShape(20.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            Icons.Default.CloudSync,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(remote.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                            val meta = buildList {
                                                add(remote.type.uppercase())
                                                if (remote.rootFolderId.isNotBlank()) add("папка: ${remote.rootFolderId.take(12)}…")
                                                if (remote.sharedWithMe) add("общие со мной")
                                            }.joinToString(" · ")
                                            Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        IconButton(onClick = { onDeleteRemote(remote.name) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Удалить")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                SyncTab.LOGS -> {
                    if (logs.isEmpty()) {
                        EmptyStateCard(
                            title = "Журнал пуст",
                            body = "Здесь появятся результаты и подробный вывод rclone после запусков синхронизации.",
                            actionLabel = null,
                            onAction = {},
                        )
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(bottom = 32.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(logs, key = { it.id }) { log ->
                                val expanded = expandedLogId == log.id
                                Card(
                                    shape = RoundedCornerShape(18.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { expandedLogId = if (expanded) null else log.id },
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = if (log.success) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                                contentDescription = null,
                                                tint = if (log.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                log.taskName,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                "${log.startedAt} (${log.durationMs / 1000}с)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            log.summary,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = if (expanded) 10 else 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (expanded && log.output.isNotBlank()) {
                                            Spacer(Modifier.height(8.dp))
                                            Text(
                                                log.output.takeLast(1500),
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Bottom sheet: Connect Google Drive
    if (showGoogleDriveSheet) {
        var nameInput by remember { mutableStateOf("gdrive-crm") }
        var folderInput by remember { mutableStateOf("") }
        var sharedWithMe by remember { mutableStateOf(false) }
        var clientIdInput by remember { mutableStateOf("") }
        var clientSecretInput by remember { mutableStateOf("") }

        MinisBottomSheet(
            title = "Подключить Google Drive",
            onDismiss = {
                if (ui.oauthInProgress) onCancelGoogleDriveSignIn()
                showGoogleDriveSheet = false
            },
        ) {
            Text(
                text = "Если встроенный ключ rclone выдаёт 403 rate_limit_exceeded, укажите свой Client ID/Secret (Google Cloud → Desktop App) или выберите JSON сервисного аккаунта.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                label = { Text("Имя подключения (латиницей)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = folderInput,
                onValueChange = { folderInput = it },
                label = { Text("Ссылка или ID расшаренной папки") },
                placeholder = { Text("https://drive.google.com/drive/folders/...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = clientIdInput,
                onValueChange = { clientIdInput = it },
                label = { Text("Свой Client ID (опционально)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = clientSecretInput,
                onValueChange = { clientSecretInput = it },
                label = { Text("Свой Client Secret (опционально)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Искать в «Доступные мне»", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = sharedWithMe, onCheckedChange = { sharedWithMe = it })
            }
            Spacer(Modifier.height(12.dp))
            if (ui.oauthInProgress) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Text("Ожидание подтверждения в браузере…", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { onCancelGoogleDriveSignIn() }) {
                        Text("Отмена")
                    }
                }
            } else {
                Button(
                    onClick = {
                        onStartGoogleDriveSignIn(
                            nameInput.ifBlank { "gdrive" },
                            folderInput,
                            sharedWithMe,
                            clientIdInput,
                            clientSecretInput,
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Войти через Google")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        showGoogleDriveSheet = false
                        onPickServiceAccountJson(nameInput.ifBlank { "gdrive" }, folderInput)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Войти по Service Account JSON (без браузера)")
                }
            }
        }
    }

    // Bottom sheet: Create / Edit Task
    editingTask?.let { initial ->
        var name by remember(initial) { mutableStateOf(initial.name) }
        var localPath by remember(initial) { mutableStateOf(initial.localPath) }
        var remoteName by remember(initial) { mutableStateOf(initial.remoteName.ifBlank { remotes.firstOrNull()?.name.orEmpty() }) }
        var remotePath by remember(initial) { mutableStateOf(initial.remotePath) }
        var mode by remember(initial) { mutableStateOf(initial.mode) }
        var ensureNoMedia by remember(initial) { mutableStateOf(initial.ensureNoMedia) }
        var enabled by remember(initial) { mutableStateOf(initial.enabled) }

        MinisBottomSheet(
            title = if (initial.id.isBlank()) "Новая задача" else "Редактировать задачу",
            onDismiss = { editingTask = null },
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Название (например: Minis CRM)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = localPath,
                    onValueChange = { localPath = it },
                    label = { Text("Локальная папка") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onPickLocalFolder { picked -> localPath = picked } }) {
                    Icon(Icons.Default.FolderOpen, contentDescription = "Выбрать папку")
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = remoteName,
                onValueChange = { remoteName = it },
                label = { Text("Облачное подключение") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (remotes.size > 1) {
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    remotes.take(4).forEach { r ->
                        FilterChip(
                            selected = remoteName == r.name,
                            onClick = { remoteName = r.name },
                            label = { Text(r.name) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = remotePath,
                onValueChange = { remotePath = it },
                label = { Text("Подпапка в облаке (пусто — корень)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Text("Режим синхронизации", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SyncMode.entries.forEach { m ->
                PickerOptionRow(
                    title = m.labelRu,
                    subtitle = m.descriptionRu,
                    selected = mode == m,
                    onClick = { mode = m },
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Защита от галереи (.nomedia)", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = ensureNoMedia, onCheckedChange = { ensureNoMedia = it })
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Автосинхронизация по расписанию", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    onSaveTask(
                        initial.copy(
                            name = name.ifBlank { "$remoteName:${remotePath.ifBlank { "root" }}" },
                            localPath = localPath,
                            remoteName = remoteName,
                            remotePath = remotePath,
                            mode = mode,
                            ensureNoMedia = ensureNoMedia,
                            enabled = enabled,
                        ),
                    )
                    editingTask = null
                },
                enabled = localPath.isNotBlank() && remoteName.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Сохранить")
            }
        }
    }
}

@Composable
private fun TaskCard(
    task: SyncTask,
    isRunning: Boolean,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(task.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "${task.mode.labelRu} · ${task.remoteSpec}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = task.localPath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (isRunning) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = onRun) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "Запустить", tint = MaterialTheme.colorScheme.primary)
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Default.Edit, contentDescription = "Изменить")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Удалить")
                }
            }
            if (task.lastRunAt.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "${task.lastRunAt} · ${task.lastSummary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (task.lastSuccess == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    title: String,
    body: String,
    actionLabel: String?,
    onAction: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (actionLabel != null) {
                Spacer(Modifier.height(14.dp))
                Button(onClick = onAction) {
                    Text(actionLabel)
                }
            }
        }
    }
}
