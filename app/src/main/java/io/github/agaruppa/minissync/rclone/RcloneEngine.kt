package io.github.agaruppa.minissync.rclone

import android.content.Context
import io.github.agaruppa.minissync.data.SyncLogEntry
import io.github.agaruppa.minissync.data.SyncMode
import io.github.agaruppa.minissync.data.SyncTask
import io.github.agaruppa.minissync.data.SyncTaskStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.TimeUnit

data class RcloneExecResult(
    val exitCode: Int,
    val output: String,
    val durationMs: Long,
) {
    val isSuccess: Boolean get() = exitCode == 0
}

class RcloneEngine(
    private val context: Context,
    private val configManager: RcloneConfigManager,
    private val taskStore: SyncTaskStore,
) {
    private val runMutex = Mutex()
    @Volatile
    private var activeAuthProcess: Process? = null

    private val cacheRoot: File by lazy {
        File(context.cacheDir, "rclone-cache").apply { mkdirs() }
    }
    private val tempRoot: File by lazy {
        File(context.cacheDir, "rclone-tmp").apply { mkdirs() }
    }
    private val bisyncWorkDir: File by lazy {
        File(context.filesDir, "bisync-workdir").apply { mkdirs() }
    }

    fun binaryFile(): File = File(context.applicationInfo.nativeLibraryDir, "librclone.so")

    fun isBinaryAvailable(): Boolean = binaryFile().let { it.isFile && it.canExecute() }

    suspend fun version(): String = withContext(Dispatchers.IO) {
        if (!isBinaryAvailable()) return@withContext "librclone.so не найден"
        val res = execRaw(listOf("version"), timeoutSec = 15)
        res.output.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: "unknown"
    }

    /**
     * Запускает встроенный OAuth-сервер `rclone authorize drive --auth-no-open-browser`,
     * передаёт ссылку авторизации в [onAuthUrl] (чтобы открыть браузер) и возвращает JSON-токен.
     */
    suspend fun authorizeGoogleDrive(
        clientId: String = "",
        clientSecret: String = "",
        onAuthUrl: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bin = binaryFile()
            require(bin.isFile && bin.canExecute()) { "Движок rclone не найден (${bin.absolutePath})" }

            cancelActiveAuth()

            val cmd = mutableListOf(bin.absolutePath, "authorize", "drive")
            if (clientId.isNotBlank() && clientSecret.isNotBlank()) {
                cmd += clientId.trim()
                cmd += clientSecret.trim()
            }
            cmd += listOf(
                "--auth-no-open-browser",
                "--config",
                configManager.configFile.absolutePath,
            )
            val pb = ProcessBuilder(cmd).apply {
                redirectErrorStream(true)
                environment()["HOME"] = context.filesDir.absolutePath
                environment()["TMPDIR"] = tempRoot.absolutePath
                environment()["XDG_CACHE_HOME"] = cacheRoot.absolutePath
                environment()["XDG_CONFIG_HOME"] = context.filesDir.absolutePath
            }

            val proc = pb.start()
            activeAuthProcess = proc

            val fullOutput = StringBuilder()
            var authUrlSent = false
            val urlRegex = Regex("https?://127\\.0\\.0\\.1:\\d+/auth\\S*")

            try {
                BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        fullOutput.append(line).append('\n')
                        if (!authUrlSent) {
                            urlRegex.find(line)?.value?.let { url ->
                                authUrlSent = true
                                onAuthUrl(url)
                            }
                        }
                    }
                }
                val finished = proc.waitFor(180, TimeUnit.SECONDS)
                if (!finished) {
                    proc.destroyForcibly()
                    error("Время ожидания входа в Google истекло (3 мин)")
                }
                val text = fullOutput.toString()
                val token = extractAuthorizeToken(text)
                    ?: error("Не удалось получить токен Google Drive: ${text.takeLast(300)}")
                token
            } finally {
                activeAuthProcess = null
                runCatching { proc.destroy() }
            }
        }
    }

    fun cancelActiveAuth() {
        activeAuthProcess?.let { p ->
            runCatching { p.destroyForcibly() }
            activeAuthProcess = null
        }
    }

    suspend fun runTask(taskId: String, forceResync: Boolean = false): Result<SyncLogEntry> = runMutex.withLock {
        runCatching {
            val task = taskStore.getTask(taskId) ?: error("Задача не найдена: $taskId")
            require(task.localPath.isNotBlank()) { "Не указана локальная папка" }
            require(task.remoteName.isNotBlank()) { "Не указано облачное подключение" }

            val localDir = File(task.localPath).apply { mkdirs() }
            if (task.ensureNoMedia) {
                runCatching {
                    val nm = File(localDir, ".nomedia")
                    if (!nm.exists()) nm.createNewFile()
                }
            }

            val args = buildTaskArgs(task, forceResync)
            val res = execRaw(args, timeoutSec = 600)

            val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                .withZone(ZoneId.systemDefault())
                .format(Instant.now())

            val summary = if (res.isSuccess) {
                extractSummaryLine(res.output).ifBlank { "Синхронизация завершена" }
            } else {
                extractErrorLine(res.output).ifBlank { "Ошибка rclone (код ${res.exitCode})" }
            }

            val updatedTask = task.copy(
                bisyncInitialized = task.bisyncInitialized || (task.mode == SyncMode.BISYNC && res.isSuccess),
                lastRunAt = stamp,
                lastSuccess = res.isSuccess,
                lastSummary = summary,
                lastDurationMs = res.durationMs,
            )
            taskStore.upsertTask(updatedTask)

            val log = SyncLogEntry(
                id = UUID.randomUUID().toString().take(8),
                taskId = task.id,
                taskName = task.name,
                startedAt = stamp,
                durationMs = res.durationMs,
                success = res.isSuccess,
                summary = summary,
                output = res.output.takeLast(8_000),
            )
            taskStore.appendLog(log)
            if (!res.isSuccess) error(summary)
            log
        }
    }

    suspend fun runAllEnabled(): List<Pair<String, Result<SyncLogEntry>>> {
        val enabled = taskStore.listTasks().filter { it.enabled }
        val results = ArrayList<Pair<String, Result<SyncLogEntry>>>(enabled.size)
        for (t in enabled) {
            results += t.id to runTask(t.id)
        }
        return results
    }

    // ---------- DIRECT CLOUD OPERATIONS (FOR MINIS AI VIA MCP) ----------

    suspend fun lsJson(remoteSpec: String, maxDepth: Int = 1): JSONArray = withContext(Dispatchers.IO) {
        val res = execRaw(
            listOf("lsjson", remoteSpec, "--max-depth", maxDepth.coerceIn(1, 5).toString()),
            timeoutSec = 60,
        )
        if (!res.isSuccess) error(extractErrorLine(res.output).ifBlank { "rclone lsjson failed" })
        val trimmed = res.output.trim()
        if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONArray()
    }

    suspend fun copyPath(source: String, dest: String): RcloneExecResult = withContext(Dispatchers.IO) {
        val res = execRaw(listOf("copy", source, dest, "--stats-one-line", "-v"), timeoutSec = 300)
        if (!res.isSuccess) error(extractErrorLine(res.output).ifBlank { "rclone copy failed" })
        res
    }

    suspend fun mkdir(remoteSpec: String): RcloneExecResult = withContext(Dispatchers.IO) {
        val res = execRaw(listOf("mkdir", remoteSpec), timeoutSec = 30)
        if (!res.isSuccess) error(extractErrorLine(res.output).ifBlank { "rclone mkdir failed" })
        res
    }

    suspend fun about(remoteName: String): JSONObject = withContext(Dispatchers.IO) {
        val spec = if (remoteName.endsWith(":")) remoteName else "$remoteName:"
        val res = execRaw(listOf("about", spec, "--json"), timeoutSec = 30)
        if (!res.isSuccess) error(extractErrorLine(res.output).ifBlank { "rclone about failed" })
        JSONObject(res.output.trim().ifBlank { "{}" })
    }

    private fun buildTaskArgs(task: SyncTask, forceResync: Boolean): List<String> {
        val common = listOf(
            "--stats-one-line",
            "--stats", "30s",
            "--exclude", ".nomedia",
            "--transfers", "4",
            "--checkers", "4",
            "-v",
        )
        return when (task.mode) {
            SyncMode.BISYNC -> {
                val base = mutableListOf(
                    "bisync",
                    task.localPath,
                    task.remoteSpec,
                    "--workdir", bisyncWorkDir.absolutePath,
                    "--conflict-resolve", "newer",
                    "--conflict-loser", "num",
                    "--resilient",
                    "--recover",
                    "--create-empty-src-dirs",
                )
                if (!task.bisyncInitialized || forceResync) {
                    base += "--resync"
                }
                base + common
            }
            SyncMode.UPLOAD_COPY -> listOf("copy", task.localPath, task.remoteSpec) + common
            SyncMode.UPLOAD_SYNC -> listOf("sync", task.localPath, task.remoteSpec) + common
            SyncMode.DOWNLOAD_COPY -> listOf("copy", task.remoteSpec, task.localPath) + common
            SyncMode.DOWNLOAD_SYNC -> listOf("sync", task.remoteSpec, task.localPath) + common
        }
    }

    private fun execRaw(args: List<String>, timeoutSec: Long): RcloneExecResult {
        val bin = binaryFile()
        require(bin.isFile && bin.canExecute()) { "Движок rclone не найден (${bin.absolutePath})" }
        val start = System.currentTimeMillis()
        val fullCmd = listOf(
            bin.absolutePath,
            "--config", configManager.configFile.absolutePath,
            "--cache-dir", cacheRoot.absolutePath,
            "--temp-dir", tempRoot.absolutePath,
        ) + args

        val pb = ProcessBuilder(fullCmd).apply {
            redirectErrorStream(true)
            environment()["HOME"] = context.filesDir.absolutePath
            environment()["TMPDIR"] = tempRoot.absolutePath
            environment()["XDG_CACHE_HOME"] = cacheRoot.absolutePath
            environment()["XDG_CONFIG_HOME"] = context.filesDir.absolutePath
        }
        val proc = pb.start()
        val sb = StringBuilder()
        BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                sb.append(line).append('\n')
            }
        }
        val done = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!done) {
            proc.destroyForcibly()
            return RcloneExecResult(
                exitCode = 124,
                output = sb.append("Timeout after ${timeoutSec}s\n").toString(),
                durationMs = System.currentTimeMillis() - start,
            )
        }
        return RcloneExecResult(
            exitCode = proc.exitValue(),
            output = sb.toString(),
            durationMs = System.currentTimeMillis() - start,
        )
    }

    companion object {
        fun extractAuthorizeToken(output: String): String? {
            val startMarker = "--->"
            val endMarker = "<---"
            val s = output.indexOf(startMarker)
            val e = output.indexOf(endMarker, startIndex = if (s >= 0) s + startMarker.length else 0)
            if (s >= 0 && e > s) {
                val candidate = output.substring(s + startMarker.length, e).trim()
                if (candidate.startsWith("{") && candidate.endsWith("}")) return candidate
            }
            val jsonRegex = Regex("""\{"access_token"\s*:\s*"[^"]+"[^}]*\}""")
            return jsonRegex.find(output)?.value
        }

        private fun extractSummaryLine(output: String): String =
            output.lineSequence()
                .map { it.trim() }
                .filter { it.contains("Transferred:") || it.contains("Bisync successful") || it.contains("Checks:") }
                .lastOrNull()
                ?.take(140)
                .orEmpty()

        private fun extractErrorLine(output: String): String =
            output.lineSequence()
                .map { it.trim() }
                .filter { it.contains("ERROR", ignoreCase = true) || it.contains("CRITICAL", ignoreCase = true) || it.contains("Failed", ignoreCase = true) }
                .lastOrNull()
                ?.take(180)
                .orEmpty()
    }
}
