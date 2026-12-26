package io.github.agaruppa.minissync.mcp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.github.agaruppa.minissync.App
import io.github.agaruppa.minissync.R
import io.github.agaruppa.minissync.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.net.BindException

class SyncMcpService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var server: SyncMcpServer? = null
    @Volatile private var currentToken: String = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopServer()
            stopSelf()
            return START_NOT_STICKY
        }

        serviceScope.launch {
            val app = application as App
            val cfg = app.settings.config.first()
            currentToken = app.settings.ensureMcpToken()
            startForegroundWithNotice(cfg.mcpPort, cfg.bindHost)
            restartServer(app, cfg.mcpPort, cfg.bindHost)
        }
        return START_STICKY
    }

    private fun restartServer(app: App, port: Int, bindHost: String) {
        server?.stop()
        val handler = SyncMcpHandler(
            settings = app.settings,
            configManager = app.configManager,
            taskStore = app.taskStore,
            engine = app.rcloneEngine,
        )
        val srv = SyncMcpServer(
            port = port,
            bindHost = bindHost,
            tokenProvider = { currentToken },
            handler = handler,
        )
        srv.start()
            .onSuccess {
                server = srv
                _runningPort.value = port
                _runningBindHost.value = bindHost
                _lastError.value = null
                _suggestedPort.value = null
            }
            .onFailure { err ->
                server = null
                _runningPort.value = null
                _runningBindHost.value = null
                if (err is BindException || err.message?.contains("in use", ignoreCase = true) == true) {
                    val free = SyncMcpServer.findFreePort(port, bindHost)
                    _suggestedPort.value = free.takeIf { it != port }
                    _lastError.value = "Порт $port занят. Выберите другой порт (свободен: $free)."
                } else {
                    _suggestedPort.value = null
                    _lastError.value = err.message ?: "Не удалось запустить MCP на $bindHost:$port"
                }
            }
    }

    private fun stopServer() {
        server?.stop()
        server = null
        _runningPort.value = null
        _runningBindHost.value = null
    }

    override fun onDestroy() {
        stopServer()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundWithNotice(port: Int, bindHost: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Minis Sync MCP",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Локальный и сетевой MCP-сервер для AI-агентов"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hostLabel = if (bindHost == "127.0.0.1") "127.0.0.1:$port" else "0.0.0.0:$port (local + Tailscale)"
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Minis Sync MCP активен")
            .setContentText("http://$hostLabel/mcp")
            .setOngoing(true)
            .setContentIntent(pi)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "minis_crm_mcp"
        private const val NOTIFICATION_ID = 8798
        const val ACTION_START = "io.github.agaruppa.minissync.MCP_START"
        const val ACTION_STOP = "io.github.agaruppa.minissync.MCP_STOP"

        private val _runningPort = MutableStateFlow<Int?>(null)
        val runningPort: StateFlow<Int?> = _runningPort.asStateFlow()

        private val _runningBindHost = MutableStateFlow<String?>(null)
        val runningBindHost: StateFlow<String?> = _runningBindHost.asStateFlow()

        private val _lastError = MutableStateFlow<String?>(null)
        val lastError: StateFlow<String?> = _lastError.asStateFlow()

        private val _suggestedPort = MutableStateFlow<Int?>(null)
        val suggestedPort: StateFlow<Int?> = _suggestedPort.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, SyncMcpService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, SyncMcpService::class.java))
            _runningPort.value = null
            _runningBindHost.value = null
        }
    }
}
