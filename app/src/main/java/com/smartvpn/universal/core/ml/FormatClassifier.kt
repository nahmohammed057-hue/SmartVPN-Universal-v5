package com.smartvpn.universal.core.ml

import com.smartvpn.universal.domain.model.ProtocolType

interface FormatClassifier {
    suspend fun initializeModel(): Boolean
    suspend fun classifyFormat(rawData: String): ClassificationResult
    suspend fun close()
}

data class ClassificationResult(
    val detectedProtocol: ProtocolType,
    val confidenceScore: Float,
    val parsedParameters: Map<String, String>
)
