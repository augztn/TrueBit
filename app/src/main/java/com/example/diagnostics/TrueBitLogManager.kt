package com.example.diagnostics

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import com.example.BuildConfig
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

enum class LogEntryType(val badgeLabel: String) {
    CRASH("CRASH"),
    MANUAL("MANUAL"),
    AUTO("AUTO")
}

data class SavedLogEntry(
    val fileName: String,
    val internalFilePath: String,
    val publicDisplayPath: String,
    val isCrashLog: Boolean,
    val logType: LogEntryType = if (isCrashLog) LogEntryType.CRASH else LogEntryType.MANUAL,
    val sizeBytes: Long,
    val createdAtMs: Long
)

/**
 * Handles both Manual and Automatic (Uncaught Crash + Session) log collection for TrueBit.
 *
 * Storage strategy (100% Google Play Policy compliant, zero storage permissions needed):
 * - Always writes synchronously to app internal storage (`filesDir/truebit/`) first so crash
 *   logs are never lost even when the process is terminating.
 * - Immediately mirrors every log file to public Internal Storage (`Documents/truebit/` via
 *   MediaStore on Android 10+, or `Android/data/<pkg>/files/truebit/` on Android 7-9) so users
 *   can browse the `truebit` folder directly from any File Manager app.
 */
class TrueBitLogManager(private val context: Context) {

    private val internalLogDir: File by lazy {
        File(context.filesDir, FOLDER_NAME)
    }

    private val syncPrefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val eventLock = Any()
    private val recentEvents = ArrayDeque<String>(MAX_EVENT_LINES)

    private val _savedLogs = MutableStateFlow<List<SavedLogEntry>>(emptyList())
    val savedLogsFlow: StateFlow<List<SavedLogEntry>> = _savedLogs.asStateFlow()

    @Volatile
    private var crashHandlerInstalled = false

