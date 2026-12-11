package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.domain.model.AuthenticityVerdict
import com.example.ui.theme.LocalTrueBitColors
import java.util.Locale

/**
 * Tactile spring press scale feedback for cards and interactive containers.
 */
fun Modifier.tactilePress(
    enabled: Boolean = true,
    pressedScale: Float = 0.98f,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "tactile_press_scale"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = androidx.compose.material3.ripple(),
            onClick = onClick
        )
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }
}

fun formatDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(1L)
    val mins = totalSec / 60
    val secs = totalSec % 60
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

fun formatSampleRateKhz(sampleRateHz: Int): String {
    return if (sampleRateHz % 1000 == 0) {
        "${sampleRateHz / 1000} kHz"
    } else {
        String.format(Locale.US, "%.1f kHz", sampleRateHz / 1000.0)
    }
}

@Composable
fun VerdictBadge(
    verdict: AuthenticityVerdict,
    authenticityScore: Int? = null,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LocalTrueBitColors.current
    val (bgColor, fgColor, label) = when (verdict) {
        AuthenticityVerdict.TRUE_LOSSLESS -> Triple(
            colors.emeraldVerdictBg,
            colors.emeraldVerdict,
            if (compact) "Lossless" else "True Lossless"
        )
        AuthenticityVerdict.UPSAMPLED -> Triple(
            colors.amberVerdictBg,
            colors.amberVerdict,
            if (compact) "Upsampled" else "Padded / Upsampled"
        )
        AuthenticityVerdict.FAKE_TRANSCODE -> Triple(
            colors.crimsonVerdictBg,
            colors.crimsonVerdict,
            if (compact) "Fake" else "Fake Transcode"
        )
    }

    val animatedBg by animateColorAsState(bgColor, tween(220), label = "verdict_bg")
    val animatedFg by animateColorAsState(fgColor, tween(220), label = "verdict_fg")

    Surface(
        color = animatedBg,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = if (compact) 8.dp else 10.dp, vertical = 4.dp)
        ) {
            val icon = when (verdict) {
                AuthenticityVerdict.TRUE_LOSSLESS -> Icons.Filled.CheckCircle
                AuthenticityVerdict.UPSAMPLED -> Icons.Filled.Warning
                AuthenticityVerdict.FAKE_TRANSCODE -> Icons.Filled.Error
            }
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = animatedFg,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (authenticityScore != null) "$label · $authenticityScore%" else label,
                style = MaterialTheme.typography.labelSmall,
                color = animatedFg,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
fun MasterLockBadge(modifier: Modifier = Modifier) {
    val colors = LocalTrueBitColors.current
    Surface(
        color = colors.emeraldVerdictBg,
        shape = RoundedCornerShape(999.dp),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = "Master Copy",
                tint = colors.emeraldVerdict,
                modifier = Modifier.size(12.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Master",
                style = MaterialTheme.typography.labelSmall,
                color = colors.emeraldVerdict,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

/**
 * Animated circular authenticity score gauge for the Single-File Inspector.
 */
@Composable
fun AuthenticityScoreRing(
    score: Int,
    verdict: AuthenticityVerdict,
    size: Dp = 68.dp,
    modifier: Modifier = Modifier
) {
    val colors = LocalTrueBitColors.current
    val ringColor by animateColorAsState(
        targetValue = when (verdict) {
            AuthenticityVerdict.TRUE_LOSSLESS -> colors.emeraldVerdict
            AuthenticityVerdict.UPSAMPLED -> colors.amberVerdict
            AuthenticityVerdict.FAKE_TRANSCODE -> colors.crimsonVerdict
        },
        animationSpec = tween(260),
        label = "ring_color"
    )
    val trackColor = MaterialTheme.colorScheme.outlineVariant
    val animatedSweep by animateFloatAsState(
        targetValue = (score.coerceIn(0, 100) / 100f) * 360f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "score_ring_sweep"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 6.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = animatedSweep,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedContent(
                targetState = score,
                transitionSpec = {
                    (fadeIn(tween(180)) + scaleIn(initialScale = 0.9f)) togetherWith fadeOut(tween(120))
                },
                label = "score_text"
            ) { value ->
                Text(
                    text = "$value%",
                    style = MaterialTheme.typography.titleMedium,
                    color = ringColor,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

/**
 * Animated pulsing live equalizer waveform shown while scanning.
 */
@Composable
fun ScanningPulseWaveform(
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "scan_wave")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "scan_wave_phase"
    )

    Canvas(modifier = modifier.height(22.dp)) {
        val barCount = 5
        val gap = 3.dp.toPx()
        val barW = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(2.5f)
        for (i in 0 until barCount) {
            val wave = ((kotlin.math.sin(phase + i * 0.9f) + 1f) / 2f).coerceIn(0.22f, 1f)
            val barH = size.height * wave
            val x = i * (barW + gap)
            val y = (size.height - barH) / 2f
            drawRoundRect(
                color = accentColor,
                topLeft = Offset(x, y),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

/**
 * Subtle breathing empty-state icon badge.
 */
@Composable
fun AnimatedEmptyStateBadge(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    backgroundColor: Color,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "empty_pulse")
    val scale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "empty_scale"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(64.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(backgroundColor)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(30.dp)
        )
    }
}

@Composable
fun InteractiveSpectrogramCanvas(
    spectrumBinsDb: List<Float>,
    sampleRateHz: Int,
    spectralCutoffHz: Int,
    verdict: AuthenticityVerdict,
    isCompact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LocalTrueBitColors.current
    val bins = if (spectrumBinsDb.isEmpty()) List(48) { -24f - it * 0.8f } else spectrumBinsDb
    var selectedBinIndex by remember(bins) { mutableIntStateOf(-1) }

    // Smooth entry reveal animation whenever spectrum data changes
    val revealProgress = remember(bins) { Animatable(0f) }
    LaunchedEffect(bins) {
        revealProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
        )
    }

    val nyquistHz = (sampleRateHz / 2).coerceAtLeast(22_050)
    val cutoffRatio = (spectralCutoffHz.toFloat() / nyquistHz.toFloat()).coerceIn(0.15f, 1.0f)

    val barAccent by animateColorAsState(
        targetValue = when (verdict) {
            AuthenticityVerdict.TRUE_LOSSLESS -> colors.emeraldVerdict
            AuthenticityVerdict.UPSAMPLED -> colors.amberVerdict
            AuthenticityVerdict.FAKE_TRANSCODE -> colors.crimsonVerdict
        },
        animationSpec = tween(240),
        label = "spectrum_accent"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val cutoffKhz = String.format(Locale.US, "%.1f kHz", spectralCutoffHz / 1000f)
            val nyquistKhz = String.format(Locale.US, "%.1f kHz", nyquistHz / 1000f)
            Text(
                text = if (selectedBinIndex in bins.indices) {
                    val tappedFreqKhz = ((selectedBinIndex + 1).toFloat() / bins.size.toFloat()) * (nyquistHz / 1000f)
                    String.format(Locale.US, "%.1f kHz  ·  %.0f dB", tappedFreqKhz, bins[selectedBinIndex])
                } else {
                    "Cutoff $cutoffKhz  ·  Max $nyquistKhz"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!isCompact) {
                Text(
                    text = "Tap bars to probe",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isCompact) 54.dp else 116.dp)
                .pointerInput(bins) {
                    detectTapGestures { offset ->
                        val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 0.999f)
                        selectedBinIndex = (ratio * bins.size).toInt()
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val barCount = bins.size
                val slotWidth = w / barCount.toFloat()
                val barWidth = (slotWidth * 0.65f).coerceAtLeast(2f)
                val anim = revealProgress.value

                for (i in 0 until barCount) {
                    val db = bins[i].coerceIn(-110f, 0f)
                    val norm = ((db + 110f) / 110f).coerceIn(0.08f, 0.95f)
                    val stagger = ((anim * 1.35f) - (i.toFloat() / barCount) * 0.35f).coerceIn(0f, 1f)
                    val barHeight = h * norm * stagger
                    val x = i * slotWidth
                    val topY = h - barHeight

                    val binRatio = i.toFloat() / barCount.toFloat()
                    val isDepletedZone = binRatio > cutoffRatio && verdict != AuthenticityVerdict.TRUE_LOSSLESS
                    val barBrush = when {
                        i == selectedBinIndex -> Brush.verticalGradient(
                            listOf(colors.cyanAccent, colors.cyanAccent.copy(alpha = 0.55f))
                        )
                        isDepletedZone -> Brush.verticalGradient(
                            listOf(colors.crimsonVerdict.copy(alpha = 0.32f), colors.crimsonVerdict.copy(alpha = 0.1f))
                        )
                        else -> Brush.verticalGradient(
                            listOf(barAccent.copy(alpha = 0.92f), barAccent.copy(alpha = 0.35f))
                        )
                    }

                    drawRoundRect(
                        brush = barBrush,
                        topLeft = Offset(x, topY),
                        size = Size(barWidth, barHeight.coerceAtLeast(2f)),
                        cornerRadius = CornerRadius(3f, 3f)
                    )
                }

                // Cutoff threshold line
                val cutoffX = (w * cutoffRatio).coerceIn(4f, w - 4f)
                drawLine(
                    color = if (verdict == AuthenticityVerdict.TRUE_LOSSLESS) colors.emeraldVerdict else colors.crimsonVerdict,
                    start = Offset(cutoffX, 0f),
                    end = Offset(cutoffX, h),
                    strokeWidth = 2.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                )
            }
        }
    }
}

@Composable
fun BitPlaneMatrixCanvas(
    bitPlaneActivity: List<Float>,
    containerBitDepth: Int,
    effectiveBitDepth: Int,
    isZeroPadded: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalTrueBitColors.current
    val activity = if (bitPlaneActivity.size == 32) {
        bitPlaneActivity
    } else {
        List(32) { idx -> if (idx < effectiveBitDepth) 0.75f else 0f }
    }

    val revealProgress = remember(activity, effectiveBitDepth) { Animatable(0f) }
    LaunchedEffect(activity, effectiveBitDepth) {
        revealProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing)
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Active ${effectiveBitDepth}-bit  ·  Container ${containerBitDepth}-bit",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = if (isZeroPadded) "Zero-Padded" else "Verified",
                style = MaterialTheme.typography.labelSmall,
                color = if (isZeroPadded) colors.amberVerdict else colors.emeraldVerdict,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
        ) {
            val w = size.width
            val h = size.height
            val slotW = w / 32f
            val barW = (slotW * 0.7f).coerceAtLeast(2.5f)
            val anim = revealProgress.value

            for (bit in 0 until 32) {
                val act = activity[bit].coerceIn(0f, 1f)
                val x = bit * slotW
                val isWithinContainer = bit < containerBitDepth
                val isWithinEffective = bit < effectiveBitDepth

                drawRoundRect(
                    color = Color.Gray.copy(alpha = 0.14f),
                    topLeft = Offset(x, 0f),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(2.5f, 2.5f)
                )

                val stagger = ((anim * 1.3f) - (bit / 32f) * 0.3f).coerceIn(0f, 1f)
                val barH = if (act > 0.015f) (h * act.coerceIn(0.22f, 1f) * stagger) else 4f
                val barColor = when {
                    !isWithinContainer -> Color.Gray.copy(alpha = 0.22f)
                    isWithinContainer && !isWithinEffective -> colors.amberVerdict
                    else -> colors.emeraldVerdict
                }

                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(x, h - barH),
                    size = Size(barW, barH.coerceAtLeast(2f)),
                    cornerRadius = CornerRadius(2.5f, 2.5f)
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("1–16 bit", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            Text("17–24 bit", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            Text("25–32 bit", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        }
    }
}
