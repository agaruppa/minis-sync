package io.github.agaruppa.minissync.mcp

import io.github.agaruppa.minissync.BuildConfig
import io.github.agaruppa.minissync.data.SyncMode
import io.github.agaruppa.minissync.data.SyncSettingsStore
import io.github.agaruppa.minissync.data.SyncTask
import io.github.agaruppa.minissync.data.SyncTaskStore
import io.github.agaruppa.minissync.rclone.RcloneConfigManager
import io.github.agaruppa.minissync.rclone.RcloneEngine
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

/**
 * Обработчик протокола MCP (JSON-RPC 2.0, Streamable HTTP) для Minis Sync.
 * Даёт Minis AI и другим ИИ-агентам полный доступ к задачам синхронизации и облачным файлам (Google Drive / SFTP / WebDAV).
 */
class SyncMcpHandler(
    private val settings: SyncSettingsStore,
    private val configManager: RcloneConfigManager,
    private val taskStore: SyncTaskStore,
    private val engine: RcloneEngine,
) {
    companion object {
        const val PROTOCOL_VERSION = "2024-11-05"

        fun toolDefinitionsJson(): JSONArray {
            val arr = JSONArray()
            fun addTool(
                name: String,
                desc: String,
                props: JSONObject = JSONObject(),
                required: List<String> = emptyList(),
            ) {
                val schema = JSONObject()
                    .put("type", "object")
                    .put("properties", props)
                if (required.isNotEmpty()) schema.put("required", JSONArray(required))
                arr.put(
                    JSONObject()
                        .put("name", name)
                        .put("description", desc)
                        .put("inputSchema", schema),
                )
            }

            fun prop(type: String, desc: String): JSONObject =
                JSONObject().put("type", type).put("description", desc)

            addTool(
                "sync_status",
                "Получить состояние Minis Sync: версию rclone, список подключений, количество задач и последний статус.",
            )
            addTool(
                "sync_list_remotes",
                "Список настроенных облачных подключений (Google Drive, SFTP, WebDAV и т.д.).",
            )
            addTool(
                "sync_list_tasks",
                "Список всех задач синхронизации с их локальными папками, облачными путями, режимами и результатами.",
            )
            addTool(
                "sync_upsert_task",
                "Создать или обновить задачу синхронизации локальной папки с облаком (Google Drive и др.).",
                JSONObject()
                    .put("id", prop("string", "ID существующей задачи (опустить для создания новой)"))
                    .put("name", prop("string", "Название задачи"))
                    .put("local_path", prop("string", "Абсолютный путь к локальной папке (например /storage/emulated/0/Minis/crm-sync)"))
                    .put("remote_name", prop("string", "Имя облачного подключения из sync_list_remotes"))
                    .put("remote_path", prop("string", "Подпапка в облаке (пусто — корень подключения / расшаренной папки)"))
                    .put("mode", prop("string", "Режим: bisync, upload_copy, upload_sync, download_copy, download_sync"))
                    .put("enabled", prop("boolean", "Включена ли задача в автосинхронизацию"))
                    .put("ensure_nomedia", prop("boolean", "Создавать .nomedia в локальной папке (по умолчанию true)")),
                listOf("local_path", "remote_name"),
            )
            addTool(
                "sync_delete_task",
                "Удалить задачу синхронизации по ID.",
                JSONObject().put("id", prop("string", "ID задачи")),
                listOf("id"),
            )
            addTool(
                "sync_run",
                "Запустить синхронизацию конкретной задачи прямо сейчас.",
                JSONObject()
                    .put("task_id", prop("string", "ID задачи из sync_list_tasks"))
                    .put("force_resync", prop("boolean", "Принудительный --resync для bisync (по умолчанию false)")),
                listOf("task_id"),
            )
            addTool(
                "sync_run_all",
                "Запустить все включённые задачи синхронизации.",
            )
            addTool(
                "sync_logs",
                "Получить последние журналы (логи) запусков синхронизации.",
                JSONObject().put("limit", prop("integer", "Максимум записей (по умолчанию 10)")),
            )
            addTool(
                "sync_ls",
                "Показать список файлов и папок в облаке (например remote: или remote:subdir).",
                JSONObject()
                    .put("remote_spec", prop("string", "Путь в формате remote:path (например gdrive: или gdrive:Objects)"))
                    .put("max_depth", prop("integer", "Глубина обхода 1..5 (по умолчанию 1)")),
                listOf("remote_spec"),
            )
            addTool(
                "sync_copy",
                "Скопировать файл или папку между телефоном и облаком (или между двумя облаками).",
                JSONObject()
                    .put("source", prop("string", "Источник: локальный путь или remote:path"))
                    .put("dest", prop("string", "Назначение: локальный путь или remote:path")),
                listOf("source", "dest"),
            )
            addTool(
                "sync_mkdir",
                "Создать папку в облаке.",
                JSONObject().put("remote_spec", prop("string", "Путь в формате remote:path")),
                listOf("remote_spec"),
            )
            addTool(
                "sync_about",
                "Узнать объём и свободное место в облачном хранилище.",
                JSONObject().put("remote_name", prop("string", "Имя подключения из sync_list_remotes")),
                listOf("remote_name"),
            )
            return arr
        }
    }

    suspend fun handleJsonRpc(rawBody: String): String {
        val req = runCatching { JSONObject(rawBody) }.getOrNull()
            ?: return jsonRpcError(JSONObject.NULL, -32700, "Parse error").toString()

        val id: Any = if (req.has("id")) req.get("id") else JSONObject.NULL
        val method = req.optString("method", "")
        val params = req.optJSONObject("params") ?: JSONObject()

        return when (method) {
            "initialize" -> {
                val result = JSONObject()
                    .put("protocolVersion", PROTOCOL_VERSION)
                    .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                    .put(
                        "serverInfo",
                        JSONObject()
                            .put("name", "minis-sync")
                            .put("version", BuildConfig.VERSION_NAME),
                    )
                jsonRpcResult(id, result).toString()
            }

            "notifications/initialized", "ping" -> {
                jsonRpcResult(id, JSONObject()).toString()
            }

            "tools/list" -> {
                jsonRpcResult(id, JSONObject().put("tools", toolDefinitionsJson())).toString()
            }

            "tools/call" -> {
                val toolName = params.optString("name", "")
                val args = params.optJSONObject("arguments") ?: JSONObject()
                val outcome = runCatching { executeTool(toolName, args) }
                val result = if (outcome.isSuccess) {
                    val payload = outcome.getOrThrow()
                    JSONObject()
                        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", payload.toString())))
                        .put("isError", false)
                } else {
                    val errMsg = outcome.exceptionOrNull()?.message ?: "Tool execution failed"
                    JSONObject()
                        .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", JSONObject().put("error", errMsg).toString())))
                        .put("isError", true)
                }
                jsonRpcResult(id, result).toString()
            }

            else -> jsonRpcError(id, -32601, "Method not found: $method").toString()
        }
    }

    private suspend fun requireWriteAllowed() {
        val cfg = settings.config.first()
        if (!cfg.mcpAllowWrite) {
            error("MCP сервер работает в режиме только для чтения (включите запись в настройках Minis Sync)")
        }
    }

    private suspend fun executeTool(name: String, args: JSONObject): JSONObject = when (name) {
        "sync_status" -> {
            val cfg = settings.config.first()
            val remotes = configManager.listRemotes()
            val tasks = taskStore.listTasks()
            val logs = taskStore.listLogs(limit = 5)
            JSONObject()
                .put("app_version", BuildConfig.VERSION_NAME)
                .put("rclone_available", engine.isBinaryAvailable())
                .put("rclone_version", engine.version())
                .put("remotes_count", remotes.size)
                .put("tasks_count", tasks.size)
                .put("auto_sync_interval_min", cfg.autoSyncIntervalMin)
                .put("recent_logs", JSONArray(logs.map { it.toJson() }))
        }

        "sync_list_remotes" -> {
            val remotes = configManager.listRemotes()
            JSONObject().put("remotes", JSONArray(remotes.map { it.toJson() }))
        }

        "sync_list_tasks" -> {
            val tasks = taskStore.listTasks()
            JSONObject().put("tasks", JSONArray(tasks.map { it.toJson() }))
        }

        "sync_upsert_task" -> {
            requireWriteAllowed()
            val id = args.optString("id", "").trim()
            val existing = if (id.isNotEmpty()) taskStore.getTask(id) else null
            val saved = taskStore.upsertTask(
                SyncTask(
                    id = existing?.id ?: id,
                    name = args.optString("name", existing?.name ?: ""),
                    localPath = args.optString("local_path", existing?.localPath ?: ""),
                    remoteName = args.optString("remote_name", existing?.remoteName ?: ""),
                    remotePath = args.optString("remote_path", existing?.remotePath ?: ""),
                    mode = if (args.has("mode")) SyncMode.fromWire(args.optString("mode")) else (existing?.mode ?: SyncMode.BISYNC),
                    enabled = if (args.has("enabled")) args.optBoolean("enabled") else (existing?.enabled ?: true),
                    ensureNoMedia = if (args.has("ensure_nomedia")) args.optBoolean("ensure_nomedia") else (existing?.ensureNoMedia ?: true),
                    bisyncInitialized = existing?.bisyncInitialized ?: false,
                    lastRunAt = existing?.lastRunAt ?: "",
                    lastSuccess = existing?.lastSuccess,
                    lastSummary = existing?.lastSummary ?: "",
                    lastDurationMs = existing?.lastDurationMs ?: 0L,
                ),
            )
            JSONObject().put("saved", true).put("task", saved.toJson())
        }

        "sync_delete_task" -> {
            requireWriteAllowed()
            val id = args.getString("id")
            JSONObject().put("deleted", taskStore.deleteTask(id))
        }

        "sync_run" -> {
            requireWriteAllowed()
            val taskId = args.getString("task_id")
            val forceResync = args.optBoolean("force_resync", false)
            val log = engine.runTask(taskId, forceResync).getOrThrow()
            log.toJson()
        }

        "sync_run_all" -> {
            requireWriteAllowed()
            val results = engine.runAllEnabled()
            val arr = JSONArray()
            for ((taskId, res) in results) {
                val item = JSONObject().put("task_id", taskId).put("success", res.isSuccess)
                res.onSuccess { item.put("summary", it.summary) }
                res.onFailure { item.put("error", it.message ?: "Failed") }
                arr.put(item)
            }
            JSONObject().put("results", arr)
        }

        "sync_logs" -> {
            val limit = args.optInt("limit", 10).coerceIn(1, 50)
            val logs = taskStore.listLogs(limit)
            JSONObject().put("logs", JSONArray(logs.map { it.toJson() }))
        }

        "sync_ls" -> {
            val spec = args.getString("remote_spec")
            val depth = args.optInt("max_depth", 1)
            JSONObject().put("items", engine.lsJson(spec, depth))
        }

        "sync_copy" -> {
            requireWriteAllowed()
            val src = args.getString("source")
            val dst = args.getString("dest")
            val res = engine.copyPath(src, dst)
            JSONObject()
                .put("success", res.isSuccess)
                .put("duration_ms", res.durationMs)
                .put("output", res.output.takeLast(2000))
        }

        "sync_mkdir" -> {
            requireWriteAllowed()
            val spec = args.getString("remote_spec")
            val res = engine.mkdir(spec)
            JSONObject().put("created", res.isSuccess)
        }

        "sync_about" -> {
            val remote = args.getString("remote_name")
            engine.about(remote)
        }

        else -> error("Unknown tool: $name")
    }

    private fun jsonRpcResult(id: Any, result: JSONObject): JSONObject =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("result", result)

    private fun jsonRpcError(id: Any, code: Int, message: String): JSONObject =
        JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("error", JSONObject().put("code", code).put("message", message))
}
