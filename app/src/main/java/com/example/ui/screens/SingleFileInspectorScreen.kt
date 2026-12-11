package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.example.domain.model.AudioTrack
import com.example.domain.model.AuthenticityVerdict
import com.example.dsp.SpectrogramAnalysisReport
import com.example.dsp.SpectrogramQualityRank
import com.example.dsp.SpectrogramReportAnalyzer
import com.example.ui.components.AnimatedEmptyStateBadge
import com.example.ui.components.AuthenticityScoreRing
import com.example.ui.components.BitPlaneMatrixCanvas
import com.example.ui.components.InteractiveFftSpectralGraphView
import com.example.ui.components.VerdictBadge
import com.example.ui.components.formatDuration
import com.example.ui.components.formatFileSize
import com.example.ui.components.formatSampleRateKhz
import com.example.ui.theme.LocalTrueBitColors
import com.example.ui.viewmodel.TrueBitUiState
import java.util.Locale
import kotlinx.coroutines.delay

@Composable
fun SingleFileInspectorScreen(
    uiState: TrueBitUiState,
    listState: LazyListState,
    onPickFileToInspect: () -> Unit,
    onSelectTrack: (AudioTrack) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTrueBitColors.current
    val track = uiState.inspectedTrack

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("single_file_inspector_list")
    ) {
        // 1. Sleek Track Switcher Strip + Open File Pill
        item(key = "inspector_bar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onPickFileToInspect,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        contentColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("inspector_pick_file_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.FolderOpen,
                        contentDescription = "Open Audio File",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Open File",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (uiState.activeTracks.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                    ) {
                        uiState.activeTracks.forEach { candidate ->
                            val isCurrent = candidate.fileUri == track?.fileUri
                            val pillBg by animateColorAsState(
                                targetValue = if (isCurrent) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                },
                                animationSpec = tween(180),
                                label = "inspector_pill_bg"
                            )
                            val pillFg by animateColorAsState(
                                targetValue = if (isCurrent) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                animationSpec = tween(180),
                                label = "inspector_pill_fg"
                            )

                            Surface(
                                color = pillBg,
                                shape = CircleShape,
                                modifier = Modifier
                                    .height(40.dp)
                                    .clip(CircleShape)
                                    .clickable { onSelectTrack(candidate) }
                                    .testTag("inspector_switch_${candidate.fileName}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                ) {
                                    Text(
                                        text = "${candidate.title} · ${candidate.effectiveBitDepth}b",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = pillFg,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (track == null) {
            item(key = "inspector_empty") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(36.dp)
                    ) {
                        AnimatedEmptyStateBadge(
                            icon = Icons.Filled.AudioFile,
                            tint = MaterialTheme.colorScheme.primary,
                            backgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            contentDescription = "No File Selected"
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Select a track to inspect",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Tap any file from Library or pick an audio file above.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            // 2. Hero Verdict Card with Animated Authenticity Score Ring
            item(key = "inspector_hero") {
                val glowColor = when (track.verdict) {
                    AuthenticityVerdict.TRUE_LOSSLESS -> colors.emeraldVerdict
                    AuthenticityVerdict.UPSAMPLED -> colors.amberVerdict
                    AuthenticityVerdict.FAKE_TRANSCODE -> colors.crimsonVerdict
                }.copy(alpha = if (colors.isObsidianDark) 0.14f else 0.08f)

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawBehind {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(glowColor, Color.Transparent),
                                        center = Offset(size.width * 0.9f, size.height * 0.25f),
                                        radius = size.width * 0.55f
                                    )
                                )
                            }
                            .padding(20.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            AnimatedContent(
                                targetState = track,
                                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(140)) },
                                label = "inspector_title_anim",
                                modifier = Modifier.weight(1f)
                            ) { activeTrack ->
                                Column {
                                    VerdictBadge(verdict = activeTrack.verdict)
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = activeTrack.title,
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "${activeTrack.artist} · ${activeTrack.album}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(14.dp))

                            AuthenticityScoreRing(
                                score = track.authenticityScore,
                                verdict = track.verdict,
                                size = 72.dp
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        val report = remember(track) {
                            SpectrogramReportAnalyzer.analyzeTrack(track)
                        }

                        Text(
                            text = "${report.finalVerdict} · ${report.qualityRank.shortLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = report.conclusion,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 3. Unified 2x2 Spec Sheet Card (Clean, calm — replaces 4 separate boxed tiles)
            item(key = "inspector_specs") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        val nyquistLabel = when {
                            track.sampleRateHz <= 44_100 -> "44.1 kHz · CD (22.05 kHz max)"
                            track.sampleRateHz <= 48_000 -> "48 kHz · Studio (24 kHz max)"
                            else -> "${formatSampleRateKhz(track.sampleRateHz)} · Hi-Res Ultrasonic"
                        }

                        Row(modifier = Modifier.fillMaxWidth()) {
                            UnifiedSpecCell(
                                label = "Bit Depth",
                                value = if (track.isFloatingPoint) "32-bit Float" else "${track.effectiveBitDepth}-bit",
                                subValue = track.bitDepthStandardSummary,
                                modifier = Modifier.weight(1f)
                            )
                            UnifiedSpecCell(
                                label = "Sample Rate & Cutoff",
                                value = String.format(Locale.US, "%.1f kHz", track.spectralCutoffHz / 1000f),
                                subValue = nyquistLabel,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(vertical = 14.dp)
                        )

                        Row(modifier = Modifier.fillMaxWidth()) {
                            UnifiedSpecCell(
                                label = "Format & Tier",
                                value = "${track.codec.label} · ${track.bitrateKbps} kbps",
                                subValue = "${track.formatTierLabel} · DR ${String.format(Locale.US, "%.1f", track.dynamicRangeDb)} dB",
                                modifier = Modifier.weight(1f)
                            )
                            UnifiedSpecCell(
                                label = "File Size",
                                value = formatFileSize(track.fileSize),
                                subValue = formatDuration(track.durationMs),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 4. Interactive FFT Spectral Analysis Graph Card
            item(key = "inspector_spectrum") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    InteractiveFftSpectralGraphView(
                        track = track,
                        allTracks = uiState.activeTracks,
                        modifier = Modifier.padding(18.dp)
                    )
                }
            }

            // 5. Structured Spectrogram Authenticity Report Card (Rules A-G & 6-Tier Ranking)
            item(key = "inspector_spectrogram_report") {
                val report = remember(track) {
                    SpectrogramReportAnalyzer.analyzeTrack(track)
                }
                SpectrogramAuthenticityReportCard(report = report)
            }

            // 6. Animated Bit-Depth Activity Card (Informational Telemetry Only)
            item(key = "inspector_bitplane") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = "Bit-Depth Activity (Container Telemetry)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Displayed for reference only — authenticity is determined from frequency content.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        BitPlaneMatrixCanvas(
                            bitPlaneActivity = track.bitPlaneActivity,
                            containerBitDepth = track.containerBitDepth,
                            effectiveBitDepth = track.effectiveBitDepth,
                            isZeroPadded = track.isZeroPadded
                        )
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun SpectrogramAuthenticityReportCard(
    report: SpectrogramAnalysisReport
) {
    val colors = LocalTrueBitColors.current
    val context = LocalContext.current
    var copied by remember(report) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    val (rankBg, rankFg) = when (report.qualityRank) {
        SpectrogramQualityRank.TRUE_DSD_NOISE_SHAPED,
        SpectrogramQualityRank.GENUINE_HI_RES_PCM,
        SpectrogramQualityRank.CLEAN_CD_QUALITY_PCM ->
            colors.emeraldVerdictBg to colors.emeraldVerdict
        SpectrogramQualityRank.FILTERED_DSD_OR_PCM_LIMITED,
        SpectrogramQualityRank.UPSAMPLED_FAKE_HI_RES ->
            colors.amberVerdictBg to colors.amberVerdict
        SpectrogramQualityRank.LOSSY_TRANSCODE ->
            colors.crimsonVerdictBg to colors.crimsonVerdict
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("spectrogram_authenticity_report_card")
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Spectrogram Authenticity Report",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = report.formatHeader,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                TextButton(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(
                            ClipData.newPlainText("Spectrogram Report", report.toFormattedPlainText())
                        )
                        copied = true
                    },
                    modifier = Modifier.testTag("copy_spectrogram_report_button")
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                        contentDescription = "Copy Spectrogram Report",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (copied) "Copied" else "Copy",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Quality Rank + Final Verdict Highlight Banner
            Surface(
                color = rankBg,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        text = report.qualityRank.shortLabel.uppercase(Locale.US),
                        style = MaterialTheme.typography.labelSmall,
                        color = rankFg,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = report.finalVerdict,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Key Observations",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            report.keyObservations.forEach { bullet ->
                Row(
                    modifier = Modifier.padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "•",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = bullet,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )

            Text(
                text = "Interpretation",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = report.interpretation,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Conclusion",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = report.conclusion,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun UnifiedSpecCell(
    label: String,
    value: String,
    subValue: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.padding(end = 8.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subValue,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
