package com.smartvpn.universal.core.extraction

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class DiscoveredVpnApp(
    val appName: String,
    val packageName: String,
    val icon: Drawable?,
    val isOpenSource: Boolean,
    val hasVpnServiceComponent: Boolean
)

class UniversalDiscovery(private val context: Context) {

    private val openSourcePrefixes = listOf(
        "com.wireguard.android",
        "net.openvpn.openvpn",
        "de.blinkt.openvpn",
        "org.v2ray.ang",
        "com.v2ray.ang",
        "com.github.shadowsocks",
        "io.nekohasekai.sagernet",
        "moe.nb4a",
        "io.nekohasekai.sfa",
        "com.celzero.bravedns",
        "net.mullvad.mullvadvpn",
        "ch.protonvpn.android"
    )

    @Suppress("DEPRECATION")
    suspend fun scanInstalledVpnApps(): List<DiscoveredVpnApp> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val discoveredMap = LinkedHashMap<String, DiscoveredVpnApp>()

        val vpnIntent = Intent("android.net.VpnService")
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentServices(
                vpnIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
            )
        } else {
            pm.queryIntentServices(vpnIntent, PackageManager.GET_META_DATA)
        }

        for (resolveInfo in resolveInfos) {
            val serviceInfo = resolveInfo.serviceInfo ?: continue
            val pkgName = serviceInfo.packageName ?: continue
            if (pkgName == context.packageName || discoveredMap.containsKey(pkgName)) continue

            try {
                val appInfo = serviceInfo.applicationInfo
                val appName = pm.getApplicationLabel(appInfo).toString()
                val icon = pm.getApplicationIcon(appInfo)
                discoveredMap[pkgName] = DiscoveredVpnApp(
                    appName = appName,
                    packageName = pkgName,
                    icon = icon,
                    isOpenSource = openSourcePrefixes.any { pkgName.startsWith(it) },
                    hasVpnServiceComponent = true
                )
            } catch (_: Exception) {
            }
        }

        val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledPackages(
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SERVICES.toLong())
            )
        } else {
            pm.getInstalledPackages(PackageManager.GET_SERVICES)
        }

        for (pkg in packages) {
            val pkgName = pkg.packageName ?: continue
            if (pkgName == context.packageName || discoveredMap.containsKey(pkgName)) continue

            val hasVpnService = pkg.services?.any { serviceInfo ->
                serviceInfo.permission == Manifest.permission.BIND_VPN_SERVICE
            } == true

            if (hasVpnService) {
                try {
                    val appInfo = pkg.applicationInfo ?: continue
                    val appName = pm.getApplicationLabel(appInfo).toString()
                    val icon = pm.getApplicationIcon(appInfo)
                    discoveredMap[pkgName] = DiscoveredVpnApp(
                        appName = appName,
                        packageName = pkgName,
                        icon = icon,
                        isOpenSource = openSourcePrefixes.any { pkgName.startsWith(it) },
                        hasVpnServiceComponent = true
                    )
                } catch (_: Exception) {
                }
            }
        }

        discoveredMap.values.sortedByDescending { it.isOpenSource }
    }
}
