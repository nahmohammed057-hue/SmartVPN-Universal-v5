package com.smartvpn.universal.core.extraction

import android.util.Log

class ExtractionErrorRecovery {
    private val failureLogs = mutableListOf<String>()

    fun recordFailure(layer: ExtractionLayer, error: String) {
        failureLogs.add("Layer ${layer.name}: $error")
        Log.w("SmartVPN-Recovery", "Layer ${layer.name} failed: $error")
    }

    fun getLogs(): List<String> = failureLogs.toList()

    fun clear() {
        failureLogs.clear()
    }

    val recommendation: String
        get() = if (failureLogs.isNotEmpty()) "Trigger manual import" else "Proceed to next layer"
}
