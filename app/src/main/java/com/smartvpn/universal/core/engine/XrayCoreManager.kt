package com.smartvpn.universal.core.engine

import android.content.Context
import com.smartvpn.universal.core.logging.FileLogger
import com.smartvpn.universal.domain.model.ProtocolType
import com.smartvpn.universal.domain.model.VpnConfig
import go.Seq
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

object XrayCoreManager {

    const val LOCAL_SOCKS_HOST = "127.0.0.1"
    const val LOCAL_SOCKS_PORT = 10808

    @Volatile
    private var initialized = false

    @Volatile
    private var coreController: CoreController? = null

    fun init(context: Context) {
        val appCtx = context.applicationContext
        val envDir = appCtx.filesDir.absolutePath
        ensureAssetCopied(appCtx, "geoip.dat")
        ensureAssetCopied(appCtx, "geosite.dat")

        runCatching {
            Seq.setContext(appCtx)
            Libv2ray.initCoreEnv(envDir, "")
            initialized = true
            val ver = runCatching { Libv2ray.checkVersionX() }.getOrDefault("unknown")
            FileLogger.log("XrayCore", "Initialized libv2ray version=$ver env=$envDir")
        }.onFailure { err ->
            FileLogger.log("XrayCore", "initCoreEnv failed: ${err.localizedMessage}")
        }
    }

