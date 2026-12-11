package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.AudioTrack
import com.example.domain.model.AuthenticityVerdict
import com.example.ui.theme.LocalTrueBitColors
import java.util.Locale
import kotlin.math.roundToInt

private enum class SpectralRenderMode { CURVE, BARS }

private data class ReferenceShelf(
    val freqHz: Int,
    val shortLabel: String
)

private val LossyReferenceShelves = listOf(
    ReferenceShelf(16_000, "16k MP3"),
    ReferenceShelf(19_500, "19.5k V0"),
    ReferenceShelf(20_500, "20.5k 320k"),
    ReferenceShelf(22_050, "22k CD")
)

/**
 * Interactive FFT Spectral Analysis Graph View.
 * Supports touch/drag frequency scrubbing, Curve vs. Bars view, High-Frequency Cutoff Zoom (14 kHz – Nyquist),
 * lossy shelf reference guides (16k / 19.5k / 20.5k / 22.05k), and optional A/B overlay against another track.
 */
@Composable
fun InteractiveFftSpectralGraphView(
    track: AudioTrack,
    allTracks: List<AudioTrack>,
    modifier: Modifier = Modifier
) {
    val colors = LocalTrueBitColors.current
    val bins = remember(track.fileUri, track.spectrumBinsDb) {
        if (track.spectrumBinsDb.isEmpty()) List(64) { -22f - it * 0.75f } else track.spectrumBinsDb
    }

    var renderMode by remember { mutableStateOf(SpectralRenderMode.CURVE) }
    var zoomHighFreq by remember { mutableStateOf(false) }
    var showReferenceShelves by remember { mutableStateOf(true) }
    var probeRatio by remember(track.fileUri) { mutableFloatStateOf(-1f) }
    var compareTrackUri by remember(track.fileUri) { mutableStateOf<String?>(null) }
    var showCompareMenu by remember { mutableStateOf(false) }

    val compareCandidates = remember(allTracks, track.fileUri) {
        allTracks.filter { it.fileUri != track.fileUri }
    }
    val compareTrack = remember(compareTrackUri, compareCandidates) {
        compareCandidates.firstOrNull { it.fileUri == compareTrackUri }
    }

    // Smooth entry reveal animation on track or zoom change
    val revealProgress = remember(track.fileUri, zoomHighFreq, renderMode) { Animatable(0f) }
    LaunchedEffect(track.fileUri, zoomHighFreq, renderMode) {
        revealProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing)
        )
    }

    val nyquistHz = (track.sampleRateHz / 2).coerceAtLeast(22_050)
    val minDisplayHz = if (zoomHighFreq) 12_000 else 0
    val maxDisplayHz = nyquistHz.coerceAtLeast(minDisplayHz + 4_000)
    val freqSpanHz = (maxDisplayHz - minDisplayHz).toFloat()

    // Extract visible slice of bins for the current frequency window
    val visibleBins = remember(bins, minDisplayHz, maxDisplayHz, nyquistHz) {
        val startFraction = (minDisplayHz.toFloat() / nyquistHz.toFloat()).coerceIn(0f, 0.95f)
        val startIndex = (startFraction * (bins.size - 1)).toInt().coerceIn(0, bins.lastIndex)
        bins.subList(startIndex, bins.size)
    }

    val compareVisibleBins = remember(compareTrack, minDisplayHz, maxDisplayHz, visibleBins.size) {
        val other = compareTrack ?: return@remember null
        val otherBins = if (other.spectrumBinsDb.isEmpty()) return@remember null else other.spectrumBinsDb
        val otherNyquist = (other.sampleRateHz / 2).coerceAtLeast(22_050)
        // Resample compare track bins onto primary track's visible frequency axis
        List(visibleBins.size) { i ->
            val frac = i.toFloat() / (visibleBins.size - 1).coerceAtLeast(1).toFloat()
            val targetHz = minDisplayHz + frac * freqSpanHz
            if (targetHz > otherNyquist) {
                -110f
            } else {
                val otherFrac = (targetHz / otherNyquist.toFloat()).coerceIn(0f, 1f)
                val exactIdx = otherFrac * (otherBins.size - 1)
                val lo = exactIdx.toInt().coerceIn(0, otherBins.lastIndex)
                val hi = (lo + 1).coerceIn(0, otherBins.lastIndex)
                val t = exactIdx - lo
                otherBins[lo] * (1f - t) + otherBins[hi] * t
            }
        }
    }

    val primaryAccent by animateColorAsState(
        targetValue = when (track.verdict) {
            AuthenticityVerdict.TRUE_LOSSLESS -> colors.emeraldVerdict
            AuthenticityVerdict.UPSAMPLED -> colors.amberVerdict
            AuthenticityVerdict.FAKE_TRANSCODE -> colors.crimsonVerdict
        },
        animationSpec = tween(240),
        label = "fft_primary_accent"
    )

    // Probe frequency and amplitude computation
    val probedFreqHz = if (probeRatio in 0f..1f) {
        (minDisplayHz + probeRatio * freqSpanHz).roundToInt()
    } else {
        track.spectralCutoffHz
    }
    val probedDb = if (probeRatio in 0f..1f && visibleBins.isNotEmpty()) {
        val exactIdx = probeRatio * (visibleBins.size - 1)
        val lo = exactIdx.toInt().coerceIn(0, visibleBins.lastIndex)
        val hi = (lo + 1).coerceIn(0, visibleBins.lastIndex)
        val t = exactIdx - lo
        visibleBins[lo] * (1f - t) + visibleBins[hi] * t
    } else {
        null
    }
    val probedCompareDb = if (probeRatio in 0f..1f && compareVisibleBins != null && compareVisibleBins.isNotEmpty()) {
        val idx = (probeRatio * (compareVisibleBins.size - 1)).roundToInt().coerceIn(0, compareVisibleBins.lastIndex)
        compareVisibleBins[idx]
    } else {
        null
    }

    val bandZoneLabel = when {
        probedFreqHz > 22_050 -> "Ultrasonic Hi-Res"
        probedFreqHz >= 20_000 -> "CD / 320k Edge"
        probedFreqHz >= 16_000 -> "Upper Treble Shelf"
        else -> "Core Audible Band"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("interactive_fft_spectral_graph")
    ) {
        // 1. Live Probe Readout Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "FFT Spectral Analysis",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
                AnimatedContent(
                    targetState = Triple(probeRatio >= 0f, probedFreqHz, probedDb),
                    transitionSpec = { fadeIn(tween(120)) togetherWith fadeOut(tween(100)) },
                    label = "fft_probe_readout"
                ) { (isProbing, freqHz, dbVal) ->
                    val readoutText = if (isProbing && dbVal != null) {
                        val base = String.format(Locale.US, "%.2f kHz · %.1f dB · %s", freqHz / 1000f, dbVal, bandZoneLabel)
                        if (probedCompareDb != null) {
                            "$base (Ref ${String.format(Locale.US, "%.0f dB", probedCompareDb)})"
                        } else {
                            base
                        }
                    } else {
                        "Cutoff ${String.format(Locale.US, "%.1f kHz", track.spectralCutoffHz / 1000f)} · Nyquist ${String.format(Locale.US, "%.1f kHz", nyquistHz / 1000f)} · Drag to inspect"
                    }
                    Text(
                        text = readoutText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isProbing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (probeRatio >= 0f) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = CircleShape,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { probeRatio = -1f }
                        .testTag("fft_reset_probe_button")
                ) {
                    Text(
                        text = "Reset",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 2. Interactive Controls Strip (Curve/Bars, Hi-Freq Zoom, Shelf Guides, A/B Compare)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            GraphControlPill(
                label = if (renderMode == SpectralRenderMode.CURVE) "Curve" else "Bars",
                icon = if (renderMode == SpectralRenderMode.CURVE) Icons.Filled.ShowChart else Icons.Filled.BarChart,
                selected = true,
                onClick = {
                    renderMode = if (renderMode == SpectralRenderMode.CURVE) {
                        SpectralRenderMode.BARS
                    } else {
                        SpectralRenderMode.CURVE
                    }
                },
                modifier = Modifier.testTag("fft_mode_toggle")
            )

            GraphControlPill(
                label = if (zoomHighFreq) "12k+ Zoom" else "Full Band",
                icon = Icons.Filled.ZoomIn,
                selected = zoomHighFreq,
                onClick = {
                    zoomHighFreq = !zoomHighFreq
                    probeRatio = -1f
                },
                modifier = Modifier.testTag("fft_zoom_toggle")
            )

            GraphControlPill(
                label = "Cutoffs",
                icon = Icons.Filled.Straighten,
                selected = showReferenceShelves,
                onClick = { showReferenceShelves = !showReferenceShelves },
                modifier = Modifier.testTag("fft_guides_toggle")
            )

            if (compareCandidates.isNotEmpty()) {
                Box {
                    GraphControlPill(
                        label = compareTrack?.let { "vs ${it.effectiveBitDepth}b ${it.codec.label}" } ?: "Compare",
                        icon = Icons.Filled.CompareArrows,
                        selected = compareTrack != null,
                        onClick = { showCompareMenu = true },
                        modifier = Modifier.testTag("fft_compare_toggle")
                    )

                    DropdownMenu(
                        expanded = showCompareMenu,
                        onDismissRequest = { showCompareMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("None (Single Track)") },
                            onClick = {
                                compareTrackUri = null
                                showCompareMenu = false
                            }
                        )
                        compareCandidates.forEach { candidate ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${candidate.title} (${candidate.effectiveBitDepth}-bit ${candidate.codec.label})",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                onClick = {
                                    compareTrackUri = candidate.fileUri
                                    showCompareMenu = false
                                }
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 3. Interactive Canvas Plot Area with dB Y-axis + Scrubbing Gesture
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(start = 10.dp, end = 12.dp, top = 12.dp, bottom = 10.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                ) {
                    // dB Y-Axis Labels
                    Column(
                        verticalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .width(34.dp)
                            .height(180.dp)
                            .padding(end = 6.dp)
                    ) {
                        listOf("0 dB", "-36", "-72", "-110").forEach { dbLabel ->
                            Text(
                                text = dbLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                maxLines = 1
                            )
                        }
                    }

                    // Scrubbable FFT Graph Canvas
                    val gridColor = MaterialTheme.colorScheme.outlineVariant
                    val compareLineColor = colors.cyanAccent
                    val surfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    val shelfGuideColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .pointerInput(visibleBins, minDisplayHz, maxDisplayHz) {
                                detectTapGestures { offset ->
                                    probeRatio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                }
                            }
                            .pointerInput(visibleBins, minDisplayHz, maxDisplayHz) {
                                detectHorizontalDragGestures(
                                    onDragStart = { offset ->
                                        probeRatio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    },
                                    onHorizontalDrag = { change, _ ->
                                        change.consume()
                                        probeRatio = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    }
                                )
                            }
                            .testTag("fft_canvas_scrub_area")
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height
                            val anim = revealProgress.value

                            // Horizontal dB gridlines (0, -36, -72, -110 dB)
                            for (step in 0..3) {
                                val y = (h / 3f) * step
                                drawLine(
                                    color = gridColor,
                                    start = Offset(0f, y),
                                    end = Offset(w, y),
                                    strokeWidth = 1f
                                )
                            }

                            // Depleted high-frequency / fake cutoff zone shading
                            val cutoffRatioInView = ((track.spectralCutoffHz - minDisplayHz) / freqSpanHz)
                            if (track.verdict != AuthenticityVerdict.TRUE_LOSSLESS && cutoffRatioInView < 1f) {
                                val cutoffX = (w * cutoffRatioInView.coerceIn(0f, 1f))
                                drawRect(
                                    color = colors.crimsonVerdict.copy(alpha = 0.08f),
                                    topLeft = Offset(cutoffX, 0f),
                                    size = Size(w - cutoffX, h)
                                )
                            }

                            // Lossy shelf reference guides (16k, 19.5k, 20.5k, 22.05k)
                            if (showReferenceShelves) {
                                LossyReferenceShelves.forEach { shelf ->
                                    if (shelf.freqHz in (minDisplayHz + 200)..(maxDisplayHz - 200)) {
                                        val sx = w * ((shelf.freqHz - minDisplayHz) / freqSpanHz)
                                        drawLine(
                                            color = shelfGuideColor,
                                            start = Offset(sx, 0f),
                                            end = Offset(sx, h),
                                            strokeWidth = 1.5f,
                                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 6f), 0f)
                                        )
                                    }
                                }
                            }

                            // Primary FFT Spectrum rendering (Smooth Curve OR Bars)
                            val count = visibleBins.size
                            if (count >= 2) {
                                if (renderMode == SpectralRenderMode.CURVE) {
                                    val points = ArrayList<Offset>(count)
                                    for (i in 0 until count) {
                                        val norm = ((visibleBins[i].coerceIn(-110f, 0f) + 110f) / 110f).coerceIn(0.02f, 0.98f)
                                        val stagger = ((anim * 1.25f) - (i.toFloat() / count) * 0.25f).coerceIn(0f, 1f)
                                        val x = (i.toFloat() / (count - 1).toFloat()) * w
                                        val y = h - (h * norm * stagger)
                                        points.add(Offset(x, y))
                                    }

                                    val linePath = Path().apply {
                                        moveTo(points.first().x, points.first().y)
                                        for (i in 0 until points.lastIndex) {
                                            val p0 = points[i]
                                            val p1 = points[i + 1]
                                            val midX = (p0.x + p1.x) / 2f
                                            cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                                        }
                                    }

                                    val fillPath = Path().apply {
                                        addPath(linePath)
                                        lineTo(points.last().x, h)
                                        lineTo(points.first().x, h)
                                        close()
                                    }

                                    drawPath(
                                        path = fillPath,
                                        brush = Brush.verticalGradient(
                                            colors = listOf(
                                                primaryAccent.copy(alpha = 0.34f),
                                                primaryAccent.copy(alpha = 0.02f)
                                            ),
                                            startY = 0f,
                                            endY = h
                                        )
                                    )
                                    drawPath(
                                        path = linePath,
                                        color = primaryAccent,
                                        style = Stroke(
                                            width = 2.6.dp.toPx(),
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round
                                        )
                                    )
                                } else {
                                    val slotW = w / count.toFloat()
                                    val barW = (slotW * 0.68f).coerceAtLeast(2f)
                                    for (i in 0 until count) {
                                        val norm = ((visibleBins[i].coerceIn(-110f, 0f) + 110f) / 110f).coerceIn(0.05f, 0.98f)
                                        val stagger = ((anim * 1.3f) - (i.toFloat() / count) * 0.3f).coerceIn(0f, 1f)
                                        val barH = (h * norm * stagger).coerceAtLeast(2f)
                                        val x = i * slotW
                                        val binFreq = minDisplayHz + (i.toFloat() / (count - 1).coerceAtLeast(1)) * freqSpanHz
                                        val isPastCutoff = binFreq > track.spectralCutoffHz &&
                                            track.verdict != AuthenticityVerdict.TRUE_LOSSLESS
                                        val barColor = if (isPastCutoff) {
                                            colors.crimsonVerdict.copy(alpha = 0.35f)
                                        } else {
                                            primaryAccent
                                        }
                                        drawRoundRect(
                                            brush = Brush.verticalGradient(
                                                listOf(barColor.copy(alpha = 0.95f), barColor.copy(alpha = 0.35f))
                                            ),
                                            topLeft = Offset(x, h - barH),
                                            size = Size(barW, barH),
                                            cornerRadius = CornerRadius(3f, 3f)
                                        )
                                    }
                                }
                            }

                            // Optional A/B Comparison Track Curve Overlay
                            if (compareVisibleBins != null && compareVisibleBins.size >= 2) {
                                val cCount = compareVisibleBins.size
                                val comparePath = Path()
                                for (i in 0 until cCount) {
                                    val norm = ((compareVisibleBins[i].coerceIn(-110f, 0f) + 110f) / 110f).coerceIn(0.02f, 0.98f)
                                    val x = (i.toFloat() / (cCount - 1).toFloat()) * w
                                    val y = h - (h * norm * anim)
                                    if (i == 0) comparePath.moveTo(x, y) else comparePath.lineTo(x, y)
                                }
                                drawPath(
                                    path = comparePath,
                                    color = compareLineColor.copy(alpha = 0.85f),
                                    style = Stroke(
                                        width = 2.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                                    )
                                )
                            }

                            // Detected Spectral Cutoff Vertical Indicator
                            if (cutoffRatioInView in 0.01f..0.995f) {
                                val cutoffX = w * cutoffRatioInView
                                val cutoffColor = if (track.verdict == AuthenticityVerdict.TRUE_LOSSLESS) {
                                    colors.emeraldVerdict
                                } else {
                                    colors.crimsonVerdict
                                }
                                drawLine(
                                    color = cutoffColor,
                                    start = Offset(cutoffX, 0f),
                                    end = Offset(cutoffX, h),
                                    strokeWidth = 2.2.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 5f), 0f)
                                )
                            }

                            // Interactive Scrubbing Crosshair & Glowing Marker Dot
                            if (probeRatio in 0f..1f && probedDb != null) {
                                val px = w * probeRatio
                                val norm = ((probedDb.coerceIn(-110f, 0f) + 110f) / 110f).coerceIn(0.02f, 0.98f)
                                val py = h - (h * norm)

                                drawLine(
                                    color = colors.cyanAccent.copy(alpha = 0.85f),
                                    start = Offset(px, 0f),
                                    end = Offset(px, h),
                                    strokeWidth = 1.6.dp.toPx()
                                )
                                drawCircle(
                                    color = colors.cyanAccent.copy(alpha = 0.25f),
                                    radius = 10.dp.toPx(),
                                    center = Offset(px, py)
                                )
                                drawCircle(
                                    color = colors.cyanAccent,
                                    radius = 5.dp.toPx(),
                                    center = Offset(px, py)
                                )
                                drawCircle(
                                    color = surfaceColor,
                                    radius = 2.2.dp.toPx(),
                                    center = Offset(px, py)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 4. Frequency X-Axis Tick Labels
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 34.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val ticks = remember(minDisplayHz, maxDisplayHz) {
                        val step = (maxDisplayHz - minDisplayHz) / 4f
                        List(5) { idx ->
                            val hz = minDisplayHz + step * idx
                            if (hz == 0f) "0" else String.format(Locale.US, "%.1fk", hz / 1000f)
                        }
                    }
                    ticks.forEach { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                        )
                    }
                }
            }
        }

        // 5. Compact Legend Strip (Reference Shelves & Compare Track)
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LegendDotItem(
                color = primaryAccent,
                label = "Cutoff ${String.format(Locale.US, "%.1f kHz", track.spectralCutoffHz / 1000f)}"
            )
            if (showReferenceShelves) {
                LegendDotItem(
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    label = "Guides: 16k · 19.5k · 20.5k · 22k"
                )
            }
            if (compareTrack != null) {
                LegendDotItem(
                    color = colors.cyanAccent,
                    label = "Ref: ${compareTrack.title} (${compareTrack.effectiveBitDepth}b)"
                )
            }
        }
    }
}

@Composable
private fun GraphControlPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(180),
        label = "graph_pill_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(180),
        label = "graph_pill_fg"
    )

    Surface(
        color = bg,
        shape = CircleShape,
        modifier = modifier
            .height(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = fg,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = fg,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun LegendDotItem(
    color: Color,
    label: String
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}
