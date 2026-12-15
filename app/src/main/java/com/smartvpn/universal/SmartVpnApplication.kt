package com.smartvpn.universal

import android.app.Application
import com.smartvpn.universal.core.database.SmartVpnDatabase
import com.smartvpn.universal.core.decision.DecisionManager
import com.smartvpn.universal.core.decision.DecisionManagerImpl
import com.smartvpn.universal.core.engine.TunnelEngine
import com.smartvpn.universal.core.engine.TunnelEngineImpl
import com.smartvpn.universal.core.engine.XrayCoreManager
import com.smartvpn.universal.core.extraction.ExtractionEngine
import com.smartvpn.universal.core.extraction.ExtractionEngineImpl
import com.smartvpn.universal.core.extraction.ExtractionErrorRecovery
import com.smartvpn.universal.core.extraction.PantegnosDecryptor
import com.smartvpn.universal.core.extraction.ShizukuExtractor
import com.smartvpn.universal.core.extraction.UniversalDiscovery
import com.smartvpn.universal.core.logging.FileLogger
import com.smartvpn.universal.core.ml.FormatClassifier
import com.smartvpn.universal.core.ml.FormatClassifierImpl
import com.smartvpn.universal.core.network.NetworkMonitorImpl
import com.smartvpn.universal.core.optimizer.CellularOptimizer
import com.smartvpn.universal.core.optimizer.MtuProber

class SmartVpnApplication : Application() {

    lateinit var database: SmartVpnDatabase
        private set

    lateinit var formatClassifier: FormatClassifier
        private set

    lateinit var tunnelEngine: TunnelEngine
        private set

    lateinit var extractionEngine: ExtractionEngine
        private set

    lateinit var universalDiscovery: UniversalDiscovery
        private set

    lateinit var networkMonitor: NetworkMonitorImpl
        private set

    lateinit var cellularOptimizer: CellularOptimizer
        private set

    lateinit var decisionManager: DecisionManager
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        FileLogger.init(applicationContext)
        XrayCoreManager.init(applicationContext)

        database = SmartVpnDatabase.getInstance(applicationContext)
        formatClassifier = FormatClassifierImpl(applicationContext)
        val shizukuExtractor = ShizukuExtractor()
        val pantegnosDecryptor = PantegnosDecryptor()

        extractionEngine = ExtractionEngineImpl(
            context = applicationContext,
            shizukuExtractor = shizukuExtractor,
            pantegnosDecryptor = pantegnosDecryptor
        )
        universalDiscovery = UniversalDiscovery(applicationContext)
        tunnelEngine = TunnelEngineImpl(applicationContext)
        networkMonitor = NetworkMonitorImpl(applicationContext)
        cellularOptimizer = CellularOptimizer(
            context = applicationContext,
            mtuProber = MtuProber()
        )

        decisionManager = DecisionManagerImpl(
            context = applicationContext,
            tunnelEngine = tunnelEngine,
            extractionEngine = extractionEngine,
            universalDiscovery = universalDiscovery,
            networkMonitor = networkMonitor,
            cellularOptimizer = cellularOptimizer,
            savedServerDao = database.savedServerDao(),
            serverReputationDao = database.serverReputationDao(),
            telegramChannelDao = database.telegramChannelDao(),
            formatClassifier = formatClassifier,
            errorRecovery = ExtractionErrorRecovery()
        )
    }

    companion object {
        lateinit var instance: SmartVpnApplication
            private set
    }
}
