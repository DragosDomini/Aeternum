package com.example.aeternumportal.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.aeternumportal.data.SteamGame
import com.example.aeternumportal.data.rememberSteamArtwork
import com.example.aeternumportal.ui.theme.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

private data class WarpParticle(
    val angleRad: Float,
    val basePhase: Float,
    val speedFactor: Float,
    val isGold: Boolean
)

@Composable
fun PortalLaunchOverlay(
    game: SteamGame,
    motionReduction: Boolean,
    onCancel: () -> Unit,
    onLaunchReady: () -> Unit
) {
    BackHandler { onCancel() }

    val progress = remember(game.appId) { Animatable(0f) }
    val artwork = rememberSteamArtwork(game.headerImageUrl, game.fallbackImageUrl)
    val targetAccent = remember(artwork?.accentColorHex, game.accentColorHex) {
        Color(artwork?.accentColorHex ?: game.accentColorHex)
    }

    val particles = remember {
        List(42) { idx ->
            val angle = ((idx * 137.5f) % 360f) * (PI.toFloat() / 180f)
            val phase = (idx % 7) / 7f
            val speed = 0.75f + (idx % 5) * 0.22f
            WarpParticle(
                angleRad = angle,
                basePhase = phase,
                speedFactor = speed,
                isGold = idx % 3 == 0
            )
        }
    }

    val currentOnLaunchReady by rememberUpdatedState(onLaunchReady)

    LaunchedEffect(game.appId, motionReduction) {
        progress.snapTo(0f)
        if (motionReduction) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 280, easing = LinearEasing)
            )
        } else {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 1250, easing = FastOutLinearInEasing)
            )
        }
        currentOnLaunchReady()
    }

    val p = progress.value
    val tunnelDepth = p.pow(1.45f)
    val backdropAlpha = (p / 0.16f).coerceIn(0f, 1f)
    val flashAlpha = ((p - 0.80f) / 0.20f).coerceIn(0f, 1f)

    // Real Steam game artwork surges through the dimensional portal toward the viewer
    val cardScale = if (motionReduction) {
        1f + 0.08f * p
    } else {
        0.55f + (tunnelDepth * 1.15f)
    }
    val cardAlpha = if (p < 0.76f) {
        (p / 0.22f).coerceIn(0f, 1f)
    } else {
        (1f - ((p - 0.76f) / 0.20f)).coerceIn(0f, 1f)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepBlack.copy(alpha = 0.25f + 0.75f * backdropAlpha))
            .testTag("portal_launch_overlay"),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxDim = size.maxDimension
            if (maxDim <= 0f) return@Canvas

            val maxRadius = maxDim * 0.88f
            val coreGlowRadius = (maxRadius * (0.35f + 0.85f * tunnelDepth)).coerceAtLeast(1f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        PureWhite.copy(alpha = 0.25f + 0.45f * tunnelDepth),
                        targetAccent.copy(alpha = 0.55f),
                        CelestialGold.copy(alpha = 0.22f),
                        DeepBlack.copy(alpha = 0.92f)
                    ),
                    center = center,
                    radius = coreGlowRadius
                ),
                radius = coreGlowRadius,
                center = center
            )

            if (!motionReduction) {
                val ringCount = 10
                for (i in 0 until ringCount) {
                    val rawZ = (i / ringCount.toFloat() + tunnelDepth * 2.4f) % 1f
                    val projected = rawZ.pow(2.4f)
                    val radius = (12f + projected * maxRadius).coerceAtLeast(1f)
                    val ringAlpha = (sin(rawZ * PI).toFloat() * (0.25f + 0.65f * backdropAlpha)).coerceIn(0f, 0.95f)
                    val strokeW = 2f + projected * 10f
                    val ringColor = when {
                        i % 3 == 0 -> CelestialGold
                        i % 3 == 1 -> targetAccent
                        else -> PureWhite
                    }

                    drawCircle(
                        color = ringColor.copy(alpha = ringAlpha),
                        radius = radius,
                        center = center,
                        style = Stroke(width = strokeW)
                    )

                    if (i % 2 == 0) {
                        val spin = if (i % 4 == 0) p * 420f + i * 35f else -p * 360f - i * 25f
                        rotate(degrees = spin, pivot = center) {
                            drawArc(
                                color = CelestialGold.copy(alpha = ringAlpha * 0.9f),
                                startAngle = 0f,
                                sweepAngle = 68f,
                                useCenter = false,
                                topLeft = Offset(center.x - radius, center.y - radius),
                                size = Size(radius * 2f, radius * 2f),
                                style = Stroke(width = strokeW * 1.15f, cap = StrokeCap.Round)
                            )
                            drawArc(
                                color = targetAccent.copy(alpha = ringAlpha * 0.9f),
                                startAngle = 180f,
                                sweepAngle = 68f,
                                useCenter = false,
                                topLeft = Offset(center.x - radius, center.y - radius),
                                size = Size(radius * 2f, radius * 2f),
                                style = Stroke(width = strokeW * 1.15f, cap = StrokeCap.Round)
                            )
                        }
                    }
                }

                particles.forEach { particle ->
                    val travel = (particle.basePhase + tunnelDepth * 2.1f * particle.speedFactor) % 1f
                    val startDist = travel.pow(2.1f) * maxRadius * 0.85f + 28f
                    val streakLen = 18f + travel.pow(1.6f) * 140f * (0.4f + p)
                    val endDist = startDist + streakLen
                    val dx = cos(particle.angleRad)
                    val dy = sin(particle.angleRad)
                    val start = Offset(center.x + dx * startDist, center.y + dy * startDist)
                    val end = Offset(center.x + dx * endDist, center.y + dy * endDist)
                    val streakAlpha = ((1f - travel) * 0.25f + travel * 0.85f).coerceIn(0f, 0.95f) * backdropAlpha

                    drawLine(
                        color = if (particle.isGold) CelestialGold.copy(alpha = streakAlpha) else PureWhite.copy(alpha = streakAlpha),
                        start = start,
                        end = end,
                        strokeWidth = 2.2f + travel * 3.5f,
                        cap = StrokeCap.Round
                    )
                }
            }

            val gatewayRadius = (size.minDimension * (0.21f + 0.38f * tunnelDepth)).coerceAtLeast(1f)
            rotate(degrees = p * 320f, pivot = center) {
                drawCircle(
                    color = CelestialGold.copy(alpha = (1f - flashAlpha) * 0.9f),
                    radius = gatewayRadius,
                    center = center,
                    style = Stroke(width = 5f)
                )
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            contentAlignment = Alignment.Center
        ) {
            val targetCardWidth = minOf(maxWidth * 0.42f, maxHeight * 0.72f, 300.dp)
                .coerceAtLeast(180.dp)

            Column(
                modifier = Modifier
                    .padding(horizontal = 32.dp)
                    .graphicsLayer {
                        scaleX = cardScale
                        scaleY = cardScale
                    }
                    .alpha(cardAlpha),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .width(targetCardWidth)
                        .aspectRatio(460f / 215f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Charcoal.copy(alpha = 0.92f))
                        .border(2.dp, CelestialGold, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (artwork != null) {
                        Image(
                            bitmap = artwork.bitmap,
                            contentDescription = game.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.SportsEsports,
                            contentDescription = game.title,
                            tint = CelestialGold,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "ENTERING STEAM PORTAL",
                    style = MaterialTheme.typography.labelLarge,
                    color = CelestialGold,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = game.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = PureWhite,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = "steam://rungameid/${game.appId}  •  Press B to cancel",
                    style = MaterialTheme.typography.labelSmall,
                    color = Silver
                )
            }
        }

        if (flashAlpha > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                PureWhite.copy(alpha = flashAlpha),
                                CelestialGold.copy(alpha = flashAlpha * 0.85f),
                                targetAccent.copy(alpha = flashAlpha * 0.7f)
                            )
                        )
                    )
            )
        }
    }
}
