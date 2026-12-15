package com.smartvpn.universal.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.regex.Pattern

class SmartDnsManager {
    private val resolvers = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9")

    suspend fun getFastestResolver(): String = withContext(Dispatchers.IO) {
        val results = resolvers.map { ip ->
            async {
                val latency = measurePing(ip) ?: Int.MAX_VALUE
                ip to latency
            }
        }.awaitAll()

        results.minByOrNull { it.second }?.first ?: "1.1.1.1"
    }

    fun getDohUrlForResolver(resolverIp: String): String {
        return when (resolverIp) {
            "8.8.8.8" -> "https://dns.google/dns-query"
            "9.9.9.9" -> "https://dns.quad9.net/dns-query"
            else -> "https://cloudflare-dns.com/dns-query"
        }
    }

    fun getDotHostForResolver(resolverIp: String): String {
        return when (resolverIp) {
            "8.8.8.8" -> "dns.google"
            "9.9.9.9" -> "dns.quad9.net"
            else -> "one.one.one.one"
        }
    }

    private fun measurePing(host: String): Int? {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("ping", "-c", "1", "-W", "2", host))
            val reader = BufferedReader(InputStreamReader(process.inputStream))
            var line: String?
            var latency: Int? = null
            val pattern = Pattern.compile("""time[=<](\d+\.?\d*)\s*ms""")

            while (reader.readLine().also { line = it } != null) {
                val matcher = pattern.matcher(line ?: "")
                if (matcher.find()) {
                    latency = matcher.group(1)?.toFloatOrNull()?.toInt()
                    break
                }
            }
            process.waitFor()
            latency
        } catch (_: Exception) {
            null
        }
    }
}
