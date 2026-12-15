package com.smartvpn.universal.core.network

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.CellIdentityGsm
import android.telephony.CellIdentityLte
import android.telephony.CellIdentityNr
import android.telephony.TelephonyManager
import com.smartvpn.universal.domain.model.NetworkMetrics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.regex.Pattern
import kotlin.math.abs

class NetworkMonitorImpl(private val context: Context) {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val telephonyManager =
        context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val _networkMetrics = MutableStateFlow(NetworkMetrics())
    val networkMetrics: StateFlow<NetworkMetrics> = _networkMetrics.asStateFlow()

    private var lastLatency: Int? = null
    private var totalPings = 0
    private var failedPings = 0
    private var lastCellIdentity: String? = null
    private var handoverCounter = 0

    @Volatile
    private var pingIntervalMs: Long = 5000L

    @Volatile
    private var isMonitoring = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateNetworkState(network)
            startPingLoop()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            updateCapabilities(networkCapabilities)
        }

        override fun onLost(network: Network) {
            _networkMetrics.value = _networkMetrics.value.copy(
                networkType = "Offline",
                signalStrengthDbm = -120,
                isCellular = false,
                isCaptivePortalDetected = false
            )
        }
    }

    fun setPingInterval(intervalMs: Long) {
        pingIntervalMs = intervalMs.coerceIn(3000L, 30000L)
    }

    fun startMonitoring() {
        refreshCarrierTelemetry()
        try {
            connectivityManager.activeNetwork?.let { updateNetworkState(it) }
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
            startPingLoop()
        } catch (_: Exception) {
        }
    }

    fun stopMonitoring() {
        isMonitoring = false
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshCarrierTelemetry() {
        val rawOperator = try {
            telephonyManager.networkOperatorName?.takeIf { it.isNotBlank() }
                ?: telephonyManager.simOperatorName?.takeIf { it.isNotBlank() }
                ?: ""
        } catch (_: Exception) {
            ""
        }

        val operatorNumeric = try {
            telephonyManager.networkOperator.orEmpty()
        } catch (_: Exception) {
            ""
        }

        val carrierDisplay = normalizeCarrierName(rawOperator, operatorNumeric)

        val dbm = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                telephonyManager.signalStrength?.cellSignalStrengths?.firstOrNull()?.dbm ?: -85
            } else {
                -85
            }
        } catch (_: SecurityException) {
            -85
        } catch (_: Exception) {
            -85
        }

        detectCellTowerHandover()

        _networkMetrics.value = _networkMetrics.value.copy(
            carrierName = carrierDisplay,
            signalStrengthDbm = dbm,
            towerHandoverCount = handoverCounter
        )
    }

    @SuppressLint("MissingPermission")
    private fun detectCellTowerHandover() {
        try {
            val registered = telephonyManager.allCellInfo?.firstOrNull { it.isRegistered } ?: return
            val idString = when (val id = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) registered.cellIdentity else null) {
                is CellIdentityNr -> "NR:${id.nci}"
                is CellIdentityLte -> "LTE:${id.ci}"
                is CellIdentityGsm -> "GSM:${id.cid}"
                else -> registered.toString().take(32)
            }
            if (lastCellIdentity != null && lastCellIdentity != idString) {
                handoverCounter++
            }
            lastCellIdentity = idString
        } catch (_: Exception) {
        }
    }

    private fun normalizeCarrierName(rawName: String, mccmnc: String): String {
        val lower = rawName.lowercase()
        return when {
            mccmnc == "60400" || lower.contains("orange") || lower.contains("meditel") -> "Orange Maroc"
            mccmnc == "60401" || lower.contains("iam") || lower.contains("maroc telecom") || lower.contains("itissalat") -> "Maroc Telecom"
            mccmnc == "60402" || mccmnc == "60405" || lower.contains("inwi") || lower.contains("wana") -> "inwi"
            rawName.isNotBlank() -> rawName
            else -> "Cellular Carrier"
        }
    }

    private fun startPingLoop() {
        if (isMonitoring) return
        isMonitoring = true
        scope.launch {
            while (isMonitoring) {
                totalPings++
                val pingResult = measurePing("8.8.8.8")
                if (pingResult != null) {
                    val jitter = lastLatency?.let { abs(pingResult - it) } ?: 0
                    lastLatency = pingResult
                    val lossPct = if (totalPings > 0) (failedPings.toFloat() / totalPings) * 100f else 0f
                    _networkMetrics.value = _networkMetrics.value.copy(
                        latencyMs = pingResult,
                        jitterMs = jitter,
                        packetLossPercent = lossPct
                    )
                } else {
                    failedPings++
                    val lossPct = if (totalPings > 0) (failedPings.toFloat() / totalPings) * 100f else 0f
                    _networkMetrics.value = _networkMetrics.value.copy(packetLossPercent = lossPct)
                }
                connectivityManager.activeNetwork?.let { updateNetworkState(it) }
                refreshCarrierTelemetry()
                delay(pingIntervalMs)
            }
        }
    }

    private fun measurePing(host: String): Int? {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("ping", "-c", "1", "-W", "2", host))
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            var line: String?
            var latency: Int? = null
            val pattern = Pattern.compile("""time[=<](\d+\.?\d*)\s*ms""")

            while (reader.readLine().also { line = it } != null) {
                val matcher = pattern.matcher(line ?: "")
                if (matcher.find()) {
                    latency = matcher.group(1)?.toFloatOrNull()?.toInt()
                    break
                }
            }
            process.waitFor()
            latency
        } catch (_: Exception) {
            null
        }
    }

    private fun updateNetworkState(network: Network) {
        val caps = connectivityManager.getNetworkCapabilities(network)
        if (caps != null) {
            updateCapabilities(caps)
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateCapabilities(caps: NetworkCapabilities) {
        val isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isCaptivePortal = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)

        val typeStr = when {
            isCellular -> {
                try {
                    when (telephonyManager.dataNetworkType) {
                        TelephonyManager.NETWORK_TYPE_NR -> "5G NR"
                        TelephonyManager.NETWORK_TYPE_LTE -> "4G LTE"
                        TelephonyManager.NETWORK_TYPE_HSPAP,
                        TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
                        else -> "Cellular"
                    }
                } catch (_: SecurityException) {
                    "Cellular"
                }
            }
            isWifi -> "Wi-Fi"
            else -> "Unknown"
        }

        _networkMetrics.value = _networkMetrics.value.copy(
            networkType = typeStr,
            isCellular = isCellular,
            isCaptivePortalDetected = isCaptivePortal
        )
    }
}
