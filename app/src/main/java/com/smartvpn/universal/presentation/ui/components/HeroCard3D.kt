package com.smartvpn.universal.presentation.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun HeroCard3D(
    modifier: Modifier = Modifier,
    isConnected: Boolean,
    isConnecting: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    var rotationX by remember { mutableFloatStateOf(0f) }
    var rotationY by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current.density

    val infiniteTransition = rememberInfiniteTransition(label = "holo_3d")
    val spinRadians by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sphere_spin"
    )
    val flowPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isConnected) 1800 else 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "data_flow_phase"
    )

    val accentColor = when {
        isConnected -> Color(0xFF00FFAA)
        isConnecting -> Color(0xFFFFB703)
        else -> Color(0xFF26D0CE)
    }

    Box(
        modifier = modifier
            .graphicsLayer(
                rotationX = rotationX,
                rotationY = rotationY,
                cameraDistance = 16f * density
            )
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = {
                        rotationX = 0f
                        rotationY = 0f
                    }
                ) { change, dragAmount ->
                    change.consume()
                    rotationY = (rotationY + dragAmount.x * 0.35f).coerceIn(-18f, 18f)
                    rotationX = (rotationX - dragAmount.y * 0.35f).coerceIn(-18f, 18f)
                }
            }
            .shadow(
                elevation = 28.dp,
                shape = RoundedCornerShape(30.dp),
                ambientColor = accentColor,
                spotColor = accentColor
            )
            .clip(RoundedCornerShape(30.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF141E30).copy(alpha = 0.94f),
                        Color(0xFF0E1624).copy(alpha = 0.97f),
                        Color(0xFF0A0E17)
                    )
                )
            )
            .border(
                width = 1.5.dp,
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.75f),
                        Color.White.copy(alpha = 0.14f),
                        accentColor.copy(alpha = 0.75f)
                    )
                ),
                shape = RoundedCornerShape(30.dp)
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = size.minDimension * 0.41f

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accentColor.copy(alpha = 0.22f), Color.Transparent),
                    center = center,
                    radius = radius * 1.35f
                ),
                center = center,
                radius = radius * 1.35f
            )

            val tilt = 0.42f + (rotationX * 0.015f)
            val yaw = spinRadians + (rotationY * 0.03f)
            val cosTilt = cos(tilt)
            val sinTilt = sin(tilt)

            for (m in 0 until 6) {
                val phi = yaw + (m * PI.toFloat() / 6f)
                val path = Path()
                var started = false
                for (step in 0..36) {
                    val theta = -PI.toFloat() / 2f + (step / 36f) * PI.toFloat()
                    val x0 = cos(theta) * cos(phi)
                    val y0 = sin(theta)
                    val z0 = cos(theta) * sin(phi)

                    val y1 = y0 * cosTilt - z0 * sinTilt
                    val z1 = y0 * sinTilt + z0 * cosTilt
                    val perspective = 2.6f / (2.6f - z1 * 0.55f)
                    val px = center.x + x0 * radius * perspective
                    val py = center.y + y1 * radius * perspective
                    if (!started) {
                        path.moveTo(px, py)
                        started = true
                    } else {
                        path.lineTo(px, py)
                    }
                }
                drawPath(
                    path = path,
                    color = accentColor.copy(alpha = 0.24f),
                    style = Stroke(width = 1.1.dp.toPx())
                )

                // Live 3D Data Flow packet node traveling along each 3D meridian
                val packetTheta = -PI.toFloat() / 2f + (((flowPhase + m * 0.16f) % 1f) * PI.toFloat())
                val xP = cos(packetTheta) * cos(phi)
                val yP = sin(packetTheta)
                val zP = cos(packetTheta) * sin(phi)
                val y1P = yP * cosTilt - zP * sinTilt
                val z1P = yP * sinTilt + zP * cosTilt
                val pScale = 2.6f / (2.6f - z1P * 0.55f)
                drawCircle(
                    color = if (isConnected) Color(0xFF00FFAA) else accentColor.copy(alpha = 0.65f),
                    radius = (if (isConnected) 3.4f else 2.2f) * pScale,
                    center = Offset(center.x + xP * radius * pScale, center.y + y1P * radius * pScale)
                )
            }

            for (lat in listOf(-0.55f, 0f, 0.55f)) {
                val rLat = cos(lat * PI.toFloat() / 2f)
                val yLat = sin(lat * PI.toFloat() / 2f)
                val path = Path()
                var started = false
                for (step in 0..40) {
                    val alpha = (step / 40f) * (2f * PI.toFloat())
                    val x0 = rLat * cos(alpha + yaw * 0.5f)
                    val z0 = rLat * sin(alpha + yaw * 0.5f)
                    val y1 = yLat * cosTilt - z0 * sinTilt
                    val z1 = yLat * sinTilt + z0 * cosTilt
                    val perspective = 2.6f / (2.6f - z1 * 0.55f)
                    val px = center.x + x0 * radius * perspective
                    val py = center.y + y1 * radius * perspective
                    if (!started) {
                        path.moveTo(px, py)
                        started = true
                    } else {
                        path.lineTo(px, py)
                    }
                }
                drawPath(
                    path = path,
                    color = Color.White.copy(alpha = if (lat == 0f) 0.28f else 0.14f),
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            content = content
        )
    }
}
