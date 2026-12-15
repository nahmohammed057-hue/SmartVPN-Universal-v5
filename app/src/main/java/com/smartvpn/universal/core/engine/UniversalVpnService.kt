package com.smartvpn.universal.core.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.google.gson.Gson
import com.smartvpn.universal.core.logging.FileLogger
import com.smartvpn.universal.domain.model.VpnConfig
import com.smartvpn.universal.presentation.ui.MainActivity

class UniversalVpnService : VpnService() {

    private var activeTunPfd: ParcelFileDescriptor? = null
    private val gson = Gson()

    @Volatile
    var currentConfig: VpnConfig? = null
        private set

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        activeInstance = this
        val notification = createNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val configJson = intent?.getStringExtra(EXTRA_CONFIG_JSON)
        if (!configJson.isNullOrBlank()) {
            runCatching {
                currentConfig = gson.fromJson(configJson, VpnConfig::class.java)
                FileLogger.logStateTransition(
                    "VPN_SERVICE",
                    "STARTED",
                    "config=${currentConfig?.protocol?.name}:${currentConfig?.serverAddress}:${currentConfig?.port}"
                )
            }
        }
        return START_STICKY
    }

    fun establishTunnel(
        mtu: Int,
        dnsServers: List<String>,
        sessionName: String = "SmartVPN Universal"
    ): ParcelFileDescriptor? {
        closeTun()
        return try {
            val safeMtu = mtu.coerceIn(1280, 1500)
            val builder = Builder()
                .setSession(sessionName)
                .setMtu(safeMtu)
                .addAddress("10.10.10.2", 24)
                .addRoute("0.0.0.0", 0)
            for (dns in dnsServers) {
                if (dns.isNotBlank()) {
                    builder.addDnsServer(dns.trim())
                }
            }
            runCatching { builder.addDisallowedApplication(packageName) }
            val pfd = builder.establish()
            activeTunPfd = pfd
            FileLogger.logEstablish(
                "Builder.establish",
                pfd != null,
                "fd=${pfd?.fd ?: -1} mtu=$safeMtu dns=${dnsServers.joinToString(",")}"
            )
            pfd
        } catch (e: Exception) {
            FileLogger.logEstablish("Builder.establish", false, e.localizedMessage ?: "Exception")
            null
        }
    }

    fun establishSshTun(mtu: Int, dnsServers: List<String>): ParcelFileDescriptor? {
        return establishTunnel(mtu, dnsServers, "SmartVPN SSH Tunnel")
    }

    fun closeTun() {
        runCatching { activeTunPfd?.close() }
        activeTunPfd = null
    }

    override fun onDestroy() {
        closeTun()
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }

    override fun onRevoke() {
        FileLogger.logStateTransition("VPN_SERVICE", "REVOKED", "System revoked VPN permission")
        closeTun()
        super.onRevoke()
        stopSelf()
    }

    private fun createNotification(): Notification {
        val channelId = "smartvpn_tunnel_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "SmartVPN Secure Tunnel",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("SmartVPN Universal Active")
            .setContentText("Cellular-first encrypted tunneling active.")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val EXTRA_CONFIG_JSON = "extra_vpn_config_json"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var activeInstance: UniversalVpnService? = null
            private set
    }
}
