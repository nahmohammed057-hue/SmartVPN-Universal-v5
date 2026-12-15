package com.smartvpn.universal.domain.model

enum class ProtocolType {
    WIREGUARD,
    OPENVPN,
    SSH,
    VMESS,
    VLESS,
    TROJAN,
    SHADOWSOCKS
}

enum class PerformanceProfile(val displayName: String, val targetMtu: Int, val keepAliveSec: Int) {
    GAMING("Gaming", 1320, 15),
    STREAMING("Streaming", 1380, 25),
    VOICE("Voice", 1280, 15),
    DOWNLOAD("Download", 1420, 30),
    BATTERY("Battery", 1360, 45)
}

data class VpnConfig(
    val id: String,
    val name: String,
    val serverAddress: String,
    val port: Int,
    val protocol: ProtocolType,
    val publicKey: String? = null,
    val privateKey: String? = null,
    val clientIp: String? = null,
    val dnsServers: List<String> = listOf("1.1.1.1", "8.8.8.8"),
    val rawUri: String = "",
    val rawConfigText: String = "",
    val customSnippets: Map<String, String> = emptyMap()
)

data class NetworkMetrics(
    val latencyMs: Int = 0,
    val jitterMs: Int = 0,
    val packetLossPercent: Float = 0.0f,
    val signalStrengthDbm: Int = -120,
    val networkType: String = "Unknown",
    val cellularMtu: Int = 1360,
    val carrierName: String = "Unknown",
    val isCellular: Boolean = false,
    val isCaptivePortalDetected: Boolean = false,
    val towerHandoverCount: Int = 0
)

data class ServerNode(
    val id: String,
    val countryName: String,
    val countryCode: String,
    val city: String,
    val host: String,
    val port: Int,
    val protocol: ProtocolType,
    val reputationScore: Float = 100.0f,
    val loadPercentage: Int = 0,
    val pingMs: Int = 0,
    val rawConfigText: String = ""
)
