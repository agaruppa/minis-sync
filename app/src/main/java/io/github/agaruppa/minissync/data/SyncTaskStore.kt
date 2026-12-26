package io.github.agaruppa.minissync.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class SyncTaskStore(context: Context) {

    private val lock = Any()
    private val tasksFile = File(context.filesDir, "sync_tasks.json")
    private val logsFile = File(context.filesDir, "sync_logs.json")

    private val _tasks = MutableStateFlow<List<SyncTask>>(readTasksLocked())
    val tasks: StateFlow<List<SyncTask>> = _tasks.asStateFlow()

    private val _logs = MutableStateFlow<List<SyncLogEntry>>(readLogsLocked())
    val logs: StateFlow<List<SyncLogEntry>> = _logs.asStateFlow()

    suspend fun listTasks(): List<SyncTask> = withContext(Dispatchers.IO) {
        synchronized(lock) { _tasks.value }
    }

    suspend fun getTask(id: String): SyncTask? = withContext(Dispatchers.IO) {
        synchronized(lock) { _tasks.value.firstOrNull { it.id == id } }
    }

    suspend fun upsertTask(task: SyncTask): SyncTask = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val id = task.id.trim().ifBlank { UUID.randomUUID().toString().take(8) }
            val clean = task.copy(
                id = id,
                name = task.name.trim().ifBlank { "${task.remoteName}:${task.remotePath}" },
                localPath = task.localPath.trim(),
                remoteName = task.remoteName.trim(),
                remotePath = task.remotePath.trim().trimStart('/'),
            )
            val current = _tasks.value.toMutableList()
            val idx = current.indexOfFirst { it.id == id }
            if (idx >= 0) {
                current[idx] = clean
            } else {
                current.add(0, clean)
            }
            writeTasksLocked(current)
            _tasks.value = current
            clean
        }
    }

    suspend fun deleteTask(id: String): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val current = _tasks.value.toMutableList()
            val removed = current.removeAll { it.id == id }
            if (removed) {
                writeTasksLocked(current)
                _tasks.value = current
            }
            removed
        }
    }

    suspend fun appendLog(entry: SyncLogEntry) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val updated = (listOf(entry) + _logs.value).take(50)
            writeLogsLocked(updated)
            _logs.value = updated
        }
    }

    suspend fun listLogs(limit: Int = 20): List<SyncLogEntry> = withContext(Dispatchers.IO) {
        synchronized(lock) { _logs.value.take(limit) }
    }

    private fun readTasksLocked(): List<SyncTask> {
        if (!tasksFile.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(tasksFile.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(SyncTask::fromJson) }
        }.getOrDefault(emptyList())
    }

    private fun writeTasksLocked(items: List<SyncTask>) {
        val arr = JSONArray(items.map { it.toJson() })
        tasksFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    private fun readLogsLocked(): List<SyncLogEntry> {
        if (!logsFile.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(logsFile.readText(Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(SyncLogEntry::fromJson) }
        }.getOrDefault(emptyList())
    }

    private fun writeLogsLocked(items: List<SyncLogEntry>) {
        val arr = JSONArray(items.map { it.toJson() })
        logsFile.writeText(arr.toString(2), Charsets.UTF_8)
    }
}