    val publicFolderDisplayLabel: String
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "Internal Storage / Documents / $FOLDER_NAME"
        } else {
            "Internal Storage / Android / data / ${context.packageName} / files / $FOLDER_NAME"
        }

    var isAutoCrashLoggingEnabled: Boolean
        get() = syncPrefs.getBoolean(KEY_AUTO_CRASH_ENABLED, true)
        set(value) {
            syncPrefs.edit().putBoolean(KEY_AUTO_CRASH_ENABLED, value).apply()
        }

    /**
     * Records a timestamped diagnostic event into the in-memory ring buffer so both manual logs
     * and automatic crash logs include the exact sequence of actions leading up to any event.
     */
    fun logEvent(tag: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        val line = "$ts [$tag] $message"
        Log.i("TrueBit/$tag", message)
        synchronized(eventLock) {
            if (recentEvents.size >= MAX_EVENT_LINES) {
                recentEvents.removeFirst()
            }
            recentEvents.addLast(line)
        }
    }

    /**
     * Installs an uncaught exception handler that automatically captures a full crash report
     * (exception stack trace, device/memory telemetry, TrueBit event trail, and process logcat)
     * and saves it into the `truebit` folder before delegating to the system handler.
     */
    fun installAutomaticCrashHandler() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true

        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                if (isAutoCrashLoggingEnabled) {
                    captureCrashLogSynchronously(thread, throwable)
                }
            } catch (_: Throwable) {
                // Never mask or replace the original crash exception
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
        logEvent("CrashHandler", "Automatic crash log capture active (folder: $FOLDER_NAME)")
    }

    /**
     * On app launch:
     * 1. Checks if a crash log was captured during a prior crash and ensures it is exported
     *    into the public `Documents/truebit` folder.
     * 2. Initializes/updates `session_latest.log` in `Documents/truebit` so the `truebit` folder
     *    is immediately created and visible in the device File Manager on first launch.
     * Returns the crash filename if a new crash log was just recovered, or null otherwise.
     */
    suspend fun syncPendingCrashLogsOnStartup(): String? = withContext(Dispatchers.IO) {
        ensureTrueBitFoldersExist()
        val pendingFileName = syncPrefs.getString(KEY_PENDING_CRASH_FILE, null)
        var recoveredName: String? = null

        if (!pendingFileName.isNullOrBlank()) {
            val crashFile = File(internalLogDir, pendingFileName)
            if (crashFile.exists()) {
                val content = runCatching { crashFile.readText() }.getOrNull()
                if (!content.isNullOrBlank()) {
                    exportToPublicTrueBitFolder(pendingFileName, content)
                }
                recoveredName = pendingFileName
            }
            syncPrefs.edit()
                .remove(KEY_PENDING_CRASH_FILE)
                .putBoolean(KEY_LAST_CRASH_EXPORTED, true)
                .apply()
        }

        // Ensure the `truebit` folder in public Internal Storage exists immediately on startup
        if (!syncPrefs.getBoolean(KEY_PUBLIC_FOLDER_INITIALIZED, false) ||
            !File(internalLogDir, SESSION_LOG_FILE_NAME).exists()
        ) {
            writeAutomaticSessionLogInternal()
        }

        refreshSavedLogsSync()
        recoveredName
    }

    /**
     * Records a caught non-fatal exception into an automatic error log inside the `truebit` folder
     * when automatic crash logging is enabled.
     */
    suspend fun captureHandledException(
        tag: String,
        throwable: Throwable,
        contextNote: String = ""
    ) = withContext(Dispatchers.IO) {
        logEvent(tag, "Handled exception: ${throwable.javaClass.simpleName}: ${throwable.message}")
        if (!isAutoCrashLoggingEnabled) return@withContext

        ensureTrueBitFoldersExist()
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "crash_handled_$timestamp.log"
        val report = buildDiagnosticReport(
            headerTitle = "TRUEBIT AUTOMATIC ERROR LOG",
            appStateSummary = contextNote.ifBlank { "Captured handled exception in $tag" },
            crashThread = Thread.currentThread(),
            crashThrowable = throwable,
            logcatLines = 220
        )
        val internalFile = File(internalLogDir, fileName)
        internalFile.writeText(report)
        exportToPublicTrueBitFolder(fileName, report)
        pruneOldLogsIfNeeded()
        refreshSavedLogsSync()
    }

    /**
     * Manually collects a full diagnostic log right now (device info, app state summary, recent
     * TrueBit events, and process logcat), saves it into internal `truebit/` and mirrors it into
     * `Internal Storage/Documents/truebit/`.
     */
    suspend fun collectManualLog(appStateSummary: String): SavedLogEntry = withContext(Dispatchers.IO) {
        ensureTrueBitFoldersExist()
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "manual_$timestamp.log"
        logEvent("ManualLog", "User triggered manual log collection ($fileName)")

        val report = buildDiagnosticReport(
            headerTitle = "TRUEBIT MANUAL DIAGNOSTIC LOG",
            appStateSummary = appStateSummary,
            crashThread = null,
            crashThrowable = null,
            logcatLines = 300
        )

        val internalFile = File(internalLogDir, fileName)
        internalFile.writeText(report)
        exportToPublicTrueBitFolder(fileName, report)
        pruneOldLogsIfNeeded()
        refreshSavedLogsSync()

        toSavedEntry(internalFile)
    }

    suspend fun readLogContent(entry: SavedLogEntry): String = withContext(Dispatchers.IO) {
        val file = File(entry.internalFilePath)
        if (!file.exists()) {
            "Log file is no longer available on device."
        } else {
            runCatching { file.readText() }.getOrElse { "Unable to read log file: ${it.message}" }
        }
    }

    suspend fun deleteLog(entry: SavedLogEntry) = withContext(Dispatchers.IO) {
        runCatching { File(entry.internalFilePath).delete() }
        deleteFromPublicTrueBitFolder(entry.fileName)
        refreshSavedLogsSync()
    }

    suspend fun clearAllLogs() = withContext(Dispatchers.IO) {
        val files = internalLogDir.listFiles().orEmpty()
        for (file in files) {
            if (file.isFile && file.name.endsWith(".log")) {
                deleteFromPublicTrueBitFolder(file.name)
                runCatching { file.delete() }
            }
        }
        refreshSavedLogsSync()
        logEvent("Diagnostics", "Cleared all saved diagnostic logs")
    }

    fun buildShareLogIntent(entry: SavedLogEntry): Intent {
        val file = File(entry.internalFilePath)
        val authority = "${context.packageName}.fileprovider"
        val shareUri = runCatching {
            FileProvider.getUriForFile(context, authority, file)
        }.getOrNull()

        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(
                Intent.EXTRA_SUBJECT,
                if (entry.isCrashLog) "TrueBit Crash Log - ${entry.fileName}" else "TrueBit Log - ${entry.fileName}"
            )
            if (shareUri != null) {
                putExtra(Intent.EXTRA_STREAM, shareUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                val preview = runCatching { file.readText().take(24_000) }.getOrDefault("")
                putExtra(Intent.EXTRA_TEXT, preview)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun writeAutomaticSessionLogInternal() {
        val report = buildDiagnosticReport(
            headerTitle = "TRUEBIT AUTOMATIC SESSION LOG",
            appStateSummary = "Automatic startup diagnostic log (ensures truebit folder is ready in Internal Storage)",
            crashThread = null,
            crashThrowable = null,
            logcatLines = 120
        )
        val internalFile = File(internalLogDir, SESSION_LOG_FILE_NAME)
        runCatching { internalFile.writeText(report) }
        val exported = exportToPublicTrueBitFolder(SESSION_LOG_FILE_NAME, report)
        if (exported) {
            syncPrefs.edit().putBoolean(KEY_PUBLIC_FOLDER_INITIALIZED, true).apply()
        }
    }

    private fun captureCrashLogSynchronously(thread: Thread, throwable: Throwable) {
        if (!internalLogDir.exists()) internalLogDir.mkdirs()
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "crash_$timestamp.log"

        val report = buildDiagnosticReport(
            headerTitle = "TRUEBIT AUTOMATIC CRASH LOG",
            appStateSummary = "Captured automatically by UncaughtExceptionHandler",
            crashThread = thread,
            crashThrowable = throwable,
            logcatLines = 220
        )

        val internalFile = File(internalLogDir, fileName)
        internalFile.writeText(report)

        // Try immediate public export; always record pending marker so next launch verifies export & notifies user
        val exportedNow = exportToPublicTrueBitFolder(fileName, report)
        syncPrefs.edit()
            .putString(KEY_PENDING_CRASH_FILE, fileName)
            .putBoolean(KEY_LAST_CRASH_EXPORTED, exportedNow)
            .commit()
    }

    private fun buildDiagnosticReport(
        headerTitle: String,
        appStateSummary: String,
        crashThread: Thread?,
        crashThrowable: Throwable?,
        logcatLines: Int
    ): String {
        val nowIso = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date())
        val runtime = Runtime.getRuntime()
        val usedMemMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)
        val maxMemMb = runtime.maxMemory() / (1024L * 1024L)

        val sb = StringBuilder(8192)
        sb.appendLine("============================================================")
        sb.appendLine(headerTitle)
        sb.appendLine("============================================================")
        sb.appendLine("Timestamp      : $nowIso")
        sb.appendLine("App Package    : ${context.packageName}")
        sb.appendLine("App Version    : ${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE})")
        sb.appendLine("Android OS     : Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("Device         : ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        sb.appendLine("Heap Memory    : ${usedMemMb}MB used / ${maxMemMb}MB max")
        sb.appendLine("Storage Folder : $publicFolderDisplayLabel")
        if (appStateSummary.isNotBlank()) {
            sb.appendLine("App Context    : $appStateSummary")
        }
        sb.appendLine()

        if (crashThrowable != null) {
            sb.appendLine("--- CRASH DETAILS ---")
            sb.appendLine("Thread         : ${crashThread?.name ?: "unknown"} (id=${crashThread?.id ?: -1})")
            val sw = StringWriter()
            crashThrowable.printStackTrace(PrintWriter(sw))
            sb.appendLine(sw.toString().trimEnd())
            sb.appendLine()
        }

        sb.appendLine("--- TRUEBIT RECENT EVENT TRAIL ---")
        val eventsSnapshot = synchronized(eventLock) { recentEvents.toList() }
        if (eventsSnapshot.isEmpty()) {
            sb.appendLine("(No recorded events yet)")
        } else {
            eventsSnapshot.forEach { sb.appendLine(it) }
        }
        sb.appendLine()

        sb.appendLine("--- ANDROID PROCESS LOGCAT (LAST $logcatLines LINES) ---")
        sb.appendLine(captureProcessLogcat(logcatLines))
        sb.appendLine("============================================================")
        return sb.toString()
    }

    private fun captureProcessLogcat(maxLines: Int): String {
        return try {
            val pid = Process.myPid().toString()
            val process = ProcessBuilder(
                "logcat",
                "-d",
                "-v",
                "time",
                "-t",
                maxLines.toString(),
                "--pid=$pid"
            ).redirectErrorStream(true).start()

            val output = StringBuilder()
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                var count = 0
                while (reader.readLine().also { line = it } != null && count < maxLines + 20) {
                    output.appendLine(line)
                    count++
                }
            }
            process.waitFor(1200, TimeUnit.MILLISECONDS)
            process.destroy()
            output.toString().ifBlank { "(No logcat entries returned for PID $pid)" }
        } catch (e: Exception) {
            "(Logcat unavailable: ${e.message})"
        }
    }

    private fun ensureTrueBitFoldersExist() {
        if (!internalLogDir.exists()) internalLogDir.mkdirs()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val extDir = File(context.getExternalFilesDir(null), FOLDER_NAME)
            if (!extDir.exists()) extDir.mkdirs()
        }
    }

    private fun exportToPublicTrueBitFolder(fileName: String, content: String): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val collection = MediaStore.Files.getContentUri("external")
                val relPath = "${Environment.DIRECTORY_DOCUMENTS}/$FOLDER_NAME/"

                // Avoid duplicate MediaStore rows for the same filename (including OEM .txt suffixing)
                runCatching {
                    resolver.delete(
                        collection,
                        "(${MediaStore.MediaColumns.DISPLAY_NAME} = ? OR ${MediaStore.MediaColumns.DISPLAY_NAME} = ?) AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                        arrayOf(fileName, "$fileName.txt", relPath)
                    )
                }

                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }

                val itemUri = resolver.insert(collection, values) ?: return@runCatching false
                resolver.openOutputStream(itemUri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                    out.flush()
                }
                val finalizeValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(itemUri, finalizeValues, null, null)
                true
            } else {
                val extDir = File(context.getExternalFilesDir(null), FOLDER_NAME)
                if (!extDir.exists()) extDir.mkdirs()
                File(extDir, fileName).writeText(content)
                true
            }
        }.getOrDefault(false)
    }

    private fun deleteFromPublicTrueBitFolder(fileName: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = MediaStore.Files.getContentUri("external")
                val relPath = "${Environment.DIRECTORY_DOCUMENTS}/$FOLDER_NAME/"
                context.contentResolver.delete(
                    collection,
                    "(${MediaStore.MediaColumns.DISPLAY_NAME} = ? OR ${MediaStore.MediaColumns.DISPLAY_NAME} = ?) AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                    arrayOf(fileName, "$fileName.txt", relPath)
                )
            } else {
                val extFile = File(File(context.getExternalFilesDir(null), FOLDER_NAME), fileName)
                if (extFile.exists()) extFile.delete()
            }
        }
    }

    private fun pruneOldLogsIfNeeded() {
        val logFiles = internalLogDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()

        if (logFiles.size > MAX_SAVED_LOG_FILES) {
            logFiles.drop(MAX_SAVED_LOG_FILES).forEach { stale ->
                deleteFromPublicTrueBitFolder(stale.name)
                runCatching { stale.delete() }
            }
        }
    }

    private fun refreshSavedLogsSync() {
        val entries = internalLogDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { toSavedEntry(it) }
            .orEmpty()
        _savedLogs.value = entries
    }

    private fun toSavedEntry(file: File): SavedLogEntry {
        val displayPath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "Documents/$FOLDER_NAME/${file.name}"
        } else {
            "$FOLDER_NAME/${file.name}"
        }
        val type = when {
            file.name.startsWith("crash_") -> LogEntryType.CRASH
            file.name.startsWith("session_") -> LogEntryType.AUTO
            else -> LogEntryType.MANUAL
        }
        return SavedLogEntry(
            fileName = file.name,
            internalFilePath = file.absolutePath,
            publicDisplayPath = displayPath,
            isCrashLog = type == LogEntryType.CRASH,
            logType = type,
            sizeBytes = file.length(),
            createdAtMs = file.lastModified()
        )
    }

    companion object {
        const val FOLDER_NAME = "truebit"
        private const val SESSION_LOG_FILE_NAME = "session_latest.log"
        private const val PREFS_NAME = "truebit_diagnostics_prefs"
        private const val KEY_AUTO_CRASH_ENABLED = "auto_crash_logging_enabled"
        private const val KEY_PENDING_CRASH_FILE = "pending_crash_file_name"
        private const val KEY_LAST_CRASH_EXPORTED = "last_crash_exported"
        private const val KEY_PUBLIC_FOLDER_INITIALIZED = "public_folder_initialized"
        private const val MAX_EVENT_LINES = 400
        private const val MAX_SAVED_LOG_FILES = 40
    }
}
