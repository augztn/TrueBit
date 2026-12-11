package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.AudioTrack
import com.example.domain.model.DuplicateFilter
import com.example.domain.model.DuplicateGroup
import com.example.domain.model.DuplicateSensitivity
import com.example.domain.model.RankedTrackItem
import com.example.ui.components.AnimatedEmptyStateBadge
import com.example.ui.components.InteractiveSpectrogramCanvas
import com.example.ui.components.MasterLockBadge
import com.example.ui.components.VerdictBadge
import com.example.ui.components.formatFileSize
import com.example.ui.components.formatSampleRateKhz
import com.example.ui.theme.LocalTrueBitColors
import com.example.ui.viewmodel.TrueBitUiState

@Composable
fun DuplicateGroupsScreen(
    uiState: TrueBitUiState,
    listState: LazyListState,
    onSelectFilter: (DuplicateFilter) -> Unit,
    onSelectSensitivity: (DuplicateSensitivity) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSelectAllDuplicates: () -> Unit,
    onSelectFakesAndExactOnly: () -> Unit,
    onClearSelection: () -> Unit,
    onPromoteToMaster: (String, String) -> Unit,
    onToggleTrackSelection: (String, Boolean) -> Unit,
    onInspectTrack: (AudioTrack) -> Unit,
    onQuarantineSelectedToTrash: () -> Unit,
    onPermanentDeleteSelected: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTrueBitColors.current
    var showPermanentDeleteConfirm by remember { mutableStateOf(false) }
    var showQuarantineConfirm by remember { mutableStateOf(false) }
    var showSmartSelectMenu by remember { mutableStateOf(false) }

    val selectedCount = uiState.metrics.selectedDuplicateCount
    val reclaimableText = formatFileSize(uiState.metrics.reclaimableBytes)

    if (showQuarantineConfirm) {
        AlertDialog(
            onDismissRequest = { showQuarantineConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Move $selectedCount file(s) to Trash?") },
            text = {
                Text(
                    text = "Reclaims $reclaimableText while keeping your pinned/highest-quality Master copies safe.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showQuarantineConfirm = false
                        onQuarantineSelectedToTrash()
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.testTag("confirm_quarantine_button")
                ) {
                    Text("Move to Trash", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showQuarantineConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showPermanentDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showPermanentDeleteConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "Delete $selectedCount file(s) forever?",
                    color = colors.crimsonVerdict
                )
            },
            text = {
                Text(
                    text = "Permanently deletes $selectedCount lower-quality copy(s) ($reclaimableText). Master copies stay untouched.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showPermanentDeleteConfirm = false
                        onPermanentDeleteSelected()
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.crimsonVerdict,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.testTag("confirm_permanent_delete_button")
                ) {
                    Text("Delete Forever", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermanentDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("duplicate_groups_list")
        ) {
            // 1. Clean Capsule Search Bar + Smart Select Menu
            item(key = "dup_search_and_tools") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Search,
                                contentDescription = "Search Duplicates",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier.weight(1f)
                            ) {
                                if (uiState.duplicateSearchQuery.isEmpty()) {
                                    Text(
                                        text = "Search song, artist, or codec",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = uiState.duplicateSearchQuery,
                                    onValueChange = onSearchQueryChange,
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("duplicate_search_input")
                                )
                            }
                            if (uiState.duplicateSearchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { onSearchQueryChange("") },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = "Clear Search",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Smart Batch Selection Menu Pill
                    Box {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = CircleShape,
                            modifier = Modifier
                                .height(46.dp)
                                .clip(CircleShape)
                                .clickable { showSmartSelectMenu = true }
                                .testTag("duplicate_smart_select_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 14.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Tune,
                                    contentDescription = "Smart Select",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Select",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showSmartSelectMenu,
                            onDismissRequest = { showSmartSelectMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Select All Lower-Tier Copies") },
                                onClick = {
                                    onSelectAllDuplicates()
                                    showSmartSelectMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Fakes & Exact Copies Only") },
                                onClick = {
                                    onSelectFakesAndExactOnly()
                                    showSmartSelectMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Clear Selection") },
                                onClick = {
                                    onClearSelection()
                                    showSmartSelectMenu = false
                                }
                            )
                        }
                    }
                }
            }

            // 2. Match Sensitivity Segmented Capsule (Strict / Balanced / Broad)
            item(key = "dup_sensitivity") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Match Precision",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = CircleShape
                    ) {
                        Row(modifier = Modifier.padding(3.dp)) {
                            DuplicateSensitivity.entries.forEach { mode ->
                                val isSelected = uiState.duplicateSensitivity == mode
                                val pillBg by animateColorAsState(
                                    targetValue = if (isSelected) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                    } else {
                                        Color.Transparent
                                    },
                                    animationSpec = tween(180),
                                    label = "sens_pill_bg"
                                )
                                val pillFg by animateColorAsState(
                                    targetValue = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    animationSpec = tween(180),
                                    label = "sens_pill_fg"
                                )
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(pillBg)
                                        .clickable { onSelectSensitivity(mode) }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                        .testTag("sensitivity_${mode.name.lowercase()}")
                                ) {
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = pillFg,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Pill Filter Chips
            item(key = "dup_filters") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    DuplicateFilter.entries.forEach { filter ->
                        val selected = uiState.activeFilter == filter
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectFilter(filter) },
                            label = { Text(filter.label) },
                            shape = CircleShape,
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
                        )
                    }
                }
            }

            if (uiState.filteredDuplicateGroups.isEmpty()) {
                item(key = "dup_empty") {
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
                                icon = Icons.Filled.CheckCircle,
                                tint = colors.emeraldVerdict,
                                backgroundColor = colors.emeraldVerdictBg,
                                contentDescription = "No Duplicates"
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = if (uiState.duplicateSearchQuery.isNotBlank()) {
                                    "No matching duplicates"
                                } else {
                                    "Library is clean"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (uiState.duplicateSearchQuery.isNotBlank()) {
                                    "Try clearing your search or switching Match Precision to Broad."
                                } else {
                                    "No redundant copies found under ${uiState.duplicateSensitivity.label} matching."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(
                    items = uiState.filteredDuplicateGroups,
                    key = { _, group -> group.groupId }
                ) { index, group ->
                    ExpressiveDuplicateGroupCard(
                        group = group,
                        initiallyExpanded = index == 0,
                        onPromoteToMaster = { uri -> onPromoteToMaster(group.groupId, uri) },
                        onToggleTrackSelection = onToggleTrackSelection,
                        onInspectTrack = onInspectTrack,
                        modifier = Modifier.animateItem(
                            placementSpec = spring(stiffness = Spring.StiffnessMediumLow)
                        )
                    )
                }
            }
        }

        // Smooth Sliding Bottom Cleanup Dock
        AnimatedVisibility(
            visible = selectedCount > 0,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            ) + fadeIn(tween(200)),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = tween(180)
            ) + fadeOut(tween(150))
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                tonalElevation = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$selectedCount copy(s) selected",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Save $reclaimableText",
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.emeraldVerdict,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = { showQuarantineConfirm = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1.25f)
                                .height(48.dp)
                                .testTag("quarantine_to_trash_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteSweep,
                                contentDescription = "Move to Trash",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Move to Trash",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        OutlinedButton(
                            onClick = { showPermanentDeleteConfirm = true },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.crimsonVerdict.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .weight(0.75f)
                                .height(48.dp)
                                .testTag("permanent_delete_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteForever,
                                contentDescription = "Delete",
                                tint = colors.crimsonVerdict,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Delete",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.crimsonVerdict,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpressiveDuplicateGroupCard(
    group: DuplicateGroup,
    initiallyExpanded: Boolean,
    onPromoteToMaster: (String) -> Unit,
    onToggleTrackSelection: (String, Boolean) -> Unit,
    onInspectTrack: (AudioTrack) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember(group.groupId) { mutableStateOf(initiallyExpanded) }
    var showSpectrum by remember(group.groupId) { mutableStateOf(false) }

    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "group_chevron_rot"
    )
    val groupSavings = group.redundantItems.filter { it.selectedForDeletion }.sumOf { it.track.fileSize }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(22.dp),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
            .testTag("duplicate_group_${group.canonicalTitle}")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Clean Accordion Header with Similarity Match Pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = group.canonicalTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            shape = CircleShape
                        ) {
                            Text(
                                text = "${group.similarityPercent}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${group.canonicalArtist} · ${group.redundantItems.size + 1} copies" +
                            if (groupSavings > 0L) " · Save ${formatFileSize(groupSavings)}" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer { rotationZ = chevronRotation }
                    )
                }
            }

            // Expandable Track Comparison Body
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(180)),
                exit = shrinkVertically() + fadeOut(tween(140))
            ) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    // Master Row
                    CleanRankedTrackTile(
                        item = group.masterItem,
                        showSpectrum = showSpectrum,
                        onPromoteToMaster = {},
                        onToggleSelection = {},
                        onInspect = { onInspectTrack(group.masterItem.track) }
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    // Lower-tier Redundant Rows
                    group.redundantItems.forEachIndexed { idx, redundant ->
                        CleanRankedTrackTile(
                            item = redundant,
                            showSpectrum = showSpectrum,
                            onPromoteToMaster = { onPromoteToMaster(redundant.track.fileUri) },
                            onToggleSelection = {
                                onToggleTrackSelection(redundant.track.fileUri, redundant.selectedForDeletion)
                            },
                            onInspect = { onInspectTrack(redundant.track) }
                        )
                        if (idx < group.redundantItems.lastIndex) {
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }

                    // Subtle inline Spectrum Toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = group.matchType.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = { showSpectrum = !showSpectrum }) {
                            Icon(
                                imageVector = Icons.Filled.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (showSpectrum) "Hide Spectrum" else "Compare Spectrum",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CleanRankedTrackTile(
    item: RankedTrackItem,
    showSpectrum: Boolean,
    onPromoteToMaster: () -> Unit,
    onToggleSelection: () -> Unit,
    onInspect: () -> Unit
) {
    val colors = LocalTrueBitColors.current
    val track = item.track

    val rowBg by animateColorAsState(
        targetValue = when {
            item.isMaster -> colors.emeraldVerdictBg.copy(alpha = 0.14f)
            item.selectedForDeletion -> colors.crimsonVerdictBg.copy(alpha = 0.13f)
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(200),
        label = "dup_row_bg"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(rowBg)
            .clickable(onClick = onInspect)
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!item.isMaster) {
                Checkbox(
                    checked = item.selectedForDeletion,
                    onCheckedChange = { onToggleSelection() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = colors.crimsonVerdict,
                        checkmarkColor = Color.White
                    ),
                    modifier = Modifier.size(34.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${track.codec.label} · ${track.effectiveBitDepth}-bit / ${formatSampleRateKhz(track.sampleRateHz)}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${item.downgradeReason} · ${formatFileSize(track.fileSize)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (item.isMaster) colors.emeraldVerdict else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            if (item.isMaster) {
                MasterLockBadge()
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    VerdictBadge(verdict = track.verdict, compact = true)
                    IconButton(
                        onClick = onPromoteToMaster,
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("promote_master_${track.fileName}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.StarOutline,
                            contentDescription = "Set as Master",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showSpectrum,
            enter = expandVertically(spring()) + fadeIn(tween(180)),
            exit = shrinkVertically() + fadeOut(tween(130))
        ) {
            Column {
                Spacer(modifier = Modifier.height(10.dp))
                InteractiveSpectrogramCanvas(
                    spectrumBinsDb = track.spectrumBinsDb,
                    sampleRateHz = track.sampleRateHz,
                    spectralCutoffHz = track.spectralCutoffHz,
                    verdict = track.verdict,
                    isCompact = true
                )
            }
        }
    }
}
