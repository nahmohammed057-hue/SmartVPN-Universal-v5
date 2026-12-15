package com.smartvpn.universal.core.decision

import com.smartvpn.universal.domain.model.PerformanceProfile
import com.smartvpn.universal.domain.model.ProtocolType
import com.smartvpn.universal.domain.model.ServerNode
import kotlinx.coroutines.flow.StateFlow

interface DecisionManager {
    val uiState: StateFlow<DecisionState>

    suspend fun requestOneTapConnect()
    suspend fun proceedAfterVpnConsent()
    fun onVpnConsentDenied()
    suspend fun requestDisconnect()

    suspend fun importConfigFromUri(uriString: String): Boolean
    suspend fun importRawConfigText(rawText: String, profileName: String): Boolean
    suspend fun importFromUrl(urlString: String): Boolean
    suspend fun getCopyableConfig(server: ServerNode): String

    suspend fun requestServerSwitch(server: ServerNode)
    suspend fun requestAutoSelectBestServer()
    suspend fun requestProtocolChange(protocol: ProtocolType)
    suspend fun setPerformanceProfile(profile: PerformanceProfile)

    suspend fun toggleKillSwitch(enabled: Boolean)
    suspend fun toggleAutoFailover(enabled: Boolean)
    suspend fun togglePredictiveCqs(enabled: Boolean)
    suspend fun toggleCellularMtuOptimization(enabled: Boolean)
    suspend fun toggleDpiBypass(enabled: Boolean)
    suspend fun toggleDataSaver(enabled: Boolean)
    suspend fun toggleWeakSignalStabilization(enabled: Boolean)

    suspend fun scanVpnClients()
    suspend fun requestShizukuAuthorization()
    suspend fun saveExtraTelegramChannels(channelsCsv: String)
    suspend fun refreshTelegramChannelsNow(force: Boolean = false): Int
    fun consumeManualImportTrigger()
    fun clearError()
    fun clearInfo()
    fun refreshTelemetry()
    fun getCurrentState(): DecisionState
}
