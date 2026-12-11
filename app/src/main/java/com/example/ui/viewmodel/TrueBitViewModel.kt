package com.example.ui.viewmodel

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.preferences.ThemePreferencesRepository
import com.example.data.repository.AudioScannerRepository
import com.example.diagnostics.SavedLogEntry
import com.example.diagnostics.TrueBitLogManager
import com.example.domain.model.AlbumCompletenessFilter
import com.example.domain.model.AlbumEraFilter
import com.example.domain.model.AlbumLanguage
import com.example.domain.model.AlbumMood
import com.example.domain.model.AlbumReleaseType
import com.example.domain.model.AlbumSmartFilterState
import com.example.domain.model.AudioQualityTier
import com.example.domain.model.AudioTrack
import com.example.domain.model.AuthenticityVerdict
import com.example.domain.model.CategorizedAlbumBucket
import com.example.domain.model.DuplicateFilter
import com.example.domain.model.DuplicateGroup
import com.example.domain.model.DuplicateMatchType
import com.example.domain.model.DuplicateSensitivity
import com.example.domain.model.ScanProgressState
import com.example.domain.model.TrashEntry
import com.example.domain.usecase.AlbumCategorizerUseCase
import com.example.domain.usecase.DuplicateRankerUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TrueBitTab(val route: String, val label: String) {
    SCANNER("scanner_dashboard", "Scanner"),
    ORGANIZER("album_movie_organizer", "Albums"),
    DUPLICATES("duplicate_groups", "Duplicates"),
    INSPECTOR("file_inspector", "Inspector"),
    TRASH("trash_audit", "Trash")
}

data class DashboardSummaryMetrics(
    val totalTracks: Int = 0,
    val trueLosslessCount: Int = 0,
    val fakeOrUpsampledCount: Int = 0,
    val duplicateGroupCount: Int = 0,
    val selectedDuplicateCount: Int = 0,
    val reclaimableBytes: Long = 0L,
    val totalAlbumCount: Int = 0,
    val unorganizedTrackCount: Int = 0
)

data class TrueBitUiState(
    val currentTab: TrueBitTab = TrueBitTab.SCANNER,
    val isObsidianDarkTheme: Boolean = true,
    val isDeepSpectralScan: Boolean = true,
    val autoCrashLoggingEnabled: Boolean = true,
    val savedFolderUris: Set<String> = emptySet(),
    val scanProgress: ScanProgressState = ScanProgressState(),
    val activeTracks: List<AudioTrack> = emptyList(),
    val allDuplicateGroups: List<DuplicateGroup> = emptyList(),
    val filteredDuplicateGroups: List<DuplicateGroup> = emptyList(),
    val activeFilter: DuplicateFilter = DuplicateFilter.ALL,
    val duplicateSensitivity: DuplicateSensitivity = DuplicateSensitivity.BALANCED,
    val duplicateSearchQuery: String = "",
    val allCategorizedAlbums: List<CategorizedAlbumBucket> = emptyList(),
    val filteredCategorizedAlbums: List<CategorizedAlbumBucket> = emptyList(),
    val albumSmartFilters: AlbumSmartFilterState = AlbumSmartFilterState(),
    val isEnrichingMetadata: Boolean = false,
    val enrichingAlbumLabel: String = "",
    val inspectedTrack: AudioTrack? = null,
    val trashEntries: List<TrashEntry> = emptyList(),
    val metrics: DashboardSummaryMetrics = DashboardSummaryMetrics(),
    val statusBannerMessage: String? = null,
    val savedLogs: List<SavedLogEntry> = emptyList(),
    val logFolderDisplayPath: String = "Internal Storage / Documents / truebit",
    val isCollectingLog: Boolean = false,
    val previewedLog: Pair<SavedLogEntry, String>? = null
)

