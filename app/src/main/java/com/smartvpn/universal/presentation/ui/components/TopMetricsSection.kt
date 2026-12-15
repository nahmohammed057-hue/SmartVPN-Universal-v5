package com.smartvpn.universal.presentation.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smartvpn.universal.domain.model.NetworkMetrics

@Composable
fun TopMetricsSection(
    isConnected: Boolean,
    isConnecting: Boolean,
    metrics: NetworkMetrics,
    cqsScore: Float,
    discoveredAppsCount: Int,
    shizukuReady: Boolean,
    isCaptivePortal: Boolean,
    statusMessage: String,
    onImportClick: () -> Unit,
    onPermissionsClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
    val ringColor = when {
        isConnected -> Color(0xFF00FFAA)
        isConnecting -> Color(0xFFFFB703)
        else -> Color(0xFFFF3366)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White.copy(alpha = 0.07f), RoundedCornerShape(22.dp))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)), RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Canvas(modifier = Modifier.size(22.dp)) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(ringColor.copy(alpha = 0.65f), Color.Transparent)
                        ),
                        radius = size.minDimension * 0.72f
                    )
                    drawCircle(
                        color = ringColor,
                        radius = size.minDimension * 0.28f
                    )
                    drawCircle(
                        color = ringColor.copy(alpha = 0.75f),
                        radius = size.minDimension * 0.45f,
                        style = Stroke(width = 1.8.dp.toPx())
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            isConnected -> "CONNECTED"
                            isConnecting -> "CONNECTING"
                            isCaptivePortal -> "CAPTIVE PORTAL"
                            else -> "DISCONNECTED"
                        },
                        color = Color.White.copy(alpha = 0.95f),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        letterSpacing = 1.1.sp
                    )
                    Text(
                        text = "$statusMessage • Apps: $discoveredAppsCount • Shizuku: ${if (shizukuReady) "ON" else "OFF"}",
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(
                    onClick = onImportClick,
                    modifier = Modifier
                        .size(30.dp)
                        .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(9.dp))
                        .border(1.dp, Color(0xFF26D0CE).copy(alpha = 0.35f), RoundedCornerShape(9.dp))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.UploadFile,
                        contentDescription = "Manual Import",
                        tint = Color(0xFF26D0CE),
                        modifier = Modifier.size(16.dp)
                    )
                }

                IconButton(
                    onClick = onPermissionsClick,
                    modifier = Modifier
                        .size(30.dp)
                        .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(9.dp))
                        .border(1.dp, Color(0xFFFFB703).copy(alpha = 0.4f), RoundedCornerShape(9.dp))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = "Permissions Hub",
                        tint = Color(0xFFFFB703),
                        modifier = Modifier.size(16.dp)
                    )
                }

                IconButton(
                    onClick = onSettingsClick,
                    modifier = Modifier
                        .size(30.dp)
                        .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(9.dp))
                        .border(1.dp, Color(0xFF00FFAA).copy(alpha = 0.4f), RoundedCornerShape(9.dp))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Engine Settings",
                        tint = Color(0xFF00FFAA),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            MetricBadge(label = "LATENCY", value = "${metrics.latencyMs}ms")
            MetricBadge(label = "JITTER", value = "${metrics.jitterMs}ms")
            MetricBadge(label = "CQS", value = "${cqsScore.toInt()}%")
            MetricBadge(label = "SIGNAL", value = "${metrics.signalStrengthDbm}dBm")
        }
    }
}

@Composable
private fun MetricBadge(label: String, value: String) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.5f),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = value,
            color = Color(0xFF00FFAA),
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp
        )
    }
}
