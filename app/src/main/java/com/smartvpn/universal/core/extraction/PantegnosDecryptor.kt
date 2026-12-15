package com.smartvpn.universal.core.extraction

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.InflaterInputStream

class PantegnosDecryptor {
    fun decryptPayload(payload: ByteArray): String {
        if (payload.isEmpty()) return ""

        val inflatedBytes = tryInflateIfZlib(payload) ?: payload
        val cleaned = StringBuilder(inflatedBytes.size)
        for (b in inflatedBytes) {
            val ch = b.toInt() and 0xFF
            if (ch == 0) {
                cleaned.append('\n')
            } else if (ch == 9 || ch == 10 || ch == 13 || ch >= 32) {
                cleaned.append(ch.toChar())
            }
        }
        return cleaned.toString()
    }

    private fun tryInflateIfZlib(data: ByteArray): ByteArray? {
        if (data.size < 2) return null
        val b0 = data[0].toInt() and 0xFF
        val b1 = data[1].toInt() and 0xFF
        val looksLikeZlib = b0 == 0x78 && (b1 == 0x01 || b1 == 0x5E || b1 == 0x9C || b1 == 0xDA)
        if (!looksLikeZlib) return null
        return try {
            val inflater = InflaterInputStream(ByteArrayInputStream(data))
            val out = ByteArrayOutputStream()
            inflater.copyTo(out)
            out.toByteArray()
        } catch (_: Exception) {
            null
        }
    }
}
