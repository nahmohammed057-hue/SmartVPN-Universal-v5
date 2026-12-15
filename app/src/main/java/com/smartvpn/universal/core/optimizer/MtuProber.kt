package com.smartvpn.universal.core.optimizer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MtuProber {

    private val candidateMtus = listOf(1360, 1380, 1420, 1320, 1280)

    suspend fun probePathMtu(targetHost: String = "1.1.1.1"): Int = withContext(Dispatchers.IO) {
        for (mtu in candidateMtus) {
            val payloadSize = (mtu - 28).coerceAtLeast(1200)
            if (testPacketSize(targetHost, payloadSize)) {
                return@withContext mtu
            }
        }
        1360
    }

    private fun testPacketSize(host: String, payloadBytes: Int): Boolean {
        return try {
            val process = Runtime.getRuntime().exec(
                arrayOf("ping", "-c", "1", "-W", "1", "-M", "do", "-s", payloadBytes.toString(), host)
            )
            process.waitFor() == 0
        } catch (_: Exception) {
            false
        }
    }
}
