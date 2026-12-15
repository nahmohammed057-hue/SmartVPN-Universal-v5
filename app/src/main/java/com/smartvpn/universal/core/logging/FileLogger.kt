package com.smartvpn.universal.core.logging

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FileLogger {
    private const val LOG_FILE_NAME = "smartvpn.log"
    private const val MAX_BYTES = 200L * 1024L
    private const val KEEP_BYTES = 100 * 1024
    private val lock = Any()
    private val timestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        synchronized(lock) {
            val externalDir = runCatching { context.getExternalFilesDir(null) }.getOrNull()
            val targetDir = when {
                externalDir != null -> externalDir
                else -> {
                    val sdcardFallback = File("/sdcard/Android/data/${context.packageName}/files")
                    if (sdcardFallback.exists() || sdcardFallback.mkdirs()) {
                        sdcardFallback
                    } else {
                        context.filesDir
                    }
                }
            }
            if (!targetDir.exists()) targetDir.mkdirs()
            val file = File(targetDir, LOG_FILE_NAME)
            if (!file.exists()) {
                runCatching { file.createNewFile() }
            }
            logFile = file
        }
        log("FileLogger", "Initialized log at ${logFile?.absolutePath ?: "unavailable"}")
    }

    fun getLogFile(context: Context? = null): File? {
        if (logFile == null && context != null) {
            init(context)
        }
        return logFile
    }

    fun log(tag: String, message: String) {
        val file = logFile ?: return
        val ts = synchronized(timestampFormat) { timestampFormat.format(Date()) }
        val line = "[$ts] [$tag] $message\n"
        synchronized(lock) {
            runCatching {
                rotateIfNeeded(file)
                file.appendText(line, Charsets.UTF_8)
            }
        }
    }

    fun logFetch(url: String, statusCode: Int, bodyPreview: String) {
        val compact = bodyPreview.replace(Regex("""\s+"""), " ").take(200)
        log("FETCH", "url=$url status=$statusCode preview=$compact")
    }

    fun logParse(source: String, parsedCount: Int, details: String = "") {
        val suffix = if (details.isNotBlank()) " ($details)" else ""
        log("PARSE", "source=$source parsed=$parsedCount$suffix")
    }

    fun logEstablish(action: String, success: Boolean, details: String = "") {
        log("VPN_TUN", "action=$action success=$success $details".trim())
    }

    fun logStateTransition(from: String, to: String, reason: String = "") {
        val suffix = if (reason.isNotBlank()) " reason=$reason" else ""
        log("STATE", "$from -> $to$suffix")
    }

    fun shareLog(context: Context) {
        val file = getLogFile(context) ?: return
        synchronized(lock) {
            runCatching {
                if (!file.exists()) file.createNewFile()
                if (file.length() == 0L) {
                    file.writeText("SmartVPN Universal log initialized\n", Charsets.UTF_8)
                }
            }
        }
        runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "SmartVPN Universal Diagnostic Log")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, "Share SmartVPN Log").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }.onFailure { err ->
            log("FileLogger", "Share log failed: ${err.localizedMessage}")
        }
    }

    private fun rotateIfNeeded(file: File) {
        if (!file.exists() || file.length() <= MAX_BYTES) return
        val bytes = file.readBytes()
        if (bytes.size > KEEP_BYTES) {
            val start = bytes.size - KEEP_BYTES
            file.writeBytes(bytes.copyOfRange(start, bytes.size))
        }
    }
}
