package com.smartvpn.universal.core.network

import com.smartvpn.universal.domain.model.ProtocolType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

class AdaptiveProtocolEngine {
    suspend fun benchmarkAndSelectProtocol(): ProtocolType = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        val latency = try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("1.1.1.1", 443), 2000)
            }
            System.currentTimeMillis() - startTime
        } catch (_: Exception) {
            1500L
        }

        if (latency < 250L) {
            ProtocolType.WIREGUARD
        } else {
            ProtocolType.VLESS
        }
    }
}
