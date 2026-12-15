package com.smartvpn.universal.core.decision

import android.content.Context
import android.net.VpnService
import android.os.PowerManager
import com.smartvpn.universal.core.database.SavedServerDao
import com.smartvpn.universal.core.database.SavedServerEntity
import com.smartvpn.universal.core.database.ServerReputationDao
import com.smartvpn.universal.core.database.ServerReputationEntity
import com.smartvpn.universal.core.database.TelegramChannelDao
import com.smartvpn.universal.core.database.TelegramChannelEntity
import com.smartvpn.universal.core.engine.KillSwitchManager
import com.smartvpn.universal.core.engine.TunnelEngine
import com.smartvpn.universal.core.engine.TunnelState
import com.smartvpn.universal.core.extraction.ExtractedConfigResult
import com.smartvpn.universal.core.extraction.ExtractionEngine
import com.smartvpn.universal.core.extraction.ExtractionErrorRecovery
import com.smartvpn.universal.core.extraction.ExtractionLayer
import com.smartvpn.universal.core.extraction.FreeSources
import com.smartvpn.universal.core.extraction.UniversalDiscovery
import com.smartvpn.universal.core.logging.FileLogger
import com.smartvpn.universal.core.ml.FormatClassifier
import com.smartvpn.universal.core.network.AdaptiveProtocolEngine
import com.smartvpn.universal.core.network.CQSTrend
import com.smartvpn.universal.core.network.NetworkMonitorImpl
import com.smartvpn.universal.core.network.PredictiveCQS
import com.smartvpn.universal.core.network.SmartDnsManager
import com.smartvpn.universal.core.optimizer.CellularOptimizer
import com.smartvpn.universal.core.optimizer.DpiBypassManager
import com.smartvpn.universal.core.skills.SkillsSystem
import com.smartvpn.universal.domain.model.PerformanceProfile
import com.smartvpn.universal.domain.model.ProtocolType
import com.smartvpn.universal.domain.model.ServerNode
import com.smartvpn.universal.domain.model.VpnConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL

