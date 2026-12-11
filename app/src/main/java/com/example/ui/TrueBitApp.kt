package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Equalizer
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.DiagnosticsLogsSheet
import com.example.ui.screens.AlbumMovieOrganizerScreen
import com.example.ui.screens.DuplicateGroupsScreen
import com.example.ui.screens.ScannerDashboardScreen
import com.example.ui.screens.SingleFileInspectorScreen
import com.example.ui.screens.TrashAuditScreen
import com.example.ui.theme.LocalTrueBitColors
import com.example.ui.theme.TrueBitTheme
import com.example.ui.viewmodel.TrueBitTab
import com.example.ui.viewmodel.TrueBitUiState
import com.example.ui.viewmodel.TrueBitViewModel

@Composable
fun TrueBitApp(viewModel: TrueBitViewModel) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    if (uiState.currentTab != TrueBitTab.SCANNER) {
        BackHandler {
            viewModel.selectTab(TrueBitTab.SCANNER)
        }
    }

    val context = LocalContext.current

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Foreground service continues gracefully regardless of notification grant */ }

    val requestNotificationPermissionIfNeeded: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            requestNotificationPermissionIfNeeded()
            viewModel.onSafFolderPicked(treeUri)
        }
    }

    val singleAudioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { docUri ->
        if (docUri != null) {
            viewModel.onSingleFilePickedForInspection(docUri)
        }
    }

    val scannerListState = rememberLazyListState()
    val organizerListState = rememberLazyListState()
    val duplicatesListState = rememberLazyListState()
    val inspectorListState = rememberLazyListState()
    val trashListState = rememberLazyListState()

    val activeListState = when (uiState.currentTab) {
        TrueBitTab.SCANNER -> scannerListState
        TrueBitTab.ORGANIZER -> organizerListState
        TrueBitTab.DUPLICATES -> duplicatesListState
        TrueBitTab.INSPECTOR -> inspectorListState
        TrueBitTab.TRASH -> trashListState
    }

    val isScrolled by remember(activeListState) {
        derivedStateOf {
            activeListState.firstVisibleItemIndex > 0 || activeListState.firstVisibleItemScrollOffset > 12
        }
    }

    var showDiagnosticsSheet by remember { mutableStateOf(false) }

    TrueBitTheme(isObsidianDark = uiState.isObsidianDarkTheme) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isExpandedScreen = maxWidth >= 640.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    ExpressiveTopBar(
                        uiState = uiState,
                        isScrolled = isScrolled,
                        onOpenDiagnosticsLogs = { showDiagnosticsSheet = true },
                        onToggleTheme = { viewModel.toggleTheme() }
                    )
                },
                bottomBar = {
                    if (!isExpandedScreen) {
                        TrueBitBottomNavBar(
                            currentTab = uiState.currentTab,
                            unorganizedCount = uiState.metrics.unorganizedTrackCount,
                            duplicateGroupCount = uiState.metrics.duplicateGroupCount,
                            quarantinedCount = uiState.trashEntries.count { !it.isPermanentlyDeleted },
                            onSelectTab = { viewModel.selectTab(it) }
                        )
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (isExpandedScreen) {
                        TrueBitNavigationRail(
                            currentTab = uiState.currentTab,
                            unorganizedCount = uiState.metrics.unorganizedTrackCount,
                            duplicateGroupCount = uiState.metrics.duplicateGroupCount,
                            quarantinedCount = uiState.trashEntries.count { !it.isPermanentlyDeleted },
                            onSelectTab = { viewModel.selectTab(it) }
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        // Smooth sliding status pill notification
                        AnimatedVisibility(
                            visible = uiState.statusBannerMessage != null,
                            enter = slideInVertically(
                                initialOffsetY = { -it / 2 },
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                            ) + expandVertically() + fadeIn(tween(180)),
                            exit = slideOutVertically(
                                targetOffsetY = { -it / 2 },
                                animationSpec = tween(160)
                            ) + shrinkVertically() + fadeOut(tween(140))
                        ) {
                            uiState.statusBannerMessage?.let { message ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = RoundedCornerShape(16.dp),
                                    tonalElevation = 2.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { viewModel.dismissStatusBanner() },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Dismiss",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Directional M3 Expressive screen transition
                        AnimatedContent(
                            targetState = uiState.currentTab,
                            transitionSpec = {
                                val direction = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                                (fadeIn(animationSpec = tween(220)) +
                                    slideInHorizontally(
                                        initialOffsetX = { fullWidth -> (fullWidth * 0.06f * direction).toInt() },
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow
                                        )
                                    )) togetherWith (fadeOut(animationSpec = tween(150)) +
                                    slideOutHorizontally(
                                        targetOffsetX = { fullWidth -> (-fullWidth * 0.04f * direction).toInt() },
                                        animationSpec = tween(150)
                                    ))
                            },
                            label = "truebit_tab_transition",
                            modifier = Modifier.fillMaxSize()
                        ) { targetTab ->
                            when (targetTab) {
                                TrueBitTab.SCANNER -> ScannerDashboardScreen(
                                    uiState = uiState,
                                    listState = scannerListState,
                                    onPickSafFolder = { folderPickerLauncher.launch(null) },
                                    onPickSingleAudioFile = {
                                        singleAudioPickerLauncher.launch(arrayOf("audio/*", "*/*"))
                                    },
                                    onRunScan = { forceFull ->
                                        requestNotificationPermissionIfNeeded()
                                        viewModel.runScan(forceFull)
                                    },
                                    onResumeScan = {
                                        requestNotificationPermissionIfNeeded()
                                        viewModel.resumeInterruptedScan()
                                    },
                                    onPauseScan = { viewModel.pauseScan() },
                                    onDiscardResumableScan = { viewModel.discardResumableSession() },
                                    onToggleDeepSpectral = { viewModel.setDeepSpectralScan(it) },
                                    onNavigateToTab = { viewModel.selectTab(it) },
                                    onInspectTrack = { viewModel.inspectTrack(it) }
                                )

                                TrueBitTab.ORGANIZER -> AlbumMovieOrganizerScreen(
                                    uiState = uiState,
                                    listState = organizerListState,
                                    onSelectReleaseType = { viewModel.setAlbumReleaseTypeFilter(it) },
                                    onSelectQualityTier = { viewModel.setAlbumQualityFilter(it) },
                                    onSelectEra = { viewModel.setAlbumEraFilter(it) },
                                    onSelectLanguage = { viewModel.setAlbumLanguageFilter(it) },
                                    onSelectMood = { viewModel.setAlbumMoodFilter(it) },
                                    onSelectCompleteness = { viewModel.setAlbumCompletenessFilter(it) },
                                    onResetSmartFilters = { viewModel.resetAlbumSmartFilters() },
                                    onEnrichAllAlbums = { viewModel.enrichAllAlbumsMetadata() },
                                    onEnrichSingleAlbum = { viewModel.enrichSingleAlbum(it) },
                                    onOrganizeAlbum = { bucket, customPath ->
                                        viewModel.organizeCategorizedAlbum(bucket, customPath)
                                    },
                                    onOrganizeAllAlbums = { viewModel.organizeAllCategorizedAlbums() },
                                    onCreateCustomFolderAndMove = { folderName, uris ->
                                        viewModel.createCustomFolderAndMoveTracks(folderName, uris)
                                    },
                                    onInspectTrack = { viewModel.inspectTrack(it) }
                                )

                                TrueBitTab.DUPLICATES -> DuplicateGroupsScreen(
                                    uiState = uiState,
                                    listState = duplicatesListState,
                                    onSelectFilter = { viewModel.setDuplicateFilter(it) },
                                    onSelectSensitivity = { viewModel.setDuplicateSensitivity(it) },
                                    onSearchQueryChange = { viewModel.setDuplicateSearchQuery(it) },
                                    onSelectAllDuplicates = { viewModel.selectAllRedundantDuplicates() },
                                    onSelectFakesAndExactOnly = { viewModel.selectOnlyFakesAndExactDuplicates() },
                                    onClearSelection = { viewModel.clearDuplicateSelection() },
                                    onPromoteToMaster = { groupId, uri ->
                                        viewModel.promoteTrackToMaster(groupId, uri)
                                    },
                                    onToggleTrackSelection = { uri, selected ->
                                        viewModel.toggleTrackDeletionSelection(uri, selected)
                                    },
                                    onInspectTrack = { viewModel.inspectTrack(it) },
                                    onQuarantineSelectedToTrash = {
                                        viewModel.quarantineSelectedDuplicatesToTrash()
                                    },
                                    onPermanentDeleteSelected = {
                                        viewModel.permanentlyDeleteSelectedDuplicates()
                                    }
                                )

                                TrueBitTab.INSPECTOR -> SingleFileInspectorScreen(
                                    uiState = uiState,
                                    listState = inspectorListState,
                                    onPickFileToInspect = {
                                        singleAudioPickerLauncher.launch(arrayOf("audio/*", "*/*"))
                                    },
                                    onSelectTrack = { viewModel.inspectTrack(it) }
                                )

                                TrueBitTab.TRASH -> TrashAuditScreen(
                                    uiState = uiState,
                                    listState = trashListState,
                                    onRestoreEntry = { viewModel.restoreTrashEntry(it) },
                                    onPurgeEntryPermanently = { viewModel.purgeTrashEntryPermanently(it) },
                                    onEmptyAllTrash = { viewModel.emptyAllTrash() },
                                    onClearDeletedHistory = { viewModel.clearDeletedHistoryLog() }
                                )
                            }
                        }
                    }
                }
            }

            if (showDiagnosticsSheet) {
                DiagnosticsLogsSheet(
                    savedLogs = uiState.savedLogs,
                    folderDisplayPath = uiState.logFolderDisplayPath,
                    autoCrashLoggingEnabled = uiState.autoCrashLoggingEnabled,
                    isCollectingLog = uiState.isCollectingLog,
                    previewedLog = uiState.previewedLog,
                    onToggleAutoCrashLogging = { viewModel.setAutoCrashLoggingEnabled(it) },
                    onCollectManualLog = { viewModel.collectManualLog() },
                    onOpenLogPreview = { viewModel.openLogPreview(it) },
                    onDismissLogPreview = { viewModel.dismissLogPreview() },
                    onShareLog = { entry ->
                        runCatching {
                            val shareIntent = viewModel.buildShareLogIntent(entry)
                            context.startActivity(
                                android.content.Intent.createChooser(shareIntent, "Share TrueBit Log")
                            )
                        }
                    },
                    onDeleteLog = { viewModel.deleteLogEntry(it) },
                    onClearAllLogs = { viewModel.clearAllLogs() },
                    onDismiss = {
                        viewModel.dismissLogPreview()
                        showDiagnosticsSheet = false
                    }
                )
            }
        }
    }
}

