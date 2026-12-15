package com.smartvpn.universal.core.optimizer

class DpiBypassManager {

    data class DpiConfig(
        val enabled: Boolean,
        val obfuscationProtocol: String,
        val targetPort: Int,
        val sni: String
    )

    fun getOptimalDpiConfig(carrierThrottlingDetected: Boolean): DpiConfig {
        return if (carrierThrottlingDetected) {
            DpiConfig(
                enabled = true,
                obfuscationProtocol = "XTLS-Reality",
                targetPort = 443,
                sni = "cloudflare.com"
            )
        } else {
            DpiConfig(
                enabled = false,
                obfuscationProtocol = "Standard WireGuard",
                targetPort = 51820,
                sni = ""
            )
        }
    }
}
