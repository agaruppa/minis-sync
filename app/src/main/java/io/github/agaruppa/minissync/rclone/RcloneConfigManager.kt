package io.github.agaruppa.minissync.rclone

import android.content.Context
import io.github.agaruppa.minissync.data.RemoteEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

class RcloneConfigManager(context: Context) {

    private val lock = Any()
    val configFile: File = File(context.filesDir, "rclone.conf")

    private val _remotes = MutableStateFlow<List<RemoteEntry>>(parseRemotesLocked())
    val remotes: StateFlow<List<RemoteEntry>> = _remotes.asStateFlow()

    suspend fun listRemotes(): List<RemoteEntry> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val fresh = parseRemotesLocked()
            _remotes.value = fresh
            fresh
        }
    }

    suspend fun upsertGoogleDriveRemote(
        name: String,
        tokenJson: String,
        folderUrlOrId: String = "",
        sharedWithMe: Boolean = false,
        clientId: String = "",
        clientSecret: String = "",
    ): RemoteEntry = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val cleanName = sanitizeRemoteName(name)
            require(cleanName.isNotEmpty()) { "Имя подключения обязательно" }
            require(tokenJson.trim().startsWith("{")) { "Некорректный OAuth-токен Google Drive" }

            val folderId = extractDriveFolderId(folderUrlOrId)
            val sections = readSectionsLocked()
            val props = LinkedHashMap<String, String>()
            props["type"] = "drive"
            props["scope"] = "drive"
            if (clientId.isNotBlank()) props["client_id"] = clientId.trim()
            if (clientSecret.isNotBlank()) props["client_secret"] = clientSecret.trim()
            props["token"] = tokenJson.trim()
            if (folderId.isNotEmpty()) {
                props["root_folder_id"] = folderId
            }
            if (sharedWithMe && folderId.isEmpty()) {
                props["shared_with_me"] = "true"
            }
            sections[cleanName] = props
            writeSectionsLocked(sections)
            val fresh = parseRemotesLocked()
            _remotes.value = fresh
            fresh.first { it.name == cleanName }
        }
    }

    suspend fun upsertGoogleDriveServiceAccount(
        name: String,
        serviceAccountJson: String,
        folderUrlOrId: String = "",
    ): RemoteEntry = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val cleanName = sanitizeRemoteName(name)
            require(cleanName.isNotEmpty()) { "Имя подключения обязательно" }
            require(serviceAccountJson.trim().startsWith("{")) { "Некорректный JSON сервисного аккаунта" }

            val saFile = File(configFile.parentFile, "sa_$cleanName.json")
            saFile.writeText(serviceAccountJson.trim(), Charsets.UTF_8)

            val folderId = extractDriveFolderId(folderUrlOrId)
            val sections = readSectionsLocked()
            val props = LinkedHashMap<String, String>()
            props["type"] = "drive"
            props["scope"] = "drive"
            props["service_account_file"] = saFile.absolutePath
            if (folderId.isNotEmpty()) {
                props["root_folder_id"] = folderId
            }
            sections[cleanName] = props
            writeSectionsLocked(sections)
            val fresh = parseRemotesLocked()
            _remotes.value = fresh
            fresh.first { it.name == cleanName }
        }
    }

    suspend fun upsertRawRemote(
        name: String,
        type: String,
        params: Map<String, String>,
    ): RemoteEntry = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val cleanName = sanitizeRemoteName(name)
            require(cleanName.isNotEmpty()) { "Имя подключения обязательно" }
            require(type.isNotBlank()) { "Тип подключения обязателен" }
            val sections = readSectionsLocked()
            val props = LinkedHashMap<String, String>()
            props["type"] = type.trim()
            params.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) props[k.trim()] = v.trim()
            }
            sections[cleanName] = props
            writeSectionsLocked(sections)
            val fresh = parseRemotesLocked()
            _remotes.value = fresh
            fresh.first { it.name == cleanName }
        }
    }

    suspend fun importRawConfig(rawIni: String, replaceAll: Boolean = false): Int = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val incoming = parseIni(rawIni)
            require(incoming.isNotEmpty()) { "В файле rclone.conf не найдено ни одного подключения" }
            val target = if (replaceAll) LinkedHashMap() else readSectionsLocked()
            target.putAll(incoming)
            writeSectionsLocked(target)
            _remotes.value = parseRemotesLocked()
            incoming.size
        }
    }

    suspend fun deleteRemote(name: String): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val sections = readSectionsLocked()
            val removed = sections.remove(name.trim()) != null
            if (removed) {
                writeSectionsLocked(sections)
                _remotes.value = parseRemotesLocked()
            }
            removed
        }
    }

    private fun parseRemotesLocked(): List<RemoteEntry> {
        val sections = readSectionsLocked()
        return sections.map { (name, props) ->
            RemoteEntry(
                name = name,
                type = props["type"].orEmpty(),
                rootFolderId = props["root_folder_id"].orEmpty(),
                sharedWithMe = props["shared_with_me"].equals("true", ignoreCase = true),
            )
        }
    }

    private fun readSectionsLocked(): LinkedHashMap<String, LinkedHashMap<String, String>> {
        if (!configFile.isFile) return LinkedHashMap()
        return parseIni(configFile.readText(Charsets.UTF_8))
    }

    private fun writeSectionsLocked(sections: LinkedHashMap<String, LinkedHashMap<String, String>>) {
        val sb = StringBuilder()
        for ((section, props) in sections) {
            sb.append('[').append(section).append("]\n")
            for ((k, v) in props) {
                sb.append(k).append(" = ").append(v).append('\n')
            }
            sb.append('\n')
        }
        configFile.parentFile?.mkdirs()
        configFile.writeText(sb.toString(), Charsets.UTF_8)
    }

    private fun parseIni(text: String): LinkedHashMap<String, LinkedHashMap<String, String>> {
        val result = LinkedHashMap<String, LinkedHashMap<String, String>>()
        var current: LinkedHashMap<String, String>? = null
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) return@forEach
            if (line.startsWith("[") && line.endsWith("]")) {
                val sec = line.substring(1, line.length - 1).trim()
                if (sec.isNotEmpty()) {
                    current = result.getOrPut(sec) { LinkedHashMap() }
                }
            } else {
                val eq = line.indexOf('=')
                if (eq > 0 && current != null) {
                    val k = line.substring(0, eq).trim()
                    val v = line.substring(eq + 1).trim()
                    if (k.isNotEmpty()) current!![k] = v
                }
            }
        }
        return result
    }

    companion object {
        fun sanitizeRemoteName(raw: String): String =
            raw.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").trim('_')

        /**
         * Извлекает ID папки Google Drive из ссылки вида:
         * https://drive.google.com/drive/folders/1AbCdEf...
         * https://drive.google.com/drive/u/0/folders/1AbCdEf...?usp=sharing
         * либо возвращает сам ID, если передан напрямую.
         */
        fun extractDriveFolderId(raw: String): String {
            val t = raw.trim()
            if (t.isEmpty()) return ""
            val folderRegex = Regex("/folders/([a-zA-Z0-9_-]{10,})")
            folderRegex.find(t)?.groupValues?.getOrNull(1)?.let { return it }
            val idParam = Regex("[?&]id=([a-zA-Z0-9_-]{10,})")
            idParam.find(t)?.groupValues?.getOrNull(1)?.let { return it }
            if (Regex("^[a-zA-Z0-9_-]{10,}$").matches(t)) return t
            return ""
        }
    }
}
