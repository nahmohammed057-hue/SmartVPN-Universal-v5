package com.smartvpn.universal.core.ml

import android.content.Context
import com.smartvpn.universal.domain.model.ProtocolType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class FormatClassifierImpl(private val context: Context) : FormatClassifier {

    override suspend fun initializeModel(): Boolean = withContext(Dispatchers.IO) {
        context.applicationContext != null
    }

    override suspend fun classifyFormat(rawData: String): ClassificationResult = withContext(Dispatchers.Default) {
        val trimmed = rawData.trim()
        val protocol = when {
            trimmed.contains("[Interface]") && trimmed.contains("[Peer]") -> ProtocolType.WIREGUARD
            trimmed.contains("dev tun") && trimmed.contains("remote ") -> ProtocolType.OPENVPN
            trimmed.startsWith("ssh://", ignoreCase = true) ||
                trimmed.contains("\"sshHost\"") ||
                trimmed.contains("\"payload\"") -> ProtocolType.SSH
            trimmed.startsWith("vmess://", ignoreCase = true) -> ProtocolType.VMESS
            trimmed.startsWith("vless://", ignoreCase = true) -> ProtocolType.VLESS
            trimmed.startsWith("trojan://", ignoreCase = true) -> ProtocolType.TROJAN
            trimmed.startsWith("ss://", ignoreCase = true) -> ProtocolType.SHADOWSOCKS
            else -> ProtocolType.WIREGUARD
        }

        ClassificationResult(
            detectedProtocol = protocol,
            confidenceScore = 0.99f,
            parsedParameters = mapOf(
                "length" to rawData.length.toString(),
                "parser" to "KotlinHeuristic"
            )
        )
    }

    override suspend fun close() {}
}
