package com.smartvpn.universal.core.network

import android.content.Context
import android.telephony.TelephonyManager

enum class MoroccanCarrier(val label: String) {
    IAM("IAM (Maroc Telecom)"),
    ORANGE("Orange"),
    INWI("inwi"),
    OTHER("أخرى")
}

object CarrierDetector {

    // Morocco MCC is 604. MNC values follow the national operator allocation.
    // Verify against a live SIM before relying on this mapping in production.
    fun detect(context: Context): MoroccanCarrier {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return MoroccanCarrier.OTHER
        val simOperator = tm.simOperator.orEmpty()
        return when (simOperator) {
            "60401" -> MoroccanCarrier.IAM
            "60400" -> MoroccanCarrier.ORANGE
            "60402" -> MoroccanCarrier.INWI
            else -> MoroccanCarrier.OTHER
        }
    }
}
