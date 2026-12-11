package com.example.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.example.data.local.AlbumMetadataDao
import com.example.data.local.AlbumMetadataEntity
import com.example.data.local.CachedTrackEntity
import com.example.data.local.PendingScanItemEntity
import com.example.data.local.ScanSessionDao
import com.example.data.local.ScanSessionEntity
import com.example.data.local.TrackCacheDao
import com.example.data.local.TrashAuditDao
import com.example.data.local.TrashAuditEntity
import com.example.data.remote.PublicMusicMetadataService
import com.example.domain.model.AudioCodec
import com.example.domain.model.AudioTrack
import com.example.domain.model.EnrichedAlbumMetadata
import com.example.domain.model.ScanProgressState
import com.example.domain.model.ScanSessionStatus
import com.example.domain.model.TrashEntry
import com.example.diagnostics.TrueBitLogManager
import com.example.dsp.LosslessContainerDecoder
import com.example.dsp.LosslessSignalGenerator
import com.example.dsp.StorageDisconnectedException
import com.example.service.ScanForegroundService
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AudioScannerRepository(
    private val context: Context,
    private val trackCacheDao: TrackCacheDao,
    private val trashAuditDao: TrashAuditDao,
    private val albumMetadataDao: AlbumMetadataDao,
    private val scanSessionDao: ScanSessionDao,
    private val decoder: LosslessContainerDecoder,
    private val signalGenerator: LosslessSignalGenerator,
    private val metadataService: PublicMusicMetadataService,
    private val logManager: TrueBitLogManager
) {
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _scanProgress = MutableStateFlow(ScanProgressState())
    val scanProgress: StateFlow<ScanProgressState> = _scanProgress.asStateFlow()

    @Volatile
    private var activeScanJob: Job? = null

    @Volatile
    private var pauseRequested: Boolean = false

    @Volatile
    private var usbDisconnectDetected: Boolean = false

    @Volatile
    private var usbDisconnectMessage: String? = null

    private val supportedExtensions = AudioCodec.entries.flatMap { it.extensions }.toSet()

    val allTracksFlow: Flow<List<AudioTrack>> = trackCacheDao.observeAllTracks().map { list ->
        list.map { it.toDomain() }
    }.flowOn(Dispatchers.Default)

    val allAlbumMetadataFlow: Flow<Map<String, EnrichedAlbumMetadata>> =
        albumMetadataDao.observeAllAlbumMetadata().map { list ->
            list.associate { it.albumKey to it.toDomain() }
        }.flowOn(Dispatchers.Default)

    val allTrashEntriesFlow: Flow<List<TrashEntry>> = trashAuditDao.observeAllTrashEntries().map { list ->
        list.map { entity ->
            TrashEntry(
                trashId = entity.trashId,
                originalUri = entity.originalUri,
                trashFilePath = entity.trashFilePath,
                fileName = entity.fileName,
                title = entity.title,
                artist = entity.artist,
                codecLabel = entity.codecLabel,
                fileSize = entity.fileSize,
                downgradeReason = entity.downgradeReason,
                comparisonSummary = entity.comparisonSummary,
                quarantinedAtMs = entity.quarantinedAtMs,
                isPermanentlyDeleted = entity.isPermanentlyDeleted
            )
        }
    }.flowOn(Dispatchers.Default)

    /**
     * Checks Room on app startup for any interrupted or paused scan session (e.g. app killed,
     * closed, or USB disconnected mid-scan). Automatically continues scanning if the interruption
     * was unexpected and the target folders/USB volumes are currently mounted and readable.
     * Returns a user-facing banner message if a session was restored or auto-resumed.
     */
    suspend fun restoreSessionOnStartup(autoResumeIfAccessible: Boolean = true): String? =
        withContext(Dispatchers.IO) {
            if (activeScanJob?.isActive == true) return@withContext null

            val session = scanSessionDao.getSession() ?: return@withContext null
            val previousStatus = runCatching {
                ScanSessionStatus.valueOf(session.statusName)
            }.getOrDefault(ScanSessionStatus.IDLE)

            if (previousStatus == ScanSessionStatus.COMPLETED || previousStatus == ScanSessionStatus.IDLE) {
                return@withContext null
            }

            val incompleteItems = scanSessionDao.getIncompletePendingItems()
            val dbTotal = scanSessionDao.getTotalPendingItemCount()
            val dbCompleted = scanSessionDao.getCompletedPendingItemCount()
            val effectiveTotal = maxOf(session.totalCount, dbTotal)
            val effectiveCompleted = maxOf(session.processedCount, dbCompleted).coerceAtMost(effectiveTotal)
            val remainingCount = if (dbTotal > 0) incompleteItems.size else (effectiveTotal - effectiveCompleted).coerceAtLeast(0)

            // If nothing remains and it wasn't cut short during discovery, finalize cleanly
            if (remainingCount == 0 && previousStatus != ScanSessionStatus.DISCOVERING) {
                scanSessionDao.clearPendingItems()
                scanSessionDao.upsertSession(
                    session.copy(
                        statusName = ScanSessionStatus.COMPLETED.name,
                        processedCount = effectiveTotal,
                        interruptionReason = null,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
                return@withContext null
            }

            val safUris = deserializeList(session.safTreeUrisSerialized).toSet()
            val folderLabels = deserializeList(session.folderLabelsSerialized)
            val storageAccessible = areSafTreesAccessible(safUris)

            val wasUnexpectedStop = previousStatus == ScanSessionStatus.SCANNING ||
                previousStatus == ScanSessionStatus.DISCOVERING ||
                previousStatus == ScanSessionStatus.INTERRUPTED_APP_STOPPED ||
                previousStatus == ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED

            val resolvedStatus = when {
                !storageAccessible -> ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED
                previousStatus == ScanSessionStatus.PAUSED -> ScanSessionStatus.PAUSED
                else -> ScanSessionStatus.INTERRUPTED_APP_STOPPED
            }

            val reason = when (resolvedStatus) {
                ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED ->
                    "USB or external folder is disconnected ($effectiveCompleted/$effectiveTotal saved). Reconnect drive to continue automatically."
                ScanSessionStatus.PAUSED ->
                    "Scan paused at $effectiveCompleted/$effectiveTotal tracks. Tap Continue to pick up where you left off."
                else ->
                    "App stopped during previous scan ($effectiveCompleted/$effectiveTotal saved). Ready to continue."
            }

            scanSessionDao.upsertSession(
                session.copy(
                    statusName = resolvedStatus.name,
                    processedCount = effectiveCompleted,
                    totalCount = effectiveTotal,
                    interruptionReason = reason,
                    updatedAtMs = System.currentTimeMillis()
                )
            )

            _scanProgress.update {
                it.copy(
                    isScanning = false,
                    isDeepSpectralScan = session.deepSpectralScan,
                    sessionStatus = resolvedStatus,
                    hasResumableSession = true,
                    interruptionReason = reason,
                    pendingRemainingCount = remainingCount,
                    currentFileName = session.lastProcessedFileName,
                    currentStage = resolvedStatus.label,
                    processedCount = effectiveCompleted,
                    totalCount = effectiveTotal,
                    cacheHitCount = session.cacheHitCount,
                    selectedFolders = folderLabels
                )
            }

            // Auto-continue right away if the app/USB stopped unexpectedly and the drive is accessible now
            if (autoResumeIfAccessible && wasUnexpectedStop && storageAccessible) {
                logManager.logEvent(
                    "Checkpoint",
                    "Auto-resuming interrupted scan ($effectiveCompleted/$effectiveTotal completed, $remainingCount remaining)"
                )
                resumeInterruptedScan()
                return@withContext "Continuing previous scan from track ${effectiveCompleted + 1} of ${effectiveTotal.coerceAtLeast(1)}."
            }

            logManager.logEvent("Checkpoint", "Restored session state=$resolvedStatus: $reason")
            reason
        }

    /**
     * Starts an incremental/resumable scan (or resumes an active saved checkpoint if available).
     * Runs inside an application-scoped coroutine backed by ScanForegroundService so closing the
     * screen or switching apps will not interrupt scanning.
     */
    fun startOrContinueScan(
        safTreeUris: Set<String>,
        deepSpectralScan: Boolean,
        includeMasteringLab: Boolean = true,
        forceFullReaudit: Boolean = false
    ) {
        if (activeScanJob?.isActive == true) return

        activeScanJob = repoScope.launch {
            pauseRequested = false
            usbDisconnectDetected = false
            usbDisconnectMessage = null

            // If not forcing a full cache wipe, check if there is already a saved checkpoint to continue
            if (!forceFullReaudit) {
                val existingSession = scanSessionDao.getSession()
                val existingStatus = existingSession?.let {
                    runCatching { ScanSessionStatus.valueOf(it.statusName) }.getOrNull()
                }
                val isResumable = existingStatus == ScanSessionStatus.PAUSED ||
                    existingStatus == ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED ||
                    existingStatus == ScanSessionStatus.INTERRUPTED_APP_STOPPED ||
                    existingStatus == ScanSessionStatus.DISCOVERING ||
                    existingStatus == ScanSessionStatus.SCANNING

                if (existingSession != null && isResumable) {
                    val savedUris = deserializeList(existingSession.safTreeUrisSerialized).toSet()
                    if (savedUris == safTreeUris && existingSession.deepSpectralScan == deepSpectralScan) {
                        executeResumeInternal(existingSession)
                        return@launch
                    }
                }
            }

            if (forceFullReaudit) {
                trackCacheDao.clearAllTracks()
                scanSessionDao.clearPendingItems()
                scanSessionDao.clearSession()
            }

            executeFreshDiscoveryAndScan(
                safTreeUris = safTreeUris,
                deepSpectralScan = deepSpectralScan,
                includeMasteringLab = includeMasteringLab
            )
        }
    }

    /**
     * Backward-compatible suspend entry point used when callers expect scan initiation.
     */
    suspend fun scanDirectories(
        safTreeUris: Set<String>,
        deepSpectralScan: Boolean,
        includeMasteringLab: Boolean = true
    ) {
        startOrContinueScan(
            safTreeUris = safTreeUris,
            deepSpectralScan = deepSpectralScan,
            includeMasteringLab = includeMasteringLab,
            forceFullReaudit = false
        )
    }

    /**
     * Explicitly resumes an interrupted, USB-disconnected, or paused scan from its saved Room checkpoint.
     * Returns true if resuming started, false if storage is still unavailable or no session exists.
     */
    fun resumeInterruptedScan() {
        if (activeScanJob?.isActive == true) return

        activeScanJob = repoScope.launch {
            pauseRequested = false
            usbDisconnectDetected = false
            usbDisconnectMessage = null

            val session = scanSessionDao.getSession() ?: return@launch
            executeResumeInternal(session)
        }
    }

    /**
     * Politely pauses an active scan after the current file finishes, keeping the Room checkpoint intact.
     */
    fun pauseScan() {
        if (activeScanJob?.isActive != true) return
        pauseRequested = true
        logManager.logEvent("Scan", "User requested scan pause")
        _scanProgress.update {
            it.copy(currentStage = "Saving checkpoint & pausing...")
        }
    }

    /**
     * Discards a saved incomplete scan queue without deleting any already-analyzed tracks from Room.
     */
    fun discardResumableSession() {
        pauseRequested = true
        activeScanJob?.cancel()
        activeScanJob = null
        repoScope.launch {
            scanSessionDao.clearPendingItems()
            scanSessionDao.clearSession()
            _scanProgress.update {
                it.copy(
                    isScanning = false,
                    sessionStatus = ScanSessionStatus.IDLE,
                    hasResumableSession = false,
                    interruptionReason = null,
                    pendingRemainingCount = 0,
                    currentFileName = "",
                    currentStage = "Idle"
                )
            }
        }
    }

    /**
     * Called by StorageConnectionMonitor when a USB OTG device detaches or external storage unmounts.
     */
    fun onExternalStorageDisconnected(reason: String) {
        usbDisconnectDetected = true
        usbDisconnectMessage = reason
        if (activeScanJob?.isActive == true) {
            _scanProgress.update {
                it.copy(currentStage = "USB disconnected — saving progress...")
            }
        }
    }

    /**
     * Called by StorageConnectionMonitor when a USB OTG device attaches or external storage mounts.
     * Waits briefly for the OS storage provider to settle, checks SAF tree readability, and auto-resumes!
     */
    fun onExternalStorageReconnected() {
        repoScope.launch {
            delay(1500L)
            if (activeScanJob?.isActive == true) return@launch

            val session = scanSessionDao.getSession() ?: return@launch
            val status = runCatching { ScanSessionStatus.valueOf(session.statusName) }.getOrNull()
            if (status == ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED ||
                status == ScanSessionStatus.INTERRUPTED_APP_STOPPED
            ) {
                val safUris = deserializeList(session.safTreeUrisSerialized).toSet()
                if (areSafTreesAccessible(safUris)) {
                    resumeInterruptedScan()
                }
            }
        }
    }

    private suspend fun executeResumeInternal(session: ScanSessionEntity) {
        val safUris = deserializeList(session.safTreeUrisSerialized).toSet()
        val folderLabels = deserializeList(session.folderLabelsSerialized)

        if (!areSafTreesAccessible(safUris)) {
            val total = maxOf(session.totalCount, scanSessionDao.getTotalPendingItemCount())
            val done = maxOf(session.processedCount, scanSessionDao.getCompletedPendingItemCount())
            val remaining = (total - done).coerceAtLeast(0)
            val msg = "USB or external folder is still disconnected ($done/$total saved). Reconnect drive to continue."

            scanSessionDao.upsertSession(
                session.copy(
                    statusName = ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED.name,
                    interruptionReason = msg,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            _scanProgress.update {
                it.copy(
                    isScanning = false,
                    sessionStatus = ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED,
                    hasResumableSession = true,
                    interruptionReason = msg,
                    pendingRemainingCount = remaining,
                    processedCount = done,
                    totalCount = total,
                    selectedFolders = folderLabels,
                    currentStage = ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED.label
                )
            }
            return
        }

        val incompleteItems = scanSessionDao.getIncompletePendingItems()
        val sessionStatus = runCatching { ScanSessionStatus.valueOf(session.statusName) }
            .getOrDefault(ScanSessionStatus.INTERRUPTED_APP_STOPPED)

        if (incompleteItems.isEmpty() && sessionStatus == ScanSessionStatus.DISCOVERING) {
            // App was killed while enumerating folders; re-discover while keeping all cached tracks!
            executeFreshDiscoveryAndScan(
                safTreeUris = safUris,
                deepSpectralScan = session.deepSpectralScan,
                includeMasteringLab = session.includeMasteringLab
            )
            return
        }

        if (incompleteItems.isEmpty()) {
            // Everything in queue was already completed
            scanSessionDao.clearPendingItems()
            scanSessionDao.upsertSession(
                session.copy(
                    statusName = ScanSessionStatus.COMPLETED.name,
                    interruptionReason = null,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
            _scanProgress.update {
                it.copy(
                    isScanning = false,
                    sessionStatus = ScanSessionStatus.COMPLETED,
                    hasResumableSession = false,
                    interruptionReason = null,
                    pendingRemainingCount = 0,
                    currentStage = "Audit Complete",
                    lastScanTimestampMs = System.currentTimeMillis()
                )
            }
            return
        }

        ScanForegroundService.start(context)

        val totalCount = maxOf(session.totalCount, scanSessionDao.getTotalPendingItemCount())
        val alreadyCompleted = scanSessionDao.getCompletedPendingItemCount()

        val activeSession = session.copy(
            statusName = ScanSessionStatus.SCANNING.name,
            totalCount = totalCount,
            processedCount = alreadyCompleted,
            interruptionReason = null,
            updatedAtMs = System.currentTimeMillis()
        )
        scanSessionDao.upsertSession(activeSession)

        _scanProgress.update {
            it.copy(
                isScanning = true,
                isDeepSpectralScan = session.deepSpectralScan,
                sessionStatus = ScanSessionStatus.SCANNING,
                hasResumableSession = false,
                interruptionReason = null,
                pendingRemainingCount = incompleteItems.size,
                processedCount = alreadyCompleted,
                totalCount = totalCount,
                cacheHitCount = session.cacheHitCount,
                selectedFolders = folderLabels,
                currentStage = "Resuming from track ${alreadyCompleted + 1} of $totalCount..."
            )
        }

        processPendingItems(
            session = activeSession,
            incompleteItems = incompleteItems,
            initialCompletedCount = alreadyCompleted,
            totalCount = totalCount,
            initialCacheHits = session.cacheHitCount
        )
    }

    private suspend fun executeFreshDiscoveryAndScan(
        safTreeUris: Set<String>,
        deepSpectralScan: Boolean,
        includeMasteringLab: Boolean
    ) {
        ScanForegroundService.start(context)

        val initialSession = ScanSessionEntity(
            sessionId = ScanSessionEntity.ACTIVE_SESSION_ID,
            statusName = ScanSessionStatus.DISCOVERING.name,
            safTreeUrisSerialized = serializeList(safTreeUris.toList()),
            folderLabelsSerialized = "",
            deepSpectralScan = deepSpectralScan,
            includeMasteringLab = includeMasteringLab,
            totalCount = 0,
            processedCount = 0,
            cacheHitCount = 0,
            lastProcessedFileName = "",
            interruptionReason = null,
            updatedAtMs = System.currentTimeMillis()
        )
        scanSessionDao.upsertSession(initialSession)

        _scanProgress.update {
            it.copy(
                isScanning = true,
                isDeepSpectralScan = deepSpectralScan,
                sessionStatus = ScanSessionStatus.DISCOVERING,
                hasResumableSession = false,
                interruptionReason = null,
                pendingRemainingCount = 0,
                currentFileName = "",
                currentStage = "Enumerating Lossless Containers...",
                processedCount = 0,
                totalCount = 0,
                cacheHitCount = 0,
                throughputMbPerSec = 0f
            )
        }

        val discoveredFiles = mutableListOf<DiscoveredAudioSource>()
        val folderLabels = mutableListOf<String>()

        try {
            // 1. Discover files in TrueBit Mastering Lab
            if (includeMasteringLab) {
                val labDir = signalGenerator.ensureMasteringLabFiles()
                folderLabels.add("Mastering Lab (${labDir.name})")
                collectLocalAudioFiles(labDir, "TrueBit Mastering Lab", discoveredFiles)
            }

            // 2. Recursively traverse user-selected Storage Access Framework (SAF) directory trees
            for (treeUriStr in safTreeUris) {
                checkInterruptFlagsDuringDiscovery()
                val treeUri = runCatching { Uri.parse(treeUriStr) }.getOrNull() ?: continue
                val rootDoc = try {
                    DocumentFile.fromTreeUri(context, treeUri)
                } catch (e: Exception) {
                    throw StorageDisconnectedException("USB or external folder became unreachable", e)
                }

                if (rootDoc == null || !rootDoc.exists() || !rootDoc.canRead()) {
                    throw StorageDisconnectedException("Selected USB drive or external folder is disconnected.")
                }

                val folderLabel = rootDoc.name ?: "SAF Volume"
                folderLabels.add(folderLabel)
                collectSafAudioFiles(rootDoc, folderLabel, discoveredFiles)
            }
        } catch (e: StorageDisconnectedException) {
            persistInterruptedState(
                session = initialSession.copy(folderLabelsSerialized = serializeList(folderLabels.distinct())),
                status = ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED,
                processedCount = 0,
                totalCount = discoveredFiles.size,
                cacheHits = 0,
                lastFileName = discoveredFiles.lastOrNull()?.fileName ?: "",
                reason = e.message ?: "USB or external storage disconnected during folder scan. Reconnect to continue."
            )
            return
        } catch (e: PauseRequestedException) {
            persistInterruptedState(
                session = initialSession.copy(folderLabelsSerialized = serializeList(folderLabels.distinct())),
                status = ScanSessionStatus.PAUSED,
                processedCount = 0,
                totalCount = discoveredFiles.size,
                cacheHits = 0,
                lastFileName = "",
                reason = "Scan paused before completion. Tap Continue to resume."
            )
            return
        } catch (e: CancellationException) {
            persistInterruptedState(
                session = initialSession.copy(folderLabelsSerialized = serializeList(folderLabels.distinct())),
                status = ScanSessionStatus.INTERRUPTED_APP_STOPPED,
                processedCount = 0,
                totalCount = discoveredFiles.size,
                cacheHits = 0,
                lastFileName = "",
                reason = "Scan interrupted during folder discovery. Tap Continue to resume."
            )
            throw e
        }

        // Persist the full discovered queue into Room so every file can be resumed even after app death
        val pendingEntities = discoveredFiles.mapIndexed { idx, src ->
            PendingScanItemEntity(
                fileUri = src.uri.toString(),
                fileName = src.fileName,
                folderName = src.folderName,
                lastModified = src.lastModified,
                fileSize = src.fileSize,
                isCompleted = false,
                orderIndex = idx
            )
        }
        scanSessionDao.clearPendingItems()
        if (pendingEntities.isNotEmpty()) {
            pendingEntities.chunked(250).forEach { batch ->
                scanSessionDao.insertPendingItems(batch)
            }
        }

        val totalFiles = pendingEntities.size
        val distinctFolders = folderLabels.distinct()
        val scanningSession = initialSession.copy(
            statusName = ScanSessionStatus.SCANNING.name,
            folderLabelsSerialized = serializeList(distinctFolders),
            totalCount = totalFiles,
            processedCount = 0,
            cacheHitCount = 0,
            updatedAtMs = System.currentTimeMillis()
        )
        scanSessionDao.upsertSession(scanningSession)

        _scanProgress.update {
            it.copy(
                sessionStatus = ScanSessionStatus.SCANNING,
                totalCount = totalFiles,
                pendingRemainingCount = totalFiles,
                selectedFolders = distinctFolders,
                currentStage = if (deepSpectralScan) "Running FFT & Bit-Plane Audit..." else "Checking Incremental Cache & Headers..."
            )
        }

        processPendingItems(
            session = scanningSession,
            incompleteItems = pendingEntities,
            initialCompletedCount = 0,
            totalCount = totalFiles,
            initialCacheHits = 0
        )
    }

    private suspend fun processPendingItems(
        session: ScanSessionEntity,
        incompleteItems: List<PendingScanItemEntity>,
        initialCompletedCount: Int,
        totalCount: Int,
        initialCacheHits: Int
    ) {
        val startTimeNs = System.nanoTime()
        var totalBytesProcessed = 0L
        var processedCount = initialCompletedCount
        var cacheHits = initialCacheHits
        var lastFileName = session.lastProcessedFileName

        try {
            for (item in incompleteItems) {
                if (!kotlinx.coroutines.currentCoroutineContext().isActive) {
                    throw CancellationException("Scan coroutine cancelled")
                }
                if (usbDisconnectDetected) {
                    throw StorageDisconnectedException(
                        usbDisconnectMessage ?: "USB device disconnected during scan."
                    )
                }
                if (pauseRequested) {
                    throw PauseRequestedException()
                }

                lastFileName = item.fileName
                _scanProgress.update {
                    it.copy(
                        currentFileName = item.fileName,
                        processedCount = processedCount,
                        pendingRemainingCount = (totalCount - processedCount).coerceAtLeast(0)
                    )
                }

                val itemUri = Uri.parse(item.fileUri)

                // Incremental Room Cache Lookup keyed by (fileUri, lastModified, fileSize)
                val cached = trackCacheDao.findCachedTrack(
                    uri = item.fileUri,
                    lastModified = item.lastModified,
                    fileSize = item.fileSize
                )

                if (cached != null) {
                    cacheHits++
                    totalBytesProcessed += item.fileSize
                } else {
                    val analyzedTrack = decoder.analyzeAudioUri(
                        uri = itemUri,
                        fileName = item.fileName,
                        folderName = item.folderName,
                        lastModified = item.lastModified,
                        fileSize = item.fileSize,
                        deepSpectralScan = session.deepSpectralScan
                    )
                    trackCacheDao.upsertTrack(CachedTrackEntity.fromDomain(analyzedTrack))
                    totalBytesProcessed += item.fileSize
                }

                // Mark file completed immediately in Room so we NEVER re-scan it on crash or USB drop
                scanSessionDao.markItemCompleted(item.fileUri)
                processedCount++

                val remaining = (totalCount - processedCount).coerceAtLeast(0)
                val elapsedSec = ((System.nanoTime() - startTimeNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                val mbPerSec = ((totalBytesProcessed / (1024.0 * 1024.0)) / elapsedSec).toFloat()

                // Checkpoint session progress in Room after every file
                scanSessionDao.upsertSession(
                    session.copy(
                        statusName = ScanSessionStatus.SCANNING.name,
                        processedCount = processedCount,
                        totalCount = totalCount,
                        cacheHitCount = cacheHits,
                        lastProcessedFileName = item.fileName,
                        interruptionReason = null,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )

                _scanProgress.update {
                    it.copy(
                        processedCount = processedCount,
                        pendingRemainingCount = remaining,
                        cacheHitCount = cacheHits,
                        throughputMbPerSec = mbPerSec
                    )
                }
            }

            // Scan completed cleanly!
            logManager.logEvent("Scan", "Completed audit: $totalCount tracks ($cacheHits cache hits)")
            scanSessionDao.clearPendingItems()
            scanSessionDao.upsertSession(
                session.copy(
                    statusName = ScanSessionStatus.COMPLETED.name,
                    processedCount = totalCount,
                    totalCount = totalCount,
                    cacheHitCount = cacheHits,
                    lastProcessedFileName = "",
                    interruptionReason = null,
                    updatedAtMs = System.currentTimeMillis()
                )
            )

            _scanProgress.update {
                it.copy(
                    isScanning = false,
                    sessionStatus = ScanSessionStatus.COMPLETED,
                    hasResumableSession = false,
                    interruptionReason = null,
                    pendingRemainingCount = 0,
                    currentFileName = "",
                    currentStage = "Audit Complete",
                    processedCount = totalCount,
                    totalCount = totalCount,
                    cacheHitCount = cacheHits,
                    lastScanTimestampMs = System.currentTimeMillis()
                )
            }
        } catch (e: StorageDisconnectedException) {
            val remaining = (totalCount - processedCount).coerceAtLeast(0)
            persistInterruptedState(
                session = session,
                status = ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED,
                processedCount = processedCount,
                totalCount = totalCount,
                cacheHits = cacheHits,
                lastFileName = lastFileName,
                reason = "USB or storage connection lost ($processedCount/$totalCount saved · $remaining left). Reconnect drive to continue automatically."
            )
        } catch (e: PauseRequestedException) {
            val remaining = (totalCount - processedCount).coerceAtLeast(0)
            persistInterruptedState(
                session = session,
                status = ScanSessionStatus.PAUSED,
                processedCount = processedCount,
                totalCount = totalCount,
                cacheHits = cacheHits,
                lastFileName = lastFileName,
                reason = "Scan paused ($processedCount/$totalCount saved · $remaining left). Tap Continue anytime."
            )
        } catch (e: CancellationException) {
            val status = when {
                usbDisconnectDetected -> ScanSessionStatus.INTERRUPTED_USB_DISCONNECTED
                pauseRequested -> ScanSessionStatus.PAUSED
                else -> ScanSessionStatus.INTERRUPTED_APP_STOPPED
            }
            val remaining = (totalCount - processedCount).coerceAtLeast(0)
            persistInterruptedState(
                session = session,
                status = status,
                processedCount = processedCount,
                totalCount = totalCount,
                cacheHits = cacheHits,
                lastFileName = lastFileName,
                reason = "Progress saved ($processedCount/$totalCount · $remaining left). Ready to continue."
            )
            throw e
        } catch (e: Exception) {
            val remaining = (totalCount - processedCount).coerceAtLeast(0)
            persistInterruptedState(
                session = session,
                status = ScanSessionStatus.INTERRUPTED_APP_STOPPED,
                processedCount = processedCount,
                totalCount = totalCount,
                cacheHits = cacheHits,
                lastFileName = lastFileName,
                reason = "Scan paused due to I/O error ($processedCount/$totalCount saved · $remaining left). Tap Continue to retry."
            )
        }
    }

    private suspend fun persistInterruptedState(
        session: ScanSessionEntity,
        status: ScanSessionStatus,
        processedCount: Int,
        totalCount: Int,
        cacheHits: Int,
        lastFileName: String,
        reason: String
    ) {
        logManager.logEvent(
            "Checkpoint",
            "Saved interrupted state=$status ($processedCount/$totalCount, last=$lastFileName): $reason"
        )
        val remaining = (totalCount - processedCount).coerceAtLeast(0)
        runCatching {
            scanSessionDao.upsertSession(
                session.copy(
                    statusName = status.name,
                    processedCount = processedCount,
                    totalCount = totalCount,
                    cacheHitCount = cacheHits,
                    lastProcessedFileName = lastFileName,
                    interruptionReason = reason,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
        _scanProgress.update {
            it.copy(
                isScanning = false,
                sessionStatus = status,
                hasResumableSession = true,
                interruptionReason = reason,
                pendingRemainingCount = remaining,
                currentFileName = lastFileName,
                currentStage = status.label,
                processedCount = processedCount,
                totalCount = totalCount,
                cacheHitCount = cacheHits
            )
        }
    }

    private fun checkInterruptFlagsDuringDiscovery() {
        if (usbDisconnectDetected) {
            throw StorageDisconnectedException(usbDisconnectMessage ?: "USB device disconnected during scan.")
        }
        if (pauseRequested) {
            throw PauseRequestedException()
        }
    }

    private fun areSafTreesAccessible(safTreeUris: Set<String>): Boolean {
        if (safTreeUris.isEmpty()) return true
        for (uriStr in safTreeUris) {
            val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
            val accessible = runCatching {
                val doc = DocumentFile.fromTreeUri(context, uri)
                doc != null && doc.exists() && doc.canRead()
            }.getOrDefault(false)
            if (!accessible) return false
        }
        return true
    }

    /**
     * Single-file on-demand Lossless Inspector via SAF OpenDocument picker.
     */
    suspend fun inspectSingleDocumentUri(uri: Uri): AudioTrack = withContext(Dispatchers.IO) {
        val docFile = DocumentFile.fromSingleUri(context, uri)
        val fileName = docFile?.name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Inspected_Track.flac"
        val fileSize = docFile?.length()?.takeIf { it > 0 } ?: queryStreamSize(uri)
        val lastModified = docFile?.lastModified()?.takeIf { it > 0 } ?: System.currentTimeMillis()

        val analyzed = decoder.analyzeAudioUri(
            uri = uri,
            fileName = fileName,
            folderName = "Direct File Inspector",
            lastModified = lastModified,
            fileSize = fileSize,
            deepSpectralScan = true
        )
        trackCacheDao.upsertTrack(CachedTrackEntity.fromDomain(analyzed))
        analyzed
    }

    /**
     * Quarantines selected duplicate tracks into `.TrueBit_Trash` inside app-managed quarantine
     * storage so they can be safely restored or permanently purged later.
     */
    suspend fun quarantineTracksToTrash(
        itemsToQuarantine: List<Pair<AudioTrack, String>>
    ): Int = withContext(Dispatchers.IO) {
        val trashDir = File(context.filesDir, ".TrueBit_Trash")
        if (!trashDir.exists()) trashDir.mkdirs()

        var count = 0
        for ((track, downgradeReason) in itemsToQuarantine) {
            val trashId = UUID.randomUUID().toString()
            val safeFileName = "${trashId.take(8)}_${track.fileName}"
            val trashFile = File(trashDir, safeFileName)

            val uri = Uri.parse(track.fileUri)
            runCatching {
                if (uri.scheme == "file") {
                    val srcFile = File(uri.path ?: "")
                    if (srcFile.exists()) {
                        srcFile.copyTo(trashFile, overwrite = true)
                    }
                } else {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(trashFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                }
            }

            trackCacheDao.setQuarantinedState(track.fileUri, true)
            trashAuditDao.insertTrashEntry(
                TrashAuditEntity(
                    trashId = trashId,
                    originalUri = track.fileUri,
                    trashFilePath = trashFile.absolutePath,
                    fileName = track.fileName,
                    title = track.title,
                    artist = track.artist,
                    codecLabel = track.codec.label,
                    fileSize = track.fileSize,
                    downgradeReason = downgradeReason,
                    comparisonSummary = track.comparisonPillText,
                    quarantinedAtMs = System.currentTimeMillis(),
                    isPermanentlyDeleted = false
                )
            )
            count++
        }
        count
    }

    /**
     * Permanently deletes selected duplicate tracks via SAF DocumentsContract.deleteDocument
     * or direct File deletion, and logs the action in the Trash Audit Log.
     */
    suspend fun permanentlyDeleteTracks(
        itemsToDelete: List<Pair<AudioTrack, String>>
    ): Int = withContext(Dispatchers.IO) {
        var deletedCount = 0
        for ((track, downgradeReason) in itemsToDelete) {
            val uri = Uri.parse(track.fileUri)
            if (uri.scheme == "file") {
                val f = File(uri.path ?: "")
                if (f.exists()) f.delete()
            } else {
                runCatching {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                }
            }

            trackCacheDao.deleteTrackByUri(track.fileUri)
            trashAuditDao.insertTrashEntry(
                TrashAuditEntity(
                    trashId = UUID.randomUUID().toString(),
                    originalUri = track.fileUri,
                    trashFilePath = "",
                    fileName = track.fileName,
                    title = track.title,
                    artist = track.artist,
                    codecLabel = track.codec.label,
                    fileSize = track.fileSize,
                    downgradeReason = downgradeReason,
                    comparisonSummary = track.comparisonPillText,
                    quarantinedAtMs = System.currentTimeMillis(),
                    isPermanentlyDeleted = true
                )
            )
            deletedCount++
        }
        deletedCount
    }

    /**
     * Restores a quarantined track from `.TrueBit_Trash` back into the active library.
     */
    suspend fun restoreFromTrash(entry: TrashEntry) = withContext(Dispatchers.IO) {
        if (entry.isPermanentlyDeleted) return@withContext
        val uri = Uri.parse(entry.originalUri)
        val trashFile = File(entry.trashFilePath)

        if (uri.scheme == "file" && trashFile.exists()) {
            val targetFile = File(uri.path ?: "")
            if (!targetFile.exists()) {
                trashFile.copyTo(targetFile, overwrite = true)
            }
            trashFile.delete()
        } else if (trashFile.exists()) {
            trashFile.delete()
        }

        trackCacheDao.setQuarantinedState(entry.originalUri, false)
        trashAuditDao.removeTrashEntry(entry.trashId)
    }

    /**
     * Permanently purges a quarantined track from `.TrueBit_Trash` and SAF storage.
     */
    suspend fun purgeTrashEntryPermanently(entry: TrashEntry) = withContext(Dispatchers.IO) {
        if (entry.trashFilePath.isNotBlank()) {
            val trashFile = File(entry.trashFilePath)
            if (trashFile.exists()) trashFile.delete()
        }

        val uri = Uri.parse(entry.originalUri)
        if (uri.scheme == "file") {
            val f = File(uri.path ?: "")
            if (f.exists()) f.delete()
        } else {
            runCatching {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            }
        }

        trackCacheDao.deleteTrackByUri(entry.originalUri)
        trashAuditDao.markPermanentlyDeleted(entry.trashId)
    }

    suspend fun emptyAllTrashPermanently(entries: List<TrashEntry>) = withContext(Dispatchers.IO) {
        for (entry in entries) {
            if (!entry.isPermanentlyDeleted) {
                purgeTrashEntryPermanently(entry)
            }
        }
    }

    suspend fun clearAuditHistory() = withContext(Dispatchers.IO) {
        trashAuditDao.clearDeletedHistory()
    }

    suspend fun forceClearCacheAndRescan(
        safTreeUris: Set<String>,
        deepSpectralScan: Boolean
    ) {
        startOrContinueScan(
            safTreeUris = safTreeUris,
            deepSpectralScan = deepSpectralScan,
            includeMasteringLab = true,
            forceFullReaudit = true
        )
    }

    /**
     * Queries zero-API-key MusicBrainz, iTunes Search, and Deezer public endpoints for standardized
     * Release Type, Genre, Original Release Year, Track Count, BPM, and Cover Art, caching in Room.
     */
    suspend fun enrichAlbumMetadata(
        albumKey: String,
        albumTitle: String,
        albumArtist: String,
        localTrackCount: Int
    ): EnrichedAlbumMetadata? = withContext(Dispatchers.IO) {
        val enriched = metadataService.enrichAlbum(
            albumKey = albumKey,
            albumTitle = albumTitle,
            albumArtist = albumArtist,
            localTrackCount = localTrackCount
        )
        if (enriched != null) {
            albumMetadataDao.upsertAlbumMetadata(AlbumMetadataEntity.fromDomain(enriched))
        }
        enriched
    }

    /**
     * Creates a single or nested Category/Album folder (e.g. "Studio Albums/Album Name (2024)")
     * and moves all songs into that folder on local storage or SAF storage, updating Room immediately.
     */
    suspend fun organizeTracksIntoFolder(
        tracks: List<AudioTrack>,
        targetFolderName: String,
        safTreeUris: Set<String>
    ): Int = withContext(Dispatchers.IO) {
        val pathSegments = targetFolderName
            .split('/')
            .map { seg -> seg.replace(Regex("[\\\\:*?\"<>|]"), "_").trim() }
            .filter { it.isNotBlank() }
            .ifEmpty { listOf("Unsorted Album") }

        val normalizedRelativePath = pathSegments.joinToString("/")
        val leafFolder = pathSegments.last()

        var movedCount = 0
        for (track in tracks) {
            val currentNormalized = track.folderName.replace('\\', '/').trimEnd('/')
            if (currentNormalized.endsWith(normalizedRelativePath, ignoreCase = true) ||
                currentNormalized.substringAfterLast('/').equals(leafFolder, ignoreCase = true)
            ) {
                continue
            }

            val srcUri = Uri.parse(track.fileUri)
            if (srcUri.scheme == "file") {
                val srcFile = File(srcUri.path ?: "")
                if (!srcFile.exists()) continue

                val baseDir = File(context.filesDir, "TrueBit_Mastering_Lab")
                var destDir = baseDir
                for (seg in pathSegments) {
                    destDir = File(destDir, seg)
                }
                if (!destDir.exists()) destDir.mkdirs()

                val destFile = File(destDir, srcFile.name)
                if (srcFile.absolutePath != destFile.absolutePath) {
                    val moved = srcFile.renameTo(destFile)
                    if (!moved) {
                        srcFile.copyTo(destFile, overwrite = true)
                        srcFile.delete()
                    }
                }

                if (destFile.exists()) {
                    val newUriStr = Uri.fromFile(destFile).toString()
                    val updatedTrack = track.copy(
                        fileUri = newUriStr,
                        folderName = "TrueBit Mastering Lab/$normalizedRelativePath",
                        lastModified = destFile.lastModified()
                    )
                    trackCacheDao.deleteTrackByUri(track.fileUri)
                    trackCacheDao.upsertTrack(CachedTrackEntity.fromDomain(updatedTrack))
                    movedCount++
                }
            } else {
                val rootTreeUri = safTreeUris.firstNotNullOfOrNull { treeStr ->
                    runCatching { Uri.parse(treeStr) }.getOrNull()?.takeIf {
                        track.fileUri.startsWith(treeStr.substringBefore("/tree/"))
                    }
                } ?: safTreeUris.firstOrNull()?.let { runCatching { Uri.parse(it) }.getOrNull() }

                if (rootTreeUri != null) {
                    val rootDoc = DocumentFile.fromTreeUri(context, rootTreeUri)
                    if (rootDoc != null) {
                        var currentDoc: DocumentFile? = rootDoc
                        for (seg in pathSegments) {
                            currentDoc = currentDoc?.findFile(seg)?.takeIf { it.isDirectory }
                                ?: currentDoc?.createDirectory(seg)
                        }

                        if (currentDoc != null) {
                            val existingDest = currentDoc.findFile(track.fileName)
                            val destDoc = existingDest ?: currentDoc.createFile("audio/*", track.fileName)
                            if (destDoc != null) {
                                val copied = runCatching {
                                    context.contentResolver.openInputStream(srcUri)?.use { input ->
                                        context.contentResolver.openOutputStream(destDoc.uri)?.use { output ->
                                            input.copyTo(output)
                                        }
                                    }
                                    true
                                }.getOrDefault(false)

                                if (copied) {
                                    runCatching {
                                        DocumentsContract.deleteDocument(context.contentResolver, srcUri)
                                    }
                                    val rootLabel = rootDoc.name ?: "SAF Volume"
                                    val updatedTrack = track.copy(
                                        fileUri = destDoc.uri.toString(),
                                        folderName = "$rootLabel/$normalizedRelativePath",
                                        lastModified = System.currentTimeMillis()
                                    )
                                    trackCacheDao.deleteTrackByUri(track.fileUri)
                                    trackCacheDao.upsertTrack(CachedTrackEntity.fromDomain(updatedTrack))
                                    movedCount++
                                }
                            }
                        }
                    }
                }
            }
        }
        movedCount
    }

    private fun collectLocalAudioFiles(
        dir: File,
        folderLabel: String,
        outList: MutableList<DiscoveredAudioSource>
    ) {
        checkInterruptFlagsDuringDiscovery()
        val children = dir.listFiles() ?: return
        for (child in children) {
            checkInterruptFlagsDuringDiscovery()
            if (child.name.startsWith(".TrueBit_Trash")) continue
            if (child.isDirectory) {
                collectLocalAudioFiles(child, "$folderLabel/${child.name}", outList)
            } else if (child.isFile) {
                val ext = child.extension.lowercase()
                if (ext in supportedExtensions) {
                    outList.add(
                        DiscoveredAudioSource(
                            uri = Uri.fromFile(child),
                            fileName = child.name,
                            folderName = folderLabel,
                            lastModified = child.lastModified(),
                            fileSize = child.length()
                        )
                    )
                }
            }
        }
    }

    fun persistSafFolderPermission(uri: Uri) {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }
    }

    private fun collectSafAudioFiles(
        dir: DocumentFile,
        folderLabel: String,
        outList: MutableList<DiscoveredAudioSource>
    ) {
        checkInterruptFlagsDuringDiscovery()
        if (!dir.exists() || !dir.canRead()) {
            throw StorageDisconnectedException("USB or SAF folder '$folderLabel' disconnected.")
        }
        val children = try {
            dir.listFiles()
        } catch (e: Exception) {
            throw StorageDisconnectedException("Lost connection while reading '$folderLabel'", e)
        }
        for (child in children) {
            checkInterruptFlagsDuringDiscovery()
            val name = child.name ?: continue
            if (name.startsWith(".TrueBit_Trash")) continue
            if (child.isDirectory) {
                collectSafAudioFiles(child, "$folderLabel/$name", outList)
            } else if (child.isFile) {
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext in supportedExtensions) {
                    outList.add(
                        DiscoveredAudioSource(
                            uri = child.uri,
                            fileName = name,
                            folderName = folderLabel,
                            lastModified = child.lastModified(),
                            fileSize = child.length()
                        )
                    )
                }
            }
        }
    }

    private fun queryStreamSize(uri: Uri): Long {
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length.takeIf { it > 0 }
            } ?: context.contentResolver.openInputStream(uri)?.use { stream ->
                var total = 0L
                val buf = ByteArray(16384)
                while (true) {
                    val r = stream.read(buf)
                    if (r <= 0) break
                    total += r
                }
                total
            } ?: 0L
        }.getOrDefault(0L)
    }

    private fun serializeList(items: List<String>): String = items.joinToString("\n")

    private fun deserializeList(serialized: String): List<String> =
        serialized.split("\n").map { it.trim() }.filter { it.isNotEmpty() }

    private class PauseRequestedException : Exception()

    private data class DiscoveredAudioSource(
        val uri: Uri,
        val fileName: String,
        val folderName: String,
        val lastModified: Long,
        val fileSize: Long
    )
}
