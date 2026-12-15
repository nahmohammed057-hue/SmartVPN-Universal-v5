package com.smartvpn.universal.presentation.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartvpn.universal.core.logging.FileLogger
import com.smartvpn.universal.domain.model.PerformanceProfile
import com.smartvpn.universal.presentation.viewmodel.MainViewModel

@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToManualImport: () -> Unit,
    onNavigateToPermissions: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var extraChannelsText by remember(state.extraTelegramChannelsText) {
        mutableStateOf(state.extraTelegramChannelsText)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0E17))
            .systemBarsPadding()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = "Engine Controls",
                    color = Color.White.copy(alpha = 0.95f),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(
                    onClick = onNavigateToPermissions,
                    modifier = Modifier
                        .size(30.dp)
                        .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(9.dp))
                        .border(1.dp, Color(0xFFFFB703).copy(alpha = 0.45f), RoundedCornerShape(9.dp))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = "Permissions Hub",
                        tint = Color(0xFFFFB703),
                        modifier = Modifier.size(16.dp)
                    )
                }

                IconButton(
                    onClick = onNavigateToManualImport,
                    modifier = Modifier
                        .size(30.dp)
                        .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(9.dp))
                        .border(1.dp, Color(0xFF26D0CE).copy(alpha = 0.45f), RoundedCornerShape(9.dp))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.UploadFile,
                        contentDescription = "Manual Import",
                        tint = Color(0xFF26D0CE),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // Performance Profiles Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PerformanceProfile.entries.forEach { profile ->
                val selected = state.activeProfile == profile
                Text(
                    text = profile.displayName,
                    color = if (selected) Color(0xFF0A0E17) else Color.White.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(
                            if (selected) Color(0xFF00FFAA) else Color.White.copy(alpha = 0.07f),
                            RoundedCornerShape(10.dp)
                        )
                        .border(
                            1.dp,
                            if (selected) Color(0xFF00FFAA) else Color.White.copy(alpha = 0.16f),
                            RoundedCornerShape(10.dp)
                        )
                        .clickable { viewModel.setPerformanceProfile(profile) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                SettingActionRow(
                    title = "Permissions Hub",
                    subtitle = "Manage VPN, Shizuku, Overlay, Usage, Notifications, Doze & Storage",
                    statusLabel = "OPEN",
                    onAction = onNavigateToPermissions
                )
            }
            item {
                SettingActionRow(
                    title = "Share log",
                    subtitle = "Export /sdcard/Android/data/.../files/smartvpn.log",
                    statusLabel = "SHARE",
                    onAction = { FileLogger.shareLog(context) }
                )
            }
            item {
                SettingToggleRow(
                    title = "Kill Switch",
                    subtitle = "Hot-Standby Auto-Heal & drop protection",
                    enabled = state.killSwitchEnabled,
                    onToggle = { viewModel.toggleKillSwitch(it) }
                )
            }
            item {
                SettingToggleRow(
                    title = "Auto Failover",
                    subtitle = "Top-10 scored fallback (WG / VLESS / VMess / Trojan / SS / OVPN / SSH)",
                    enabled = state.autoFailoverEnabled,
                    onToggle = { viewModel.toggleAutoFailover(it) }
                )
            }
            item {
                SettingToggleRow(
                    title = "Predictive CQS",
                    subtitle = "Connection trend: ${state.cqsTrend}",
                    enabled = state.predictiveCqsEnabled,
                    onToggle = { viewModel.togglePredictiveCqs(it) }
                )
            }
            item {
                SettingToggleRow(
                    title = "Cellular MTU / MSS Probe",
                    subtitle = "MTU ${state.cellularMtu}B / MSS ${state.cellularMss}B",
                    enabled = state.cellularMtu <= 1360,
                    onToggle = { viewModel.toggleCellularMtu(it) }
                )
            }
            item {
                SettingToggleRow(
                    title = "DPI Bypass",
                    subtitle = "Mode: ${state.dpiProtocol}",
                    enabled = state.dpiBypassActive,
                    onToggle = { viewModel.toggleDpiBypass(it) }
                )
            }
            item {
                SettingToggleRow(
                    title = "Data & Battery Saver",
                    subtitle = if (state.dataSaverEnabled) "Low-frequency 15s polling" else "Standard 5s telemetry",
                    enabled = state.dataSaverEnabled,
                    onToggle = { viewModel.toggleDataSaver(it) }
                )
            }
            item {
                SettingToggleRow(
                    title = "Weak Signal Stabilization",
                    subtitle = "Auto tighten MTU <= 1320B on weak cellular",
                    enabled = state.weakSignalStabilizationEnabled,
                    onToggle = { viewModel.toggleWeakSignalStabilization(it) }
                )
            }
            item {
                SettingToggleRow(
                    title = "Shizuku Storage Bridge",
                    subtitle = if (state.shizukuReady) "Authorized (Zero-Root)" else "Tap to authorize Shizuku",
                    enabled = state.shizukuReady,
                    onToggle = { viewModel.requestShizukuAuthorization() }
                )
            }
            item {
                SettingActionRow(
                    title = "Battery Doze Exemption",
                    subtitle = if (state.isIgnoringBatteryOptimizations) "Unrestricted background allowed" else "Allow unrestricted VPN runtime",
                    statusLabel = if (state.isIgnoringBatteryOptimizations) "OK" else "FIX",
                    onAction = {
                        try {
                            val intent = Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                        } catch (_: Exception) {
                        }
                    }
                )
            }
            item {
                SettingActionRow(
                    title = "Smart DNS (DoH/DoT) & RSA",
                    subtitle = "${state.activeDnsResolver} (${state.activeDotHost}) • RSA ${if (state.skillsVerified) "OK" else "ERR"}",
                    statusLabel = "SYNC",
                    onAction = { viewModel.refreshTelemetry() }
                )
            }
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
                        .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "قنوات تيليجرام إضافية",
                                color = Color.White.copy(alpha = 0.94f),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = if (state.telegramFetchInProgress) {
                                    "جاري الجلب من قنوات تيليجرام..."
                                } else {
                                    "أسماء القنوات مفصولة بفاصلة (تُخزَّن في Room • كاش 6 ساعات)"
                                },
                                color = Color.White.copy(alpha = 0.56f),
                                fontSize = 11.sp
                            )
                        }
                        IconButton(
                            onClick = { viewModel.syncTelegramChannelsNow(force = true) },
                            modifier = Modifier
                                .size(30.dp)
                                .background(Color(0xFF26D0CE).copy(alpha = 0.15f), RoundedCornerShape(9.dp))
                                .border(1.dp, Color(0xFF26D0CE).copy(alpha = 0.45f), RoundedCornerShape(9.dp))
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = "Sync Telegram Channels",
                                tint = Color(0xFF26D0CE),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = extraChannelsText,
                            onValueChange = { extraChannelsText = it },
                            placeholder = {
                                Text(
                                    text = "channel_one, channel_two",
                                    fontSize = 11.sp,
                                    color = Color.White.copy(alpha = 0.4f)
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            textStyle = androidx.compose.ui.text.TextStyle(
                                color = Color.White,
                                fontSize = 12.sp
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color(0xFF00FFAA),
                                unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                                focusedContainerColor = Color.Black.copy(alpha = 0.25f),
                                unfocusedContainerColor = Color.Black.copy(alpha = 0.2f)
                            )
                        )
                        IconButton(
                            onClick = { viewModel.updateExtraTelegramChannels(extraChannelsText) },
                            modifier = Modifier
                                .size(32.dp)
                                .background(Color(0xFF00FFAA).copy(alpha = 0.18f), RoundedCornerShape(9.dp))
                                .border(1.dp, Color(0xFF00FFAA).copy(alpha = 0.5f), RoundedCornerShape(9.dp))
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Save Telegram Channels",
                                tint = Color(0xFF00FFAA),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                color = Color.White.copy(alpha = 0.94f),
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp
            )
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.56f),
                fontSize = 11.sp
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.scale(0.8f),
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0A0E17),
                checkedTrackColor = Color(0xFF00FFAA),
                uncheckedThumbColor = Color.White.copy(alpha = 0.7f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.16f)
            )
        )
    }
}

@Composable
private fun SettingActionRow(
    title: String,
    subtitle: String,
    statusLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                color = Color.White.copy(alpha = 0.94f),
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp
            )
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.56f),
                fontSize = 11.sp
            )
        }
        IconButton(
            onClick = onAction,
            modifier = Modifier
                .size(30.dp)
                .background(Color(0xFF26D0CE).copy(alpha = 0.15f), RoundedCornerShape(9.dp))
                .border(1.dp, Color(0xFF26D0CE).copy(alpha = 0.45f), RoundedCornerShape(9.dp))
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = "$statusLabel $title",
                tint = Color(0xFF26D0CE),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
