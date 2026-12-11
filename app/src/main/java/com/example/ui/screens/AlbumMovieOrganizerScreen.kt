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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.domain.model.AlbumCompletenessFilter
import com.example.domain.model.AlbumEraFilter
import com.example.domain.model.AlbumLanguage
import com.example.domain.model.AlbumMood
import com.example.domain.model.AlbumReleaseType
import com.example.domain.model.AudioQualityTier
import com.example.domain.model.AudioTrack
import com.example.domain.model.CategorizedAlbumBucket
import com.example.ui.components.AnimatedEmptyStateBadge
import com.example.ui.components.VerdictBadge
import com.example.ui.components.formatFileSize
import com.example.ui.components.formatSampleRateKhz
import com.example.ui.theme.LocalTrueBitColors
import com.example.ui.viewmodel.TrueBitUiState

@Composable
fun AlbumMovieOrganizerScreen(
    uiState: TrueBitUiState,
    listState: LazyListState,
    onSelectReleaseType: (AlbumReleaseType) -> Unit,
    onSelectQualityTier: (AudioQualityTier) -> Unit,
    onSelectEra: (AlbumEraFilter) -> Unit,
    onSelectLanguage: (AlbumLanguage) -> Unit,
    onSelectMood: (AlbumMood) -> Unit,
    onSelectCompleteness: (AlbumCompletenessFilter) -> Unit,
    onResetSmartFilters: () -> Unit,
    onEnrichAllAlbums: () -> Unit,
    onEnrichSingleAlbum: (CategorizedAlbumBucket) -> Unit,
    onOrganizeAlbum: (CategorizedAlbumBucket, String?) -> Unit,
    onOrganizeAllAlbums: () -> Unit,
    onCreateCustomFolderAndMove: (String, Set<String>) -> Unit,
    onInspectTrack: (AudioTrack) -> Unit,
    modifier: Modifier = Modifier
) {
    var showCreateCustomFolderDialog by remember { mutableStateOf(false) }
    var customFolderName by remember { mutableStateOf("") }
    var selectedTrackUris by remember { mutableStateOf(setOf<String>()) }

    val smartFilters = uiState.albumSmartFilters

    if (showCreateCustomFolderDialog) {
        AlertDialog(
            onDismissRequest = { showCreateCustomFolderDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            title = {
                Text(
                    text = "New Album Folder",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = customFolderName,
                        onValueChange = { customFolderName = it },
                        label = { Text("Folder Name or Path") },
                        placeholder = { Text("e.g. Studio Albums/My Album") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_folder_name_input")
                    )
                    Text(
                        text = "Songs (${selectedTrackUris.size} selected)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp)
                    ) {
                        items(uiState.activeTracks, key = { it.fileUri }) { track ->
                            val isChecked = track.fileUri in selectedTrackUris
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainer)
                                    .clickable {
                                        selectedTrackUris = if (isChecked) {
                                            selectedTrackUris - track.fileUri
                                        } else {
                                            selectedTrackUris + track.fileUri
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = {
                                        selectedTrackUris = if (isChecked) {
                                            selectedTrackUris - track.fileUri
                                        } else {
                                            selectedTrackUris + track.fileUri
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = MaterialTheme.colorScheme.primary
                                    ),
                                    modifier = Modifier.size(32.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = track.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${track.album} · ${track.codec.label}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateCustomFolderAndMove(customFolderName, selectedTrackUris)
                        showCreateCustomFolderDialog = false
                        customFolderName = ""
                        selectedTrackUris = emptySet()
                    },
                    enabled = customFolderName.isNotBlank() && selectedTrackUris.isNotEmpty(),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier.testTag("confirm_create_folder_move_button")
                ) {
                    Text("Create & Move", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateCustomFolderDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("album_movie_organizer_list")
    ) {
        // 1. Calm Action Strip: Auto-Folder + Zero-Key Metadata Enrichment + New Folder
        item(key = "organizer_actions") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onOrganizeAllAlbums,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1.05f)
                            .height(48.dp)
                            .testTag("organize_all_albums_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DriveFileMove,
                            contentDescription = "Auto-Folder All",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Auto-Folder",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    FilledTonalButton(
                        onClick = onEnrichAllAlbums,
                        enabled = !uiState.isEnrichingMetadata,
                        shape = CircleShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier
                            .weight(0.95f)
                            .height(48.dp)
                            .testTag("enrich_all_metadata_button")
                    ) {
                        if (uiState.isEnrichingMetadata) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Syncing...",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Public,
                                contentDescription = "Enrich Tags",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Enrich Tags",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    FilledTonalIconButton(
                        onClick = { showCreateCustomFolderDialog = true },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("custom_album_folder_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CreateNewFolder,
                            contentDescription = "New Folder",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Live subtle enrichment status line
                AnimatedVisibility(
                    visible = uiState.isEnrichingMetadata && uiState.enrichingAlbumLabel.isNotBlank(),
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Text(
                        text = "Querying MusicBrainz, iTunes & Deezer for '${uiState.enrichingAlbumLabel}'...",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }
        }

        // 2. Layer 1: Primary Structural Release Type Pills
        item(key = "release_type_pills") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                AlbumReleaseType.entries.forEach { releaseType ->
                    val selected = smartFilters.releaseType == releaseType
                    val count = if (releaseType == AlbumReleaseType.ALL) {
                        uiState.allCategorizedAlbums.size
                    } else {
                        uiState.allCategorizedAlbums.count { it.releaseType == releaseType }
                    }
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectReleaseType(releaseType) },
                        label = { Text("${releaseType.shortLabel} ($count)") },
                        shape = CircleShape,
                        border = null,
                        leadingIcon = {
                            Icon(
                                imageVector = releaseType.iconVector(),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            iconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            selectedLabelColor = MaterialTheme.colorScheme.primary,
                            selectedLeadingIconColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("release_type_chip_${releaseType.name.lowercase()}")
                    )
                }
            }
        }

        // 3. Layer 2 & 3: Smart Dynamic Collections Bar (Quality, Era, Language, Mood, Completeness)
        item(key = "smart_facets_bar") {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                SmartFacetDropdownPill(
                    title = "Quality",
                    selectedLabel = smartFilters.qualityTier.shortLabel,
                    isActive = smartFilters.qualityTier != AudioQualityTier.ALL,
                    options = AudioQualityTier.entries.map { it to it.label },
                    onSelect = onSelectQualityTier,
                    testTag = "smart_filter_quality"
                )
                SmartFacetDropdownPill(
                    title = "Era",
                    selectedLabel = smartFilters.era.label,
                    isActive = smartFilters.era != AlbumEraFilter.ALL,
                    options = AlbumEraFilter.entries.map { it to it.label },
                    onSelect = onSelectEra,
                    testTag = "smart_filter_era"
                )
                SmartFacetDropdownPill(
                    title = "Language",
                    selectedLabel = smartFilters.language.label,
                    isActive = smartFilters.language != AlbumLanguage.ALL,
                    options = AlbumLanguage.entries.map { it to it.label },
                    onSelect = onSelectLanguage,
                    testTag = "smart_filter_language"
                )
                SmartFacetDropdownPill(
                    title = "Mood",
                    selectedLabel = smartFilters.mood.label,
                    isActive = smartFilters.mood != AlbumMood.ALL,
                    options = AlbumMood.entries.map { it to it.label },
                    onSelect = onSelectMood,
                    testTag = "smart_filter_mood"
                )
                SmartFacetDropdownPill(
                    title = "Status",
                    selectedLabel = smartFilters.completeness.label,
                    isActive = smartFilters.completeness != AlbumCompletenessFilter.ALL,
                    options = AlbumCompletenessFilter.entries.map { it to it.label },
                    onSelect = onSelectCompleteness,
                    testTag = "smart_filter_completeness"
                )

                if (smartFilters.activeDynamicFilterCount > 0 || smartFilters.releaseType != AlbumReleaseType.ALL) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = CircleShape,
                        modifier = Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onResetSmartFilters)
                            .testTag("reset_smart_filters_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Reset Filters",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Reset",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // 4. Empty State OR Multi-Layered Categorized Album Cards
        if (uiState.filteredCategorizedAlbums.isEmpty()) {
            item(key = "albums_empty") {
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
                            icon = Icons.Filled.Album,
                            tint = MaterialTheme.colorScheme.primary,
                            backgroundColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                            contentDescription = "No Matching Albums"
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "No matching albums",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Try resetting smart filters or enriching tags from MusicBrainz & iTunes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(uiState.filteredCategorizedAlbums, key = { it.bucketId }) { bucket ->
                MultiLayeredAlbumCard(
                    bucket = bucket,
                    isEnriching = uiState.isEnrichingMetadata,
                    onEnrichAlbum = { onEnrichSingleAlbum(bucket) },
                    onMoveSongsToFolder = { onOrganizeAlbum(bucket, null) },
                    onInspectTrack = onInspectTrack,
                    modifier = Modifier.animateItem(
                        placementSpec = spring(stiffness = Spring.StiffnessMediumLow)
                    )
                )
            }
        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
    }
}

@Composable
private fun <T> SmartFacetDropdownPill(
    title: String,
    selectedLabel: String,
    isActive: Boolean,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    testTag: String
) {
    var expanded by remember { mutableStateOf(false) }

    val bg by animateColorAsState(
        targetValue = if (isActive) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        animationSpec = tween(180),
        label = "facet_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (isActive) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(180),
        label = "facet_fg"
    )

    Box {
        Surface(
            color = bg,
            shape = CircleShape,
            modifier = Modifier
                .height(34.dp)
                .clip(CircleShape)
                .clickable { expanded = true }
                .testTag(testTag)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 12.dp, end = 8.dp)
            ) {
                Text(
                    text = if (isActive) selectedLabel else title,
                    style = MaterialTheme.typography.labelMedium,
                    color = fg,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.width(3.dp))
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = title,
                    tint = fg,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        onSelect(value)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun MultiLayeredAlbumCard(
    bucket: CategorizedAlbumBucket,
    isEnriching: Boolean,
    onEnrichAlbum: () -> Unit,
    onMoveSongsToFolder: () -> Unit,
    onInspectTrack: (AudioTrack) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTrueBitColors.current
    var expanded by remember(bucket.bucketId) { mutableStateOf(false) }

    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "album_chevron_rot"
    )

    val (qualityBg, qualityFg) = when (bucket.qualityTier) {
        AudioQualityTier.HI_RES_LOSSLESS -> colors.emeraldVerdictBg to colors.emeraldVerdict
        AudioQualityTier.CD_LOSSLESS -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) to MaterialTheme.colorScheme.primary
        AudioQualityTier.UPSAMPLED_PADDED -> colors.amberVerdictBg to colors.amberVerdict
        AudioQualityTier.NEEDS_UPGRADE -> colors.crimsonVerdictBg to colors.crimsonVerdict
        AudioQualityTier.ALL -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(22.dp),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
            .testTag("category_bucket_${bucket.title}")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mornye-style Squircle Cover Art (Coil URL from iTunes/Deezer OR tinted Category Icon)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(qualityBg)
                ) {
                    Icon(
                        imageVector = bucket.releaseType.iconVector(),
                        contentDescription = bucket.releaseType.label,
                        tint = qualityFg,
                        modifier = Modifier.size(24.dp)
                    )
                    if (!bucket.coverArtUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = bucket.coverArtUrl,
                            contentDescription = "${bucket.title} cover art",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = bucket.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val yearStr = bucket.releaseYear?.let { " · $it" }.orEmpty()
                    Text(
                        text = "${bucket.albumArtist}$yearStr · ${bucket.genre}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    // Compact Multi-Layer Metadata Pills (Quality + Type + Completeness)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MicroTagPill(
                            text = bucket.qualityTier.shortLabel,
                            bg = qualityBg,
                            fg = qualityFg
                        )
                        MicroTagPill(
                            text = bucket.releaseType.shortLabel,
                            bg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            fg = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        MicroTagPill(
                            text = bucket.completenessBadgeText,
                            bg = if (bucket.isComplete) colors.emeraldVerdictBg else colors.amberVerdictBg,
                            fg = if (bucket.isComplete) colors.emeraldVerdict else colors.amberVerdict
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (bucket.isAllOrganized) {
                        Surface(
                            color = colors.emeraldVerdictBg,
                            shape = CircleShape
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CheckCircle,
                                    contentDescription = "Moved",
                                    tint = colors.emeraldVerdict,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Moved",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.emeraldVerdict,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    } else {
                        Button(
                            onClick = onMoveSongsToFolder,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .height(34.dp)
                                .testTag("move_to_folder_btn_${bucket.title}")
                        ) {
                            Text(
                                text = "Move (${bucket.unorganizedCount})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Icon(
                        imageVector = Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { rotationZ = chevronRotation }
                    )
                }
            }

            // Expanded Detail & Track List
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(180)),
                exit = shrinkVertically() + fadeOut(tween(130))
            ) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(10.dp))

                    // Smart Tags Summary + One-Tap Lookup Metadata
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "/${bucket.targetFolderPath}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${bucket.era.label} · ${bucket.language.label} · ${bucket.mood.label} · ${bucket.metadataSource}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        TextButton(
                            onClick = onEnrichAlbum,
                            enabled = !isEnriching,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoAwesome,
                                contentDescription = "Lookup Metadata",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Lookup",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    bucket.tracks.forEachIndexed { idx, track ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onInspectTrack(track) }
                                .padding(horizontal = 8.dp, vertical = 9.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${track.codec.label} · ${track.effectiveBitDepth}-bit / ${formatSampleRateKhz(track.sampleRateHz)} · ${formatFileSize(track.fileSize)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            VerdictBadge(verdict = track.verdict, compact = true)
                        }
                        if (idx < bucket.tracks.lastIndex) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MicroTagPill(
    text: String,
    bg: Color,
    fg: Color
) {
    Surface(
        color = bg,
        shape = CircleShape
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

private fun AlbumReleaseType.iconVector(): ImageVector {
    return when (this) {
        AlbumReleaseType.ALL -> Icons.Filled.Folder
        AlbumReleaseType.STUDIO_ALBUM -> Icons.Filled.Album
        AlbumReleaseType.SINGLE_EP -> Icons.Filled.MusicNote
        AlbumReleaseType.COMPILATION -> Icons.Filled.LibraryMusic
        AlbumReleaseType.SOUNDTRACK_OST -> Icons.Filled.Movie
        AlbumReleaseType.LIVE_REMIX -> Icons.Filled.GraphicEq
    }
}
