package io.github.agaruppa.minissync.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.agaruppa.minissync.App
import io.github.agaruppa.minissync.security.BiometricAuthHelper
import io.github.agaruppa.minissync.theme.ThemeRules
import io.github.agaruppa.minissync.ui.theme.MinisSyncTheme
import io.github.agaruppa.minissync.update.FolderApkUpdater
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {

    private val vm: SyncViewModel by viewModels()
    private var pendingFolderCallback: ((String) -> Unit)? = null
    private var pendingServiceAccountTarget: Pair<String, String>? = null
    private val biometricLocked = mutableStateOf(false)
    private val biometricInitDone = mutableStateOf(false)
    private val biometricError = mutableStateOf<String?>(null)
    private var activeBiometricSignal: CancellationSignal? = null
    private var lastBackgroundedMs: Long = 0L

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val path = uri?.let { treeUriToFilePath(it) } ?: return@registerForActivityResult
        pendingFolderCallback?.invoke(path)
        pendingFolderCallback = null
    }

    private val configImportPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importRcloneConfigUri(uri)
    }

    private val serviceAccountPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = pendingServiceAccountTarget ?: return@registerForActivityResult
        pendingServiceAccountTarget = null
        if (uri != null) vm.importGoogleServiceAccountUri(target.first, target.second, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        lifecycleScope.launch {
            val initialCfg = (application as App).settings.config.first()
            if (initialCfg.biometricLockEnabled && BiometricAuthHelper.canAuthenticate(this@MainActivity)) {
                biometricLocked.value = true
            }
            biometricInitDone.value = true
        }

        setContent {
            val cfg by vm.config.collectAsStateWithLifecycle()
            val ui by vm.ui.collectAsStateWithLifecycle()
            val remotes by vm.remotes.collectAsStateWithLifecycle()
            val tasks by vm.tasks.collectAsStateWithLifecycle()
            val logs by vm.logs.collectAsStateWithLifecycle()
            val launcherPalette by vm.launcherPalette.collectAsStateWithLifecycle()
            val mcpRunningPort by vm.mcpRunningPort.collectAsStateWithLifecycle()
            val mcpRunningBindHost by vm.mcpRunningBindHost.collectAsStateWithLifecycle()
            val mcpLastError by vm.mcpLastError.collectAsStateWithLifecycle()
            val mcpSuggestedPort by vm.mcpSuggestedPort.collectAsStateWithLifecycle()

            val systemDark = isSystemInDarkTheme()
            val resolvedPalette = remember(cfg.themeMode, launcherPalette, systemDark) {
                ThemeRules.resolve(cfg.themeMode, launcherPalette, systemDark)
            }
            var showSettings by remember { mutableStateOf(false) }
            var hasStorageAccess by remember { mutableStateOf(checkAllFilesAccess()) }
            val canUseBiometrics = remember { BiometricAuthHelper.canAuthenticate(this@MainActivity) }

            LaunchedEffect(Unit) {
                vm.checkFolderUpdate(cfg.updatesDir, silent = true)
            }

            BackHandler(enabled = showSettings) { showSettings = false }

            MinisSyncTheme(
                palette = resolvedPalette,
                textScalePercent = (cfg.fontScale * 100).toInt().coerceIn(85, 135),
            ) {
                if (!biometricInitDone.value) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}
                    return@MinisSyncTheme
                }
                if (biometricLocked.value) {
                    LaunchedEffect(biometricLocked.value) { promptBiometricUnlock() }
                    BiometricLockScreen(
                        errorMessage = biometricError.value,
                        onUnlockClick = { promptBiometricUnlock() },
                    )
                    return@MinisSyncTheme
                }

                if (showSettings) {
                    SettingsScreen(
                        config = cfg,
                        ui = ui,
                        mcpRunningPort = mcpRunningPort,
                        mcpRunningBindHost = mcpRunningBindHost,
                        mcpLastError = mcpLastError,
                        mcpSuggestedPort = mcpSuggestedPort,
                        hasStorageAccess = hasStorageAccess,
                        canUseBiometrics = canUseBiometrics,
                        onBack = { showSettings = false },
                        onRequestStorageAccess = { requestAllFilesAccess() },
                        onThemeModeChange = vm::setThemeMode,
                        onFontScaleChange = vm::setFontScale,
                        onAutoSyncIntervalChange = vm::setAutoSyncIntervalMin,
                        onImportRcloneConfig = { configImportPicker.launch(arrayOf("*/*")) },
                        onBiometricLockChange = { enabled ->
                            if (enabled && !BiometricAuthHelper.canAuthenticate(this@MainActivity)) {
                                Toast.makeText(this@MainActivity, "Настройте отпечаток или PIN в Android", Toast.LENGTH_LONG).show()
                            } else {
                                vm.setBiometricLockEnabled(enabled)
                            }
                        },
                        onMcpEnabledChange = vm::setMcpEnabled,
                        onMcpPortChange = vm::setMcpPort,
                        onPickFreeMcpPort = vm::pickFreeMcpPort,
                        onMcpBindModeChange = vm::setMcpBindMode,
                        onMcpAllowWriteChange = vm::setMcpAllowWrite,
                        onRegenerateMcpToken = vm::regenerateMcpToken,
                        onUpdatesDirChange = vm::setUpdatesDir,
                        onCheckUpdate = { vm.checkFolderUpdate(cfg.updatesDir, silent = false) },
                        onInstallUpdate = { cand -> installApk(cand.file) },
                        onCopyText = ::copyToClipboard,
                    )
                } else {
                    HomeScreen(
                        ui = ui,
                        remotes = remotes,
                        tasks = tasks,
                        logs = logs,
                        mcpRunningPort = mcpRunningPort,
                        hasStorageAccess = hasStorageAccess,
                        onSelectTab = vm::selectTab,
                        onOpenSettings = {
                            hasStorageAccess = checkAllFilesAccess()
                            showSettings = true
                        },
                        onRequestStorageAccess = { requestAllFilesAccess() },
                        onRunTask = vm::runTask,
                        onRunAll = vm::runAllTasks,
                        onSaveTask = vm::saveTask,
                        onDeleteTask = vm::deleteTask,
                        onPickLocalFolder = { cb ->
                            pendingFolderCallback = cb
                            folderPicker.launch(null)
                        },
                        onStartGoogleDriveSignIn = { name, folder, shared, clientId, clientSecret ->
                            vm.startGoogleDriveSignIn(name, folder, shared, clientId, clientSecret) { url ->
                                runCatching {
                                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }.onFailure {
                                    Toast.makeText(this@MainActivity, "Не удалось открыть браузер", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onPickServiceAccountJson = { name, folder ->
                            pendingServiceAccountTarget = name to folder
                            serviceAccountPicker.launch(arrayOf("application/json", "*/*"))
                        },
                        onCancelGoogleDriveSignIn = vm::cancelGoogleDriveSignIn,
                        onImportRcloneConfig = { configImportPicker.launch(arrayOf("*/*")) },
                        onDeleteRemote = vm::deleteRemote,
                        onClearBanner = vm::clearBanner,
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val elapsed = if (lastBackgroundedMs > 0L) SystemClock.elapsedRealtime() - lastBackgroundedMs else 0L
        if (lastBackgroundedMs > 0L && elapsed > 15_000L) {
            if (vm.config.value.biometricLockEnabled && BiometricAuthHelper.canAuthenticate(this)) {
                biometricLocked.value = true
            }
        }
    }

    override fun onStop() {
        super.onStop()
        lastBackgroundedMs = SystemClock.elapsedRealtime()
        activeBiometricSignal?.cancel()
        activeBiometricSignal = null
    }

    private fun promptBiometricUnlock() {
        activeBiometricSignal?.cancel()
        biometricError.value = null
        activeBiometricSignal = BiometricAuthHelper.authenticate(
            context = this,
            onSuccess = {
                biometricError.value = null
                biometricLocked.value = false
            },
            onError = { msg -> biometricError.value = msg },
        )
    }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "$label скопирован", Toast.LENGTH_SHORT).show()
    }

    private fun treeUriToFilePath(treeUri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        val parts = docId.split(":", limit = 2)
        val volume = parts.firstOrNull() ?: return null
        val rel = parts.getOrNull(1)?.trimStart('/') ?: ""
        return when {
            volume.equals("primary", ignoreCase = true) -> {
                val base = Environment.getExternalStorageDirectory().absolutePath
                if (rel.isEmpty()) base else "$base/$rel"
            }
            volume.equals("home", ignoreCase = true) -> {
                val base = File(Environment.getExternalStorageDirectory(), "Documents").absolutePath
                if (rel.isEmpty()) base else "$base/$rel"
            }
            else -> if (rel.isEmpty()) "/storage/$volume" else "/storage/$volume/$rel"
        }
    }

    private fun checkAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true

    private fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName"),
            )
            runCatching { startActivity(intent) }.onFailure {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    }

    private fun installApk(apkFile: File) {
        if (!FolderApkUpdater.canInstallPackages(this)) {
            FolderApkUpdater.openInstallPermissionSettings(this)
            return
        }
        FolderApkUpdater.launchInstall(this, apkFile)
    }
}

@Composable
private fun BiometricLockScreen(errorMessage: String?, onUnlockClick: () -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Fingerprint,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp),
                )
            }
            Spacer(Modifier.height(20.dp))
            Text("Minis Sync", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "Подтвердите личность отпечатком пальца",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (!errorMessage.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(24.dp))
            Button(onClick = onUnlockClick) { Text("Разблокировать") }
        }
    }
}