@Composable
private fun ExpressiveTopBar(
    uiState: TrueBitUiState,
    isScrolled: Boolean,
    onOpenDiagnosticsLogs: () -> Unit,
    onToggleTheme: () -> Unit
) {
    val barBg by animateColorAsState(
        targetValue = if (isScrolled) {
            MaterialTheme.colorScheme.surfaceContainerLow
        } else {
            MaterialTheme.colorScheme.background
        },
        animationSpec = tween(220),
        label = "topbar_scroll_bg"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(barBg)
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
            ) {
                Icon(
                    imageVector = Icons.Filled.GraphicEq,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            AnimatedContent(
                targetState = uiState.currentTab,
                transitionSpec = {
                    (fadeIn(tween(180)) + slideInVertically { it / 3 }) togetherWith
                        (fadeOut(tween(120)) + slideOutVertically { -it / 3 })
                },
                label = "topbar_title"
            ) { tab ->
                Text(
                    text = if (tab == TrueBitTab.SCANNER) "TrueBit" else tab.shortNavLabel(),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val hasCrashLogs = uiState.savedLogs.any { it.isCrashLog }
            val colors = LocalTrueBitColors.current

            BadgedBox(
                badge = {
                    if (hasCrashLogs) {
                        Badge(
                            containerColor = colors.crimsonVerdict,
                            modifier = Modifier.size(9.dp)
                        )
                    }
                }
            ) {
                IconButton(
                    onClick = onOpenDiagnosticsLogs,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .testTag("open_diagnostics_logs_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.BugReport,
                        contentDescription = "Diagnostics & Logs",
                        tint = if (hasCrashLogs) colors.crimsonVerdict else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            IconButton(
                onClick = onToggleTheme,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .testTag("theme_toggle_button")
            ) {
                AnimatedContent(
                    targetState = uiState.isObsidianDarkTheme,
                    transitionSpec = {
                        (scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn(tween(160))) togetherWith
                            (scaleOut(tween(120)) + fadeOut(tween(120)))
                    },
                    label = "theme_icon_anim"
                ) { isDark ->
                    Icon(
                        imageVector = if (isDark) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                        contentDescription = "Toggle Theme",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TrueBitBottomNavBar(
    currentTab: TrueBitTab,
    unorganizedCount: Int,
    duplicateGroupCount: Int,
    quarantinedCount: Int,
    onSelectTab: (TrueBitTab) -> Unit
) {
    val colors = LocalTrueBitColors.current

    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp
    ) {
        TrueBitTab.entries.forEach { tab ->
            val selected = currentTab == tab
            val badgeCount = when (tab) {
                TrueBitTab.ORGANIZER -> unorganizedCount
                TrueBitTab.DUPLICATES -> duplicateGroupCount
                TrueBitTab.TRASH -> quarantinedCount
                else -> 0
            }
            NavigationBarItem(
                selected = selected,
                onClick = { onSelectTab(tab) },
                icon = {
                    BadgedBox(
                        badge = {
                            if (badgeCount > 0) {
                                Badge(
                                    containerColor = if (tab == TrueBitTab.TRASH) colors.amberVerdict else MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ) {
                                    Text("$badgeCount")
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = tab.iconVector(selected),
                            contentDescription = tab.label
                        )
                    }
                },
                label = {
                    Text(
                        text = tab.shortNavLabel(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier.testTag("nav_tab_${tab.route}")
            )
        }
    }
}

@Composable
private fun TrueBitNavigationRail(
    currentTab: TrueBitTab,
    unorganizedCount: Int,
    duplicateGroupCount: Int,
    quarantinedCount: Int,
    onSelectTab: (TrueBitTab) -> Unit
) {
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        TrueBitTab.entries.forEach { tab ->
            val selected = currentTab == tab
            val badgeCount = when (tab) {
                TrueBitTab.ORGANIZER -> unorganizedCount
                TrueBitTab.DUPLICATES -> duplicateGroupCount
                TrueBitTab.TRASH -> quarantinedCount
                else -> 0
            }
            NavigationRailItem(
                selected = selected,
                onClick = { onSelectTab(tab) },
                icon = {
                    BadgedBox(
                        badge = {
                            if (badgeCount > 0) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ) {
                                    Text("$badgeCount")
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = tab.iconVector(selected),
                            contentDescription = tab.label
                        )
                    }
                },
                label = {
                    Text(
                        text = tab.shortNavLabel(),
                        style = MaterialTheme.typography.labelSmall
                    )
                },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.primary,
                    selectedTextColor = MaterialTheme.colorScheme.primary,
                    indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier.testTag("rail_tab_${tab.route}")
            )
        }
    }
}

private fun TrueBitTab.iconVector(selected: Boolean): ImageVector {
    return when (this) {
        TrueBitTab.SCANNER -> if (selected) Icons.Filled.GraphicEq else Icons.Outlined.GraphicEq
        TrueBitTab.ORGANIZER -> if (selected) Icons.Filled.Album else Icons.Outlined.Album
        TrueBitTab.DUPLICATES -> if (selected) Icons.Filled.LibraryMusic else Icons.Outlined.LibraryMusic
        TrueBitTab.INSPECTOR -> if (selected) Icons.Filled.Equalizer else Icons.Outlined.Equalizer
        TrueBitTab.TRASH -> if (selected) Icons.Filled.DeleteSweep else Icons.Outlined.DeleteSweep
    }
}

private fun TrueBitTab.shortNavLabel(): String {
    return when (this) {
        TrueBitTab.SCANNER -> "Library"
        TrueBitTab.ORGANIZER -> "Albums"
        TrueBitTab.DUPLICATES -> "Duplicates"
        TrueBitTab.INSPECTOR -> "Inspect"
        TrueBitTab.TRASH -> "Trash"
    }
}
