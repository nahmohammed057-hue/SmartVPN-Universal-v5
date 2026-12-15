package com.smartvpn.universal.core.engine

import com.smartvpn.universal.domain.model.ServerNode
import com.smartvpn.universal.domain.model.VpnConfig

class KillSwitchManager(private val tunnelEngine: TunnelEngine) {
    fun prepareHotStandby(backupServers: List<ServerNode>): ServerNode? {
        return backupServers.maxByOrNull { it.reputationScore - it.pingMs }
    }

    suspend fun executeAutoHeal(activeServer: ServerNode, backupConfig: VpnConfig): Boolean {
        tunnelEngine.stopTunnel()
        return tunnelEngine.startTunnel(backupConfig, backupConfig.protocol)
    }
}