class DecisionManagerImpl(
    private val context: Context,
    private val tunnelEngine: TunnelEngine,
    private val extractionEngine: ExtractionEngine,
    private val universalDiscovery: UniversalDiscovery,
    private val networkMonitor: NetworkMonitorImpl,
    private val cellularOptimizer: CellularOptimizer,
    private val savedServerDao: SavedServerDao,
    private val serverReputationDao: ServerReputationDao,
    private val telegramChannelDao: TelegramChannelDao,
    private val formatClassifier: FormatClassifier,
    private val freeSources: FreeSources = FreeSources(extractionEngine),
    private val errorRecovery: ExtractionErrorRecovery = ExtractionErrorRecovery(),
    private val dpiBypassManager: DpiBypassManager = DpiBypassManager(),
    private val predictiveCQS: PredictiveCQS = PredictiveCQS(),
    private val smartDnsManager: SmartDnsManager = SmartDnsManager(),
    private val adaptiveProtocolEngine: AdaptiveProtocolEngine = AdaptiveProtocolEngine(),
    private val killSwitchManager: KillSwitchManager = KillSwitchManager(tunnelEngine),
    private val skillsSystem: SkillsSystem = SkillsSystem()
) : DecisionManager {

    private val mutex = Mutex()
    private val telegramSyncMutex = Mutex()
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val _uiState = MutableStateFlow(DecisionState())
    override val uiState: StateFlow<DecisionState> = _uiState.asStateFlow()

    private var activeVpnConfig: VpnConfig? = null
    private var pendingConsentConfig: VpnConfig? = null
    private var pendingFailoverQueue: List<VpnConfig> = emptyList()
    private var wasConnectedBeforeSignalLoss: Boolean = false
    private var lastTransportWasCellular: Boolean? = null

    init {
        networkMonitor.startMonitoring()
        scope.launch {
            formatClassifier.initializeModel()
            val shizukuStatus = extractionEngine.verifyWithShizuku()
            val rsaReady = skillsSystem.selfTestRsaVerifier()
            val dozeExempt = checkIgnoringBatteryOptimizations()
            seedDefaultTelegramChannels()
            val customChannelsCsv = telegramChannelDao.getCustomChannelsSync()
                .joinToString(", ") { it.channelName }
            _uiState.value = _uiState.value.copy(
                shizukuReady = shizukuStatus,
                skillsVerified = rsaReady,
                isIgnoringBatteryOptimizations = dozeExempt,
                extraTelegramChannelsText = customChannelsCsv
            )
            loadSavedServersFromDb()
            scanVpnClients()
            // STEP 3b: On app launch, fetch public Telegram channels in background (respecting 6h cache)
            scope.launch {
                refreshTelegramChannelsInternal(force = false)
            }
        }
        scope.launch {
            tunnelEngine.tunnelState.collect { tState ->
                when (tState) {
                    is TunnelState.Disconnected -> {
                        _uiState.value = _uiState.value.copy(
                            isConnected = false,
                            isConnecting = false
                        )
                    }
                    is TunnelState.Connecting -> {
                        _uiState.value = _uiState.value.copy(isConnecting = true)
                    }
                    is TunnelState.Connected -> {
                        wasConnectedBeforeSignalLoss = true
                        _uiState.value = _uiState.value.copy(
                            isConnected = true,
                            isConnecting = false,
                            errorMessage = null
                        )
                    }
                    is TunnelState.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isConnected = false,
                            isConnecting = false,
                            extractionStatus = "Tunnel error",
                            errorMessage = tState.message
                        )
                    }
                }
            }
        }
        scope.launch {
            networkMonitor.networkMetrics.collect { metrics ->
                val cqs = predictiveCQS.recordMetric(metrics.jitterMs, metrics.packetLossPercent)
                val bytes = if (_uiState.value.isConnected) {
                    tunnelEngine.getBytesTransferred()
                } else {
                    0L to 0L
                }
                val ipv6Only = cellularOptimizer.checkIsIpv6Only()
                val cgnat = cellularOptimizer.detectCgnat()

                // Seamless Wi-Fi <-> Cellular Handover detection
                if (lastTransportWasCellular != null && lastTransportWasCellular != metrics.isCellular && _uiState.value.isConnected) {
                    scope.launch {
                        val newMtu = cellularOptimizer.probeOptimalMtu(false)
                        _uiState.value = _uiState.value.copy(
                            cellularMtu = newMtu,
                            cellularMss = cellularOptimizer.computeAdaptiveMss(newMtu),
                            extractionStatus = "Handover -> ${metrics.networkType} (MTU $newMtu)"
                        )
                    }
                }
                lastTransportWasCellular = metrics.isCellular

                // Smart Reconnect on Signal Loss -> Recovery
                if (metrics.networkType == "Offline" && _uiState.value.isConnected) {
                    wasConnectedBeforeSignalLoss = true
                } else if (metrics.networkType != "Offline" &&
                    wasConnectedBeforeSignalLoss &&
                    !_uiState.value.isConnected &&
                    !_uiState.value.isConnecting &&
                    activeVpnConfig != null
                ) {
                    scope.launch {
                        val recover = activeVpnConfig ?: return@launch
                        executeFailoverChain(listOf(recover))
                    }
                }

                // Weak signal resilience
                if (_uiState.value.weakSignalStabilizationEnabled &&
                    metrics.isCellular &&
                    metrics.signalStrengthDbm in -140..-105 &&
                    _uiState.value.cellularMtu > 1320
                ) {
                    cellularOptimizer.setMtu(1320)
                }

                // Auto Selector / Kill Switch Auto-Heal when CQS becomes CRITICAL
                if (_uiState.value.predictiveCqsEnabled &&
                    _uiState.value.autoFailoverEnabled &&
                    _uiState.value.killSwitchEnabled &&
                    _uiState.value.isConnected &&
                    cqs.trend == CQSTrend.CRITICAL
                ) {
                    scope.launch {
                        requestAutoSelectBestServer()
                    }
                }

                _uiState.value = _uiState.value.copy(
                    networkMetrics = metrics,
                    carrierName = metrics.carrierName,
                    isCellularActive = metrics.isCellular,
                    isIpv6Only = ipv6Only,
                    isCgnatDetected = cgnat,
                    isCaptivePortalDetected = metrics.isCaptivePortalDetected,
                    cqsScore = cqs.score,
                    cqsTrend = cqs.trend.name,
                    bytesTx = bytes.first,
                    bytesRx = bytes.second
                )
            }
        }
    }

    override fun getCurrentState(): DecisionState = _uiState.value

    override suspend fun scanVpnClients() {
        val discoveredApps = universalDiscovery.scanInstalledVpnApps()
        _uiState.value = _uiState.value.copy(
            discoveredAppsCount = discoveredApps.size,
            discoveredAppNames = discoveredApps.map { it.appName }
        )
    }

    override suspend fun requestShizukuAuthorization() {
        val granted = extractionEngine.requestShizukuPermission()
        _uiState.value = _uiState.value.copy(
            shizukuReady = granted,
            extractionStatus = if (granted) "Shizuku ADB ready" else "Shizuku permission pending"
        )
    }

    override suspend fun saveExtraTelegramChannels(channelsCsv: String) {
        val parsed = FreeSources.parseCommaSeparatedChannels(channelsCsv)
        val existingCustom = telegramChannelDao.getCustomChannelsSync().associateBy { it.channelName }
        telegramChannelDao.deleteCustomChannels()
        if (parsed.isNotEmpty()) {
            val entities = parsed.map { ch ->
                existingCustom[ch] ?: TelegramChannelEntity(
                    channelName = ch,
                    isDefault = false,
                    lastFetchAt = 0L,
                    lastConfigCount = 0
                )
            }
            telegramChannelDao.upsertChannels(entities)
        }
        val normalizedCsv = parsed.joinToString(", ")
        _uiState.value = _uiState.value.copy(
            extraTelegramChannelsText = normalizedCsv,
            infoMessage = if (parsed.isEmpty()) "تم مسح القنوات الإضافية" else "تم حفظ ${parsed.size} قناة تيليجرام إضافية"
        )
        scope.launch {
            refreshTelegramChannelsInternal(force = false)
        }
    }

    override suspend fun refreshTelegramChannelsNow(force: Boolean): Int {
        return refreshTelegramChannelsInternal(force)
    }

    private suspend fun seedDefaultTelegramChannels() {
        val existing = telegramChannelDao.getAllChannelsSync().associateBy { it.channelName }
        val missing = FreeSources.DEFAULT_TELEGRAM_CHANNELS
            .filter { !existing.containsKey(it) }
            .map { name ->
                TelegramChannelEntity(
                    channelName = name,
                    isDefault = true,
                    lastFetchAt = 0L,
                    lastConfigCount = 0
                )
            }
        if (missing.isNotEmpty()) {
            telegramChannelDao.upsertChannels(missing)
        }
    }

    private suspend fun refreshTelegramChannelsInternal(force: Boolean): Int = telegramSyncMutex.withLock {
        seedDefaultTelegramChannels()
        val now = System.currentTimeMillis()
        val allChannels = telegramChannelDao.getAllChannelsSync()
        val dueChannels = allChannels.filter { channel ->
            force || channel.lastFetchAt == 0L || (now - channel.lastFetchAt) >= FreeSources.CACHE_TTL_MS
        }
        if (dueChannels.isEmpty()) {
            return@withLock 0
        }

        _uiState.value = _uiState.value.copy(telegramFetchInProgress = true)
        return@withLock try {
            val batch = freeSources.fetchChannelsParallel(dueChannels.map { it.channelName })
            val existingByName = allChannels.associateBy { it.channelName }
            val updatedEntities = batch.outcomes.mapNotNull { outcome ->
                val prev = existingByName[outcome.channelName] ?: return@mapNotNull null
                if (outcome.success) {
                    prev.copy(
                        lastFetchAt = outcome.fetchedAt,
                        lastConfigCount = outcome.configs.size
                    )
                } else {
                    null
                }
            }
            if (updatedEntities.isNotEmpty()) {
                telegramChannelDao.upsertChannels(updatedEntities)
            }
            if (batch.configs.isNotEmpty()) {
                persistAllConfigs(batch.configs)
            }
            _uiState.value = _uiState.value.copy(
                telegramFetchInProgress = false,
                lastTelegramSyncedCount = batch.configs.size
            )
            batch.configs.size
        } catch (_: Exception) {
            _uiState.value = _uiState.value.copy(telegramFetchInProgress = false)
            0
        }
    }

    override fun consumeManualImportTrigger() {
        _uiState.value = _uiState.value.copy(requiresManualImport = false)
    }

    override fun clearError() {
        _uiState.value = _uiState.value.copy(errorMessage = null, requiresManualImport = false)
    }

    override fun clearInfo() {
        _uiState.value = _uiState.value.copy(infoMessage = null)
    }

    override suspend fun requestOneTapConnect() = mutex.withLock {
        if (_uiState.value.isConnected || _uiState.value.isConnecting) return@withLock

        errorRecovery.clear()
        FileLogger.logStateTransition("IDLE", "CONNECT_PIPELINE", "One-tap CONNECT triggered")
        _uiState.value = _uiState.value.copy(
            isConnecting = true,
            requiresManualImport = false,
            errorMessage = null,
            infoMessage = null,
            extractionStatus = "1. Checking Clipboard configs..."
        )

        try {
            val allExtracted = mutableListOf<VpnConfig>()
            var lastLayer = ExtractionLayer.MANUAL_FALLBACK

            // 1. Clipboard (with strict isConfigLike() validation rejecting log/status text)
            val clipText = extractionEngine.readClipboardText().orEmpty()
            if (clipText.isNotBlank() && extractionEngine.isConfigLike(clipText)) {
                _uiState.value = _uiState.value.copy(
                    extractionStatus = "1. قراءة من الحافظة"
                )
                val clipConfigs = extractionEngine.parseAllConfigs(clipText, "Clipboard")
                if (clipConfigs.isNotEmpty()) {
                    allExtracted.addAll(clipConfigs)
                    lastLayer = ExtractionLayer.CLIPBOARD
                    persistAllConfigs(clipConfigs)
                    FileLogger.logStateTransition("CONNECT_PIPELINE", "CLIPBOARD_OK", "count=${clipConfigs.size}")
                    _uiState.value = _uiState.value.copy(
                        extractionStatus = "تم استخراج ${clipConfigs.size} إعداد من الحافظة"
                    )
                }
            } else if (clipText.isNotBlank()) {
                FileLogger.log("CLIPBOARD", "Ignored non-config clipboard text (length=${clipText.length})")
            }

            // 2. Storage files via Shizuku & Shared Folders
            val discoveredApps = universalDiscovery.scanInstalledVpnApps()
            _uiState.value = _uiState.value.copy(
                discoveredAppsCount = discoveredApps.size,
                discoveredAppNames = discoveredApps.map { it.appName }
            )

            if (allExtracted.isEmpty()) {
                _uiState.value = _uiState.value.copy(extractionStatus = "2. Scanning Shizuku & storage files...")
                val storageConfigs = extractionEngine.scanAllSharedStorageConfigs(discoveredApps.map { it.packageName })
                if (storageConfigs.isNotEmpty()) {
                    allExtracted.addAll(storageConfigs)
                    lastLayer = if (extractionEngine.verifyWithShizuku()) {
                        ExtractionLayer.SHIZUKU_STORAGE
                    } else {
                        ExtractionLayer.STORAGE_ACCESS_FRAMEWORK
                    }
                    persistAllConfigs(storageConfigs)
                    FileLogger.logStateTransition("CONNECT_PIPELINE", "STORAGE_OK", "count=${storageConfigs.size}")
                }
            }

            // 3. Free subscription URLs (12 verified HTTP-200 endpoints)
            if (allExtracted.isEmpty() && savedServerDao.getServerCount() < 10) {
                _uiState.value = _uiState.value.copy(extractionStatus = "3. Fetching verified free subscriptions...")
                val freeConfigs = freeSources.fetchFreeSubscriptionsParallel()
                if (freeConfigs.isNotEmpty()) {
                    allExtracted.addAll(freeConfigs)
                    lastLayer = ExtractionLayer.FREE_SUBSCRIPTIONS
                    persistAllConfigs(freeConfigs)
                    FileLogger.logStateTransition("CONNECT_PIPELINE", "FREE_SUBS_OK", "count=${freeConfigs.size}")
                }
            }

            // 4. Telegram public channels (8 default + user extra channels)
            if (allExtracted.isEmpty() && savedServerDao.getServerCount() < 10) {
                _uiState.value = _uiState.value.copy(
                    extractionStatus = "4. جاري جلب إعدادات قنوات تيليجرام العامة..."
                )
                val syncedCount = refreshTelegramChannelsInternal(force = false)
                if (syncedCount > 0) {
                    lastLayer = ExtractionLayer.TELEGRAM_CHANNELS
                    FileLogger.logStateTransition("CONNECT_PIPELINE", "TELEGRAM_OK", "count=$syncedCount")
                }
            }

            val savedEntities = savedServerDao.getAllServers().firstOrNull().orEmpty()
            val scoreById = savedEntities.associate { it.id to it.score }
            allExtracted.addAll(savedEntities.map { it.toVpnConfig() })

            val uniqueConfigs = allExtracted.distinctBy {
                "${it.protocol}:${it.serverAddress}:${it.port}:${it.publicKey ?: it.rawUri.ifBlank { it.rawConfigText }}"
            }

            // 5. Error -> trigger Manual Import if nothing exists anywhere
            if (uniqueConfigs.isEmpty()) {
                val reason = "5. No valid VPN configs found across Clipboard, Shizuku Storage, Free Subscriptions, or Telegram channels."
                FileLogger.logStateTransition("CONNECT_PIPELINE", "ERROR", reason)
                _uiState.value = _uiState.value.copy(
                    isConnected = false,
                    isConnecting = false,
                    requiresManualImport = true,
                    extractionStatus = "Manual import required",
                    errorMessage = reason
                )
                return@withLock
            }

            persistAllConfigs(uniqueConfigs)
            val rankedConfigs = rankConfigsByQuality(uniqueConfigs, scoreById)
            _uiState.value = _uiState.value.copy(
                extractionStatus = "Loaded ${rankedConfigs.size} server(s) via ${lastLayer.name}"
            )
            initiateFailoverWithConsentCheck(rankedConfigs)
        } catch (e: Exception) {
            FileLogger.logStateTransition("CONNECT_PIPELINE", "EXCEPTION", e.localizedMessage ?: "Unknown")
            _uiState.value = _uiState.value.copy(
                isConnected = false,
                isConnecting = false,
                extractionStatus = "Connection aborted",
                errorMessage = e.localizedMessage ?: "Unexpected connection error"
            )
        }
    }

    override suspend fun proceedAfterVpnConsent() = mutex.withLock {
        val primary = pendingConsentConfig ?: return@withLock
        val queue = if (pendingFailoverQueue.isNotEmpty()) pendingFailoverQueue else listOf(primary)
        pendingConsentConfig = null
        pendingFailoverQueue = emptyList()
        _uiState.value = _uiState.value.copy(
            requiresVpnConsent = false,
            isConnecting = true,
            extractionStatus = "Permission granted. Starting tunnel..."
        )
        executeFailoverChain(queue)
    }

    override fun onVpnConsentDenied() {
        pendingConsentConfig = null
        pendingFailoverQueue = emptyList()
        _uiState.value = _uiState.value.copy(
            requiresVpnConsent = false,
            isConnecting = false,
            isConnected = false,
            extractionStatus = "VPN permission denied",
            errorMessage = "Android VPN permission was denied. Tap CONNECT again to grant access."
        )
    }

    override suspend fun importConfigFromUri(uriString: String): Boolean = mutex.withLock {
        _uiState.value = _uiState.value.copy(
            isConnecting = true,
            requiresManualImport = false,
            errorMessage = null,
            extractionStatus = "Parsing selected SAF file..."
        )
        val parsedList = extractionEngine.parseAllFromStorageAccessFramework(uriString)
        if (parsedList.isEmpty()) {
            _uiState.value = _uiState.value.copy(
                isConnecting = false,
                requiresManualImport = true,
                extractionStatus = "Invalid config file",
                errorMessage = "Could not parse any valid WireGuard/OpenVPN/V2Ray profile from the selected file."
            )
            return@withLock false
        }
        persistAllConfigs(parsedList)
        val ranked = rankConfigsByQuality(parsedList)
        _uiState.value = _uiState.value.copy(infoMessage = "Imported ${ranked.size} server(s) from file.")
        initiateFailoverWithConsentCheck(ranked)
        true
    }

    override suspend fun importRawConfigText(rawText: String, profileName: String): Boolean = mutex.withLock {
        _uiState.value = _uiState.value.copy(
            isConnecting = true,
            requiresManualImport = false,
            errorMessage = null,
            extractionStatus = "Classifying imported config..."
        )
        val classification = formatClassifier.classifyFormat(rawText)
        val parsedList = extractionEngine.parseAllConfigs(rawText, profileName)
        if (parsedList.isEmpty()) {
            _uiState.value = _uiState.value.copy(
                isConnecting = false,
                requiresManualImport = true,
                extractionStatus = "Parse failed",
                errorMessage = "Detected ${classification.detectedProtocol.name} syntax but missing required Endpoint/Keys."
            )
            return@withLock false
        }
        persistAllConfigs(parsedList)
        val ranked = rankConfigsByQuality(parsedList)
        _uiState.value = _uiState.value.copy(infoMessage = "Saved ${ranked.size} server(s).")
        initiateFailoverWithConsentCheck(ranked)
        true
    }

    private suspend fun fetchUrlText(trimmedUrl: String): String? = withContext(Dispatchers.IO) {
        try {
            val url = URL(trimmedUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 15000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "SmartVPN-Universal/3.1")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun importFromUrl(urlString: String): Boolean = mutex.withLock {
        val trimmedUrl = urlString.trim()
        if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
            _uiState.value = _uiState.value.copy(
                errorMessage = "Invalid URL. Enter an http:// or https:// subscription link."
            )
            return@withLock false
        }

        _uiState.value = _uiState.value.copy(
            isConnecting = true,
            requiresManualImport = false,
            errorMessage = null,
            extractionStatus = "Fetching subscription URL..."
        )

        val body = fetchUrlText(trimmedUrl)

        if (body.isNullOrBlank()) {
            _uiState.value = _uiState.value.copy(
                isConnecting = false,
                requiresManualImport = true,
                extractionStatus = "URL fetch failed",
                errorMessage = "Network request failed or subscription URL returned empty content."
            )
            return@withLock false
        }

        val hostSource = try {
            URL(trimmedUrl).host ?: "URL Import"
        } catch (_: Exception) {
            "URL Import"
        }

        val parsedList = extractionEngine.parseAllConfigs(body, hostSource)
        if (parsedList.isEmpty()) {
            _uiState.value = _uiState.value.copy(
                isConnecting = false,
                requiresManualImport = true,
                extractionStatus = "No configs in URL",
                errorMessage = "Subscription fetched, but no WireGuard/OpenVPN/SSH/V2Ray entries matched."
            )
            return@withLock false
        }

        persistAllConfigs(parsedList)
        val ranked = rankConfigsByQuality(parsedList)
        _uiState.value = _uiState.value.copy(
            infoMessage = "Imported ${ranked.size} server(s) from URL."
        )
        initiateFailoverWithConsentCheck(ranked)
        true
    }

    override suspend fun getCopyableConfig(server: ServerNode): String {
        val entity = savedServerDao.getServerById(server.id)
        if (entity != null && entity.rawConfigText.isNotBlank()) {
            return entity.rawConfigText
        }
        if (server.rawConfigText.isNotBlank()) return server.rawConfigText
        if (server.protocol == ProtocolType.WIREGUARD && entity != null) {
            return """
                [Interface]
                PrivateKey = ${entity.privateKey.orEmpty()}
                Address = ${entity.clientIp ?: "10.0.0.2/24"}
                DNS = ${entity.dnsCsv}

                [Peer]
                PublicKey = ${entity.publicKey.orEmpty()}
                Endpoint = ${entity.serverAddress}:${entity.port}
                AllowedIPs = 0.0.0.0/0, ::/0
            """.trimIndent()
        }
        return "${server.protocol.name}://${server.host}:${server.port}#${server.countryName}"
    }

    override suspend fun requestDisconnect() = mutex.withLock {
        wasConnectedBeforeSignalLoss = false
        pendingConsentConfig = null
        pendingFailoverQueue = emptyList()
        tunnelEngine.stopTunnel()
        _uiState.value = _uiState.value.copy(
            isConnected = false,
            isConnecting = false,
            requiresVpnConsent = false,
            extractionStatus = "Disconnected",
            errorMessage = null
        )
    }

    override suspend fun requestServerSwitch(server: ServerNode) = mutex.withLock {
        val savedEntity = savedServerDao.getServerById(server.id)
        val targetConfig = savedEntity?.toVpnConfig() ?: activeVpnConfig?.copy(
            serverAddress = server.host,
            port = server.port,
            protocol = server.protocol
        ) ?: return@withLock

        val optimized = applyCellularOptimizations(targetConfig)
        val prepareIntent = VpnService.prepare(context)
        if (prepareIntent != null) {
            pendingConsentConfig = optimized
            pendingFailoverQueue = listOf(optimized)
            _uiState.value = _uiState.value.copy(
                requiresVpnConsent = true,
                activeServer = server,
                extractionStatus = "Awaiting VPN consent for ${server.city}..."
            )
            return@withLock
        }

        _uiState.value = _uiState.value.copy(
            isConnecting = true,
            activeServer = server,
            extractionStatus = "Switching to ${server.city}..."
        )
        val switched = killSwitchManager.executeAutoHeal(server, optimized)
        if (switched) {
            activeVpnConfig = optimized
            wasConnectedBeforeSignalLoss = true
            recordReputation(server.id, true)
            _uiState.value = _uiState.value.copy(
                isConnected = true,
                isConnecting = false,
                activeProtocol = optimized.protocol,
                extractionStatus = "Connected (${server.host})",
                errorMessage = null
            )
        } else {
            recordReputation(server.id, false)
            _uiState.value = _uiState.value.copy(
                isConnected = false,
                isConnecting = false,
                errorMessage = "Switch to ${server.host} failed."
            )
        }
    }

    override suspend fun requestAutoSelectBestServer() {
        val servers = _uiState.value.availableServers
        if (servers.isEmpty()) return
        val reps = serverReputationDao.getAllReputations().firstOrNull().orEmpty().associateBy { it.serverId }
        val apeProtocol = adaptiveProtocolEngine.benchmarkAndSelectProtocol()

        val best = servers.maxByOrNull { node ->
            val rep = reps[node.id]
            val protocolBonus = when (node.protocol) {
                ProtocolType.WIREGUARD -> 1200.0
                ProtocolType.OPENVPN -> 1050.0
                ProtocolType.SSH -> 950.0
                else -> 0.0
            }
            val apeBonus = if (node.protocol == apeProtocol) 120.0 else 0.0
            val repScore = (rep?.successRate ?: node.reputationScore).toDouble()
            val latencyPenalty = (rep?.avgLatencyMs ?: node.pingMs).toDouble()
            protocolBonus + apeBonus + repScore - latencyPenalty
        } ?: return

        requestServerSwitch(best)
    }

    override suspend fun requestProtocolChange(protocol: ProtocolType) = mutex.withLock {
        _uiState.value = _uiState.value.copy(
            activeProtocol = protocol,
            extractionStatus = "Preferred protocol: ${protocol.name}"
        )
    }

    override suspend fun setPerformanceProfile(profile: PerformanceProfile) = mutex.withLock {
        cellularOptimizer.setMtu(profile.targetMtu)
        val dataSaver = profile == PerformanceProfile.BATTERY
        networkMonitor.setPingInterval(if (dataSaver) 15000L else 5000L)
        _uiState.value = _uiState.value.copy(
            activeProfile = profile,
            cellularMtu = profile.targetMtu,
            cellularMss = cellularOptimizer.computeAdaptiveMss(profile.targetMtu),
            dataSaverEnabled = dataSaver,
            extractionStatus = "Profile: ${profile.displayName} (MTU ${profile.targetMtu}B)"
        )
    }

    override suspend fun toggleKillSwitch(enabled: Boolean) = mutex.withLock {
        _uiState.value = _uiState.value.copy(killSwitchEnabled = enabled)
    }

    override suspend fun toggleAutoFailover(enabled: Boolean) = mutex.withLock {
        _uiState.value = _uiState.value.copy(autoFailoverEnabled = enabled)
    }

    override suspend fun togglePredictiveCqs(enabled: Boolean) = mutex.withLock {
        _uiState.value = _uiState.value.copy(predictiveCqsEnabled = enabled)
    }

    override suspend fun toggleCellularMtuOptimization(enabled: Boolean) = mutex.withLock {
        val mtu = if (enabled) cellularOptimizer.probeOptimalMtu(false) else 1500
        cellularOptimizer.setMtu(mtu)
        _uiState.value = _uiState.value.copy(
            cellularMtu = mtu,
            cellularMss = cellularOptimizer.computeAdaptiveMss(mtu)
        )
    }

    override suspend fun toggleDpiBypass(enabled: Boolean) = mutex.withLock {
        val config = dpiBypassManager.getOptimalDpiConfig(enabled)
        _uiState.value = _uiState.value.copy(
            dpiBypassActive = config.enabled,
            dpiProtocol = config.obfuscationProtocol,
            extractionStatus = if (config.enabled) "DPI Bypass (${config.obfuscationProtocol})" else "Standard Routing"
        )
    }

    override suspend fun toggleDataSaver(enabled: Boolean) = mutex.withLock {
        networkMonitor.setPingInterval(if (enabled) 15000L else 5000L)
        _uiState.value = _uiState.value.copy(dataSaverEnabled = enabled)
    }

    override suspend fun toggleWeakSignalStabilization(enabled: Boolean) = mutex.withLock {
        _uiState.value = _uiState.value.copy(weakSignalStabilizationEnabled = enabled)
    }

    override fun refreshTelemetry() {
        networkMonitor.refreshCarrierTelemetry()
        scope.launch {
            val shizukuStatus = extractionEngine.verifyWithShizuku()
            val dozeExempt = checkIgnoringBatteryOptimizations()
            _uiState.value = _uiState.value.copy(
                shizukuReady = shizukuStatus,
                isIgnoringBatteryOptimizations = dozeExempt
            )
        }
    }

    private suspend fun rankConfigsByQuality(
        configs: List<VpnConfig>,
        scoreById: Map<String, Double> = emptyMap()
    ): List<VpnConfig> {
        val reps = serverReputationDao.getAllReputations().firstOrNull().orEmpty().associateBy { it.serverId }
        val apeProtocol = adaptiveProtocolEngine.benchmarkAndSelectProtocol()
        return configs.sortedByDescending { cfg ->
            val rep = reps[cfg.id]
            val storedScore = scoreById[cfg.id] ?: 0.0
            val engineBonus = when (cfg.protocol) {
                ProtocolType.WIREGUARD -> 1200.0
                ProtocolType.VLESS -> 1150.0
                ProtocolType.VMESS -> 1100.0
                ProtocolType.TROJAN -> 1080.0
                ProtocolType.SHADOWSOCKS -> 1050.0
                ProtocolType.OPENVPN -> 1000.0
                ProtocolType.SSH -> 950.0
            }
            val apeBonus = if (cfg.protocol == apeProtocol) 120.0 else 0.0
            val repScore = (rep?.successRate ?: 100f).toDouble()
            val latencyPenalty = (rep?.avgLatencyMs ?: 50).toDouble()
            storedScore + engineBonus + apeBonus + repScore - latencyPenalty
        }
    }

    private suspend fun applyCellularOptimizations(config: VpnConfig): VpnConfig {
        val probedMtu = cellularOptimizer.probeOptimalMtu(packetFragmentationDetected = false)
        val profileMtu = _uiState.value.activeProfile.targetMtu
        val optimalMtu = minOf(probedMtu, profileMtu).coerceIn(1280, 1500)
        val adaptiveMss = cellularOptimizer.computeAdaptiveMss(optimalMtu)
        val isIpv6Only = cellularOptimizer.checkIsIpv6Only()
        val isCgnat = cellularOptimizer.detectCgnat()
        val fastestDns = smartDnsManager.getFastestResolver()
        val dotHost = smartDnsManager.getDotHostForResolver(fastestDns)
        val benchmarkedProtocol = adaptiveProtocolEngine.benchmarkAndSelectProtocol()
        val dpiConfig = dpiBypassManager.getOptimalDpiConfig(_uiState.value.dpiBypassActive)
        val keepAlive = when {
            isCgnat -> 15
            _uiState.value.dataSaverEnabled -> 45
            else -> _uiState.value.activeProfile.keepAliveSec
        }

        _uiState.value = _uiState.value.copy(
            cellularMtu = optimalMtu,
            cellularMss = adaptiveMss,
            isIpv6Only = isIpv6Only,
            isCgnatDetected = isCgnat,
            activeDnsResolver = fastestDns,
            activeDotHost = dotHost,
            dpiProtocol = dpiConfig.obfuscationProtocol
        )

        return config.copy(
            dnsServers = listOf(fastestDns),
            customSnippets = config.customSnippets + mapOf(
                "mtu" to optimalMtu.toString(),
                "mss" to adaptiveMss.toString(),
                "ipv6Only" to isIpv6Only.toString(),
                "cgnat" to isCgnat.toString(),
                "adaptiveBenchmark" to benchmarkedProtocol.name,
                "dpiProtocol" to dpiConfig.obfuscationProtocol,
                "persistentKeepalive" to keepAlive.toString()
            )
        )
    }

    private fun isRunnableProtocol(protocol: ProtocolType): Boolean {
        return protocol in ProtocolType.entries
    }

    private suspend fun initiateFailoverWithConsentCheck(configs: List<VpnConfig>) {
        val firstRunnable = configs.firstOrNull { isRunnableProtocol(it.protocol) }
        if (firstRunnable == null) {
            executeFailoverChain(configs)
            return
        }
        val prepareIntent = VpnService.prepare(context)
        if (prepareIntent != null) {
            pendingConsentConfig = firstRunnable
            pendingFailoverQueue = configs
            _uiState.value = _uiState.value.copy(
                isConnecting = false,
                requiresVpnConsent = true,
                extractionStatus = "Ready (${configs.size} servers). Tap Allow on VPN prompt..."
            )
            return
        }
        executeFailoverChain(configs)
    }

    // Failover chain: top 10 configs sorted descending by score, 8s per config, 60s total cap
    private suspend fun executeFailoverChain(configs: List<VpnConfig>) {
        val scoreById = savedServerDao.getAllServers().firstOrNull().orEmpty().associate { it.id to it.score }
        val candidates = configs
            .sortedByDescending { scoreById[it.id] ?: 0.0 }
            .take(10)

        var lastError: String? = null
        var connected = false

        val chainResult = withTimeoutOrNull(60_000L) {
            for ((index, rawCandidate) in candidates.withIndex()) {
                val candidate = applyCellularOptimizations(rawCandidate)
                _uiState.value = _uiState.value.copy(
                    extractionStatus = "Connecting [${index + 1}/${candidates.size}] (${candidate.protocol.name}): ${candidate.name}..."
                )
                FileLogger.logStateTransition(
                    "FAILOVER",
                    "TRYING",
                    "idx=${index + 1}/${candidates.size} ${candidate.protocol.name} ${candidate.serverAddress}:${candidate.port}"
                )

                val success = withTimeoutOrNull(8_000L) {
                    tunnelEngine.startTunnel(candidate, candidate.protocol)
                } ?: false

                if (success) {
                    activeVpnConfig = candidate
                    wasConnectedBeforeSignalLoss = true
                    val node = candidate.toServerNode(_uiState.value.networkMetrics.latencyMs)
                    recordReputation(candidate.id, true)
                    loadSavedServersFromDb()
                    _uiState.value = _uiState.value.copy(
                        isConnected = true,
                        isConnecting = false,
                        activeProtocol = candidate.protocol,
                        activeServer = node,
                        extractionStatus = "Connected (${candidate.protocol.name} • ${candidate.serverAddress})",
                        errorMessage = null
                    )
                    connected = true
                    return@withTimeoutOrNull true
                }

                lastError = when (val tState = tunnelEngine.tunnelState.value) {
                    is TunnelState.Error -> tState.message
                    else -> "Timed out or failed for ${candidate.serverAddress}:${candidate.port}"
                }
                recordReputation(candidate.id, false)
            }
            false
        } ?: false

        if (!connected && !chainResult) {
            val failureMsg = lastError ?: "All ${candidates.size} candidate server(s) failed or exceeded 60s budget."
            FileLogger.logStateTransition("FAILOVER", "FAILED", failureMsg)
            _uiState.value = _uiState.value.copy(
                isConnected = false,
                isConnecting = false,
                extractionStatus = "Failover exhausted (${candidates.size} tried)",
                errorMessage = failureMsg
            )
        }
    }

    private suspend fun recordReputation(serverId: String, success: Boolean) {
        val existing = serverReputationDao.getAllReputations().firstOrNull()?.firstOrNull { it.serverId == serverId }
        val newRate = if (success) {
            ((existing?.successRate ?: 100f) * 0.7f + 30f).coerceIn(0f, 100f)
        } else {
            ((existing?.successRate ?: 100f) * 0.6f).coerceIn(0f, 100f)
        }
        val now = System.currentTimeMillis()
        serverReputationDao.insertOrUpdate(
            ServerReputationEntity(
                serverId = serverId,
                avgLatencyMs = _uiState.value.networkMetrics.latencyMs,
                successRate = newRate,
                lastUpdatedTimestamp = now
            )
        )
        savedServerDao.getServerById(serverId)?.let { entity ->
            val newSuccess = if (success) entity.successCount + 1 else entity.successCount
            val newFailure = if (success) entity.failureCount else entity.failureCount + 1
            val newScore = (newSuccess * 10.0) - (newFailure * 5.0) + newRate
            savedServerDao.upsertServer(
                entity.copy(
                    score = newScore,
                    successCount = newSuccess,
                    failureCount = newFailure,
                    lastUsedAt = now
                )
            )
        }
    }

    private suspend fun persistAllConfigs(configs: List<VpnConfig>) {
        val now = System.currentTimeMillis()
        for (config in configs) {
            val existing = savedServerDao.getServerById(config.id)
            savedServerDao.upsertServer(
                SavedServerEntity(
                    id = config.id,
                    name = config.name,
                    serverAddress = config.serverAddress,
                    port = config.port,
                    protocolName = config.protocol.name,
                    publicKey = config.publicKey,
                    privateKey = config.privateKey,
                    clientIp = config.clientIp,
                    dnsCsv = config.dnsServers.joinToString(","),
                    lastPingMs = _uiState.value.networkMetrics.latencyMs,
                    rawUri = config.rawUri,
                    rawConfigText = config.rawConfigText,
                    score = existing?.score ?: 0.0,
                    successCount = existing?.successCount ?: 0,
                    failureCount = existing?.failureCount ?: 0,
                    lastUsedAt = existing?.lastUsedAt ?: 0L,
                    createdAt = existing?.createdAt ?: now
                )
            )
        }
        loadSavedServersFromDb()
    }

    private suspend fun loadSavedServersFromDb() {
        val entities = savedServerDao.getAllServers().firstOrNull().orEmpty()
        val reps = serverReputationDao.getAllReputations().firstOrNull().orEmpty().associateBy { it.serverId }
        val nodes = entities.map { entity ->
            val rep = reps[entity.id]
            ServerNode(
                id = entity.id,
                countryName = entity.name,
                countryCode = entity.protocolName.take(2),
                city = entity.serverAddress,
                host = entity.serverAddress,
                port = entity.port,
                protocol = ProtocolType.entries.firstOrNull { it.name == entity.protocolName } ?: ProtocolType.WIREGUARD,
                reputationScore = rep?.successRate ?: 100f,
                loadPercentage = 0,
                pingMs = rep?.avgLatencyMs ?: entity.lastPingMs,
                rawConfigText = entity.rawUri.ifBlank { entity.rawConfigText }
            )
        }
        _uiState.value = _uiState.value.copy(
            availableServers = nodes,
            activeServer = _uiState.value.activeServer ?: nodes.firstOrNull()
        )
    }

    private fun checkIgnoringBatteryOptimizations(): Boolean {
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } catch (_: Exception) {
            false
        }
    }

    private fun SavedServerEntity.toVpnConfig(): VpnConfig = VpnConfig(
        id = id,
        name = name,
        serverAddress = serverAddress,
        port = port,
        protocol = ProtocolType.entries.firstOrNull { it.name == protocolName } ?: ProtocolType.WIREGUARD,
        publicKey = publicKey,
        privateKey = privateKey,
        clientIp = clientIp,
        dnsServers = dnsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }.ifEmpty { listOf("1.1.1.1") },
        rawUri = rawUri,
        rawConfigText = rawConfigText
    )

    private fun VpnConfig.toServerNode(latencyMs: Int): ServerNode = ServerNode(
        id = id,
        countryName = name,
        countryCode = protocol.name.take(2),
        city = serverAddress,
        host = serverAddress,
        port = port,
        protocol = protocol,
        reputationScore = 100f,
        loadPercentage = 0,
        pingMs = latencyMs,
        rawConfigText = rawUri.ifBlank { rawConfigText }
    )
}