class TrueBitViewModel(
    private val scannerRepository: AudioScannerRepository,
    private val preferencesRepository: ThemePreferencesRepository,
    private val duplicateRanker: DuplicateRankerUseCase,
    private val albumCategorizer: AlbumCategorizerUseCase,
    private val logManager: TrueBitLogManager
) : ViewModel() {

    private val _currentTab = MutableStateFlow(TrueBitTab.SCANNER)
    private val _activeFilter = MutableStateFlow(DuplicateFilter.ALL)
    private val _duplicateSensitivity = MutableStateFlow(DuplicateSensitivity.BALANCED)
    private val _duplicateSearchQuery = MutableStateFlow("")
    private val _albumSmartFilters = MutableStateFlow(AlbumSmartFilterState())
    private val _isEnrichingMetadata = MutableStateFlow(false)
    private val _enrichingAlbumLabel = MutableStateFlow("")
    private val _inspectedTrackUri = MutableStateFlow<String?>(null)
    private val _manualSelectionOverrides = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    private val _manualMasterOverrides = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _statusBannerMessage = MutableStateFlow<String?>(null)
    private val _isCollectingLog = MutableStateFlow(false)
    private val _previewedLog = MutableStateFlow<Pair<SavedLogEntry, String>?>(null)

    private val diagnosticsFlow = combine(
        logManager.savedLogsFlow,
        _isCollectingLog,
        _previewedLog
    ) { savedLogs, isCollecting, previewed ->
        DiagnosticsControlsState(
            savedLogs = savedLogs,
            isCollectingLog = isCollecting,
            previewedLog = previewed
        )
    }

    private val duplicateControlsFlow = combine(
        _activeFilter,
        _duplicateSensitivity,
        _duplicateSearchQuery,
        _manualSelectionOverrides,
        _manualMasterOverrides
    ) { filter, sensitivity, query, selOverrides, masterOverrides ->
        DuplicateControlsState(
            filter = filter,
            sensitivity = sensitivity,
            searchQuery = query,
            selectionOverrides = selOverrides,
            masterOverrides = masterOverrides
        )
    }

    private val albumControlsFlow = combine(
        _albumSmartFilters,
        _isEnrichingMetadata,
        _enrichingAlbumLabel,
        scannerRepository.allAlbumMetadataFlow
    ) { filters, isEnriching, label, enrichedMap ->
        AlbumControlsState(
            smartFilters = filters,
            isEnriching = isEnriching,
            enrichingLabel = label,
            enrichedMap = enrichedMap
        )
    }

    private val navAndControlsFlow = combine(
        _currentTab,
        _inspectedTrackUri,
        _statusBannerMessage,
        duplicateControlsFlow,
        combine(albumControlsFlow, diagnosticsFlow) { album, diag -> album to diag }
    ) { tab, inspectedUri, banner, dupControls, (albumControls, diagControls) ->
        NavFilterBundle(
            tab = tab,
            inspectedUri = inspectedUri,
            banner = banner,
            dupControls = dupControls,
            albumControls = albumControls,
            diagnostics = diagControls
        )
    }

    val uiState: StateFlow<TrueBitUiState> = combine(
        preferencesRepository.userPreferencesFlow,
        scannerRepository.scanProgress,
        scannerRepository.allTracksFlow,
        scannerRepository.allTrashEntriesFlow,
        navAndControlsFlow
    ) { prefs, progress, allTracks, trashEntries, navBundle ->
        val activeTracks = allTracks.filter { !it.isQuarantined }
        val dup = navBundle.dupControls
        val allGroups = duplicateRanker.buildDuplicateGroups(
            tracks = activeTracks,
            manualSelectionOverrides = dup.selectionOverrides,
            sensitivity = dup.sensitivity,
            manualMasterOverrides = dup.masterOverrides
        )

        val filterMatchedGroups = when (dup.filter) {
            DuplicateFilter.ALL -> allGroups
            DuplicateFilter.BIT_DEPTH -> allGroups.filter { it.hasBitDepthDifference }
            DuplicateFilter.FAKE_LOSSLESS -> allGroups.filter { it.hasFakeLossless }
            DuplicateFilter.EXACT_COPIES -> allGroups.filter { it.matchType == DuplicateMatchType.EXACT_SHA256 }
        }

        val query = dup.searchQuery.trim().lowercase()
        val filteredGroups = if (query.isBlank()) {
            filterMatchedGroups
        } else {
            filterMatchedGroups.filter { group ->
                group.canonicalTitle.lowercase().contains(query) ||
                    group.canonicalArtist.lowercase().contains(query) ||
                    group.matchType.label.lowercase().contains(query) ||
                    group.masterItem.track.codec.label.lowercase().contains(query) ||
                    group.redundantItems.any {
                        it.track.codec.label.lowercase().contains(query) ||
                            it.downgradeReason.lowercase().contains(query)
                    }
            }
        }

        // Build Multi-Layered Categorized Albums (Album Artist + Release Type + Quality Tier + Smart Facets)
        val albumState = navBundle.albumControls
        val allCategorized = albumCategorizer.buildCategorizedAlbums(
            tracks = activeTracks,
            enrichedMap = albumState.enrichedMap
        )
        val filteredCategorized = albumCategorizer.applySmartFilters(
            buckets = allCategorized,
            filters = albumState.smartFilters
        )

        val trueLosslessCount = activeTracks.count {
            it.verdict == AuthenticityVerdict.TRUE_LOSSLESS
        }
        val fakeOrUpsampledCount = activeTracks.count {
            it.verdict != AuthenticityVerdict.TRUE_LOSSLESS
        }
        val selectedDuplicates = allGroups.sumOf { g ->
            g.redundantItems.count { it.selectedForDeletion }
        }
        val totalReclaimable = allGroups.sumOf { it.reclaimableBytes }

        val inspected = activeTracks.firstOrNull { it.fileUri == navBundle.inspectedUri }
            ?: allTracks.firstOrNull { it.fileUri == navBundle.inspectedUri }
            ?: activeTracks.firstOrNull()

        TrueBitUiState(
            currentTab = navBundle.tab,
            isObsidianDarkTheme = prefs.isObsidianDarkTheme,
            isDeepSpectralScan = prefs.isDeepSpectralScan,
            autoCrashLoggingEnabled = prefs.autoCrashLoggingEnabled,
            savedFolderUris = prefs.savedFolderUris,
            scanProgress = progress,
            activeTracks = activeTracks,
            allDuplicateGroups = allGroups,
            filteredDuplicateGroups = filteredGroups,
            activeFilter = dup.filter,
            duplicateSensitivity = dup.sensitivity,
            duplicateSearchQuery = dup.searchQuery,
            allCategorizedAlbums = allCategorized,
            filteredCategorizedAlbums = filteredCategorized,
            albumSmartFilters = albumState.smartFilters,
            isEnrichingMetadata = albumState.isEnriching,
            enrichingAlbumLabel = albumState.enrichingLabel,
            inspectedTrack = inspected,
            trashEntries = trashEntries,
            metrics = DashboardSummaryMetrics(
                totalTracks = activeTracks.size,
                trueLosslessCount = trueLosslessCount,
                fakeOrUpsampledCount = fakeOrUpsampledCount,
                duplicateGroupCount = allGroups.size,
                selectedDuplicateCount = selectedDuplicates,
                reclaimableBytes = totalReclaimable,
                totalAlbumCount = allCategorized.size,
                unorganizedTrackCount = allCategorized.sumOf { it.unorganizedCount }
            ),
            statusBannerMessage = navBundle.banner,
            savedLogs = navBundle.diagnostics.savedLogs,
            logFolderDisplayPath = logManager.publicFolderDisplayLabel,
            isCollectingLog = navBundle.diagnostics.isCollectingLog,
            previewedLog = navBundle.diagnostics.previewedLog
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = TrueBitUiState()
        )

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val prefs = preferencesRepository.userPreferencesFlow.first()
            logManager.isAutoCrashLoggingEnabled = prefs.autoCrashLoggingEnabled

            val recoveredCrashFile = logManager.syncPendingCrashLogsOnStartup()
            if (recoveredCrashFile != null) {
                _statusBannerMessage.value = "Crash log auto-saved to truebit/$recoveredCrashFile"
            }

            // One-time upgrade refresh when moving to calibrated DSP v2 (fixes 16-bit false positives)
            if (prefs.dspAnalyzerVersion < ThemePreferencesRepository.CURRENT_DSP_ANALYZER_VERSION) {
                preferencesRepository.setDspAnalyzerVersion(ThemePreferencesRepository.CURRENT_DSP_ANALYZER_VERSION)
                val existingTracks = scannerRepository.allTracksFlow.first()
                if (existingTracks.isNotEmpty()) {
                    scannerRepository.forceClearCacheAndRescan(
                        safTreeUris = prefs.savedFolderUris,
                        deepSpectralScan = prefs.isDeepSpectralScan
                    )
                    if (recoveredCrashFile == null) {
                        _statusBannerMessage.value = "Updated lossless analyzer — re-verifying 16-bit & Hi-Res tracks."
                    }
                    return@launch
                }
            }

            val restoredMessage = scannerRepository.restoreSessionOnStartup(autoResumeIfAccessible = true)
            if (recoveredCrashFile == null && restoredMessage != null) {
                _statusBannerMessage.value = restoredMessage
                return@launch
            }

            val existing = scannerRepository.allTracksFlow.first()
            if (existing.isEmpty() && !scannerRepository.scanProgress.value.hasResumableSession) {
                scannerRepository.startOrContinueScan(
                    safTreeUris = prefs.savedFolderUris,
                    deepSpectralScan = prefs.isDeepSpectralScan,
                    includeMasteringLab = true,
                    forceFullReaudit = false
                )
            }
        }
    }

    fun selectTab(tab: TrueBitTab) {
        _currentTab.value = tab
    }

    fun toggleTheme() {
        viewModelScope.launch {
            val current = uiState.value.isObsidianDarkTheme
            preferencesRepository.setObsidianDarkTheme(!current)
        }
    }

    fun setDeepSpectralScan(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setDeepSpectralScan(enabled)
        }
    }

    // Duplicate Finder Controls
    fun setDuplicateFilter(filter: DuplicateFilter) {
        _activeFilter.value = filter
    }

    fun setDuplicateSensitivity(sensitivity: DuplicateSensitivity) {
        _duplicateSensitivity.value = sensitivity
    }

    fun setDuplicateSearchQuery(query: String) {
        _duplicateSearchQuery.value = query
    }

    fun promoteTrackToMaster(groupId: String, trackUri: String) {
        _manualMasterOverrides.update { current -> current + (groupId to trackUri) }
        _manualSelectionOverrides.update { current -> current - trackUri }
        _statusBannerMessage.value = "Updated pinned Master copy for this duplicate group."
    }

    fun selectAllRedundantDuplicates() {
        val updates = uiState.value.allDuplicateGroups
            .flatMap { it.redundantItems }
            .associate { it.track.fileUri to true }
        _manualSelectionOverrides.value = updates
    }

    fun selectOnlyFakesAndExactDuplicates() {
        val updates = uiState.value.allDuplicateGroups.flatMap { group ->
            val masterHash = group.masterItem.track.fullSha256
            group.redundantItems.map { item ->
                val isExact = item.track.fullSha256.isNotBlank() && item.track.fullSha256 == masterHash
                val isFakeOrPadded = item.track.verdict != AuthenticityVerdict.TRUE_LOSSLESS || item.track.isZeroPadded
                item.track.fileUri to (isExact || isFakeOrPadded)
            }
        }.toMap()
        _manualSelectionOverrides.value = updates
    }

    fun clearDuplicateSelection() {
        val updates = uiState.value.allDuplicateGroups
            .flatMap { it.redundantItems }
            .associate { it.track.fileUri to false }
        _manualSelectionOverrides.value = updates
    }

    // Multi-Layered Album Smart Filter Controls
    fun setAlbumReleaseTypeFilter(type: AlbumReleaseType) {
        _albumSmartFilters.update { it.copy(releaseType = type) }
    }

    fun setAlbumQualityFilter(tier: AudioQualityTier) {
        _albumSmartFilters.update { it.copy(qualityTier = tier) }
    }

    fun setAlbumEraFilter(era: AlbumEraFilter) {
        _albumSmartFilters.update { it.copy(era = era) }
    }

    fun setAlbumLanguageFilter(language: AlbumLanguage) {
        _albumSmartFilters.update { it.copy(language = language) }
    }

    fun setAlbumMoodFilter(mood: AlbumMood) {
        _albumSmartFilters.update { it.copy(mood = mood) }
    }

    fun setAlbumCompletenessFilter(status: AlbumCompletenessFilter) {
        _albumSmartFilters.update { it.copy(completeness = status) }
    }

    fun resetAlbumSmartFilters() {
        _albumSmartFilters.value = AlbumSmartFilterState()
    }

    // Zero-Key Public Metadata API Lookups (MusicBrainz + iTunes + Deezer)
    fun enrichSingleAlbum(bucket: CategorizedAlbumBucket) {
        if (_isEnrichingMetadata.value) return
        viewModelScope.launch {
            _isEnrichingMetadata.value = true
            _enrichingAlbumLabel.value = bucket.title
            try {
                val result = scannerRepository.enrichAlbumMetadata(
                    albumKey = bucket.albumKey,
                    albumTitle = bucket.title,
                    albumArtist = bucket.albumArtist,
                    localTrackCount = bucket.uniqueSongCount
                )
                _statusBannerMessage.value = if (result != null) {
                    "Updated '${bucket.title}' via ${result.sourceApi}."
                } else {
                    "No public match found for '${bucket.title}'; kept local tags."
                }
            } finally {
                _isEnrichingMetadata.value = false
                _enrichingAlbumLabel.value = ""
            }
        }
    }

    fun enrichAllAlbumsMetadata() {
        if (_isEnrichingMetadata.value) return
        val targets = uiState.value.allCategorizedAlbums
        if (targets.isEmpty()) return

        viewModelScope.launch {
            _isEnrichingMetadata.value = true
            var updatedCount = 0
            try {
                for (bucket in targets) {
                    _enrichingAlbumLabel.value = bucket.title
                    val result = scannerRepository.enrichAlbumMetadata(
                        albumKey = bucket.albumKey,
                        albumTitle = bucket.title,
                        albumArtist = bucket.albumArtist,
                        localTrackCount = bucket.uniqueSongCount
                    )
                    if (result != null) updatedCount++
                }
                _statusBannerMessage.value = if (updatedCount > 0) {
                    "Enriched $updatedCount album(s) via MusicBrainz, iTunes & Deezer."
                } else {
                    "Could not reach public metadata APIs; local categorization remains active."
                }
            } finally {
                _isEnrichingMetadata.value = false
                _enrichingAlbumLabel.value = ""
            }
        }
    }

    fun inspectTrack(track: AudioTrack) {
        _inspectedTrackUri.value = track.fileUri
        _currentTab.value = TrueBitTab.INSPECTOR
    }

    fun organizeCategorizedAlbum(bucket: CategorizedAlbumBucket, customFolderPath: String? = null) {
        viewModelScope.launch {
            val targetPath = customFolderPath?.takeIf { it.isNotBlank() } ?: bucket.targetFolderPath
            val prefs = preferencesRepository.userPreferencesFlow.first()
            val moved = scannerRepository.organizeTracksIntoFolder(
                tracks = bucket.tracks,
                targetFolderName = targetPath,
                safTreeUris = prefs.savedFolderUris
            )
            _statusBannerMessage.value = if (moved > 0) {
                "Organized $moved song(s) into '$targetPath'."
            } else {
                "All songs in '${bucket.title}' are already in '$targetPath'."
            }
        }
    }

    fun organizeAllCategorizedAlbums() {
        viewModelScope.launch {
            val prefs = preferencesRepository.userPreferencesFlow.first()
            val buckets = uiState.value.filteredCategorizedAlbums.filter { !it.isAllOrganized }
            if (buckets.isEmpty()) {
                _statusBannerMessage.value = "All visible albums are already organized into category folders."
                return@launch
            }
            var totalMoved = 0
            for (bucket in buckets) {
                totalMoved += scannerRepository.organizeTracksIntoFolder(
                    tracks = bucket.tracks,
                    targetFolderName = bucket.targetFolderPath,
                    safTreeUris = prefs.savedFolderUris
                )
            }
            _statusBannerMessage.value = "Organized $totalMoved song(s) across ${buckets.size} categorized album folder(s)."
        }
    }

    fun createCustomFolderAndMoveTracks(folderName: String, selectedTrackUris: Set<String>) {
        viewModelScope.launch {
            val cleanName = folderName.trim()
            if (cleanName.isBlank() || selectedTrackUris.isEmpty()) return@launch
            val tracksToMove = uiState.value.activeTracks.filter { it.fileUri in selectedTrackUris }
            val prefs = preferencesRepository.userPreferencesFlow.first()
            val moved = scannerRepository.organizeTracksIntoFolder(
                tracks = tracksToMove,
                targetFolderName = cleanName,
                safTreeUris = prefs.savedFolderUris
            )
            _statusBannerMessage.value = "Created folder '$cleanName' and moved $moved song(s)."
        }
    }

    fun onSafFolderPicked(treeUri: Uri) {
        viewModelScope.launch {
            scannerRepository.persistSafFolderPermission(treeUri)
            preferencesRepository.addSavedFolderUri(treeUri.toString())
            val prefs = preferencesRepository.userPreferencesFlow.first()
            scannerRepository.startOrContinueScan(
                safTreeUris = prefs.savedFolderUris + treeUri.toString(),
                deepSpectralScan = prefs.isDeepSpectralScan,
                includeMasteringLab = true,
                forceFullReaudit = false
            )
            _statusBannerMessage.value = "Scanning folder with automatic checkpoint saving."
        }
    }

    fun onSingleFilePickedForInspection(fileUri: Uri) {
        viewModelScope.launch {
            val track = scannerRepository.inspectSingleDocumentUri(fileUri)
            _inspectedTrackUri.value = track.fileUri
            _currentTab.value = TrueBitTab.INSPECTOR
            _statusBannerMessage.value = "Completed FFT & 32-bit PCM bit-plane audit on ${track.fileName}."
        }
    }

    fun runScan(forceFullReaudit: Boolean = false) {
        viewModelScope.launch {
            val prefs = preferencesRepository.userPreferencesFlow.first()
            if (forceFullReaudit) {
                scannerRepository.forceClearCacheAndRescan(
                    safTreeUris = prefs.savedFolderUris,
                    deepSpectralScan = prefs.isDeepSpectralScan
                )
                _statusBannerMessage.value = "Started full PCM bit-plane & FFT re-audit."
            } else {
                scannerRepository.startOrContinueScan(
                    safTreeUris = prefs.savedFolderUris,
                    deepSpectralScan = prefs.isDeepSpectralScan,
                    includeMasteringLab = true,
                    forceFullReaudit = false
                )
            }
        }
    }

    fun resumeInterruptedScan() {
        scannerRepository.resumeInterruptedScan()
    }

    fun pauseScan() {
        scannerRepository.pauseScan()
    }

    fun discardResumableSession() {
        scannerRepository.discardResumableSession()
        _statusBannerMessage.value = "Cleared pending scan queue. All previously scanned tracks are kept."
    }

    fun toggleTrackDeletionSelection(fileUri: String, currentlySelected: Boolean) {
        _manualSelectionOverrides.update { current ->
            current + (fileUri to !currentlySelected)
        }
    }

    fun quarantineSelectedDuplicatesToTrash() {
        viewModelScope.launch {
            val pairs = collectSelectedRedundantTracks()
            if (pairs.isEmpty()) return@launch
            val count = scannerRepository.quarantineTracksToTrash(pairs)
            _statusBannerMessage.value = "Moved $count lower-tier duplicate(s) to .TrueBit_Trash."
        }
    }

    fun permanentlyDeleteSelectedDuplicates() {
        viewModelScope.launch {
            val pairs = collectSelectedRedundantTracks()
            if (pairs.isEmpty()) return@launch
            val count = scannerRepository.permanentlyDeleteTracks(pairs)
            _statusBannerMessage.value = "Permanently deleted $count lower-tier duplicate(s)."
        }
    }

    fun restoreTrashEntry(entry: TrashEntry) {
        viewModelScope.launch {
            scannerRepository.restoreFromTrash(entry)
            _statusBannerMessage.value = "Restored ${entry.fileName} to library."
        }
    }

    fun purgeTrashEntryPermanently(entry: TrashEntry) {
        viewModelScope.launch {
            scannerRepository.purgeTrashEntryPermanently(entry)
            _statusBannerMessage.value = "Permanently purged ${entry.fileName}."
        }
    }

    fun emptyAllTrash() {
        viewModelScope.launch {
            val activeTrash = uiState.value.trashEntries.filter { !it.isPermanentlyDeleted }
            if (activeTrash.isEmpty()) return@launch
            scannerRepository.emptyAllTrashPermanently(activeTrash)
            _statusBannerMessage.value = "Purged ${activeTrash.size} quarantined file(s) from .TrueBit_Trash."
        }
    }

    fun clearDeletedHistoryLog() {
        viewModelScope.launch {
            scannerRepository.clearAuditHistory()
            _statusBannerMessage.value = "Cleared permanent deletion audit history."
        }
    }

    fun dismissStatusBanner() {
        _statusBannerMessage.value = null
    }

    // Manual & Automatic Diagnostics Logging Controls
    fun setAutoCrashLoggingEnabled(enabled: Boolean) {
        logManager.isAutoCrashLoggingEnabled = enabled
        viewModelScope.launch {
            preferencesRepository.setAutoCrashLoggingEnabled(enabled)
        }
        logManager.logEvent("Diagnostics", "Automatic crash log capture set to $enabled")
    }

    fun collectManualLog() {
        if (_isCollectingLog.value) return
        viewModelScope.launch {
            _isCollectingLog.value = true
            try {
                val state = uiState.value
                val summary = "tracks=${state.metrics.totalTracks}, " +
                    "albums=${state.metrics.totalAlbumCount}, " +
                    "duplicates=${state.metrics.duplicateGroupCount}, " +
                    "scanStatus=${state.scanProgress.sessionStatus.name}, " +
                    "processed=${state.scanProgress.processedCount}/${state.scanProgress.totalCount}, " +
                    "deepScan=${state.isDeepSpectralScan}, " +
                    "safFolders=${state.savedFolderUris.size}"
                val entry = logManager.collectManualLog(summary)
                _statusBannerMessage.value = "Saved log to ${entry.publicDisplayPath}"
            } finally {
                _isCollectingLog.value = false
            }
        }
    }

    fun openLogPreview(entry: SavedLogEntry) {
        viewModelScope.launch {
            val content = logManager.readLogContent(entry)
            _previewedLog.value = entry to content
        }
    }

    fun dismissLogPreview() {
        _previewedLog.value = null
    }

    fun deleteLogEntry(entry: SavedLogEntry) {
        viewModelScope.launch {
            if (_previewedLog.value?.first?.fileName == entry.fileName) {
                _previewedLog.value = null
            }
            logManager.deleteLog(entry)
        }
    }

    fun clearAllLogs() {
        viewModelScope.launch {
            _previewedLog.value = null
            logManager.clearAllLogs()
            _statusBannerMessage.value = "Cleared all saved logs from truebit folder."
        }
    }

    fun buildShareLogIntent(entry: SavedLogEntry): Intent {
        return logManager.buildShareLogIntent(entry)
    }

    private fun collectSelectedRedundantTracks(): List<Pair<AudioTrack, String>> {
        return uiState.value.allDuplicateGroups.flatMap { group ->
            group.redundantItems
                .filter { it.selectedForDeletion }
                .map { it.track to it.downgradeReason }
        }
    }

    private data class DuplicateControlsState(
        val filter: DuplicateFilter,
        val sensitivity: DuplicateSensitivity,
        val searchQuery: String,
        val selectionOverrides: Map<String, Boolean>,
        val masterOverrides: Map<String, String>
    )

    private data class AlbumControlsState(
        val smartFilters: AlbumSmartFilterState,
        val isEnriching: Boolean,
        val enrichingLabel: String,
        val enrichedMap: Map<String, com.example.domain.model.EnrichedAlbumMetadata>
    )

    private data class DiagnosticsControlsState(
        val savedLogs: List<SavedLogEntry>,
        val isCollectingLog: Boolean,
        val previewedLog: Pair<SavedLogEntry, String>?
    )

    private data class NavFilterBundle(
        val tab: TrueBitTab,
        val inspectedUri: String?,
        val banner: String?,
        val dupControls: DuplicateControlsState,
        val albumControls: AlbumControlsState,
        val diagnostics: DiagnosticsControlsState
    )

    companion object {
        fun provideFactory(container: AppContainer): ViewModelProvider.Factory {
            return object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return TrueBitViewModel(
                        scannerRepository = container.audioScannerRepository,
                        preferencesRepository = container.themePreferencesRepository,
                        duplicateRanker = container.duplicateRankerUseCase,
                        albumCategorizer = container.albumCategorizerUseCase,
                        logManager = container.logManager
                    ) as T
                }
            }
        }
    }
}
