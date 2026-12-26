package io.github.agaruppa.minissync.data

import org.json.JSONObject

enum class SyncMode(val wire: String, val labelRu: String, val descriptionRu: String) {
    BISYNC("bisync", "Двусторонняя", "Изменения с обеих сторон сливаются (rclone bisync)"),
    UPLOAD_COPY("upload_copy", "Выгрузить (без удаления)", "Копировать новые/изменённые файлы в облако"),
    UPLOAD_SYNC("upload_sync", "Зеркало в облако", "Сделать облако точной копией локальной папки"),
    DOWNLOAD_COPY("download_copy", "Скачать (без удаления)", "Копировать новые/изменённые файлы из облака"),
    DOWNLOAD_SYNC("download_sync", "Зеркало с облака", "Сделать локальную папку точной копией облака");

    companion object {
        fun fromWire(v: String): SyncMode =
            entries.firstOrNull { it.wire.equals(v, ignoreCase = true) } ?: BISYNC
    }
}

data class RemoteEntry(
    val name: String,
    val type: String,
    val rootFolderId: String = "",
    val sharedWithMe: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("type", type)
        .put("root_folder_id", rootFolderId)
        .put("shared_with_me", sharedWithMe)
}

data class SyncTask(
    val id: String,
    val name: String,
    val localPath: String,
    val remoteName: String,
    val remotePath: String = "",
    val mode: SyncMode = SyncMode.BISYNC,
    val enabled: Boolean = true,
    val ensureNoMedia: Boolean = true,
    val bisyncInitialized: Boolean = false,
    val lastRunAt: String = "",
    val lastSuccess: Boolean? = null,
    val lastSummary: String = "",
    val lastDurationMs: Long = 0L,
) {
    val remoteSpec: String
        get() {
            val clean = remotePath.trim().trimStart('/')
            return if (clean.isEmpty()) "$remoteName:" else "$remoteName:$clean"
        }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("local_path", localPath)
        .put("remote_name", remoteName)
        .put("remote_path", remotePath)
        .put("mode", mode.wire)
        .put("enabled", enabled)
        .put("ensure_nomedia", ensureNoMedia)
        .put("bisync_initialized", bisyncInitialized)
        .put("last_run_at", lastRunAt)
        .put("last_success", lastSuccess ?: JSONObject.NULL)
        .put("last_summary", lastSummary)
        .put("last_duration_ms", lastDurationMs)

    companion object {
        fun fromJson(o: JSONObject): SyncTask = SyncTask(
            id = o.optString("id", ""),
            name = o.optString("name", ""),
            localPath = o.optString("local_path", ""),
            remoteName = o.optString("remote_name", ""),
            remotePath = o.optString("remote_path", ""),
            mode = SyncMode.fromWire(o.optString("mode", "bisync")),
            enabled = o.optBoolean("enabled", true),
            ensureNoMedia = o.optBoolean("ensure_nomedia", true),
            bisyncInitialized = o.optBoolean("bisync_initialized", false),
            lastRunAt = o.optString("last_run_at", ""),
            lastSuccess = if (o.isNull("last_success")) null else o.optBoolean("last_success"),
            lastSummary = o.optString("last_summary", ""),
            lastDurationMs = o.optLong("last_duration_ms", 0L),
        )
    }
}

data class SyncLogEntry(
    val id: String,
    val taskId: String,
    val taskName: String,
    val startedAt: String,
    val durationMs: Long,
    val success: Boolean,
    val summary: String,
    val output: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("task_id", taskId)
        .put("task_name", taskName)
        .put("started_at", startedAt)
        .put("duration_ms", durationMs)
        .put("success", success)
        .put("summary", summary)
        .put("output", output)

    companion object {
        fun fromJson(o: JSONObject): SyncLogEntry = SyncLogEntry(
            id = o.optString("id", ""),
            taskId = o.optString("task_id", ""),
            taskName = o.optString("task_name", ""),
            startedAt = o.optString("started_at", ""),
            durationMs = o.optLong("duration_ms", 0L),
            success = o.optBoolean("success", false),
            summary = o.optString("summary", ""),
            output = o.optString("output", ""),
        )
    }
}
