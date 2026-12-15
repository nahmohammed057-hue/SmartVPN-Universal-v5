package com.smartvpn.universal.core.extraction

import android.content.pm.PackageManager
import android.util.Base64
import kotlinx.coroutines.delay
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import rikka.shizuku.Shizuku
import java.io.StringReader
import java.util.regex.Pattern

class ShizukuExtractor {

    fun isShizukuAvailable(): Boolean {
        return try {
            !Shizuku.isPreV11() &&
                Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    fun requestShizukuPermission(): Boolean {
        return try {
            if (Shizuku.isPreV11() || !Shizuku.pingBinder()) return false
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            }
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            false
        }
    }

    fun readClipboardViaShell(): String? {
        if (!isShizukuAvailable()) return null
        val output = runShell("cmd clipboard get-text 2>/dev/null || service call clipboard 2 i32 1 2>/dev/null").trim()
        if (output.isBlank() || output.contains("Unknown command", ignoreCase = true) || output.contains("Error", ignoreCase = true)) {
            return null
        }
        return output
    }

    suspend fun extractCopyShareViaUiAutomator(targetPackage: String, returnPackage: String): String? {
        if (!isShizukuAvailable()) return null
        return try {
            // Gently bring target VPN app forward without force-stopping or touching running tunnels
            runShell("monkey -p $targetPackage -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1")
            delay(1100L)

            var tapped = false
            for (attempt in 1..3) {
                val dumpXml = runShell(
                    "uiautomator dump /data/local/tmp/smartvpn_ui.xml >/dev/null 2>&1 && " +
                        "cat /data/local/tmp/smartvpn_ui.xml && rm -f /data/local/tmp/smartvpn_ui.xml"
                )
                if (dumpXml.contains("<node")) {
                    val coords = findCopyShareTapCoordinates(dumpXml)
                    if (coords != null) {
                        runShell("input tap ${coords.first} ${coords.second}")
                        tapped = true
                        delay(700L)
                        break
                    }
                }
                delay(500L)
            }

            val shellClip = if (tapped) readClipboardViaShell() else null
            // Return smoothly to SmartVPN Universal foreground
            runShell("monkey -p $returnPackage -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1")
            delay(350L)
            shellClip
        } catch (_: Exception) {
            null
        }
    }

    fun scanStorageFilesViaShizuku(packages: List<String>): List<Pair<String, ByteArray>> {
        if (!isShizukuAvailable()) return emptyList()
        val results = mutableListOf<Pair<String, ByteArray>>()
        return try {
            val paths = buildList {
                add("/sdcard/Download")
                for (pkg in packages) {
                    add("/sdcard/Android/data/$pkg")
                    add("/sdcard/Android/media/$pkg")
                }
            }.joinToString(" ")

            val listed = runShell(
                """find $paths -maxdepth 3 -type f \( -iname '*.conf' -o -iname '*.ovpn' -o -iname '*.json' -o -iname '*.xu' -o -iname '*.xut' -o -iname '*.txt' \) 2>/dev/null | head -n 25"""
            )
            val filePaths = listed.lineSequence().map { it.trim() }.filter { it.startsWith("/") }.toList()
            for (path in filePaths) {
                val b64 = runShell("base64 -w 0 \"$path\" 2>/dev/null || base64 \"$path\" 2>/dev/null")
                    .replace(Regex("""\s+"""), "")
                if (b64.isNotBlank()) {
                    try {
                        val bytes = Base64.decode(b64, Base64.DEFAULT)
                        val name = path.substringAfterLast('/')
                        results.add(name to bytes)
                    } catch (_: Exception) {
                    }
                }
            }
            results
        } catch (_: Exception) {
            results
        }
    }

    private fun findCopyShareTapCoordinates(xml: String): Pair<Int, Int>? {
        return try {
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(StringReader(xml))
            val boundsPattern = Pattern.compile("""\[(\d+),(\d+)\]\[(\d+),(\d+)\]""")

            var bestMatch: Pair<Int, Int>? = null
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == "node") {
                    val text = parser.getAttributeValue(null, "text").orEmpty()
                    val desc = parser.getAttributeValue(null, "content-desc").orEmpty()
                    val resId = parser.getAttributeValue(null, "resource-id").orEmpty()
                    val bounds = parser.getAttributeValue(null, "bounds").orEmpty()
                    val clickable = parser.getAttributeValue(null, "clickable") == "true"
                    val combined = "$text $desc $resId".lowercase()

                    val isTargetAction = combined.contains("copy") ||
                        combined.contains("export") ||
                        combined.contains("share") ||
                        combined.contains("clipboard") ||
                        combined.contains("نسخ") ||
                        combined.contains("مشاركة") ||
                        combined.contains("تصدير")

                    if (isTargetAction && bounds.isNotBlank()) {
                        val m = boundsPattern.matcher(bounds)
                        if (m.find()) {
                            val x1 = m.group(1)?.toIntOrNull() ?: 0
                            val y1 = m.group(2)?.toIntOrNull() ?: 0
                            val x2 = m.group(3)?.toIntOrNull() ?: 0
                            val y2 = m.group(4)?.toIntOrNull() ?: 0
                            val center = ((x1 + x2) / 2) to ((y1 + y2) / 2)
                            if (clickable || combined.contains("copy") || combined.contains("export")) {
                                return center
                            }
                            if (bestMatch == null) {
                                bestMatch = center
                            }
                        }
                    }
                }
                eventType = parser.next()
            }
            bestMatch
        } catch (_: Exception) {
            null
        }
    }

    private fun runShell(cmd: String): String {
        return try {
            val command = arrayOf("sh", "-c", cmd)
            val newProcessMethod = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            ).apply { isAccessible = true }
            val process = newProcessMethod.invoke(null, command, null, null) as Process
            val stdout = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            stdout
        } catch (_: Exception) {
            ""
        }
    }

    companion object {
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 1042
    }
}