    // libv2ray's startLoop is a blocking native call. A coroutine timeout cannot interrupt it,
    // so it runs on its own daemon thread and the caller waits at most timeoutMs.
    private val startExecutor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "xray-startloop").apply { isDaemon = true }
    }

    fun startCoreWithTimeout(configJson: String, tunFd: Int, timeoutMs: Long): Boolean {
        val future = startExecutor.submit<Boolean> { startCore(configJson, tunFd) }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            FileLogger.log("XrayCore", "startLoop exceeded ${timeoutMs}ms; aborting")
            future.cancel(true)
            stopCore()
            false
        } catch (err: Exception) {
            FileLogger.log("XrayCore", "startCoreWithTimeout failed: ${err.localizedMessage}")
            false
        }
    }

    fun startCore(configJson: String, tunFd: Int = 0): Boolean {
        stopCore()
        return runCatching {
            val controller = Libv2ray.newCoreController(object : CoreCallbackHandler {
                override fun startup(): Long {
                    FileLogger.log("XrayCore", "CoreCallbackHandler.startup() tunFd=$tunFd")
                    return 0L
                }

                override fun shutdown(): Long {
                    FileLogger.log("XrayCore", "CoreCallbackHandler.shutdown()")
                    return 0L
                }

                override fun onEmitStatus(l: Long, s: String?): Long {
                    if (!s.isNullOrBlank()) {
                        FileLogger.log("XrayStatus", "code=$l msg=$s")
                    }
                    return 0L
                }
            })
            coreController = controller
            controller.startLoop(configJson, tunFd)
            val running = controller.isRunning
            FileLogger.log("XrayCore", "startLoop completed running=$running tunFd=$tunFd")
            running
        }.onFailure { err ->
            FileLogger.log("XrayCore", "startCore exception: ${err.localizedMessage}")
        }.getOrDefault(false)
    }

    fun stopCore() {
        val ctrl = coreController
        coreController = null
        if (ctrl != null) {
            runCatching {
                ctrl.stopLoop()
                FileLogger.log("XrayCore", "stopLoop executed")
            }
        }
    }

    fun isRunning(): Boolean {
        return runCatching { coreController?.isRunning == true }.getOrDefault(false)
    }

    fun buildXrayConfigJson(config: VpnConfig, localSshSocksPort: Int? = null): String {
        val mtu = config.customSnippets["mtu"]?.toIntOrNull()?.coerceIn(1280, 1500) ?: 1360
        val dnsList = config.dnsServers.ifEmpty { listOf("1.1.1.1", "8.8.8.8") }

        val root = JSONObject()
        root.put("log", JSONObject().put("loglevel", "warning"))
        root.put("dns", JSONObject().put("servers", JSONArray(dnsList)))

        val inbounds = JSONArray()
        inbounds.put(
            JSONObject()
                .put("tag", "socks")
                .put("port", LOCAL_SOCKS_PORT)
                .put("listen", LOCAL_SOCKS_HOST)
                .put("protocol", "socks")
                .put("settings", JSONObject().put("auth", "noauth").put("udp", true).put("userLevel", 8))
                .put("sniffing", JSONObject().put("enabled", true).put("destOverride", JSONArray(listOf("http", "tls", "quic"))))
        )
        inbounds.put(
            JSONObject()
                .put("tag", "tun-in")
                .put("protocol", "tun")
                .put("settings", JSONObject().put("name", "xray0").put("mtu", mtu).put("userLevel", 8))
                .put("sniffing", JSONObject().put("enabled", true).put("destOverride", JSONArray(listOf("http", "tls"))))
        )
        root.put("inbounds", inbounds)

        val proxyOutbound = when {
            config.protocol == ProtocolType.SSH && localSshSocksPort != null -> buildLocalSocksBridgeOutbound(localSshSocksPort)
            config.protocol == ProtocolType.VMESS -> buildVmessOutbound(config)
            config.protocol == ProtocolType.VLESS -> buildVlessOutbound(config)
            config.protocol == ProtocolType.TROJAN -> buildTrojanOutbound(config)
            config.protocol == ProtocolType.SHADOWSOCKS -> buildShadowsocksOutbound(config)
            else -> throw IllegalArgumentException("Unsupported Xray protocol: ${config.protocol}")
        }

        val outbounds = JSONArray()
        outbounds.put(proxyOutbound)
        outbounds.put(JSONObject().put("tag", "direct").put("protocol", "freedom"))
        outbounds.put(JSONObject().put("tag", "block").put("protocol", "blackhole"))
        root.put("outbounds", outbounds)

        val rules = JSONArray()
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("ip", JSONArray(listOf("geoip:private")))
                .put("outboundTag", "direct")
        )
        rules.put(
            JSONObject()
                .put("type", "field")
                .put("network", "tcp,udp")
                .put("outboundTag", "proxy")
        )
        root.put(
            "routing",
            JSONObject()
                .put("domainStrategy", "AsIs")
                .put("rules", rules)
        )
        return root.toString()
    }

    private fun buildLocalSocksBridgeOutbound(localPort: Int): JSONObject {
        val server = JSONObject()
            .put("address", LOCAL_SOCKS_HOST)
            .put("port", localPort)
        return JSONObject()
            .put("tag", "proxy")
            .put("protocol", "socks")
            .put("settings", JSONObject().put("servers", JSONArray().put(server)))
    }

    private fun buildVmessOutbound(config: VpnConfig): JSONObject {
        val sn = config.customSnippets
        val user = JSONObject()
            .put("id", sn["uuid"].orEmpty())
            .put("alterId", sn["aid"]?.toIntOrNull() ?: 0)
            .put("security", sn["scy"]?.ifBlank { "auto" } ?: "auto")
        val vnext = JSONObject()
            .put("address", config.serverAddress)
            .put("port", config.port)
            .put("users", JSONArray().put(user))
        return JSONObject()
            .put("tag", "proxy")
            .put("protocol", "vmess")
            .put("settings", JSONObject().put("vnext", JSONArray().put(vnext)))
            .put("streamSettings", buildStreamSettings(config, defaultSecurity = sn["tls"].orEmpty().ifBlank { "none" }))
    }

    private fun buildVlessOutbound(config: VpnConfig): JSONObject {
        val sn = config.customSnippets
        val user = JSONObject()
            .put("id", sn["uuid"].orEmpty())
            .put("encryption", sn["encryption"]?.ifBlank { "none" } ?: "none")
            .apply {
                val flow = sn["flow"].orEmpty()
                if (flow.isNotBlank()) put("flow", flow)
            }
        val vnext = JSONObject()
            .put("address", config.serverAddress)
            .put("port", config.port)
            .put("users", JSONArray().put(user))
        return JSONObject()
            .put("tag", "proxy")
            .put("protocol", "vless")
            .put("settings", JSONObject().put("vnext", JSONArray().put(vnext)))
            .put("streamSettings", buildStreamSettings(config, defaultSecurity = sn["security"]?.ifBlank { "none" } ?: "none"))
    }

    private fun buildTrojanOutbound(config: VpnConfig): JSONObject {
        val sn = config.customSnippets
        val server = JSONObject()
            .put("address", config.serverAddress)
            .put("port", config.port)
            .put("password", sn["password"].orEmpty())
        return JSONObject()
            .put("tag", "proxy")
            .put("protocol", "trojan")
            .put("settings", JSONObject().put("servers", JSONArray().put(server)))
            .put("streamSettings", buildStreamSettings(config, defaultSecurity = sn["security"]?.ifBlank { "tls" } ?: "tls"))
    }

    private fun buildShadowsocksOutbound(config: VpnConfig): JSONObject {
        val sn = config.customSnippets
        val server = JSONObject()
            .put("address", config.serverAddress)
            .put("port", config.port)
            .put("method", sn["method"]?.ifBlank { "aes-256-gcm" } ?: "aes-256-gcm")
            .put("password", sn["password"].orEmpty())
        return JSONObject()
            .put("tag", "proxy")
            .put("protocol", "shadowsocks")
            .put("settings", JSONObject().put("servers", JSONArray().put(server)))
            .put("streamSettings", JSONObject().put("network", "tcp"))
    }

    private fun buildStreamSettings(config: VpnConfig, defaultSecurity: String): JSONObject {
        val sn = config.customSnippets
        val netType = sn["net"]?.ifBlank { null } ?: sn["type"]?.ifBlank { "tcp" } ?: "tcp"
        val security = defaultSecurity.lowercase()
        val sni = sn["sni"]?.ifBlank { null } ?: sn["host"]?.ifBlank { null } ?: config.serverAddress
        val fp = sn["fp"]?.ifBlank { "chrome" } ?: "chrome"

        val stream = JSONObject().put("network", netType)
        when (security) {
            "reality" -> {
                stream.put("security", "reality")
                val reality = JSONObject()
                    .put("serverName", sni)
                    .put("fingerprint", fp)
                    .put("publicKey", sn["pbk"].orEmpty())
                    .put("shortId", sn["sid"].orEmpty())
                    .put("spiderX", sn["spx"]?.ifBlank { "/" } ?: "/")
                stream.put("realitySettings", reality)
            }
            "tls" -> {
                stream.put("security", "tls")
                val tls = JSONObject()
                    .put("serverName", sni)
                    .put("allowInsecure", true)
                    .put("fingerprint", fp)
                val alpn = sn["alpn"].orEmpty()
                if (alpn.isNotBlank()) {
                    tls.put("alpn", JSONArray(alpn.split(",").map { it.trim() }.filter { it.isNotBlank() }))
                }
                stream.put("tlsSettings", tls)
            }
            else -> stream.put("security", "none")
        }

        when (netType.lowercase()) {
            "ws" -> {
                val ws = JSONObject().put("path", sn["path"]?.ifBlank { "/" } ?: "/")
                val hostHeader = sn["host"]?.ifBlank { sni } ?: sni
                if (hostHeader.isNotBlank()) {
                    ws.put("headers", JSONObject().put("Host", hostHeader))
                }
                stream.put("wsSettings", ws)
            }
            "grpc" -> {
                val serviceName = sn["serviceName"]?.ifBlank { sn["path"] } ?: ""
                stream.put("grpcSettings", JSONObject().put("serviceName", serviceName))
            }
            "httpupgrade" -> {
                stream.put(
                    "httpupgradeSettings",
                    JSONObject()
                        .put("path", sn["path"]?.ifBlank { "/" } ?: "/")
                        .put("host", sn["host"]?.ifBlank { sni } ?: sni)
                )
            }
        }
        return stream
    }

    private fun ensureAssetCopied(context: Context, assetName: String) {
        val outFile = File(context.filesDir, assetName)
        if (outFile.exists() && outFile.length() > 0L) return
        runCatching {
            context.assets.open(assetName).use { input ->
                outFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }
    }
}
