package com.smartvpn.universal.presentation.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun MainGlowButton(
    isConnected: Boolean,
    isConnecting: Boolean,
    onClick: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "glow_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(950, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    val activeScale = if (isConnecting || isConnected) pulseScale else 1.0f

    val glowColor = when {
        isConnected -> Color(0xFF00FFAA)
        isConnecting -> Color(0xFFFFB703)
        else -> Color(0xFF26D0CE)
    }

    Box(
        modifier = Modifier
            .size(144.dp)
            .scale(activeScale)
            .shadow(
                elevation = 32.dp,
                shape = CircleShape,
                ambientColor = glowColor,
                spotColor = glowColor
            )
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = when {
                        isConnected -> listOf(Color(0xFF00FFAA).copy(alpha = 0.38f), Color(0xFF042F2E), Color(0xFF0A0E17))
                        isConnecting -> listOf(Color(0xFFFFB703).copy(alpha = 0.38f), Color(0xFF7C2D12), Color(0xFF0A0E17))
                        else -> listOf(Color(0xFF26D0CE).copy(alpha = 0.34f), Color(0xFF1A2980), Color(0xFF0A0E17))
                    }
                )
            )
            .border(2.dp, glowColor.copy(alpha = 0.9f), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.PowerSettingsNew,
                contentDescription = "Connect or Disconnect VPN",
                tint = glowColor,
                modifier = Modifier.size(38.dp)
            )
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = when {
                    isConnected -> "SECURED"
                    isConnecting -> "CONNECTING"
                    else -> "CONNECT"
                },
                color = Color.White.copy(alpha = 0.95f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            )
        }
    }
}
