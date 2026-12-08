package ai.onecore.core.orchestrator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

object OneCoreAdbPairManager {
    private const val CHANNEL_ID = "onecore_adb_pair"
    private const val NOTIF_ID = 4109
    const val ACTION_SUBMIT_CODE = "ai.onecore.app.ACTION_ADB_PAIR_CODE"
    const val KEY_PAIR_CODE = "adb_pair_code"

    private val _status = MutableStateFlow("Tap Start Pairing Notification, then open Wireless Debugging -> Pair device with pairing code.")
    val status: StateFlow<String> = _status

    private val _discoveredPairingTarget = MutableStateFlow<String?>(null)
    val discoveredPairingTarget: StateFlow<String?> = _discoveredPairingTarget

    private val _discoveredConnectTarget = MutableStateFlow<String?>(null)
    val discoveredConnectTarget: StateFlow<String?> = _discoveredConnectTarget

    private var nsdManager: NsdManager? = null
    private var pairListener: NsdManager.DiscoveryListener? = null
    private var connectListener: NsdManager.DiscoveryListener? = null

    fun startDiscoveryAndNotification(context: Context) {
        startDiscovery(context.applicationContext)
        showPairingNotification(context.applicationContext, "Enter 6-digit Wireless Debugging pairing code")
    }

    fun startDiscovery(context: Context) {
        val mgr = (context.getSystemService(Context.NSD_SERVICE) as? NsdManager) ?: return
        nsdManager = mgr
        stopDiscovery()

        pairListener = createListener(mgr, "_adb-tls-pairing._tcp.") { host, port ->
            _discoveredPairingTarget.value = "$host:$port"
            _status.value = "Found pairing service at $host:$port. Enter the 6-digit code in notification."
        }
        connectListener = createListener(mgr, "_adb-tls-connect._tcp.") { host, port ->
            _discoveredConnectTarget.value = "$host:$port"
        }
        runCatching { mgr.discoverServices("_adb-tls-pairing._tcp.", NsdManager.PROTOCOL_DNS_SD, pairListener) }
        runCatching { mgr.discoverServices("_adb-tls-connect._tcp.", NsdManager.PROTOCOL_DNS_SD, connectListener) }
    }

    fun stopDiscovery() {
        val mgr = nsdManager ?: return
        pairListener?.let { runCatching { mgr.stopServiceDiscovery(it) } }
        connectListener?.let { runCatching { mgr.stopServiceDiscovery(it) } }
        pairListener = null
        connectListener = null
    }

