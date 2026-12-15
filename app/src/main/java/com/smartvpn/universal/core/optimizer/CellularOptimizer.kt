package com.smartvpn.universal.core.optimizer

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.Inet6Address

class CellularOptimizer(
    private val context: Context,
    private val mtuProber: MtuProber = MtuProber()
) {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Volatile
    private var currentMtuValue: Int = 1360

    fun checkIsIpv6Only(): Boolean {
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return false

        val linkProperties = connectivityManager.getLinkProperties(activeNetwork) ?: return false
        val addresses = linkProperties.linkAddresses.map { it.address }
        val hasIpv6 = addresses.any { it is Inet6Address && !it.isLinkLocalAddress }
        val hasIpv4 = addresses.any { it is Inet4Address }
        return hasIpv6 && !hasIpv4
    }

    fun detectCgnat(): Boolean {
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val linkProperties = connectivityManager.getLinkProperties(activeNetwork) ?: return false
        return linkProperties.linkAddresses.any { linkAddr ->
            val addr = linkAddr.address
            if (addr is Inet4Address) {
                val bytes = addr.address
                val first = bytes[0].toInt() and 0xFF
                val second = bytes[1].toInt() and 0xFF
                first == 100 && second in 64..127
            } else {
                false
            }
        }
    }

    fun computeAdaptiveMss(mtu: Int): Int = (mtu - 40).coerceAtLeast(1240)

    suspend fun probeOptimalMtu(packetFragmentationDetected: Boolean): Int {
        currentMtuValue = if (packetFragmentationDetected) {
            (currentMtuValue - 40).coerceAtLeast(1280)
        } else {
            mtuProber.probePathMtu()
        }
        return currentMtuValue
    }

    fun setMtu(mtu: Int) {
        currentMtuValue = mtu.coerceIn(1280, 1500)
    }
}
