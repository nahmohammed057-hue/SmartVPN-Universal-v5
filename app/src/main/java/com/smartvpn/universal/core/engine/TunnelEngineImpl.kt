package com.smartvpn.universal.core.engine

import android.content.Context
import android.content.Intent
import android.net.TrafficStats
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import com.google.gson.Gson
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.smartvpn.universal.core.logging.FileLogger
import com.smartvpn.universal.domain.model.ProtocolType
import com.smartvpn.universal.domain.model.VpnConfig
import com.tim.basevpn.state.ConnectionState
import com.tim.openvpn.configuration.OpenVPNConfig
import com.tim.openvpn.connection.OpenVPNVpnConnection
import com.tim.openvpn.service.OpenVPNService
import com.wireguard.android.backend.Backend
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Properties
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocketFactory

class TunnelEngineImpl(
    private val context: Context
) : TunnelEngine {

    private val _tunnelState = MutableStateFlow<TunnelState>(TunnelState.Disconnected)
    override val tunnelState: StateFlow<TunnelState> = _tunnelState.asStateFlow()

    private val gson = Gson()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val wgBackend: Backend by lazy { GoBackend(context.applicationContext) }
    private var activeWgTunnel: Tunnel? = null
    private var activeProtocol: ProtocolType? = null

    private var openVpnConnection: OpenVPNVpnConnection? = null

    private var jschSession: Session? = null
    private var socks5Server: ServerSocket? = null
    private var activeTunFd: ParcelFileDescriptor? = null
    private val sshRunning = AtomicBoolean(false)

    override suspend fun startTunnel(config: VpnConfig, protocol: ProtocolType): Boolean = withContext(Dispatchers.IO) {
        stopTunnel()
        FileLogger.logStateTransition("DISCONNECTED", "CONNECTING", "protocol=${protocol.name} host=${config.serverAddress}:${config.port}")
        _tunnelState.value = TunnelState.Connecting
        activeProtocol = protocol

        try {
            when (protocol) {
                ProtocolType.WIREGUARD -> startWireGuard(config)
                ProtocolType.OPENVPN -> startOpenVpn(config)
                ProtocolType.SSH -> startSshTunnel(config)
                ProtocolType.VMESS,
                ProtocolType.VLESS,
                ProtocolType.TROJAN,
                ProtocolType.SHADOWSOCKS -> startXrayTunnel(config, protocol)
            }
        } catch (e: Exception) {
            stopTunnel()
            val msg = e.localizedMessage ?: "Failed to establish VPN tunnel"
            FileLogger.logStateTransition("CONNECTING", "ERROR", msg)
            _tunnelState.value = TunnelState.Error(msg)
            false
        }
    }

    private suspend fun startXrayTunnel(config: VpnConfig, protocol: ProtocolType): Boolean {
        val mtu = config.customSnippets["mtu"]?.toIntOrNull()?.coerceIn(1280, 1500) ?: 1360
        XrayCoreManager.init(context.applicationContext)

        startForegroundNotificationService(config)
        val serviceInstance = awaitVpnServiceInstance()
        if (serviceInstance == null) {
            _tunnelState.value = TunnelState.Error("UniversalVpnService failed to initialize for ${protocol.name}.")
            return false
        }

        val tunPfd = serviceInstance.establishTunnel(
            mtu = mtu,
            dnsServers = config.dnsServers.ifEmpty { listOf("1.1.1.1", "8.8.8.8") },
            sessionName = "SmartVPN ${protocol.name}"
        )
        if (tunPfd == null) {
            _tunnelState.value = TunnelState.Error("Unable to open TUN interface for ${protocol.name}.")
            return false
        }
        activeTunFd = tunPfd

        val configJson = XrayCoreManager.buildXrayConfigJson(config)
        val started = XrayCoreManager.startCoreWithTimeout(configJson, tunPfd.fd, timeoutMs = 8_000L)
        if (!started || !XrayCoreManager.isRunning()) {
            stopXrayAndTunResources()
            _tunnelState.value = TunnelState.Error("Xray-core failed to start for ${config.serverAddress}:${config.port}.")
            return false
        }

        FileLogger.logStateTransition("CONNECTING", "CONNECTED", "protocol=${protocol.name} host=${config.serverAddress}")
        _tunnelState.value = TunnelState.Connected(protocol, config.serverAddress, 0)
        return true
    }

    private fun startWireGuard(config: VpnConfig): Boolean {
        val privateKey = config.privateKey
        val publicKey = config.publicKey
        if (privateKey.isNullOrBlank() || publicKey.isNullOrBlank()) {
            _tunnelState.value = TunnelState.Error("Invalid WireGuard config: missing PrivateKey or PublicKey.")
            return false
        }

        val mtu = config.customSnippets["mtu"]?.toIntOrNull()?.coerceIn(1280, 1500) ?: 1360
        val sanitizedName = config.name
            .replace(Regex("""[^a-zA-Z0-9_=+.-]"""), "_")
            .ifBlank { "smartvpn" }
            .take(15)

        val tunnel = object : Tunnel {
            override fun getName(): String = sanitizedName
            override fun onStateChange(newState: Tunnel.State) {
                when (newState) {
                    Tunnel.State.UP -> {
                        FileLogger.logStateTransition("CONNECTING", "CONNECTED", "WireGuard ${config.serverAddress}")
                        _tunnelState.value = TunnelState.Connected(ProtocolType.WIREGUARD, config.serverAddress, 0)
                    }
                    Tunnel.State.DOWN -> {
                        if (activeProtocol == ProtocolType.WIREGUARD) {
                            FileLogger.logStateTransition("CONNECTED", "DISCONNECTED", "WireGuard DOWN")
                            _tunnelState.value = TunnelState.Disconnected
                        }
                    }
                    else -> Unit
                }
            }
        }

        val keepAlive = config.customSnippets["persistentKeepalive"]?.toIntOrNull() ?: 25
        val wgConfigString = """
            [Interface]
            PrivateKey = $privateKey
            Address = ${config.clientIp ?: "10.0.0.2/24"}
            DNS = ${config.dnsServers.joinToString(", ")}
            MTU = $mtu

            [Peer]
            PublicKey = $publicKey
            Endpoint = ${config.serverAddress}:${config.port}
            AllowedIPs = 0.0.0.0/0, ::/0
            PersistentKeepalive = $keepAlive
        """.trimIndent()

        val parsedConfig = Config.parse(ByteArrayInputStream(wgConfigString.toByteArray()))
        activeWgTunnel = tunnel
        wgBackend.setState(tunnel, Tunnel.State.UP, parsedConfig)
        startForegroundNotificationService(config)
        _tunnelState.value = TunnelState.Connected(ProtocolType.WIREGUARD, config.serverAddress, 0)
        return true
    }

    private suspend fun startOpenVpn(config: VpnConfig): Boolean {
        val rawOvpn = config.customSnippets["rawConfig"] ?: config.rawConfigText
        if (rawOvpn.isBlank() || (!rawOvpn.contains("remote ") && !rawOvpn.contains("dev tun"))) {
            _tunnelState.value = TunnelState.Error("Invalid OpenVPN (.ovpn) configuration.")
            return false
        }

        val handshakeDeferred = CompletableDeferred<Boolean>()
        val connection = OpenVPNVpnConnection(context.applicationContext) { state ->
            when (state) {
                ConnectionState.CONNECTED -> {
                    FileLogger.logStateTransition("CONNECTING", "CONNECTED", "OpenVPN ${config.serverAddress}")
                    _tunnelState.value = TunnelState.Connected(ProtocolType.OPENVPN, config.serverAddress, 0)
                    if (!handshakeDeferred.isCompleted) handshakeDeferred.complete(true)
                }
                ConnectionState.PERMISSION_NOT_GRANTED -> {
                    _tunnelState.value = TunnelState.Error("OpenVPN requires VPN consent permission.")
                    if (!handshakeDeferred.isCompleted) handshakeDeferred.complete(false)
                }
                ConnectionState.DISCONNECTED -> {
                    if (_tunnelState.value is TunnelState.Connecting && !handshakeDeferred.isCompleted) {
                        handshakeDeferred.complete(false)
                    } else if (activeProtocol == ProtocolType.OPENVPN) {
                        _tunnelState.value = TunnelState.Disconnected
                    }
                }
                else -> Unit
            }
        }

        openVpnConnection = connection
        connection.attachListener()
        val ovpnConfig = OpenVPNConfig(
            name = config.name.ifBlank { "SmartVPN-OpenVPN" },
            host = config.serverAddress,
            port = config.port,
            configuration = rawOvpn
        )
        OpenVPNService.startService(context.applicationContext, ovpnConfig)

        val connected = withTimeoutOrNull(18000L) { handshakeDeferred.await() } ?: false
        if (!connected) {
            OpenVPNService.stopService(context.applicationContext)
            connection.stopServiceIfNeed(forceStop = true)
            openVpnConnection = null
            _tunnelState.value = TunnelState.Error("OpenVPN handshake failed or timed out for ${config.serverAddress}.")
            return false
        }
        return true
    }

    private suspend fun startSshTunnel(config: VpnConfig): Boolean {
        val sshUser = config.customSnippets["sshUser"]?.takeIf { it.isNotBlank() } ?: "root"
        val sshPass = config.customSnippets["sshPass"].orEmpty()
        val payloadTemplate = config.customSnippets["payload"].orEmpty()
        val sni = config.customSnippets["sni"].orEmpty()
        val proxyHost = config.customSnippets["proxyHost"].orEmpty()
        val proxyPort = config.customSnippets["proxyPort"]?.toIntOrNull() ?: 80
        val mtu = config.customSnippets["mtu"]?.toIntOrNull()?.coerceIn(1280, 1500) ?: 1360

        XrayCoreManager.init(context.applicationContext)
        startForegroundNotificationService(config)
        val serviceInstance = awaitVpnServiceInstance()
        if (serviceInstance == null) {
            _tunnelState.value = TunnelState.Error("UniversalVpnService failed to initialize for SSH TUN.")
            return false
        }

        val jsch = JSch()
        val session = jsch.getSession(sshUser, config.serverAddress, config.port).apply {
            if (sshPass.isNotBlank()) setPassword(sshPass)
            val props = Properties().apply {
                put("StrictHostKeyChecking", "no")
                put("PreferredAuthentications", "password,keyboard-interactive,publickey")
            }
            setConfig(props)
            serverAliveInterval = 15000
            serverAliveCountMax = 3
            setSocketFactory(createProtectedSshSocketFactory(serviceInstance, proxyHost, proxyPort, payloadTemplate, sni))
        }

        session.connect(12000)
        if (!session.isConnected) {
            _tunnelState.value = TunnelState.Error("SSH authentication/handshake failed for ${config.serverAddress}:${config.port}.")
            return false
        }
        jschSession = session

        val socksSocket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        socks5Server = socksSocket
        val localSocksPort = socksSocket.localPort
        sshRunning.set(true)
        launchSocks5AcceptLoop(socksSocket, session)

        val tunPfd = serviceInstance.establishTunnel(
            mtu = mtu,
            dnsServers = config.dnsServers.ifEmpty { listOf("1.1.1.1", "8.8.8.8") },
            sessionName = "SmartVPN SSH"
        )
        if (tunPfd == null) {
            stopXrayAndTunResources()
            _tunnelState.value = TunnelState.Error("Unable to open TUN interface for SSH tunnel.")
            return false
        }
        activeTunFd = tunPfd

        val bridgeJson = XrayCoreManager.buildXrayConfigJson(config, localSshSocksPort = localSocksPort)
        val started = XrayCoreManager.startCore(bridgeJson, tunPfd.fd)
        if (!started || !XrayCoreManager.isRunning()) {
            stopXrayAndTunResources()
            _tunnelState.value = TunnelState.Error("Unable to bridge SSH SOCKS5 through Xray TUN.")
            return false
        }

        FileLogger.logStateTransition("CONNECTING", "CONNECTED", "SSH ${config.serverAddress}")
        _tunnelState.value = TunnelState.Connected(ProtocolType.SSH, config.serverAddress, 0)
        return true
    }

    private suspend fun awaitVpnServiceInstance(): UniversalVpnService? {
        for (i in 1..25) {
            UniversalVpnService.activeInstance?.let { return it }
            delay(100L)
        }
        return null
    }

    private fun createProtectedSshSocketFactory(
        vpnService: UniversalVpnService,
        proxyHost: String,
        proxyPort: Int,
        payloadTemplate: String,
        sni: String
    ): SocketFactory {
        return object : SocketFactory {
            override fun createSocket(host: String, port: Int): Socket {
                val targetHost = if (proxyHost.isNotBlank()) proxyHost else host
                val targetPort = if (proxyHost.isNotBlank()) proxyPort else port
                val rawSocket = Socket()
                vpnService.protect(rawSocket)
                rawSocket.connect(InetSocketAddress(targetHost, targetPort), 12000)

                if (payloadTemplate.isNotBlank()) {
                    val formatted = payloadTemplate
                        .replace("[host_port]", "$host:$port")
                        .replace("[host]", host)
                        .replace("[port]", port.toString())
                        .replace("[crlf]", "\r\n")
                        .replace("[cr]", "\r")
                        .replace("[lf]", "\n")
                        .replace("[protocol]", "HTTP/1.1")
                    val out = rawSocket.getOutputStream()
                    out.write(formatted.toByteArray(Charsets.UTF_8))
                    out.flush()
                    val headerBuf = ByteArray(1024)
                    rawSocket.soTimeout = 6000
                    rawSocket.getInputStream().read(headerBuf)
                    rawSocket.soTimeout = 0
                }

                return if (sni.isNotBlank()) {
                    val sslSocket = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                        .createSocket(rawSocket, sni, targetPort, true) as javax.net.ssl.SSLSocket
                    sslSocket.startHandshake()
                    sslSocket
                } else {
                    rawSocket
                }
            }

            override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()
            override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
        }
    }

    private fun launchSocks5AcceptLoop(server: ServerSocket, session: Session) {
        scope.launch {
            while (sshRunning.get() && !server.isClosed) {
                try {
                    val client = server.accept()
                    scope.launch { handleSocks5Client(client, session) }
                } catch (_: Exception) {
                    if (!sshRunning.get()) break
                }
            }
        }
    }

    private fun handleSocks5Client(client: Socket, session: Session) {
        var channel: ChannelDirectTCPIP? = null
        try {
            client.soTimeout = 15000
            val inp = client.getInputStream()
            val out = client.getOutputStream()

            val ver = inp.read()
            val nMethods = inp.read()
            if (ver != 0x05 || nMethods <= 0) {
                client.close()
                return
            }
            val methods = ByteArray(nMethods)
            readFully(inp, methods)
            out.write(byteArrayOf(0x05, 0x00))
            out.flush()

            val reqHead = ByteArray(4)
            readFully(inp, reqHead)
            if (reqHead[1].toInt() != 0x01) {
                out.write(byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                client.close()
                return
            }

            val targetHost = when (reqHead[3].toInt() and 0xFF) {
                0x01 -> {
                    val addr = ByteArray(4)
                    readFully(inp, addr)
                    InetAddress.getByAddress(addr).hostAddress ?: ""
                }
                0x03 -> {
                    val len = inp.read()
                    val hostBytes = ByteArray(len)
                    readFully(inp, hostBytes)
                    String(hostBytes, Charsets.UTF_8)
                }
                0x04 -> {
                    val addr = ByteArray(16)
                    readFully(inp, addr)
                    InetAddress.getByAddress(addr).hostAddress ?: ""
                }
                else -> {
                    client.close()
                    return
                }
            }
            val portBytes = ByteArray(2)
            readFully(inp, portBytes)
            val targetPort = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)

            channel = session.openChannel("direct-tcpip") as ChannelDirectTCPIP
            channel.setHost(targetHost)
            channel.setPort(targetPort)
            channel.connect(10000)

            out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
            out.flush()
            client.soTimeout = 0

            val chIn = channel.inputStream
            val chOut = channel.outputStream

            val upstreamJob = scope.launch {
                try {
                    inp.copyTo(chOut)
                } catch (_: Exception) {
                } finally {
                    runCatching { chOut.close() }
                }
            }
            try {
                chIn.copyTo(out)
            } catch (_: Exception) {
            }
            upstreamJob.cancel()
        } catch (_: Exception) {
        } finally {
            runCatching { channel?.disconnect() }
            runCatching { client.close() }
        }
    }

    private fun readFully(inp: InputStream, buf: ByteArray) {
        var offset = 0
        while (offset < buf.size) {
            val read = inp.read(buf, offset, buf.size - offset)
            if (read < 0) throw IllegalStateException("Unexpected EOF")
            offset += read
        }
    }

    override suspend fun stopTunnel(): Boolean = withContext(Dispatchers.IO) {
        try {
            activeWgTunnel?.let {
                runCatching { wgBackend.setState(it, Tunnel.State.DOWN, null) }
            }
            activeWgTunnel = null

            openVpnConnection?.let {
                runCatching { OpenVPNService.stopService(context.applicationContext) }
                runCatching { it.stopServiceIfNeed(forceStop = true) }
            }
            openVpnConnection = null

            stopXrayAndTunResources()
            stopForegroundNotificationService()
            activeProtocol = null
            _tunnelState.value = TunnelState.Disconnected
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun stopXrayAndTunResources() {
        sshRunning.set(false)
        XrayCoreManager.stopCore()
        runCatching { socks5Server?.close() }
        socks5Server = null
        runCatching { jschSession?.disconnect() }
        jschSession = null
        runCatching { activeTunFd?.close() }
        activeTunFd = null
        runCatching { UniversalVpnService.activeInstance?.closeTun() }
    }

    override suspend fun getBytesTransferred(): Pair<Long, Long> = withContext(Dispatchers.IO) {
        val tunnel = activeWgTunnel
        if (tunnel != null) {
            try {
                val stats = wgBackend.getStatistics(tunnel)
                return@withContext Pair(stats.totalTx(), stats.totalRx())
            } catch (_: Exception) {
            }
        }
        val uid = Process.myUid()
        val txBytes = TrafficStats.getUidTxBytes(uid)
        val rxBytes = TrafficStats.getUidRxBytes(uid)
        val unsupported = TrafficStats.UNSUPPORTED.toLong()
        Pair(
            if (txBytes != unsupported && txBytes >= 0L) txBytes else 0L,
            if (rxBytes != unsupported && rxBytes >= 0L) rxBytes else 0L
        )
    }

    private fun startForegroundNotificationService(config: VpnConfig) {
        try {
            val configJson = gson.toJson(config)
            val intent = Intent(context, UniversalVpnService::class.java).apply {
                putExtra(UniversalVpnService.EXTRA_CONFIG_JSON, configJson)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        } catch (_: Exception) {
        }
    }

    private fun stopForegroundNotificationService() {
        try {
            context.stopService(Intent(context, UniversalVpnService::class.java))
        } catch (_: Exception) {
        }
    }
}
