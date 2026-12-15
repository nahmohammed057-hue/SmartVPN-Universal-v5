package com.smartvpn.universal.core.extraction

import android.text.Html
import com.smartvpn.universal.core.logging.FileLogger
import com.smartvpn.universal.domain.model.VpnConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL

data class ChannelFetchOutcome(
    val channelName: String,
    val success: Boolean,
    val configs: List<VpnConfig>,
    val fetchedAt: Long
)

data class TelegramBatchResult(
    val outcomes: List<ChannelFetchOutcome>,
    val configs: List<VpnConfig>
)

class FreeSources(
    private val extractionEngine: ExtractionEngine
) {
    companion object {
        const val CACHE_TTL_MS: Long = 6L * 60L * 60L * 1000L
        private const val REQUEST_TIMEOUT_MS = 10_000
        private const val MAX_BODY_CHARS = 512 * 1024
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14)"

        val FREE_SUBSCRIPTION_URLS: List<String> = listOf(
            "https://raw.githubusercontent.com/barry-far/V2ray-Config/main/All_Configs_Sub.txt",
            "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/all_sub.txt",
            "https://raw.githubusercontent.com/ALIILAPRO/v2rayNG-Config/main/sub.txt",
            "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/sub/sub_merge.txt",
            "https://raw.githubusercontent.com/mahdibland/ShadowsocksAggregator/master/sub/sub_merge.txt",
            "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/sub/splitted/vmess.txt",
            "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/sub/splitted/trojan.txt",
            "https://raw.githubusercontent.com/mahdibland/V2RayAggregator/master/sub/splitted/ss.txt",
            "https://raw.githubusercontent.com/peasoft/NoMoreWalls/master/list_raw.txt",
            "https://raw.githubusercontent.com/Pawdroid/Free-servers/main/sub",
            "https://raw.githubusercontent.com/freefq/free/master/v2",
            "https://raw.githubusercontent.com/ermaozi/get_subscribe/main/subscribe/v2ray.txt"
        )

        val DEFAULT_TELEGRAM_CHANNELS: List<String> = listOf(
            "Xui_Tunnel",
            "v2ray_configs_pool",
            "free_v2rayyy",
            "DirectVPN",
            "prrofile_purple",
            "v2rayNG_configs",
            "OutlineVPN",
            "FreeVlessConfig"
        )

        private val MESSAGE_DIV_REGEX = Regex(
            """<div[^>]*class="[^"]*tgme_widget_message_text[^"]*"[^>]*>(.*?)</div>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        )
        private val VMESS_REGEX = Regex("""(vmess://[A-Za-z0-9+/=_-]+)""")
        private val VLESS_REGEX = Regex("""(vless://[A-Za-z0-9_@./:?#&=%+-]+)""")
        private val TROJAN_REGEX = Regex("""(trojan://[A-Za-z0-9_@./:?#&=%+-]+)""")
        private val SS_REGEX = Regex("""(ss://[A-Za-z0-9+/=@.:?#&=%_-]+)""")
        private val SSH_REGEX = Regex("""(ssh://[A-Za-z0-9_@./:?#&=%+-]+)""")
        private val HTTP_REGEX = Regex("""(https?://[a-zA-Z0-9./_%:@&=?+-]+)""")

        fun normalizeChannelName(raw: String): String {
            return raw.trim()
                .removePrefix("https://t.me/s/")
                .removePrefix("http://t.me/s/")
                .removePrefix("https://t.me/")
                .removePrefix("http://t.me/")
                .removePrefix("t.me/s/")
                .removePrefix("t.me/")
                .removePrefix("@")
                .substringBefore('/')
                .substringBefore('?')
                .trim()
        }

        fun parseCommaSeparatedChannels(input: String): List<String> {
            return input.split(",", "\n", ";")
                .map { normalizeChannelName(it) }
                .filter { it.isNotBlank() && it.matches(Regex("""^[A-Za-z0-9_]{3,64}$""")) }
                .distinct()
        }
    }

    suspend fun fetchFreeSubscriptionsParallel(): List<VpnConfig> = coroutineScope {
        val batches = FREE_SUBSCRIPTION_URLS.map { url ->
            async(Dispatchers.IO) {
                val body = withTimeoutOrNull(REQUEST_TIMEOUT_MS.toLong()) {
                    httpGet(url)
                }
                if (body.isNullOrBlank()) {
                    emptyList()
                } else {
                    val sourceTag = runCatching { URL(url).host + URL(url).path.take(24) }.getOrDefault("FreeSub")
                    extractionEngine.parseAllConfigs(body, sourceTag)
                }
            }
        }.awaitAll()

        batches.flatten().distinctBy {
            "${it.protocol}:${it.serverAddress}:${it.port}:${it.rawUri.ifBlank { it.rawConfigText }}"
        }
    }

    suspend fun fetchChannelsParallel(channels: List<String>): TelegramBatchResult = coroutineScope {
        val normalized = channels.map { normalizeChannelName(it) }.filter { it.isNotBlank() }.distinct()
        val outcomes = normalized.map { channel ->
            async(Dispatchers.IO) {
                fetchSingleChannel(channel)
            }
        }.awaitAll()

        val combined = outcomes
            .flatMap { it.configs }
            .distinctBy { "${it.protocol}:${it.serverAddress}:${it.port}:${it.rawUri.ifBlank { it.rawConfigText }}" }

        TelegramBatchResult(outcomes = outcomes, configs = combined)
    }

    suspend fun fetchSingleChannel(channelName: String): ChannelFetchOutcome = withContext(Dispatchers.IO) {
        val cleanChannel = normalizeChannelName(channelName)
        if (cleanChannel.isBlank()) {
            return@withContext ChannelFetchOutcome(channelName, false, emptyList(), System.currentTimeMillis())
        }

        val url = "https://t.me/s/$cleanChannel"
        val html = withTimeoutOrNull(REQUEST_TIMEOUT_MS.toLong()) {
            httpGet(url)
        }

        if (html.isNullOrBlank()) {
            return@withContext ChannelFetchOutcome(cleanChannel, false, emptyList(), 0L)
        }

        val messageTexts = extractMessageTexts(html)
        val combinedMessages = if (messageTexts.isNotEmpty()) {
            messageTexts.joinToString("\n")
        } else {
            html
        }

        val extractedPayloads = mutableListOf<String>()
        listOf(VMESS_REGEX, VLESS_REGEX, TROJAN_REGEX, SS_REGEX, SSH_REGEX).forEach { regex ->
            regex.findAll(combinedMessages).forEach { match ->
                extractedPayloads.add(match.value)
            }
        }

        if (combinedMessages.contains("[Interface]") && combinedMessages.contains("[Peer]")) {
            extractedPayloads.add(combinedMessages)
        }
        if (combinedMessages.contains("dev tun") && combinedMessages.contains("remote ")) {
            extractedPayloads.add(combinedMessages)
        }

        val subUrls = HTTP_REGEX.findAll(combinedMessages)
            .map { it.value.trimEnd('.', ',', ')', ']', ';') }
            .filter { link ->
                val lower = link.lowercase()
                !lower.contains("://t.me/") &&
                    !lower.contains("://telegram.me/") &&
                    !lower.contains("://telegram.org/") &&
                    !lower.endsWith(".png") &&
                    !lower.endsWith(".jpg") &&
                    !lower.endsWith(".jpeg") &&
                    !lower.endsWith(".mp4")
            }
            .distinct()
            .take(5)
            .toList()

        if (subUrls.isNotEmpty()) {
            val fetchedSubs = coroutineScope {
                subUrls.map { subUrl ->
                    async(Dispatchers.IO) {
                        withTimeoutOrNull(REQUEST_TIMEOUT_MS.toLong()) {
                            httpGet(subUrl)
                        }
                    }
                }.awaitAll()
            }
            fetchedSubs.filterNotNull().forEach { body ->
                if (body.isNotBlank()) {
                    extractedPayloads.add(body)
                }
            }
        }

        val parsedConfigs = extractionEngine
            .parseAllConfigs(extractedPayloads.joinToString("\n"), "t.me/$cleanChannel")
            .distinctBy { "${it.protocol}:${it.serverAddress}:${it.port}:${it.rawUri.ifBlank { it.rawConfigText }}" }

        ChannelFetchOutcome(
            channelName = cleanChannel,
            success = true,
            configs = parsedConfigs,
            fetchedAt = System.currentTimeMillis()
        )
    }

    private fun extractMessageTexts(html: String): List<String> {
        val texts = mutableListOf<String>()
        MESSAGE_DIV_REGEX.findAll(html).forEach { match ->
            val rawInner = match.groupValues.getOrNull(1).orEmpty()
            if (rawInner.isNotBlank()) {
                val withBreaks = rawInner
                    .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
                    .replace(Regex("""<(?:pre|code)\b[^>]*>""", RegexOption.IGNORE_CASE), "\n")
                    .replace(Regex("""</(?:p|pre|code)>""", RegexOption.IGNORE_CASE), "\n")
                val plain = Html.fromHtml(withBreaks, Html.FROM_HTML_MODE_LEGACY)
                    .toString()
                    .trim()
                if (plain.isNotBlank()) {
                    texts.add(plain)
                }
            }
        }
        return texts
    }

    private fun httpGet(targetUrl: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = REQUEST_TIMEOUT_MS
                readTimeout = REQUEST_TIMEOUT_MS
                requestMethod = "GET"
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "text/html,text/plain,application/json,*/*")
            }
            val code = conn.responseCode
            if (code in 200..299) {
                val reader = conn.inputStream.bufferedReader(Charsets.UTF_8)
                val sb = StringBuilder()
                val buf = CharArray(8192)
                var total = 0
                while (total < MAX_BODY_CHARS) {
                    val read = reader.read(buf, 0, minOf(buf.size, MAX_BODY_CHARS - total))
                    if (read <= 0) break
                    sb.appendRange(buf, 0, read)
                    total += read
                }
                val body = sb.toString()
                FileLogger.logFetch(targetUrl, code, body.take(200))
                body
            } else {
                FileLogger.logFetch(targetUrl, code, "HTTP_ERROR")
                null
            }
        } catch (e: Exception) {
            FileLogger.logFetch(targetUrl, -1, e.localizedMessage ?: "Exception")
            null
        } finally {
            conn?.disconnect()
        }
    }
}
