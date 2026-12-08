package ai.onecore.core.orchestrator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import kotlin.system.exitProcess

class OneCoreAgentService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_EXIT) {
            runCatching {
                val home = java.io.File(filesDir, "onecore-home")
                val pidFile = java.io.File(home, ".antigem_bridge/bridge.pid")
                if (pidFile.exists()) {
                    pidFile.readText().trim().toIntOrNull()?.let { android.os.Process.killProcess(it) }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
            sendBroadcast(Intent(ACTION_APP_EXIT).setPackage(packageName))
            exitProcess(0)
        }
        val label = intent?.getStringExtra(EXTRA_LABEL) ?: "OpenCode Workspace active"
        ensureChannel()
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPi = launchIntent?.let {
            PendingIntent.getActivity(this, 10, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val exitIntent = Intent(this, OneCoreAgentService::class.java).setAction(ACTION_EXIT)
        val exitPi = PendingIntent.getService(this, 11, exitIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle("OneCore")
            .setContentText(label)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .apply { openPi?.let { setContentIntent(it) } }
            .addAction(Notification.Action.Builder(null, "Exit", exitPi).build())
            .build()
        startForeground(NOTIF_ID, notification)
        return START_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "OneCore Background Tasks", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "onecore_agent_bg"
        private const val NOTIF_ID = 4102
        private const val EXTRA_LABEL = "label"
        const val ACTION_EXIT = "ai.onecore.action.EXIT_APP"
        const val ACTION_APP_EXIT = "ai.onecore.action.APP_EXIT_NOW"

        fun start(context: Context, label: String = "OpenCode Workspace active") {
            runCatching {
                val i = Intent(context, OneCoreAgentService::class.java).putExtra(EXTRA_LABEL, label)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else {
                    context.startService(i)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, OneCoreAgentService::class.java))
            }
        }
    }
}
