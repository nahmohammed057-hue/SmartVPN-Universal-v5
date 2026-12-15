package com.smartvpn.universal.presentation.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartvpn.universal.domain.model.ServerNode
import com.smartvpn.universal.presentation.ui.components.BottomBarsSection
import com.smartvpn.universal.presentation.ui.components.HeroCard3D
import com.smartvpn.universal.presentation.ui.components.MainGlowButton
import com.smartvpn.universal.presentation.ui.components.TopMetricsSection
import com.smartvpn.universal.presentation.viewmodel.MainViewModel
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onNavigateToSettings: () -> Unit,
    onNavigateToManualImport: () -> Unit,
    onNavigateToPermissions: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showServerSheet by remember { mutableStateOf(false) }
    var copiedNotice by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    // Step (D): Auto-open Manual Import screen when Steps A–C yield no valid configs
    LaunchedEffect(state.requiresManualImport) {
        if (state.requiresManualImport) {
            viewModel.consumeManualImportTrigger()
            onNavigateToManualImport()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0E17))
            .systemBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TopMetricsSection(
            isConnected = state.isConnected,
            isConnecting = state.isConnecting,
            metrics = state.networkMetrics,
            cqsScore = state.cqsScore,
            discoveredAppsCount = state.discoveredAppsCount,
            shizukuReady = state.shizukuReady,
            isCaptivePortal = state.isCaptivePortalDetected,
            statusMessage = state.extractionStatus,
            onImportClick = onNavigateToManualImport,
            onPermissionsClick = onNavigateToPermissions,
            onSettingsClick = onNavigateToSettings
        )

        HeroCard3D(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            isConnected = state.isConnected,
            isConnecting = state.isConnecting
        ) {
            // Strict vertical 3-tier layout preventing any overlap between badge, CONNECT button, and TX/RX
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "${state.activeProfile.displayName.uppercase()} • ${state.activeProtocol.name}${if (state.dpiBypassActive) " • ${state.dpiProtocol}" else ""}",
                    color = Color(0xFF00FFAA),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.width(38.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        SmallSideIconButton(
                            icon = Icons.Rounded.Radar,
                            description = "Scan VPN Apps",
                            tint = Color(0xFF26D0CE),
                            onClick = { viewModel.scanVpnClients() }
                        )
                        SmallSideIconButton(
                            icon = Icons.Rounded.AutoAwesome,
                            description = "Auto Best Server",
                            tint = Color(0xFF00FFAA),
                            onClick = { viewModel.autoSelectBestServer() }
                        )
                    }

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        MainGlowButton(
                            isConnected = state.isConnected,
                            isConnecting = state.isConnecting,
                            onClick = { viewModel.onMainButtonClicked() }
                        )
                    }

                    Column(
                        modifier = Modifier.width(38.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        SmallSideIconButton(
                            icon = Icons.Rounded.UploadFile,
                            description = "Import Config",
                            tint = Color(0xFF26D0CE),
                            onClick = onNavigateToManualImport
                        )
                        SmallSideIconButton(
                            icon = Icons.Rounded.VerifiedUser,
                            description = "Permissions Hub",
                            tint = Color(0xFFFFB703),
                            onClick = onNavigateToPermissions
                        )
                        SmallSideIconButton(
                            icon = Icons.Rounded.Settings,
                            description = "Settings",
                            tint = Color(0xFF00FFAA),
                            onClick = onNavigateToSettings
                        )
                    }
                }

                // Dedicated separate TX / RX row strictly below the main button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "TX: ${formatBytes(state.bytesTx)}",
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    Text(
                        text = "RX: ${formatBytes(state.bytesRx)}",
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        if (copiedNotice != null || state.infoMessage != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF00FFAA).copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                    .border(1.dp, Color(0xFF00FFAA).copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = copiedNotice ?: state.infoMessage ?: "",
                    color = Color(0xFF00FFAA),
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    copiedNotice = null
                    viewModel.clearInfo()
                }) {
                    Text("OK", color = Color.White, fontSize = 10.sp)
                }
            }
        }

        if (state.errorMessage != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFFF3366).copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                    .border(1.dp, Color(0xFFFF3366).copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = state.errorMessage ?: "",
                    color = Color(0xFFFF8FA3),
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onNavigateToManualImport) {
                    Text(
                        text = "IMPORT",
                        color = Color(0xFF00FFAA),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        BottomBarsSection(
            activeServer = state.activeServer,
            serverCount = state.availableServers.size,
            activeProtocol = state.activeProtocol,
            carrierName = state.carrierName,
            networkType = state.networkMetrics.networkType,
            cellularMtu = state.cellularMtu,
            isIpv6Only = state.isIpv6Only,
            isCgnat = state.isCgnatDetected,
            onServerBarClick = { showServerSheet = true },
            onCarrierBarClick = { viewModel.refreshTelemetry() }
        )
    }

    if (showServerSheet) {
        ModalBottomSheet(
            onDismissRequest = { showServerSheet = false },
            containerColor = Color(0xFF141E30),
            contentColor = Color.White
        ) {
            ServerListSheetContent(
                servers = state.availableServers,
                activeServerId = state.activeServer?.id,
                onSelectServer = { server ->
                    showServerSheet = false
                    viewModel.switchServer(server)
                },
                onCopyServer = { server ->
                    viewModel.copyServerConfig(server) { configText ->
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("SmartVPN Config", configText))
                        copiedNotice = "Copied config: ${server.countryName}"
                    }
                },
                onAutoBest = {
                    showServerSheet = false
                    viewModel.autoSelectBestServer()
                },
                onManualImport = {
                    showServerSheet = false
                    onNavigateToManualImport()
                }
            )
        }
    }
}

@Composable
private fun SmallSideIconButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(32.dp)
            .background(Color.White.copy(alpha = 0.06f), CircleShape)
            .border(1.dp, tint.copy(alpha = 0.35f), CircleShape)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun ServerListSheetContent(
    servers: List<ServerNode>,
    activeServerId: String?,
    onSelectServer: (ServerNode) -> Unit,
    onCopyServer: (ServerNode) -> Unit,
    onAutoBest: () -> Unit,
    onManualImport: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Extracted & Saved Servers (${servers.size})",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = onAutoBest) {
                    Text("AUTO BEST", color = Color(0xFF00FFAA), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onManualImport) {
                    Text("ADD", color = Color(0xFF26D0CE), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (servers.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Text(
                    text = "No servers extracted or imported yet. Tap ADD to import via SAF file, URL subscription, or raw paste.",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 12.sp
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.height(280.dp)
            ) {
                items(servers, key = { it.id }) { server ->
                    val isSelected = server.id == activeServerId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (isSelected) Color(0xFF00FFAA).copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.3f),
                                RoundedCornerShape(14.dp)
                            )
                            .border(
                                BorderStroke(1.dp, if (isSelected) Color(0xFF00FFAA) else Color.White.copy(alpha = 0.12f)),
                                RoundedCornerShape(14.dp)
                            )
                            .clickable { onSelectServer(server) }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = server.countryName,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "${server.host}:${server.port} • ${server.protocol.name} • ${server.pingMs}ms",
                                color = Color.White.copy(alpha = 0.65f),
                                fontSize = 11.sp
                            )
                        }
                        IconButton(
                            onClick = { onCopyServer(server) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = "Copy Config",
                                tint = Color(0xFF26D0CE),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "${bytes}B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1fKB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.2fMB", mb)
}
