package com.smartvpn.universal.core.decision

import com.smartvpn.universal.domain.model.NetworkMetrics
import com.smartvpn.universal.domain.model.PerformanceProfile
import com.smartvpn.universal.domain.model.ProtocolType
import com.smartvpn.universal.domain.model.ServerNode

data class DecisionState(
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val requiresVpnConsent: Boolean = false,
    val requiresManualImport: Boolean = false,
    val activeServer: ServerNode? = null,
    val availableServers: List<ServerNode> = emptyList(),
    val discoveredAppsCount: Int = 0,
    val discoveredAppNames: List<String> = emptyList(),
    val activeProtocol: ProtocolType = ProtocolType.WIREGUARD,
    val activeProfile: PerformanceProfile = PerformanceProfile.STREAMING,
    val networkMetrics: NetworkMetrics = NetworkMetrics(),
    val isCellularActive: Boolean = true,
    val isIpv6Only: Boolean = false,
    val isCgnatDetected: Boolean = false,
    val isCaptivePortalDetected: Boolean = false,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val killSwitchEnabled: Boolean = true,
    val autoFailoverEnabled: Boolean = true,
    val predictiveCqsEnabled: Boolean = true,
    val cellularMtu: Int = 1360,
    val cellularMss: Int = 1320,
    val dpiBypassActive: Boolean = true,
    val dpiProtocol: String = "XTLS-Reality",
    val dataSaverEnabled: Boolean = false,
    val weakSignalStabilizationEnabled: Boolean = true,
    val activeDnsResolver: String = "1.1.1.1",
    val activeDotHost: String = "one.one.one.one",
    val shizukuReady: Boolean = false,
    val skillsVerified: Boolean = true,
    val carrierName: String = "Detecting...",
    val extractionStatus: String = "Ready",
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val cqsScore: Float = 100.0f,
    val cqsTrend: String = "STABLE",
    val bytesTx: Long = 0L,
    val bytesRx: Long = 0L,
    val extraTelegramChannelsText: String = "",
    val telegramFetchInProgress: Boolean = false,
    val lastTelegramSyncedCount: Int = 0
)
