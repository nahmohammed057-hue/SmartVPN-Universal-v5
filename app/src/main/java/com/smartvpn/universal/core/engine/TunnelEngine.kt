package com.smartvpn.universal.core.engine

import com.smartvpn.universal.domain.model.ProtocolType
import com.smartvpn.universal.domain.model.VpnConfig
import kotlinx.coroutines.flow.StateFlow

interface TunnelEngine {
    val tunnelState: StateFlow<TunnelState>
    suspend fun startTunnel(config: VpnConfig, protocol: ProtocolType): Boolean
    suspend fun stopTunnel(): Boolean
    suspend fun getBytesTransferred(): Pair<Long, Long>
}

sealed class TunnelState {
    data object Disconnected : TunnelState()
    data object Connecting : TunnelState()
    data class Connected(val protocol: ProtocolType, val serverIp: String, val pingMs: Int) : TunnelState()
    data class Error(val message: String) : TunnelState()
}
