package com.example

import android.app.Application
import androidx.room.Room
import com.example.data.local.TrueBitDatabase
import com.example.data.preferences.ThemePreferencesRepository
import com.example.data.remote.PublicMusicMetadataService
import com.example.data.repository.AudioScannerRepository
import com.example.domain.usecase.AlbumCategorizerUseCase
import com.example.domain.usecase.DuplicateRankerUseCase
import com.example.dsp.AcousticFingerprinter
import com.example.dsp.BitDepthAuditor
import com.example.dsp.FftSpectralAnalyzer
import com.example.dsp.LosslessContainerDecoder
import com.example.dsp.LosslessSignalGenerator

class AppContainer(application: Application) {

    val database: TrueBitDatabase by lazy {
        Room.databaseBuilder(
            application.applicationContext,
            TrueBitDatabase::class.java,
            "truebit_dsp_cache.db"
        ).fallbackToDestructiveMigration().build()
    }

    val fftSpectralAnalyzer: FftSpectralAnalyzer by lazy {
        FftSpectralAnalyzer()
    }

    val bitDepthAuditor: BitDepthAuditor by lazy {
        BitDepthAuditor()
    }

    val acousticFingerprinter: AcousticFingerprinter by lazy {
        AcousticFingerprinter(fftSpectralAnalyzer)
    }

    val losslessDecoder: LosslessContainerDecoder by lazy {
        LosslessContainerDecoder(
            context = application.applicationContext,
            fftAnalyzer = fftSpectralAnalyzer,
            bitDepthAuditor = bitDepthAuditor,
            fingerprinter = acousticFingerprinter
        )
    }

    val signalGenerator: LosslessSignalGenerator by lazy {
        LosslessSignalGenerator(application.applicationContext)
    }

    val publicMusicMetadataService: PublicMusicMetadataService by lazy {
        PublicMusicMetadataService()
    }

    val duplicateRankerUseCase: DuplicateRankerUseCase by lazy {
        DuplicateRankerUseCase()
    }

    val albumCategorizerUseCase: AlbumCategorizerUseCase by lazy {
        AlbumCategorizerUseCase()
    }

    val themePreferencesRepository: ThemePreferencesRepository by lazy {
        ThemePreferencesRepository(application.applicationContext)
    }

    val logManager: com.example.diagnostics.TrueBitLogManager by lazy {
        com.example.diagnostics.TrueBitLogManager(application.applicationContext)
    }

    val audioScannerRepository: AudioScannerRepository by lazy {
        AudioScannerRepository(
            context = application.applicationContext,
            trackCacheDao = database.trackCacheDao(),
            trashAuditDao = database.trashAuditDao(),
            albumMetadataDao = database.albumMetadataDao(),
            scanSessionDao = database.scanSessionDao(),
            decoder = losslessDecoder,
            signalGenerator = signalGenerator,
            metadataService = publicMusicMetadataService,
            logManager = logManager
        )
    }

    val storageConnectionMonitor: com.example.service.StorageConnectionMonitor by lazy {
        com.example.service.StorageConnectionMonitor(
            context = application.applicationContext,
            onStorageDisconnected = { reason ->
                logManager.logEvent("USB", "Disconnect broadcast: $reason")
                audioScannerRepository.onExternalStorageDisconnected(reason)
            },
            onStorageReconnected = {
                logManager.logEvent("USB", "External storage reconnected broadcast received")
                audioScannerRepository.onExternalStorageReconnected()
            }
        )
    }
}

class TrueBitApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.logManager.installAutomaticCrashHandler()
        container.logManager.logEvent("App", "TrueBit launched (v${BuildConfig.VERSION_NAME})")
        container.storageConnectionMonitor.startMonitoring()
    }
}
