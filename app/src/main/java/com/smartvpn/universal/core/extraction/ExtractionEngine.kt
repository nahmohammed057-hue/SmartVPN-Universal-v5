package com.smartvpn.universal.core.extraction

import com.smartvpn.universal.domain.model.VpnConfig

interface ExtractionEngine {
    suspend fun readClipboardConfigs(): List<VpnConfig>
    suspend fun readClipboardText(): String?
    fun isConfigLike(text: String): Boolean
    suspend fun extractAllConfigs(packageName: String): ExtractedConfigResult
    suspend fun scanAllSharedStorageConfigs(discoveredPackages: List<String> = emptyList()): List<VpnConfig>
    suspend fun verifyWithShizuku(): Boolean
    suspend fun requestShizukuPermission(): Boolean
    suspend fun decryptWithPantegnos(encryptedPayload: ByteArray): String
    suspend fun parseAllFromStorageAccessFramework(uriString: String): List<VpnConfig>
    fun parseRawConfigString(raw: String, source: String): VpnConfig?
    fun parseAllConfigs(raw: String, source: String): List<VpnConfig>
}

sealed class ExtractedConfigResult {
    data class Success(val configs: List<VpnConfig>, val layerUsed: ExtractionLayer) : ExtractedConfigResult()
    data class RequiresUserAction(val intentAction: String, val message: String) : ExtractedConfigResult()
    data class Error(val reason: String) : ExtractedConfigResult()
}

enum class ExtractionLayer {
    CLIPBOARD,
    SHIZUKU_STORAGE,
    FREE_SUBSCRIPTIONS,
    TELEGRAM_CHANNELS,
    OFFICIAL_INTENT,
    STORAGE_ACCESS_FRAMEWORK,
    MANUAL_FALLBACK
}
