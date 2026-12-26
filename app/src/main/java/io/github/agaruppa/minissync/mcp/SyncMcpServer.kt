package io.github.agaruppa.minissync.mcp

import io.github.agaruppa.minissync.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Лёгкий встроенный HTTP-сервер MCP (JSON-RPC 2.0 Streamable HTTP) с Bearer-авторизацией.
 * Поддерживает привязку к `127.0.0.1` (только локально) или `0.0.0.0` (локально + Tailscale/LAN).
 * - `GET /health` -> статус без токена
 * - `POST /mcp` (или `/`) -> JSON-RPC 2.0 Streamable HTTP (Bearer обязателен)
 * - `GET /tools` -> список инструментов (Bearer обязателен)
 */
class SyncMcpServer(
    val port: Int,
    val bindHost: String,
    private val tokenProvider: () -> String,
    private val handler: SyncMcpHandler,
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null

    val isRunning: Boolean
        get() = running.get()

    fun start(): Result<Unit> = runCatching {
        if (!running.compareAndSet(false, true)) return@runCatching
        val sock = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName(bindHost), port), 16)
        }
        serverSocket = sock
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = sc

        sc.launch {
            while (running.get()) {
                val client = runCatching { sock.accept() }.getOrNull() ?: break
                sc.launch { handleClient(client) }
            }
        }
    }.onFailure {
        running.set(false)
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        scope?.cancel()
        scope = null
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 30_000
            val input = BufferedInputStream(s.getInputStream())
            val output = s.getOutputStream()

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                writeResponse(output, 400, "Bad Request", """{"error":"bad_request"}""")
                return
            }
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore('?')

            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
            }

            if (method == "OPTIONS") {
                writeResponse(output, 204, "No Content", "")
                return
            }

            if (method == "GET" && path == "/health") {
                val body = JSONObject()
                    .put("ok", true)
                    .put("app", "minis-crm")
                    .put("version", BuildConfig.VERSION_NAME)
                    .put("port", port)
                    .put("bind", bindHost)
                    .toString()
                writeResponse(output, 200, "OK", body)
                return
            }

            val expectedToken = tokenProvider()
            val auth = headers["authorization"].orEmpty()
            val provided = if (auth.startsWith("Bearer ", ignoreCase = true)) auth.substring(7).trim() else ""
            if (expectedToken.isEmpty() || !constantTimeEquals(expectedToken, provided)) {
                writeResponse(output, 401, "Unauthorized", """{"error":"unauthorized"}""")
                return
            }

            when {
                method == "GET" && path == "/tools" -> {
                    val body = JSONObject().put("tools", SyncMcpHandler.toolDefinitionsJson()).toString()
                    writeResponse(output, 200, "OK", body)
                }

                method == "POST" && (path == "/mcp" || path == "/") -> {
                    val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 4 * 1024 * 1024) ?: 0
                    val bodyBytes = readExact(input, contentLength)
                    val responseBody = handler.handleJsonRpc(String(bodyBytes, Charsets.UTF_8))
                    writeResponse(output, 200, "OK", responseBody)
                }

                else -> {
                    writeResponse(output, 404, "Not Found", """{"error":"not_found"}""")
                }
            }
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString("UTF-8")
            }
            if (b == '\n'.code) {
                val raw = baos.toByteArray()
                val len = if (prev == '\r'.code && raw.isNotEmpty()) raw.size - 1 else raw.size
                return String(raw, 0, len, Charsets.UTF_8)
            }
            baos.write(b)
            prev = b
        }
    }

    private fun readExact(input: BufferedInputStream, length: Int): ByteArray {
        if (length <= 0) return ByteArray(0)
        val buf = ByteArray(length)
        var off = 0
        while (off < length) {
            val n = input.read(buf, off, length - off)
            if (n <= 0) break
            off += n
        }
        return if (off == length) buf else buf.copyOf(off)
    }

    private fun writeResponse(out: OutputStream, status: Int, reason: String, jsonBody: String) {
        val bodyBytes = jsonBody.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            if (bodyBytes.isNotEmpty()) {
                append("Content-Type: application/json; charset=utf-8\r\n")
            }
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        out.write(header.toByteArray(Charsets.US_ASCII))
        if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
        out.flush()
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    companion object {
        fun isPortAvailable(port: Int, bindHost: String = "0.0.0.0"): Boolean = runCatching {
            ServerSocket().use { s ->
                s.reuseAddress = true
                s.bind(InetSocketAddress(InetAddress.getByName(bindHost), port), 1)
            }
            true
        }.getOrDefault(false)

        fun findFreePort(preferred: Int, bindHost: String = "0.0.0.0"): Int {
            val candidates = buildList {
                add(preferred)
                for (delta in 1..25) {
                    val up = preferred + delta
                    if (up in 1024..65535) add(up)
                    val down = preferred - delta
                    if (down in 1024..65535) add(down)
                }
            }
            return candidates.firstOrNull { isPortAvailable(it, bindHost) } ?: preferred
        }

        /** Возвращает список доступных адресов (localhost + Tailscale 100.x + LAN IPv4). */
        fun detectReachableUrls(port: Int, bindHost: String): List<String> {
            val urls = mutableListOf("http://127.0.0.1:$port/mcp")
            if (bindHost == "127.0.0.1") return urls
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
                val tailscale = mutableListOf<String>()
                val lan = mutableListOf<String>()
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress ?: continue
                            if (ip.startsWith("100.")) {
                                tailscale += "http://$ip:$port/mcp"
                            } else {
                                lan += "http://$ip:$port/mcp"
                            }
                        }
                    }
                }
                urls += tailscale
                urls += lan
            }
            return urls.distinct()
        }
    }
}
