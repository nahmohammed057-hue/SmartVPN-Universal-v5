package com.smartvpn.universal.core.extraction

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.Base64
import com.smartvpn.universal.core.logging.FileLogger
import com.smartvpn.universal.domain.model.ProtocolType
import com.smartvpn.universal.domain.model.VpnConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.regex.Pattern

class ExtractionEngineImpl(
    private val context: Context,
    private val shizukuExtractor: ShizukuExtractor,
    private val pantegnosDecryptor: PantegnosDecryptor
) : ExtractionEngine {

    override suspend fun readClipboardText(): String? {
        val systemClip = withContext(Dispatchers.Main) {
            try {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cm.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    clip.getItemAt(0).coerceToText(context)?.toString()?.trim()
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
        }
        if (!systemClip.isNullOrBlank()) return systemClip
        return withContext(Dispatchers.IO) {
            shizukuExtractor.readClipboardViaShell()
        }
    }

    override suspend fun readClipboardConfigs(): List<VpnConfig> {
        val text = readClipboardText() ?: return emptyList()
        if (!isConfigLike(text)) return emptyList()
        return parseAllConfigs(text, "Clipboard")
    }

    override fun isConfigLike(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isBlank()) return false

        val hasNoise = trimmed.contains("starting socks local", ignoreCase = true) ||
            trimmed.contains("socks local listen", ignoreCase = true) ||
            trimmed.contains("smartvpn.log", ignoreCase = true)
        val hasSchemeUri = URI_DETECT_REGEX.containsMatchIn(trimmed)
        val hasWireGuard = trimmed.contains("[Interface]") && trimmed.contains("[Peer]")
        val hasOpenVpn = trimmed.contains("dev tun") && trimmed.contains("remote ")
        val hasJsonHost = (trimmed.startsWith("{") || trimmed.startsWith("[")) &&
            (trimmed.contains("sshHost") || trimmed.contains("serverAddress") || trimmed.contains("\"add\"") || trimmed.contains("\"server\""))
        val hasSocks5WordOnly = trimmed.contains("SOCKS5") && !hasSchemeUri && !hasWireGuard && !hasOpenVpn && !hasJsonHost

        if ((hasNoise && !hasSchemeUri && !hasWireGuard && !hasOpenVpn) || hasSocks5WordOnly) {
            return false
        }

        if (hasSchemeUri || hasWireGuard || hasOpenVpn || hasJsonHost) {
            return true
        }

        val decoded = tryDecodeSubscriptionBase64(trimmed)
        if (decoded != trimmed) {
            return URI_DETECT_REGEX.containsMatchIn(decoded) ||
                (decoded.contains("[Interface]") && decoded.contains("[Peer]")) ||
                (decoded.contains("dev tun") && decoded.contains("remote "))
        }
        return false
    }

    override suspend fun extractAllConfigs(packageName: String): ExtractedConfigResult = withContext(Dispatchers.IO) {
        val exportIntent = Intent("com.smartvpn.universal.ACTION_EXPORT_CONFIG").apply {
            setPackage(packageName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val receivers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.queryIntentActivities(
                exportIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentActivities(exportIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        if (receivers.isNotEmpty()) {
            return@withContext ExtractedConfigResult.RequiresUserAction(
                intentAction = exportIntent.action ?: "ACTION_EXPORT_CONFIG",
                message = "Target app supports direct configuration export."
            )
        }

        try {
            val storageConfigs = scanAllSharedStorageConfigs(listOf(packageName))
            if (storageConfigs.isNotEmpty()) {
                val layer = if (verifyWithShizuku()) ExtractionLayer.SHIZUKU_STORAGE else ExtractionLayer.STORAGE_ACCESS_FRAMEWORK
                return@withContext ExtractedConfigResult.Success(storageConfigs, layer)
            }
        } catch (_: Exception) {
        }

        ExtractedConfigResult.Error(
            "No readable storage configs found for $packageName."
        )
    }

    override suspend fun scanAllSharedStorageConfigs(discoveredPackages: List<String>): List<VpnConfig> = withContext(Dispatchers.IO) {
        val collected = mutableListOf<VpnConfig>()
        val supportedExts = setOf("conf", "ovpn", "json", "xu", "xut", "txt")

        @Suppress("DEPRECATION")
        val externalRoot = Environment.getExternalStorageDirectory()
        @Suppress("DEPRECATION")
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)

        val candidateDirs = mutableListOf<File>()
        if (downloadsDir != null) {
            candidateDirs.add(downloadsDir)
            candidateDirs.add(File(downloadsDir, "WireGuard"))
            candidateDirs.add(File(downloadsDir, "OpenVPN"))
            candidateDirs.add(File(downloadsDir, "XUTunnel"))
        }
        if (externalRoot != null) {
            for (pkg in discoveredPackages) {
                candidateDirs.add(File(externalRoot, "Android/data/$pkg"))
                candidateDirs.add(File(externalRoot, "Android/media/$pkg"))
            }
        }

        for (dir in candidateDirs) {
            if (!dir.exists() || !dir.isDirectory) continue
            scanDirRecursive(dir, depth = 0, maxDepth = 2, supportedExts = supportedExts, out = collected)
        }

        if (verifyWithShizuku()) {
            val shizukuFiles = shizukuExtractor.scanStorageFilesViaShizuku(discoveredPackages)
            for ((fileName, rawBytes) in shizukuFiles) {
                val decodedText = pantegnosDecryptor.decryptPayload(rawBytes)
                collected.addAll(parseAllConfigs(decodedText, fileName))
            }
        }

        collected.distinctBy { "${it.protocol}:${it.serverAddress}:${it.port}:${it.publicKey ?: it.rawUri.ifBlank { it.rawConfigText }}" }
    }

    private fun scanDirRecursive(
        dir: File,
        depth: Int,
        maxDepth: Int,
        supportedExts: Set<String>,
        out: MutableList<VpnConfig>
    ) {
        if (depth > maxDepth) return
        val files = dir.listFiles() ?: return
        for (file in files) {
            if (file.isDirectory) {
                scanDirRecursive(file, depth + 1, maxDepth, supportedExts, out)
            } else if (file.isFile && supportedExts.contains(file.extension.lowercase())) {
                try {
                    val decoded = pantegnosDecryptor.decryptPayload(file.readBytes())
                    out.addAll(parseAllConfigs(decoded, file.nameWithoutExtension))
                } catch (_: Exception) {
                }
            }
        }
    }

    override suspend fun verifyWithShizuku(): Boolean = withContext(Dispatchers.IO) {
        shizukuExtractor.isShizukuAvailable()
    }

    override suspend fun requestShizukuPermission(): Boolean = withContext(Dispatchers.IO) {
        shizukuExtractor.requestShizukuPermission()
    }

    override suspend fun decryptWithPantegnos(encryptedPayload: ByteArray): String = withContext(Dispatchers.IO) {
        pantegnosDecryptor.decryptPayload(encryptedPayload)
    }

    override suspend fun parseAllFromStorageAccessFramework(uriString: String): List<VpnConfig> = withContext(Dispatchers.IO) {
        try {
            val uri = Uri.parse(uriString)
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                val rawBytes = inputStream.readBytes()
                val content = pantegnosDecryptor.decryptPayload(rawBytes)
                val label = uri.lastPathSegment?.substringAfterLast('/') ?: "SAF Import"
                return@withContext parseAllConfigs(content, label)
            }
        } catch (_: Exception) {
        }
        emptyList()
    }

    override fun parseRawConfigString(raw: String, source: String): VpnConfig? {
        return parseAllConfigs(raw, source).firstOrNull()
    }

    override fun parseAllConfigs(raw: String, source: String): List<VpnConfig> {
        val cleaned = raw.trim()
        if (cleaned.isBlank()) return emptyList()

        val expandedText = tryDecodeSubscriptionBase64(cleaned)
        val results = mutableListOf<VpnConfig>()

        val candidateUris = LinkedHashSet<String>()
        URI_DETECT_REGEX.findAll(expandedText).forEach { match ->
            candidateUris.add(match.value.trim().trimEnd(',', '.', ';', ')', ']', '"', '\''))
        }
        expandedText.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.forEach { line ->
            if (line.startsWith("vmess://", true) ||
                line.startsWith("vless://", true) ||
                line.startsWith("trojan://", true) ||
                line.startsWith("ss://", true) ||
                line.startsWith("ssh://", true)
            ) {
                candidateUris.add(line)
            }
        }

        var uriIndex = 1
        for (line in candidateUris) {
            when {
                line.startsWith("ssh://", ignoreCase = true) -> parseSshUri(line, "$source SSH #$uriIndex")?.let {
                    results.add(it); uriIndex++
                }
                line.startsWith("vmess://", ignoreCase = true) -> parseVmessUri(line, "$source #$uriIndex")?.let {
                    results.add(it); uriIndex++
                }
                line.startsWith("vless://", ignoreCase = true) -> parseVlessUri(line, "$source #$uriIndex")?.let {
                    results.add(it); uriIndex++
                }
                line.startsWith("trojan://", ignoreCase = true) -> parseTrojanUri(line, "$source #$uriIndex")?.let {
                    results.add(it); uriIndex++
                }
                line.startsWith("ss://", ignoreCase = true) -> parseShadowsocksUri(line, "$source #$uriIndex")?.let {
                    results.add(it); uriIndex++
                }
            }
        }

        val wgBlocks = expandedText.split(Regex("""(?m)(?=^\[Interface\])"""))
        var wgIndex = 1
        for (block in wgBlocks) {
            val trimmedBlock = block.trim()
            if (trimmedBlock.contains("[Interface]") && trimmedBlock.contains("[Peer]")) {
                parseWireGuardBlock(trimmedBlock, if (wgBlocks.size > 1) "$source #$wgIndex" else source)?.let {
                    results.add(it)
                    wgIndex++
                }
            }
        }

        if (expandedText.contains("dev tun") || expandedText.contains("remote ")) {
            parseOpenVpnBlock(expandedText, source)?.let { results.add(it) }
        }

        if (expandedText.startsWith("{") || expandedText.startsWith("[")) {
            parseJsonConfigs(expandedText, source).forEach { results.add(it) }
        }

        val distinct = results.distinctBy {
            "${it.protocol}:${it.serverAddress}:${it.port}:${it.publicKey ?: it.rawUri.ifBlank { it.rawConfigText }}"
        }
        FileLogger.logParse(source, distinct.size)
        return distinct
    }

    private fun stableConfigId(seed: String): String {
        return UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()
    }

    private fun tryDecodeSubscriptionBase64(input: String): String {
        if (input.contains("[Interface]") ||
            input.contains("ssh://", ignoreCase = true) ||
            input.contains("vmess://", ignoreCase = true) ||
            input.contains("vless://", ignoreCase = true) ||
            input.contains("trojan://", ignoreCase = true) ||
            input.contains("ss://", ignoreCase = true) ||
            input.contains("dev tun") ||
            input.trimStart().startsWith("{") ||
            input.trimStart().startsWith("[")
        ) {
            return input
        }
        return try {
            val compact = input.replace(Regex("""\s+"""), "")
            val padded = compact + "=".repeat((4 - compact.length % 4) % 4)
            val decoded = String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
            if (decoded.contains("://") || decoded.contains("[Interface]") || decoded.contains("dev tun") || decoded.contains("{")) {
                decoded
            } else {
                input
            }
        } catch (_: Exception) {
            input
        }
    }

    private fun parseSshUri(uri: String, source: String): VpnConfig? {
        return try {
            val parsed = Uri.parse(uri)
            val host = parsed.host?.trim().orEmpty()
            val port = if (parsed.port > 0) parsed.port else 22
            if (host.isBlank() || port !in 1..65535) return null
            val userInfo = parsed.userInfo.orEmpty()
            val username = userInfo.substringBefore(':').ifBlank { "root" }
            val password = if (userInfo.contains(':')) userInfo.substringAfter(':') else ""
            val proxy = parsed.getQueryParameter("proxy").orEmpty()
            val proxyHost = proxy.substringBefore(':', "")
            val proxyPort = proxy.substringAfter(':', "").toIntOrNull() ?: 80
            val payload = parsed.getQueryParameter("payload").orEmpty()
            val sni = parsed.getQueryParameter("sni").orEmpty()

            VpnConfig(
                id = stableConfigId("SSH:$host:$port:$username"),
                name = parsed.fragment?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.decode(it) }.getOrDefault(it) } ?: source,
                serverAddress = host,
                port = port,
                protocol = ProtocolType.SSH,
                rawUri = uri,
                rawConfigText = uri,
                customSnippets = buildMap {
                    put("sshUser", username)
                    put("sshPass", password)
                    if (payload.isNotBlank()) put("payload", payload)
                    if (sni.isNotBlank()) put("sni", sni)
                    if (proxyHost.isNotBlank()) {
                        put("proxyHost", proxyHost)
                        put("proxyPort", proxyPort.toString())
                    }
                }
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseJsonConfigs(rawJson: String, source: String): List<VpnConfig> {
        val out = mutableListOf<VpnConfig>()
        try {
            val trimmed = rawJson.trim()
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { obj ->
                        parseSingleJsonObject(obj, "$source #${i + 1}")?.let { out.add(it) }
                    }
                }
            } else if (trimmed.startsWith("{")) {
                val root = JSONObject(trimmed)
                val serversArr = root.optJSONArray("servers") ?: root.optJSONArray("configs")
                if (serversArr != null) {
                    for (i in 0 until serversArr.length()) {
                        serversArr.optJSONObject(i)?.let { obj ->
                            parseSingleJsonObject(obj, "$source #${i + 1}")?.let { out.add(it) }
                        }
                    }
                } else {
                    parseSingleJsonObject(root, source)?.let { out.add(it) }
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun parseSingleJsonObject(obj: JSONObject, source: String): VpnConfig? {
        val ovpnRaw = obj.optString("ovpn", obj.optString("openvpn", "")).trim()
        if (ovpnRaw.contains("remote ") && ovpnRaw.contains("dev tun")) {
            return parseOpenVpnBlock(ovpnRaw, obj.optString("name", source).ifBlank { source })
        }

        val host = obj.optString(
            "sshHost",
            obj.optString("host", obj.optString("server", obj.optString("serverAddress", "")))
        ).trim()
        if (host.isBlank()) return null

        val port = obj.optInt(
            "sshPort",
            obj.optInt("port", obj.optInt("serverPort", 22))
        ).takeIf { it in 1..65535 } ?: 22

        val user = obj.optString("username", obj.optString("user", obj.optString("sshUser", ""))).trim()
        val pass = obj.optString("password", obj.optString("pass", obj.optString("sshPass", ""))).trim()
        val payload = obj.optString("payload", obj.optString("customPayload", "")).trim()
        val sni = obj.optString("sni", obj.optString("sslSni", "")).trim()
        val proxyHost = obj.optString("proxyHost", obj.optString("proxy", "")).trim()
        val proxyPort = obj.optInt("proxyPort", 80)
        val name = obj.optString("name", obj.optString("remarks", source)).ifBlank { host }

        val protoRaw = obj.optString("protocol", "").uppercase()
        val protocol = when {
            protoRaw.contains("SSH") || user.isNotBlank() || payload.isNotBlank() -> ProtocolType.SSH
            protoRaw.contains("OVPN") || protoRaw.contains("OPENVPN") -> ProtocolType.OPENVPN
            protoRaw.contains("WG") || protoRaw.contains("WIREGUARD") -> ProtocolType.WIREGUARD
            protoRaw.contains("VLESS") -> ProtocolType.VLESS
            protoRaw.contains("V2RAY") || protoRaw.contains("VMESS") -> ProtocolType.VMESS
            protoRaw.contains("TROJAN") -> ProtocolType.TROJAN
            protoRaw.contains("SHADOW") -> ProtocolType.SHADOWSOCKS
            else -> ProtocolType.SSH
        }

        return VpnConfig(
            id = stableConfigId("${protocol.name}:$host:$port:$name"),
            name = name,
            serverAddress = host,
            port = port,
            protocol = protocol,
            rawUri = obj.optString("uri", ""),
            rawConfigText = obj.toString(2),
            customSnippets = buildMap {
                if (user.isNotBlank()) put("sshUser", user)
                if (pass.isNotBlank()) put("sshPass", pass)
                if (payload.isNotBlank()) put("payload", payload)
                if (sni.isNotBlank()) put("sni", sni)
                if (proxyHost.isNotBlank()) {
                    put("proxyHost", proxyHost)
                    put("proxyPort", proxyPort.toString())
                }
            }
        )
    }

    private fun parseWireGuardBlock(block: String, source: String): VpnConfig? {
        val privKeyMatcher = Pattern.compile("""PrivateKey\s*=\s*([^\r\n]+)""").matcher(block)
        val pubKeyMatcher = Pattern.compile("""PublicKey\s*=\s*([^\r\n]+)""").matcher(block)
        val endpointMatcher = Pattern.compile("""Endpoint\s*=\s*\[?([^\]\s:]+)\]?:(\d+)""").matcher(block)
        val addressMatcher = Pattern.compile("""Address\s*=\s*([^,\r\n]+)""").matcher(block)
        val dnsMatcher = Pattern.compile("""DNS\s*=\s*([^\r\n]+)""").matcher(block)

        if (!privKeyMatcher.find() || !pubKeyMatcher.find() || !endpointMatcher.find()) return null

        val privateKey = privKeyMatcher.group(1)?.trim()
        val publicKey = pubKeyMatcher.group(1)?.trim()
        val serverAddress = endpointMatcher.group(1)?.trim()
        val port = endpointMatcher.group(2)?.toIntOrNull()
        val clientIp = if (addressMatcher.find()) addressMatcher.group(1)?.trim() else "10.0.0.2/24"
        val dnsList = if (dnsMatcher.find()) {
            dnsMatcher.group(1)?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() } ?: listOf("1.1.1.1")
        } else {
            listOf("1.1.1.1", "8.8.8.8")
        }

        if (privateKey.isNullOrBlank() || publicKey.isNullOrBlank() ||
            serverAddress.isNullOrBlank() || port == null || port !in 1..65535
        ) {
            return null
        }

        return VpnConfig(
            id = stableConfigId("WG:$serverAddress:$port:$publicKey"),
            name = source.ifBlank { serverAddress },
            serverAddress = serverAddress,
            port = port,
            protocol = ProtocolType.WIREGUARD,
            privateKey = privateKey,
            publicKey = publicKey,
            clientIp = clientIp,
            dnsServers = dnsList,
            rawUri = "",
            rawConfigText = block
        )
    }

    private fun parseOpenVpnBlock(block: String, source: String): VpnConfig? {
        val remoteMatcher = Pattern.compile("""^\s*remote\s+([^\s]+)\s+(\d+)""", Pattern.MULTILINE).matcher(block)
        if (!remoteMatcher.find()) return null
        val host = remoteMatcher.group(1)?.trim()
        val port = remoteMatcher.group(2)?.toIntOrNull() ?: 1194
        if (host.isNullOrBlank()) return null

        return VpnConfig(
            id = stableConfigId("OVPN:$host:$port"),
            name = source.ifBlank { "OpenVPN ($host)" },
            serverAddress = host,
            port = port,
            protocol = ProtocolType.OPENVPN,
            rawUri = "",
            rawConfigText = block,
            customSnippets = mapOf("rawConfig" to block)
        )
    }

    private fun parseVmessUri(uri: String, source: String): VpnConfig? {
        return try {
            val rawBody = uri.removePrefix("vmess://").trim()
            val padded = rawBody + "=".repeat((4 - rawBody.length % 4) % 4)
            val decodedJson = String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
            val json = JSONObject(decodedJson)
            val serverAddress = json.optString("add", "").trim()
            val port = json.optInt("port", json.optString("port", "0").toIntOrNull() ?: 0)
            val uuid = json.optString("id", "").trim()
            if (serverAddress.isBlank() || port !in 1..65535 || uuid.isBlank()) return null

            VpnConfig(
                id = stableConfigId("VMESS:$serverAddress:$port:$uuid"),
                name = json.optString("ps", source).ifBlank { serverAddress },
                serverAddress = serverAddress,
                port = port,
                protocol = ProtocolType.VMESS,
                rawUri = uri,
                rawConfigText = uri,
                customSnippets = buildMap {
                    put("uuid", uuid)
                    put("aid", json.optInt("aid", 0).toString())
                    put("scy", json.optString("scy", "auto"))
                    put("net", json.optString("net", "tcp"))
                    put("type", json.optString("type", "none"))
                    put("host", json.optString("host", ""))
                    put("path", json.optString("path", ""))
                    put("tls", json.optString("tls", ""))
                    put("sni", json.optString("sni", ""))
                    put("fp", json.optString("fp", ""))
                    put("alpn", json.optString("alpn", ""))
                }
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseVlessUri(uri: String, source: String): VpnConfig? {
        return try {
            val parsed = Uri.parse(uri)
            val host = parsed.host?.trim().orEmpty()
            val port = parsed.port
            val uuid = parsed.userInfo?.trim().orEmpty()
            if (host.isBlank() || port !in 1..65535 || uuid.isBlank()) return null

            val security = parsed.getQueryParameter("security").orEmpty().ifBlank { "none" }
            val netType = parsed.getQueryParameter("type").orEmpty().ifBlank { "tcp" }
            val sni = parsed.getQueryParameter("sni").orEmpty()
            val label = parsed.fragment?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
                ?: source.ifBlank { host }

            VpnConfig(
                id = stableConfigId("VLESS:$host:$port:$uuid"),
                name = label,
                serverAddress = host,
                port = port,
                protocol = ProtocolType.VLESS,
                rawUri = uri,
                rawConfigText = uri,
                customSnippets = buildMap {
                    put("uuid", uuid)
                    put("security", security)
                    put("type", netType)
                    put("encryption", parsed.getQueryParameter("encryption").orEmpty().ifBlank { "none" })
                    put("sni", sni)
                    put("fp", parsed.getQueryParameter("fp").orEmpty())
                    put("pbk", parsed.getQueryParameter("pbk").orEmpty())
                    put("sid", parsed.getQueryParameter("sid").orEmpty())
                    put("spx", parsed.getQueryParameter("spx").orEmpty())
                    put("flow", parsed.getQueryParameter("flow").orEmpty())
                    put("path", parsed.getQueryParameter("path").orEmpty())
                    put("host", parsed.getQueryParameter("host").orEmpty())
                    put("serviceName", parsed.getQueryParameter("serviceName").orEmpty())
                    put("alpn", parsed.getQueryParameter("alpn").orEmpty())
                    put("headerType", parsed.getQueryParameter("headerType").orEmpty())
                }
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseTrojanUri(uri: String, source: String): VpnConfig? {
        return try {
            val parsed = Uri.parse(uri)
            val host = parsed.host?.trim().orEmpty()
            val port = if (parsed.port > 0) parsed.port else 443
            val password = parsed.userInfo?.trim().orEmpty()
            if (host.isBlank() || port !in 1..65535 || password.isBlank()) return null
            val label = parsed.fragment?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
                ?: source.ifBlank { host }

            VpnConfig(
                id = stableConfigId("TROJAN:$host:$port:$password"),
                name = label,
                serverAddress = host,
                port = port,
                protocol = ProtocolType.TROJAN,
                rawUri = uri,
                rawConfigText = uri,
                customSnippets = buildMap {
                    put("password", password)
                    put("security", parsed.getQueryParameter("security").orEmpty().ifBlank { "tls" })
                    put("type", parsed.getQueryParameter("type").orEmpty().ifBlank { "tcp" })
                    put("sni", parsed.getQueryParameter("sni").orEmpty())
                    put("fp", parsed.getQueryParameter("fp").orEmpty())
                    put("path", parsed.getQueryParameter("path").orEmpty())
                    put("host", parsed.getQueryParameter("host").orEmpty())
                    put("serviceName", parsed.getQueryParameter("serviceName").orEmpty())
                    put("alpn", parsed.getQueryParameter("alpn").orEmpty())
                }
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseShadowsocksUri(uri: String, source: String): VpnConfig? {
        return try {
            val parsed = Uri.parse(uri)
            val directHost = parsed.host?.trim()
            val directPort = parsed.port
            if (!directHost.isNullOrBlank() && directPort in 1..65535) {
                val userRaw = parsed.userInfo.orEmpty()
                val creds = if (userRaw.contains(':')) {
                    userRaw
                } else {
                    val padded = userRaw + "=".repeat((4 - userRaw.length % 4) % 4)
                    runCatching {
                        String(Base64.decode(padded, Base64.URL_SAFE or Base64.DEFAULT), Charsets.UTF_8)
                    }.getOrDefault(userRaw)
                }
                val method = creds.substringBefore(':', "aes-256-gcm")
                val password = creds.substringAfter(':', "")
                val label = parsed.fragment?.takeIf { it.isNotBlank() }?.let { runCatching { Uri.decode(it) }.getOrDefault(it) }
                    ?: source.ifBlank { directHost }

                return VpnConfig(
                    id = stableConfigId("SS:$directHost:$directPort:$method"),
                    name = label,
                    serverAddress = directHost,
                    port = directPort,
                    protocol = ProtocolType.SHADOWSOCKS,
                    rawUri = uri,
                    rawConfigText = uri,
                    customSnippets = mapOf("method" to method, "password" to password)
                )
            }

            val body = uri.removePrefix("ss://").substringBefore('#').substringBefore('?')
            val fragmentTag = uri.substringAfter('#', "").takeIf { it.isNotBlank() }?.let { Uri.decode(it) }
            val padded = body + "=".repeat((4 - body.length % 4) % 4)
            val decoded = String(Base64.decode(padded, Base64.URL_SAFE or Base64.DEFAULT), Charsets.UTF_8)
            val credPart = decoded.substringBeforeLast('@', "")
            val method = credPart.substringBefore(':', "aes-256-gcm")
            val password = credPart.substringAfter(':', "")
            val hostPortPart = decoded.substringAfterLast('@', decoded)
            val host = hostPortPart.substringBeforeLast(':').trim('[', ']', ' ')
            val port = hostPortPart.substringAfterLast(':').toIntOrNull() ?: 0
            if (host.isNotBlank() && port in 1..65535) {
                return VpnConfig(
                    id = stableConfigId("SS:$host:$port:$method"),
                    name = fragmentTag ?: source.ifBlank { host },
                    serverAddress = host,
                    port = port,
                    protocol = ProtocolType.SHADOWSOCKS,
                    rawUri = uri,
                    rawConfigText = uri,
                    customSnippets = mapOf("method" to method, "password" to password)
                )
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private val URI_DETECT_REGEX = Regex(
            """((?:vmess://[A-Za-z0-9+/=_-]+)|(?:(?:vless|trojan|ssh)://[A-Za-z0-9_@./:?#&=%+-]+)|(?:ss://[A-Za-z0-9+/=@.:?#&=%_-]+))""",
            RegexOption.IGNORE_CASE
        )
    }
}
