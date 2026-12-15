package com.smartvpn.universal.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartvpn.universal.core.decision.DecisionManager
import com.smartvpn.universal.core.decision.DecisionState
import com.smartvpn.universal.domain.model.PerformanceProfile
import com.smartvpn.universal.domain.model.ProtocolType
import com.smartvpn.universal.domain.model.ServerNode
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class MainViewModel(
    private val decisionManager: DecisionManager
) : ViewModel() {

    val uiState: StateFlow<DecisionState> = decisionManager.uiState

    fun onMainButtonClicked() {
        viewModelScope.launch {
            if (uiState.value.isConnected) {
                decisionManager.requestDisconnect()
            } else {
                decisionManager.requestOneTapConnect()
            }
        }
    }

    fun onVpnConsentGranted() {
        viewModelScope.launch {
            decisionManager.proceedAfterVpnConsent()
        }
    }

    fun onVpnConsentDenied() {
        decisionManager.onVpnConsentDenied()
    }

    fun importFromUri(uriString: String, onComplete: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = decisionManager.importConfigFromUri(uriString)
            onComplete(ok)
        }
    }

    fun importRawConfig(rawText: String, profileName: String, onComplete: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = decisionManager.importRawConfigText(rawText, profileName)
            onComplete(ok)
        }
    }

    fun importFromUrl(urlString: String, onComplete: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = decisionManager.importFromUrl(urlString)
            onComplete(ok)
        }
    }

    fun copyServerConfig(server: ServerNode, onCopied: (String) -> Unit) {
        viewModelScope.launch {
            val text = decisionManager.getCopyableConfig(server)
            onCopied(text)
        }
    }

    fun switchServer(server: ServerNode) {
        viewModelScope.launch {
            decisionManager.requestServerSwitch(server)
        }
    }

    fun autoSelectBestServer() {
        viewModelScope.launch {
            decisionManager.requestAutoSelectBestServer()
        }
    }

    fun changeProtocol(protocol: ProtocolType) {
        viewModelScope.launch {
            decisionManager.requestProtocolChange(protocol)
        }
    }

    fun setPerformanceProfile(profile: PerformanceProfile) {
        viewModelScope.launch {
            decisionManager.setPerformanceProfile(profile)
        }
    }

    fun toggleKillSwitch(enabled: Boolean) {
        viewModelScope.launch {
            decisionManager.toggleKillSwitch(enabled)
        }
    }

    fun toggleAutoFailover(enabled: Boolean) {
        viewModelScope.launch {
            decisionManager.toggleAutoFailover(enabled)
        }
    }

    fun togglePredictiveCqs(enabled: Boolean) {
        viewModelScope.launch {
            decisionManager.togglePredictiveCqs(enabled)
        }
    }

    fun toggleCellularMtu(enabled: Boolean) {
        viewModelScope.launch {
            decisionManager.toggleCellularMtuOptimization(enabled)
        }
    }

    fun toggleDpiBypass(enabled: Boolean) {
        viewModelScope.launch {
            decisionManager.toggleDpiBypass(enabled)
        }
    }

    fun toggleDataSaver(enabled: Boolean) {
        viewModelScope.launch {
            decisionManager.toggleDataSaver(enabled)
        }
    }

    fun toggleWeakSignalStabilization(enabled: Boolean) {
        viewModelScope.launch {
            decisionManager.toggleWeakSignalStabilization(enabled)
        }
    }

    fun requestShizukuAuthorization() {
        viewModelScope.launch {
            decisionManager.requestShizukuAuthorization()
        }
    }

    fun scanVpnClients() {
        viewModelScope.launch {
            decisionManager.scanVpnClients()
        }
    }

    fun clearError() {
        decisionManager.clearError()
    }

    fun clearInfo() {
        decisionManager.clearInfo()
    }

    fun consumeManualImportTrigger() {
        decisionManager.consumeManualImportTrigger()
    }

    fun refreshTelemetry() {
        decisionManager.refreshTelemetry()
    }

    fun updateExtraTelegramChannels(channelsCsv: String) {
        viewModelScope.launch {
            decisionManager.saveExtraTelegramChannels(channelsCsv)
        }
    }

    fun syncTelegramChannelsNow(force: Boolean = true) {
        viewModelScope.launch {
            decisionManager.refreshTelegramChannelsNow(force = force)
        }
    }
}
