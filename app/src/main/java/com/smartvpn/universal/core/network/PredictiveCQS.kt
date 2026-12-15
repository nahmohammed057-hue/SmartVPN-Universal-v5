package com.smartvpn.universal.core.network

import java.util.LinkedList

class PredictiveCQS(private val windowSize: Int = 10) {

    private val jitterHistory = LinkedList<Int>()
    private val lossHistory = LinkedList<Float>()

    @Synchronized
    fun recordMetric(jitter: Int, packetLoss: Float): CQSAssessment {
        if (jitterHistory.size >= windowSize) jitterHistory.removeFirst()
        if (lossHistory.size >= windowSize) lossHistory.removeFirst()

        jitterHistory.add(jitter)
        lossHistory.add(packetLoss)

        val avgJitter = jitterHistory.average()
        val avgLoss = lossHistory.average()

        val score = calculateScore(avgJitter, avgLoss)
        val trend = when {
            avgJitter > 40.0 || avgLoss > 5.0 -> CQSTrend.CRITICAL
            avgJitter > 25.0 || avgLoss > 1.5 -> CQSTrend.DEGRADING
            else -> CQSTrend.STABLE
        }

        return CQSAssessment(score = score.toFloat(), trend = trend)
    }

    private fun calculateScore(avgJitter: Double, avgLoss: Double): Double {
        val baseScore = 100.0 - (avgJitter * 1.5) - (avgLoss * 10.0)
        return baseScore.coerceIn(0.0, 100.0)
    }
}

data class CQSAssessment(
    val score: Float,
    val trend: CQSTrend
)

enum class CQSTrend {
    STABLE,
    DEGRADING,
    CRITICAL
}
