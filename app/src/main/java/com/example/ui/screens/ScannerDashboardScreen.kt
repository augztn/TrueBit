package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TableRows
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.UsbOff
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.AudioTrack
import com.example.domain.model.AuthenticityVerdict
import com.example.domain.model.ScanSessionStatus
import com.example.ui.components.AnimatedEmptyStateBadge
import com.example.ui.components.ScanningPulseWaveform
import com.example.ui.components.VerdictBadge
import com.example.ui.components.formatFileSize
import com.example.ui.components.formatSampleRateKhz
import com.example.ui.components.tactilePress
import com.example.ui.theme.LocalTrueBitColors
import com.example.ui.viewmodel.TrueBitTab
import com.example.ui.viewmodel.TrueBitUiState
import java.util.Locale

enum class MetadataSortColumn(val label: String) {
    TITLE("Track"),
    CODEC("Codec"),
    SAMPLE_RATE("Rate"),
    BIT_DEPTH("Bit")
}

@Composable
fun ScannerDashboardScreen(
    uiState: TrueBitUiState,
    listState: LazyListState,
    onPickSafFolder: () -> Unit,
    onPickSingleAudioFile: () -> Unit,
    onRunScan: (Boolean) -> Unit,
    onResumeScan: () -> Unit,
    onPauseScan: () -> Unit,
    onDiscardResumableScan: () -> Unit,
    onToggleDeepSpectral: (Boolean) -> Unit,
    onNavigateToTab: (TrueBitTab) -> Unit,
    onInspectTrack: (AudioTrack) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTrueBitColors.current
    val progress = uiState.scanProgress
    val metrics = uiState.metrics

    var showTableMode by remember { mutableStateOf(true) }
    var sortColumn by remember { mutableStateOf(MetadataSortColumn.BIT_DEPTH) }
    var sortAscending by remember { mutableStateOf(false) }

    val animatedTotal by animateIntAsState(
        targetValue = metrics.totalTracks,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "metric_total_anim"
    )
    val animatedLossless by animateIntAsState(
        targetValue = metrics.trueLosslessCount,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "metric_lossless_anim"
    )

    val sortedTracks by remember(uiState.activeTracks, sortColumn, sortAscending) {
        derivedStateOf {
            val base = when (sortColumn) {
                MetadataSortColumn.TITLE -> uiState.activeTracks.sortedBy { it.title.lowercase(Locale.ROOT) }
                MetadataSortColumn.CODEC -> uiState.activeTracks.sortedWith(
                    compareBy<AudioTrack> { it.codec.label }.thenByDescending { it.effectiveBitDepth }
                )
                MetadataSortColumn.SAMPLE_RATE -> uiState.activeTracks.sortedWith(
                    compareBy<AudioTrack> { it.sampleRateHz }.thenBy { it.effectiveBitDepth }
                )
                MetadataSortColumn.BIT_DEPTH -> uiState.activeTracks.sortedWith(
                    compareBy<AudioTrack> { it.effectiveBitDepth }
                        .thenBy { it.containerBitDepth }
                        .thenBy { it.sampleRateHz }
                )
            }
            if (sortAscending) base else base.reversed()
        }
    }

    val onHeaderClick: (MetadataSortColumn) -> Unit = { clickedColumn ->
        if (sortColumn == clickedColumn) {
            sortAscending = !sortAscending
        } else {
            sortColumn = clickedColumn
            sortAscending = clickedColumn == MetadataSortColumn.TITLE || clickedColumn == MetadataSortColumn.CODEC
        }
    }

    val primaryGlow = MaterialTheme.colorScheme.primary.copy(alpha = if (colors.isObsidianDark) 0.13f else 0.08f)

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("scanner_dashboard_list")
    ) {
        // 1. Calm, Expressive Scan & Overview Card (Unified — no stacked clutter)
        item(key = "scanner_hero") {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(primaryGlow, Color.Transparent),
                                    center = Offset(size.width * 0.88f, size.height * 0.12f),
                                    radius = size.width * 0.65f
                                )
                            )
                        }
                        .padding(20.dp)
                ) {
                    // Compact 3-Metric Strip (clean, effortless glance)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        CleanMetricItem(
                            value = "$animatedTotal",
                            label = "Tracks",
                            accent = MaterialTheme.colorScheme.onSurface,
                            onClick = { onNavigateToTab(TrueBitTab.INSPECTOR) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("metric_total_tracks")
                        )
                        CleanMetricItem(
                            value = "$animatedLossless",
                            label = "True Lossless",
                            accent = colors.emeraldVerdict,
                            onClick = { onNavigateToTab(TrueBitTab.INSPECTOR) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("metric_true_lossless")
                        )
                        CleanMetricItem(
                            value = formatFileSize(metrics.reclaimableBytes),
                            label = "Reclaimable",
                            accent = if (metrics.reclaimableBytes > 0L) colors.amberVerdict else MaterialTheme.colorScheme.onSurfaceVariant,
                            onClick = { onNavigateToTab(TrueBitTab.DUPLICATES) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("metric_reclaimable")
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // Primary Action Row: Capsule Scan/Continue CTA + Pause (while active) + Folder Picker + Deep Pill
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                if (progress.hasResumableSession) {
                                    onResumeScan()
                                } else {
                                    onRunScan(false)
                                }
                            },
                            enabled = !progress.isScanning,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("run_spectral_audit_button")
                        ) {
                            if (progress.isScanning) {
                                ScanningPulseWaveform(
                                    accentColor = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.width(26.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Scanning...",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            } else if (progress.hasResumableSession) {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = "Continue Scan",
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Continue Scan",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.GraphicEq,
                                    contentDescription = "Scan Audio",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Scan Library",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        // Pause button shown smoothly while scanning
                        if (progress.isScanning) {
                            FilledTonalIconButton(
                                onClick = onPauseScan,
                                colors = IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor = colors.amberVerdictBg,
                                    contentColor = colors.amberVerdict
                                ),
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("pause_scan_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Pause,
                                    contentDescription = "Pause Scan",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        // Tonal Folder Picker Button
                        FilledTonalIconButton(
                            onClick = onPickSafFolder,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("pick_saf_folder_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CreateNewFolder,
                                contentDescription = "Select Folder",
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // Compact Deep Spectral Toggle Pill
                        val deepBg by animateColorAsState(
                            targetValue = if (uiState.isDeepSpectralScan) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            animationSpec = tween(200),
                            label = "deep_toggle_bg"
                        )
                        val deepFg by animateColorAsState(
                            targetValue = if (uiState.isDeepSpectralScan) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            animationSpec = tween(200),
                            label = "deep_toggle_fg"
                        )
                        Surface(
                            color = deepBg,
                            shape = CircleShape,
                            modifier = Modifier
                                .height(48.dp)
                                .clip(CircleShape)
                                .clickable { onToggleDeepSpectral(!uiState.isDeepSpectralScan) }
                                .testTag("deep_spectral_scan_toggle")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Tune,
                                    contentDescription = "Deep Check",
                                    tint = deepFg,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (uiState.isDeepSpectralScan) "Deep" else "Fast",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = deepFg,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    // Live Scan Progress (expands smoothly only while scanning)
                    AnimatedVisibility(
                        visible = progress.isScanning,
                        enter = expandVertically(spring()) + fadeIn(tween(200)),
                        exit = shrinkVertically() + fadeOut(tween(160))
                    ) {
                        Column(modifier = Modifier.padding(top = 16.dp)) {
                            val fraction = if (progress.totalCount > 0) {
                                (progress.processedCount.toFloat() / progress.totalCount.toFloat()).coerceIn(0f, 1f)
                            } else 0.35f
                            val animatedProgress by animateFloatAsState(
                                targetValue = fraction,
                                animationSpec = tween(220),
                                label = "scan_progress_bar"
                            )
                            LinearProgressIndicator(
                                progress = { animatedProgress },
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                strokeCap = StrokeCap.Round,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (progress.currentFileName.isNotBlank()) {
                                        "${progress.currentFileName} (${progress.processedCount}/${progress.totalCount})"
                                    } else {
                                        progress.currentStage
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Auto-saved",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.emeraldVerdict,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    // Resumable Checkpoint Panel (USB disconnect / App stop / Manual pause)
                    AnimatedVisibility(
                        visible = !progress.isScanning && progress.hasResumableSession,
                        enter = expandVertically(spring()) + fadeIn(tween(200)),
                        exit = shrinkVertically() + fadeOut(tween(160))
                    ) {
                        val isUsbIssue = progress.sessionStatus == ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED
                        val isPaused = progress.sessionStatus == ScanSessionStatus.PAUSED
                        val accentColor = when {
                            isUsbIssue -> colors.amberVerdict
                            isPaused -> MaterialTheme.colorScheme.primary
                            else -> colors.amberVerdict
                        }
                        val cardBg = when {
                            isUsbIssue -> colors.amberVerdictBg
                            isPaused -> MaterialTheme.colorScheme.primary.copy(alpha = 0.11f)
                            else -> colors.amberVerdictBg
                        }
                        val statusIcon = when {
                            isUsbIssue -> Icons.Filled.UsbOff
                            isPaused -> Icons.Filled.PauseCircle
                            else -> Icons.Filled.History
                        }
                        val savedFraction = if (progress.totalCount > 0) {
                            (progress.processedCount.toFloat() / progress.totalCount.toFloat()).coerceIn(0f, 1f)
                        } else 0f

                        Surface(
                            color = cardBg,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 16.dp)
                                .testTag("resumable_scan_card")
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(accentColor.copy(alpha = 0.18f))
                                    ) {
                                        Icon(
                                            imageVector = statusIcon,
                                            contentDescription = progress.sessionStatus.label,
                                            tint = accentColor,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = progress.sessionStatus.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = progress.interruptionReason
                                                ?: "${progress.processedCount}/${progress.totalCount} saved · ${progress.pendingRemainingCount} remaining",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                if (progress.totalCount > 0) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    LinearProgressIndicator(
                                        progress = { savedFraction },
                                        color = accentColor,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        strokeCap = StrokeCap.Round,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(5.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.height(12.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = onResumeScan,
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = accentColor,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                            .testTag("resume_interrupted_scan_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Continue (${progress.pendingRemainingCount} left)",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    FilledTonalButton(
                                        onClick = onDiscardResumableScan,
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                        modifier = Modifier
                                            .height(40.dp)
                                            .testTag("discard_resumable_scan_button")
                                    ) {
                                        Text(
                                            text = "Clear",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Single Clean Action Pill when Duplicates Are Ready to Clean
        if (uiState.allDuplicateGroups.isNotEmpty()) {
            item(key = "duplicates_cta") {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.11f),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .tactilePress { onNavigateToTab(TrueBitTab.DUPLICATES) }
                        .testTag("open_duplicates_review_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${uiState.allDuplicateGroups.size} duplicate songs ready to clean",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Save ${formatFileSize(metrics.reclaimableBytes)} · Keep highest-quality masters",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = "Open Duplicates",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        // 3. Minimal Section Header + Inline Table/Cards Toggle & Single File Inspect
        item(key = "library_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Metadata Summary",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Clean Segmented Pill Toggle (Table vs Cards)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = CircleShape
                    ) {
                        Row(modifier = Modifier.padding(3.dp)) {
                            ViewToggleIconPill(
                                selected = showTableMode,
                                icon = Icons.Filled.TableRows,
                                contentDescription = "Table View",
                                onClick = { showTableMode = true },
                                modifier = Modifier.testTag("view_mode_table_chip")
                            )
                            ViewToggleIconPill(
                                selected = !showTableMode,
                                icon = Icons.Filled.ViewAgenda,
                                contentDescription = "Card View",
                                onClick = { showTableMode = false },
                                modifier = Modifier.testTag("view_mode_cards_chip")
                            )
                        }
                    }

                    // Inspect Single File Tonal Icon
                    FilledTonalIconButton(
                        onClick = onPickSingleAudioFile,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("inspect_single_file_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AudioFile,
                            contentDescription = "Check Single File",
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Manual Full Re-Audit Icon (only clears cache when explicitly requested)
                    FilledTonalIconButton(
                        onClick = { onRunScan(true) },
                        enabled = !progress.isScanning,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("force_full_reaudit_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Full Re-Audit",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // 4. Empty State OR Animated Switch between Sortable Metadata Table & Clean Cards
        if (sortedTracks.isEmpty()) {
            item(key = "empty_library") {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(32.dp)
                    ) {
                        AnimatedEmptyStateBadge(
                            icon = Icons.Filled.MusicNote,
                            tint = MaterialTheme.colorScheme.primary,
                            backgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            contentDescription = "No Audio Files"
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "No lossless tracks yet",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Tap Scan Library or select a music folder to begin.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            item(key = "metadata_content") {
                AnimatedContent(
                    targetState = showTableMode,
                    transitionSpec = {
                        fadeIn(tween(200)) togetherWith fadeOut(tween(150))
                    },
                    label = "table_vs_cards_switch"
                ) { isTable ->
                    if (isTable) {
                        MetadataSummaryTable(
                            tracks = sortedTracks,
                            sortColumn = sortColumn,
                            sortAscending = sortAscending,
                            onSortByColumn = onHeaderClick,
                            onInspectTrack = onInspectTrack
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            sortedTracks.forEach { track ->
                                CleanTrackRowCard(
                                    track = track,
                                    onClick = { onInspectTrack(track) }
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
    }
}

@Composable
private fun CleanMetricItem(
    value: String,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 4.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall,
            color = accent,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun ViewToggleIconPill(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent,
        animationSpec = tween(180),
        label = "toggle_pill_bg"
    )
    val tint by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(180),
        label = "toggle_pill_tint"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(17.dp)
        )
    }
}

@Composable
fun MetadataSummaryTable(
    tracks: List<AudioTrack>,
    sortColumn: MetadataSortColumn,
    sortAscending: Boolean,
    onSortByColumn: (MetadataSortColumn) -> Unit,
    onInspectTrack: (AudioTrack) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTrueBitColors.current

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(22.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("metadata_summary_table")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Clean Borderless Table Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SortableColumnHeader(
                    title = "Track",
                    column = MetadataSortColumn.TITLE,
                    activeColumn = sortColumn,
                    sortAscending = sortAscending,
                    onClick = { onSortByColumn(MetadataSortColumn.TITLE) },
                    textAlign = TextAlign.Start,
                    modifier = Modifier
                        .weight(1.9f)
                        .testTag("sort_header_title")
                )
                SortableColumnHeader(
                    title = "Codec",
                    column = MetadataSortColumn.CODEC,
                    activeColumn = sortColumn,
                    sortAscending = sortAscending,
                    onClick = { onSortByColumn(MetadataSortColumn.CODEC) },
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(0.95f)
                        .testTag("sort_header_codec")
                )
                SortableColumnHeader(
                    title = "Rate",
                    column = MetadataSortColumn.SAMPLE_RATE,
                    activeColumn = sortColumn,
                    sortAscending = sortAscending,
                    onClick = { onSortByColumn(MetadataSortColumn.SAMPLE_RATE) },
                    textAlign = TextAlign.End,
                    modifier = Modifier
                        .weight(1.05f)
                        .testTag("sort_header_sample_rate")
                )
                SortableColumnHeader(
                    title = "Bit",
                    column = MetadataSortColumn.BIT_DEPTH,
                    activeColumn = sortColumn,
                    sortAscending = sortAscending,
                    onClick = { onSortByColumn(MetadataSortColumn.BIT_DEPTH) },
                    textAlign = TextAlign.End,
                    modifier = Modifier
                        .weight(1.05f)
                        .testTag("sort_header_bit_depth")
                )
            }

            // Generous, Calm Data Rows
            tracks.forEachIndexed { index, track ->
                val bitDepthColor = when {
                    track.verdict == AuthenticityVerdict.FAKE_TRANSCODE -> colors.crimsonVerdict
                    track.isZeroPadded || track.verdict == AuthenticityVerdict.UPSAMPLED -> colors.amberVerdict
                    track.effectiveBitDepth >= 24 -> colors.emeraldVerdict
                    else -> MaterialTheme.colorScheme.onSurface
                }

                val bitDepthText = if (track.isZeroPadded && track.containerBitDepth != track.effectiveBitDepth) {
                    "${track.effectiveBitDepth}→${track.containerBitDepth}b"
                } else {
                    "${track.effectiveBitDepth}-bit"
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onInspectTrack(track) }
                        .padding(horizontal = 16.dp, vertical = 13.dp)
                        .testTag("table_row_${track.fileName}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1.9f)
                            .padding(end = 8.dp)
                    ) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = track.artist,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier.weight(0.95f),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = track.codec.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Text(
                        text = formatSampleRateKhz(track.sampleRateHz),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        modifier = Modifier.weight(1.05f)
                    )

                    Text(
                        text = bitDepthText,
                        style = MaterialTheme.typography.labelMedium,
                        color = bitDepthColor,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        modifier = Modifier.weight(1.05f)
                    )
                }

                if (index < tracks.lastIndex) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SortableColumnHeader(
    title: String,
    column: MetadataSortColumn,
    activeColumn: MetadataSortColumn,
    sortAscending: Boolean,
    onClick: () -> Unit,
    textAlign: TextAlign,
    modifier: Modifier = Modifier
) {
    val isSelected = column == activeColumn
    val textColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(180),
        label = "col_header_color"
    )
    val arrowRotation by animateFloatAsState(
        targetValue = if (sortAscending) 180f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "sort_arrow_rot"
    )

    val horizontalArrangement = when (textAlign) {
        TextAlign.Start -> Arrangement.Start
        TextAlign.Center -> Arrangement.Center
        else -> Arrangement.End
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
        if (isSelected) {
            Spacer(modifier = Modifier.width(3.dp))
            Icon(
                imageVector = Icons.Filled.ArrowDownward,
                contentDescription = if (sortAscending) "Ascending" else "Descending",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .size(13.dp)
                    .graphicsLayer { rotationZ = arrowRotation }
            )
        }
    }
}

@Composable
private fun CleanTrackRowCard(
    track: AudioTrack,
    onClick: () -> Unit
) {
    val colors = LocalTrueBitColors.current
    val (tileBg, tileTint) = when (track.verdict) {
        AuthenticityVerdict.TRUE_LOSSLESS -> colors.emeraldVerdictBg to colors.emeraldVerdict
        AuthenticityVerdict.UPSAMPLED -> colors.amberVerdictBg to colors.amberVerdict
        AuthenticityVerdict.FAKE_TRANSCODE -> colors.crimsonVerdictBg to colors.crimsonVerdict
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .tactilePress(onClick = onClick)
            .testTag("catalog_track_${track.fileName}")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Mornye-style squircle audio badge
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(tileBg)
            ) {
                Icon(
                    imageVector = Icons.Filled.MusicNote,
                    contentDescription = null,
                    tint = tileTint,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${track.artist} · ${track.codec.label} · ${track.effectiveBitDepth}-bit / ${formatSampleRateKhz(track.sampleRateHz)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(10.dp))
            VerdictBadge(verdict = track.verdict, compact = true)
        }
    }
}