    @Suppress("DEPRECATION")
    private fun createListener(
        mgr: NsdManager,
        serviceType: String,
        onFound: (String, Int) -> Unit,
    ): NsdManager.DiscoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(regType: String) {}
        override fun onServiceFound(service: NsdServiceInfo) {
            if (!service.serviceType.contains(serviceType.trimEnd('.'))) return
            runCatching {
                mgr.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        val ipv4 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            serviceInfo.hostAddresses.firstOrNull { it is java.net.Inet4Address }?.hostAddress
                        } else {
                            @Suppress("DEPRECATION")
                            (serviceInfo.host as? java.net.Inet4Address)?.hostAddress
                        }
                        val host = ipv4 ?: getLocalWifiIpv4() ?: "127.0.0.1"
                        if (serviceInfo.port > 0) onFound(host, serviceInfo.port)
                    }
                })
            }
        }
        override fun onServiceLost(service: NsdServiceInfo) {}
        override fun onDiscoveryStopped(serviceType: String) {}
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
    }

    fun showPairingNotification(context: Context, message: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Wireless ADB Pairing", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val remoteInput = RemoteInput.Builder(KEY_PAIR_CODE)
            .setLabel("6-digit pairing code")
            .build()
        val replyIntent = Intent(context, OneCoreAdbPairReceiver::class.java).apply {
            action = ACTION_SUBMIT_CODE
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPending = PendingIntent.getBroadcast(context, 4109, replyIntent, flags)
        val action = Notification.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Enter Pairing Code",
            replyPending,
        ).addRemoteInput(remoteInput).build()

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notif = builder
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("OneCore Wireless ADB")
            .setContentText(message)
            .addAction(action)
            .setAutoCancel(false)
            .build()
        nm.notify(NOTIF_ID, notif)
    }

    fun pairWithCode(context: Context, code: String): String {
        val cleanCode = code.trim()
        val adbBin = File(context.filesDir, "onecore-usr/bin/adb")
        if (!adbBin.exists()) {
            val msg = "Install ADB Tools first from Settings -> Wireless Debugging."
            _status.value = msg
            return msg
        }
        val target = _discoveredPairingTarget.value
        if (target.isNullOrBlank()) {
            val msg = "No pairing port discovered yet. Keep 'Pair device with pairing code' open in Developer Options."
            _status.value = msg
            return msg
        }
        val homeDir = File(context.filesDir, "onecore-home")
        val pairPort = target.substringAfterLast(":")
        val wifiIp = getLocalWifiIpv4()
        val pairCandidates = listOfNotNull(
            target.substringBeforeLast(":").takeIf { it.isNotBlank() && !it.contains(":") }?.let { "$it:$pairPort" },
            wifiIp?.let { "$it:$pairPort" },
            "127.0.0.1:$pairPort",
        ).distinct()

        runAdb(adbBin, homeDir, "start-server")
        var pairOut = ""
        for (candidate in pairCandidates) {
            pairOut = runAdb(adbBin, homeDir, "pair", candidate, cleanCode)
            if (pairOut.contains("Successfully paired", ignoreCase = true)) break
        }
        val connectTarget = _discoveredConnectTarget.value
        val finalMsg = if (!connectTarget.isNullOrBlank()) {
            val connectPort = connectTarget.substringAfterLast(":")
            Thread.sleep(500)
            val connectCandidates = listOfNotNull(
                connectTarget.substringBeforeLast(":").takeIf { it.isNotBlank() && !it.contains(":") }?.let { "$it:$connectPort" },
                wifiIp?.let { "$it:$connectPort" },
                "127.0.0.1:$connectPort",
            ).distinct()
            var connOut = ""
            for (c in connectCandidates) {
                connOut = runAdb(adbBin, homeDir, "connect", c)
                if (connOut.contains("connected to", ignoreCase = true)) break
            }
            "$pairOut\n$connOut".trim()
        } else {
            pairOut
        }
        _status.value = finalMsg
        showPairingNotification(context, finalMsg.take(120))
        return finalMsg
    }

    private fun getLocalWifiIpv4(): String? = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces()?.toList()
            ?.filter { it.isUp && !it.isLoopback }
            ?.sortedByDescending { it.name.startsWith("wlan") }
            ?.flatMap { it.inetAddresses.toList() }
            ?.firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()

    private fun runAdb(adbBin: File, homeDir: File, vararg args: String): String {
        val usrDir = adbBin.parentFile?.parentFile ?: File(homeDir.parentFile, "onecore-usr")
        val tmpDir = File(usrDir, "tmp").apply { mkdirs() }
        return runCatching {
            val pb = ProcessBuilder(listOf(adbBin.absolutePath) + args)
            pb.environment().apply {
                put("HOME", homeDir.absolutePath)
                put("PREFIX", usrDir.absolutePath)
                put("TMPDIR", tmpDir.absolutePath)
                put("PATH", "${usrDir.absolutePath}/bin:/system/bin")
                put("LD_LIBRARY_PATH", "${usrDir.absolutePath}/lib")
            }
            pb.redirectErrorStream(true)
            val p = pb.start()
            val out = p.inputStream.bufferedReader().readText().trim()
            val code = p.waitFor()
            out.ifBlank { "adb ${args.firstOrNull() ?: ""} exited with $code" }
        }.getOrElse { it.message ?: "ADB command failed" }
    }
}

class OneCoreAdbPairReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != OneCoreAdbPairManager.ACTION_SUBMIT_CODE) return
        val results = RemoteInput.getResultsFromIntent(intent) ?: return
        val code = results.getCharSequence(OneCoreAdbPairManager.KEY_PAIR_CODE)?.toString()?.trim().orEmpty()
        if (code.isBlank()) return
        val pendingResult = goAsync()
        Thread {
            try {
                OneCoreAdbPairManager.pairWithCode(context.applicationContext, code)
            } finally {
                pendingResult.finish()
            }
        }.start()
    }
}
