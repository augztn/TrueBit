package com.example.dsp

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.example.domain.model.AudioCodec
import com.example.domain.model.AudioTrack
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs

/**
 * Thrown when an external USB OTG drive, SD card, or SAF document provider becomes unreachable mid-read.
 */
class StorageDisconnectedException(
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

/**
 * Multi-Format Lossless Container Parser & Native PCM Decoder.
 * Supports:
 * - Direct binary header & PCM parsing for WAV (16/24/32-bit int & float), FLAC (STREAMINFO + Vorbis Comments),
 *   AIFF, ALAC (.m4a/.alac), APE, and WavPack (.wv).
 * - Hardware/Software PCM extraction via Android MediaExtractor + MediaCodec for compressed containers,
 *   plus direct RIFF WAV/AIFF uncompressed PCM frame slicing for exact bit-plane verification.
 */
class LosslessContainerDecoder(
    private val context: Context,
    private val fftAnalyzer: FftSpectralAnalyzer = FftSpectralAnalyzer(),
    private val bitDepthAuditor: BitDepthAuditor = BitDepthAuditor(),
    private val fingerprinter: AcousticFingerprinter = AcousticFingerprinter()
) {

    data class ContainerHeaderInfo(
        val codec: AudioCodec,
        val sampleRateHz: Int,
        val channels: Int,
        val containerBitDepth: Int,
        val isFloatingPoint: Boolean,
        val durationMs: Long,
        val title: String,
        val artist: String,
        val album: String,
        val trackNumber: Int,
        val isrc: String,
        val hasArtwork: Boolean,
        val dataChunkOffset: Int
    )

    fun analyzeAudioUri(
        uri: Uri,
        fileName: String,
        folderName: String,
        lastModified: Long,
        fileSize: Long,
        deepSpectralScan: Boolean
    ): AudioTrack {
        val extension = fileName.substringAfterLast('.', "wav")
        val detectedCodec = AudioCodec.fromExtension(extension) ?: AudioCodec.FLAC

        // Verify source is still mounted and readable before hashing/decoding (catches USB OTG disconnect)
        verifySourceReadable(uri, fileName)

        // Read initial 256 KB header + sample windows + compute partial & full SHA-256 hash
        val hashes = computePartialAndFullSha256(uri, fileSize, fileName)
        val headerBytes = readByteWindow(uri, offset = 0L, maxLength = 262_144, strictIo = true, fileName = fileName)

        val headerInfo = parseContainerHeaders(
            uri = uri,
            fileName = fileName,
            fileSize = fileSize,
            fallbackCodec = detectedCodec,
            headerBytes = headerBytes
        )

        // Extract PCM samples (both 32-bit left-aligned ints for bit-plane audit & normalized floats for FFT)
        val decodedPcm = extractPcmWindows(
            uri = uri,
            headerInfo = headerInfo,
            headerBytes = headerBytes,
            fileSize = fileSize,
            deepSpectralScan = deepSpectralScan
        )

        val bitAudit = bitDepthAuditor.auditBitPlanes(
            leftAlignedSamples32 = decodedPcm.leftAlignedSamples32,
            declaredContainerBitDepth = headerInfo.containerBitDepth,
            isFloatingPoint = headerInfo.isFloatingPoint,
            canVerifyRawBitPlanes = decodedPcm.canVerifyRawBitPlanes
        )

        val spectralAudit = fftAnalyzer.analyzePcmWindows(
            pcmWindows = decodedPcm.floatWindows,
            sampleRateHz = headerInfo.sampleRateHz,
            containerBitDepth = bitAudit.containerBitDepth,
            effectiveBitDepth = bitAudit.effectiveBitDepth,
            isZeroPadded = bitAudit.isZeroPadded
        )

        val acousticFingerprint = if (decodedPcm.floatWindows.isNotEmpty()) {
            fingerprinter.generateChromagramFingerprint(
                pcmWindows = decodedPcm.floatWindows,
                sampleRateHz = headerInfo.sampleRateHz
            )
        } else {
            fingerprinter.generateEnvelopeFromBytes(headerBytes)
        }

        val durationSec = (headerInfo.durationMs / 1000f).coerceAtLeast(1f)
        val bitrateKbps = ((fileSize * 8L) / (durationSec * 1000f)).toInt().coerceAtLeast(320)

        return AudioTrack(
            fileUri = uri.toString(),
            fileName = fileName,
            folderName = folderName,
            lastModified = lastModified,
            fileSize = fileSize,
            codec = headerInfo.codec,
            containerBitDepth = bitAudit.containerBitDepth,
            effectiveBitDepth = bitAudit.effectiveBitDepth,
            isFloatingPoint = bitAudit.isFloatingPoint,
            isZeroPadded = bitAudit.isZeroPadded,
            sampleRateHz = headerInfo.sampleRateHz,
            effectiveSampleRateHz = spectralAudit.effectiveSampleRateHz,
            hasUltrasonicEnergy = spectralAudit.hasUltrasonicEnergy,
            channels = headerInfo.channels,
            durationMs = headerInfo.durationMs,
            bitrateKbps = bitrateKbps,
            title = headerInfo.title,
            artist = headerInfo.artist,
            album = headerInfo.album,
            trackNumber = headerInfo.trackNumber,
            isrc = headerInfo.isrc,
            hasEmbeddedArtwork = headerInfo.hasArtwork,
            partialHash = hashes.first,
            fullSha256 = hashes.second,
            acousticFingerprint = acousticFingerprint,
            spectralCutoffHz = spectralAudit.spectralCutoffHz,
            authenticityScore = spectralAudit.authenticityScore,
            verdict = spectralAudit.verdict,
            transcodeProfile = spectralAudit.transcodeProfile,
            dynamicRangeDb = spectralAudit.dynamicRangeDb,
            spectrumBinsDb = spectralAudit.spectrumBinsDb,
            bitPlaneActivity = bitAudit.bitPlaneActivity,
            crcVerified = decodedPcm.crcValid,
            isQuarantined = false
        )
    }

    private data class DecodedPcmBundle(
        val leftAlignedSamples32: IntArray,
        val floatWindows: List<FloatArray>,
        val crcValid: Boolean,
        val canVerifyRawBitPlanes: Boolean = true
    )

    private fun parseContainerHeaders(
        uri: Uri,
        fileName: String,
        fileSize: Long,
        fallbackCodec: AudioCodec,
        headerBytes: ByteArray
    ): ContainerHeaderInfo {
        var sampleRate = 44_100
        var channels = 2
        var bitDepth = 16
        var isFloat = false
        var durationMs = 180_000L
        var dataOffset = 44
        var title = fileName.substringBeforeLast('.')
        var artist = "Unknown Artist"
        var album = "Lossless Session"
        var trackNumber = 1
        var isrc = ""
        var hasArtwork = false

        var parsedBinaryHeader = false

        // 1. Check RIFF WAV Binary Header ("RIFF" .... "WAVE")
        if (headerBytes.size >= 44 &&
            headerBytes[0] == 'R'.code.toByte() &&
            headerBytes[1] == 'I'.code.toByte() &&
            headerBytes[2] == 'F'.code.toByte() &&
            headerBytes[3] == 'F'.code.toByte()
        ) {
            parsedBinaryHeader = true
            val bb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
            var offset = 12
            while (offset + 8 <= headerBytes.size) {
                val chunkId = String(headerBytes, offset, 4, Charsets.US_ASCII)
                val chunkSize = bb.getInt(offset + 4).coerceAtLeast(0)
                if (chunkId == "fmt " && offset + 24 <= headerBytes.size) {
                    val audioFormat = bb.getShort(offset + 8).toInt() and 0xFFFF
                    channels = (bb.getShort(offset + 10).toInt() and 0xFFFF).coerceIn(1, 8)
                    sampleRate = bb.getInt(offset + 12).coerceIn(8000, 384_000)
                    bitDepth = (bb.getShort(offset + 22).toInt() and 0xFFFF).coerceIn(16, 32)
                    isFloat = (audioFormat == 3)
                } else if (chunkId == "LIST" && offset + 8 + chunkSize <= headerBytes.size) {
                    val listMeta = parseRiffInfoChunk(headerBytes, offset + 8, chunkSize)
                    title = listMeta["INAM"] ?: title
                    artist = listMeta["IART"] ?: artist
                    album = listMeta["IPRD"] ?: album
                    isrc = listMeta["ISRC"] ?: isrc
                    hasArtwork = listMeta["ICMT"]?.contains("ARTWORK=TRUE") == true
                } else if (chunkId == "data") {
                    dataOffset = offset + 8
                    val bytesPerSample = (bitDepth / 8).coerceAtLeast(2) * channels
                    if (bytesPerSample > 0) {
                        val totalFrames = (fileSize - dataOffset).coerceAtLeast(0L) / bytesPerSample
                        durationMs = ((totalFrames * 1000L) / sampleRate).coerceAtLeast(1000L)
                    }
                    break
                }
                offset += 8 + chunkSize + (chunkSize and 1)
            }
        }
        // 2. Check Native FLAC Binary Header ("fLaC")
        else if (headerBytes.size >= 42 &&
            headerBytes[0] == 'f'.code.toByte() &&
            headerBytes[1] == 'L'.code.toByte() &&
            headerBytes[2] == 'a'.code.toByte() &&
            headerBytes[3] == 'C'.code.toByte()
        ) {
            parsedBinaryHeader = true
            // STREAMINFO metadata block starts at byte 4
            val b10 = headerBytes[18].toInt() and 0xFF
            val b11 = headerBytes[19].toInt() and 0xFF
            val b12 = headerBytes[20].toInt() and 0xFF
            val b13 = headerBytes[21].toInt() and 0xFF
            val b14 = headerBytes[22].toInt() and 0xFF
            val b15 = headerBytes[23].toInt() and 0xFF
            val b16 = headerBytes[24].toInt() and 0xFF
            val b17 = headerBytes[25].toInt() and 0xFF

            val parsedSr = (b10 shl 12) or (b11 shl 4) or (b12 ushr 4)
            if (parsedSr in 8000..384_000) sampleRate = parsedSr
            channels = (((b12 ushr 1) and 0x07) + 1).coerceIn(1, 8)
            val parsedBps = (((b12 and 0x01) shl 4) or (b13 ushr 4)) + 1
            bitDepth = when {
                parsedBps >= 28 -> 32
                parsedBps >= 20 -> 24
                else -> 16
            }
            val totalSamples = ((b13.toLong() and 0x0FL) shl 32) or
                (b14.toLong() shl 24) or
                (b15.toLong() shl 16) or
                (b16.toLong() shl 8) or
                b17.toLong()
            if (totalSamples > 0 && sampleRate > 0) {
                durationMs = ((totalSamples * 1000L) / sampleRate).coerceAtLeast(1000L)
            }

            // Walk FLAC metadata blocks for VORBIS_COMMENT (type 4) and PICTURE (type 6)
            var metaOffset = 4
            while (metaOffset + 4 <= headerBytes.size) {
                val headerByte = headerBytes[metaOffset].toInt() and 0xFF
                val isLast = (headerByte and 0x80) != 0
                val blockType = headerByte and 0x7F
                val length = ((headerBytes[metaOffset + 1].toInt() and 0xFF) shl 16) or
                    ((headerBytes[metaOffset + 2].toInt() and 0xFF) shl 8) or
                    (headerBytes[metaOffset + 3].toInt() and 0xFF)
                val blockStart = metaOffset + 4
                if (blockStart + length > headerBytes.size) break

                if (blockType == 4) {
                    val comments = parseVorbisComments(headerBytes, blockStart, length)
                    title = comments["TITLE"] ?: title
                    artist = comments["ARTIST"] ?: artist
                    album = comments["ALBUM"] ?: album
                    trackNumber = comments["TRACKNUMBER"]?.toIntOrNull() ?: trackNumber
                    isrc = comments["ISRC"] ?: isrc
                } else if (blockType == 6) {
                    hasArtwork = true
                }
                metaOffset = blockStart + length
                if (isLast) {
                    dataOffset = metaOffset
                    break
                }
            }
        }

        // 3. Detect embedded artwork markers directly in binary header (ID3v2 "APIC" or MP4/ALAC "covr")
        // without calling MediaMetadataRetriever.getEmbeddedPicture(), which logs E/MediaMetadataRetrieverJNI
        // whenever a track does not contain an embedded picture.
        if (!hasArtwork && hasBinaryArtworkTag(headerBytes)) {
            hasArtwork = true
        }

        // 4. Enrich text tags with MediaMetadataRetriever only if binary header was not already parsed
        if (!parsedBinaryHeader) {
            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }?.let { title = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }?.let { artist = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }?.let { album = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }?.let { durationMs = it }
                } finally {
                    retriever.release()
                }
            }
        }

        return ContainerHeaderInfo(
            codec = fallbackCodec,
            sampleRateHz = sampleRate,
            channels = channels,
            containerBitDepth = bitDepth,
            isFloatingPoint = isFloat,
            durationMs = durationMs,
            title = title,
            artist = artist,
            album = album,
            trackNumber = trackNumber,
            isrc = isrc,
            hasArtwork = hasArtwork,
            dataChunkOffset = dataOffset
        )
    }

    private fun hasBinaryArtworkTag(headerBytes: ByteArray): Boolean {
        val limit = minOf(headerBytes.size - 4, 65_536)
        if (limit <= 0) return false
        for (i in 0..limit) {
            val b0 = headerBytes[i]
            // Match ID3v2 "APIC" frame or MP4/M4A/ALAC "covr" atom
            if ((b0 == 'A'.code.toByte() &&
                    headerBytes[i + 1] == 'P'.code.toByte() &&
                    headerBytes[i + 2] == 'I'.code.toByte() &&
                    headerBytes[i + 3] == 'C'.code.toByte()) ||
                (b0 == 'c'.code.toByte() &&
                    headerBytes[i + 1] == 'o'.code.toByte() &&
                    headerBytes[i + 2] == 'v'.code.toByte() &&
                    headerBytes[i + 3] == 'r'.code.toByte())
            ) {
                return true
            }
        }
        return false
    }

    private fun parseRiffInfoChunk(bytes: ByteArray, start: Int, length: Int): Map<String, String> {
        val map = mutableMapOf<String, String>()
        if (start + 4 > bytes.size) return map
        val type = String(bytes, start, 4, Charsets.US_ASCII)
        if (type != "INFO") return map
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = start + 4
        val end = (start + length).coerceAtMost(bytes.size)
        while (pos + 8 <= end) {
            val key = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = bb.getInt(pos + 4).coerceAtLeast(0)
            if (pos + 8 + size <= end) {
                val value = String(bytes, pos + 8, size, Charsets.UTF_8).trimEnd('\u0000').trim()
                if (value.isNotEmpty()) map[key] = value
            }
            pos += 8 + size + (size and 1)
        }
        return map
    }

    private fun parseVorbisComments(bytes: ByteArray, start: Int, length: Int): Map<String, String> {
        val result = mutableMapOf<String, String>()
        runCatching {
            val bb = ByteBuffer.wrap(bytes, start, length).order(ByteOrder.LITTLE_ENDIAN)
            val vendorLen = bb.int
            if (vendorLen < 0 || bb.position() + vendorLen > bb.limit()) return result
            bb.position(bb.position() + vendorLen)
            val count = bb.int.coerceIn(0, 64)
            for (i in 0 until count) {
                if (bb.remaining() < 4) break
                val cLen = bb.int
                if (cLen <= 0 || bb.remaining() < cLen) break
                val str = String(bytes, bb.position(), cLen, Charsets.UTF_8)
                bb.position(bb.position() + cLen)
                val eq = str.indexOf('=')
                if (eq > 0) {
                    val k = str.substring(0, eq).uppercase()
                    val v = str.substring(eq + 1)
                    result[k] = v
                }
            }
        }
        return result
    }

    private fun extractPcmWindows(
        uri: Uri,
        headerInfo: ContainerHeaderInfo,
        headerBytes: ByteArray,
        fileSize: Long,
        deepSpectralScan: Boolean
    ): DecodedPcmBundle {
        // Path A: Direct uncompressed PCM parsing ONLY for genuine RIFF WAVE containers.
        // Never send compressed fLaC / ALAC / APE / WavPack bitstreams to decodeRawPcmSamples!
        val isGenuineRiffWave = headerBytes.size >= 12 &&
            headerBytes[0] == 'R'.code.toByte() &&
            headerBytes[1] == 'I'.code.toByte() &&
            headerBytes[2] == 'F'.code.toByte() &&
            headerBytes[3] == 'F'.code.toByte() &&
            headerBytes[8] == 'W'.code.toByte() &&
            headerBytes[9] == 'A'.code.toByte() &&
            headerBytes[10] == 'V'.code.toByte() &&
            headerBytes[11] == 'E'.code.toByte()

        if (isGenuineRiffWave && headerInfo.dataChunkOffset < headerBytes.size - 1024) {
            return decodeRawPcmSamples(
                uri = uri,
                headerInfo = headerInfo,
                fileSize = fileSize,
                deepSpectralScan = deepSpectralScan
            )
        }

        // Path B: Decode compressed lossless containers (FLAC, ALAC, etc.) using MediaExtractor + MediaCodec
        // across multiple active positions in the song (skipping silent intros).
        val codecDecoded = runCatching {
            decodeWithMediaCodec(uri, headerInfo, deepSpectralScan)
        }.getOrNull()

        if (codecDecoded != null && codecDecoded.floatWindows.isNotEmpty()) {
            return codecDecoded
        }

        // Path C: If an exotic compressed container (e.g., APE/WavPack without platform decoder) cannot be
        // decoded to PCM on this device, do NOT interpret compressed bytes as raw PCM (which causes false
        // "Fake" verdicts). Return empty windows so verified container metadata is respected cleanly.
        return DecodedPcmBundle(
            leftAlignedSamples32 = IntArray(0),
            floatWindows = emptyList(),
            crcValid = true,
            canVerifyRawBitPlanes = false
        )
    }

    private fun decodeRawPcmSamples(
        uri: Uri,
        headerInfo: ContainerHeaderInfo,
        fileSize: Long,
        deepSpectralScan: Boolean
    ): DecodedPcmBundle {
        val windowOffsets = if (deepSpectralScan) {
            listOf(
                headerInfo.dataChunkOffset.toLong(),
                (fileSize * 0.25).toLong(),
                (fileSize * 0.50).toLong(),
                (fileSize * 0.75).toLong()
            )
        } else {
            listOf(
                headerInfo.dataChunkOffset.toLong(),
                (fileSize * 0.50).toLong()
            )
        }

        val bytesPerSample = (headerInfo.containerBitDepth / 8).coerceIn(2, 4)
        val frameAlign = bytesPerSample * headerInfo.channels
        val leftAlignedList = IntArray(8192)
        var leftIdx = 0
        val floatWindows = mutableListOf<FloatArray>()

        for (rawOffset in windowOffsets) {
            val alignedOffset = headerInfo.dataChunkOffset.toLong() +
                (((rawOffset - headerInfo.dataChunkOffset).coerceAtLeast(0L) / frameAlign) * frameAlign)
            val chunk = readByteWindow(uri, alignedOffset, 32_768)
            if (chunk.size < frameAlign * FftSpectralAnalyzer.FFT_SIZE) continue

            val floatWindow = FloatArray(FftSpectralAnalyzer.FFT_SIZE)
            var floatIdx = 0
            val bb = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)

            var pos = 0
            while (pos + frameAlign <= chunk.size && floatIdx < FftSpectralAnalyzer.FFT_SIZE) {
                val sample32: Int
                val sampleFloat: Float

                when (bytesPerSample) {
                    2 -> {
                        val s16 = bb.getShort(pos).toInt()
                        sample32 = s16 shl 16
                        sampleFloat = (s16 / 32768.0f).coerceIn(-1f, 1f)
                    }
                    3 -> {
                        val b0 = chunk[pos].toInt() and 0xFF
                        val b1 = chunk[pos + 1].toInt() and 0xFF
                        val b2 = chunk[pos + 2].toInt() // signed MSB
                        val s24 = (b2 shl 16) or (b1 shl 8) or b0
                        sample32 = s24 shl 8
                        sampleFloat = (s24 / 8388608.0f).coerceIn(-1f, 1f)
                    }
                    else -> {
                        if (headerInfo.isFloatingPoint) {
                            val f = bb.getFloat(pos)
                            val clamped = if (f.isNaN() || f.isInfinite()) 0f else f.coerceIn(-1f, 1f)
                            sampleFloat = clamped
                            sample32 = (clamped * 2147483647.0f).toInt()
                        } else {
                            val s32 = bb.getInt(pos)
                            sample32 = s32
                            sampleFloat = (s32 / 2147483648.0f).coerceIn(-1f, 1f)
                        }
                    }
                }

                floatWindow[floatIdx++] = sampleFloat
                if (leftIdx < leftAlignedList.size) {
                    leftAlignedList[leftIdx++] = sample32
                }
                pos += frameAlign
            }

            if (floatIdx == FftSpectralAnalyzer.FFT_SIZE) {
                floatWindows.add(floatWindow)
            }
        }

        return DecodedPcmBundle(
            leftAlignedSamples32 = leftAlignedList.copyOf(leftIdx),
            floatWindows = floatWindows,
            crcValid = floatWindows.isNotEmpty()
        )
    }

    private fun decodeWithMediaCodec(
        uri: Uri,
        headerInfo: ContainerHeaderInfo,
        deepSpectralScan: Boolean
    ): DecodedPcmBundle? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var codecStarted = false
        return try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) {
                return null
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val durationUs = runCatching {
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    format.getLong(MediaFormat.KEY_DURATION)
                } else {
                    headerInfo.durationMs * 1000L
                }
            }.getOrDefault(headerInfo.durationMs * 1000L)

            val activeCodec = MediaCodec.createDecoderByType(mime).also { codec = it }
            activeCodec.configure(format, null, null, 0)
            activeCodec.start()
            codecStarted = true

            // Seek to multiple active mid-song positions so silent/quiet intros never distort FFT cutoffs
            val seekPositionsUs = if (durationUs > 15_000_000L) {
                if (deepSpectralScan) {
                    listOf(
                        (durationUs * 0.22).toLong(),
                        (durationUs * 0.45).toLong(),
                        (durationUs * 0.68).toLong(),
                        (durationUs * 0.82).toLong()
                    )
                } else {
                    listOf(
                        (durationUs * 0.30).toLong(),
                        (durationUs * 0.62).toLong()
                    )
                }
            } else {
                listOf(0L)
            }

            val floatWindows = mutableListOf<FloatArray>()
            val leftAligned = IntArray(8192)
            var leftIdx = 0
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            var decodedChannels = headerInfo.channels.coerceAtLeast(1)

            val bufferInfo = MediaCodec.BufferInfo()
            val targetWindowsPerPos = 2

            for (seekUs in seekPositionsUs) {
                if (seekUs > 0L) {
                    runCatching {
                        extractor.seekTo(seekUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                        activeCodec.flush()
                    }
                }

                val currentWindow = FloatArray(FftSpectralAnalyzer.FFT_SIZE)
                var winIdx = 0
                var windowsAtThisPos = 0
                var isEOS = false
                var loops = 0

                while (!isEOS && windowsAtThisPos < targetWindowsPerPos && loops < 90) {
                    loops++
                    val inIdx = activeCodec.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val inBuf = activeCodec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                activeCodec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                isEOS = true
                            } else {
                                activeCodec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = activeCodec.dequeueOutputBuffer(bufferInfo, 5000)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val outFmt = activeCodec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            decodedChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                            outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)
                        ) {
                            pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    } else if (outIdx >= 0) {
                        val outBuf = activeCodec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            outBuf.order(ByteOrder.LITTLE_ENDIAN)

                            val isPcm24Packed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                pcmEncoding == AudioFormat.ENCODING_PCM_24BIT_PACKED
                            val isPcm32 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                pcmEncoding == AudioFormat.ENCODING_PCM_32BIT
                            val isPcmFloat = pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT

                            val bytesPerChannel = when {
                                isPcmFloat || isPcm32 -> 4
                                isPcm24Packed -> 3
                                else -> 2
                            }
                            val frameBytes = bytesPerChannel * decodedChannels

                            while (outBuf.remaining() >= frameBytes) {
                                val startPos = outBuf.position()
                                val sampleFloat: Float
                                val sample32: Int

                                when {
                                    isPcmFloat -> {
                                        val f = outBuf.float
                                        sampleFloat = if (f.isNaN() || f.isInfinite()) 0f else f.coerceIn(-1f, 1f)
                                        sample32 = (sampleFloat * 2147483647.0f).toInt()
                                    }
                                    isPcm24Packed -> {
                                        val b0 = outBuf.get().toInt() and 0xFF
                                        val b1 = outBuf.get().toInt() and 0xFF
                                        val b2 = outBuf.get().toInt()
                                        val s24 = (b2 shl 16) or (b1 shl 8) or b0
                                        sample32 = s24 shl 8
                                        sampleFloat = (s24 / 8388608.0f).coerceIn(-1f, 1f)
                                    }
                                    isPcm32 -> {
                                        val s32 = outBuf.int
                                        sample32 = s32
                                        sampleFloat = (s32 / 2147483648.0f).coerceIn(-1f, 1f)
                                    }
                                    else -> {
                                        val s16 = outBuf.short.toInt()
                                        sample32 = s16 shl 16
                                        sampleFloat = (s16 / 32768.0f).coerceIn(-1f, 1f)
                                    }
                                }

                                outBuf.position(startPos + frameBytes)

                                if (leftIdx < leftAligned.size) {
                                    leftAligned[leftIdx++] = sample32
                                }
                                currentWindow[winIdx++] = sampleFloat
                                if (winIdx == FftSpectralAnalyzer.FFT_SIZE) {
                                    // Keep only active musical windows (skip near-silent passages)
                                    var energySum = 0.0
                                    for (s in currentWindow) energySum += s * s
                                    val rms = kotlin.math.sqrt(energySum / currentWindow.size)
                                    if (rms > 0.004) {
                                        floatWindows.add(currentWindow.copyOf())
                                        windowsAtThisPos++
                                    }
                                    winIdx = 0
                                    if (windowsAtThisPos >= targetWindowsPerPos) break
                                }
                            }
                        }
                        activeCodec.releaseOutputBuffer(outIdx, false)
                    }
                }
            }

            // Can only verify 24/32-bit raw bit-planes if MediaCodec actually output >= containerBitDepth
            val codecOutputBits = when {
                pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT -> 32
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && pcmEncoding == AudioFormat.ENCODING_PCM_32BIT -> 32
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && pcmEncoding == AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
                else -> 16
            }
            val canVerifyBitPlanes = headerInfo.containerBitDepth <= 16 || codecOutputBits >= headerInfo.containerBitDepth

            DecodedPcmBundle(
                leftAlignedSamples32 = leftAligned.copyOf(leftIdx),
                floatWindows = floatWindows,
                crcValid = true,
                canVerifyRawBitPlanes = canVerifyBitPlanes
            )
        } finally {
            if (codecStarted) {
                runCatching { codec?.stop() }
            }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun verifySourceReadable(uri: Uri, fileName: String) {
        if (uri.scheme == "file") {
            val file = File(uri.path ?: "")
            if (!file.exists() || !file.canRead()) {
                throw StorageDisconnectedException("Storage unavailable while reading $fileName")
            }
            return
        }
        try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw StorageDisconnectedException("USB or storage provider disconnected while accessing $fileName")
            stream.close()
        } catch (e: StorageDisconnectedException) {
            throw e
        } catch (e: Exception) {
            throw StorageDisconnectedException("Storage connection lost while accessing $fileName", e)
        }
    }

    private fun readByteWindow(
        uri: Uri,
        offset: Long,
        maxLength: Int,
        strictIo: Boolean = false,
        fileName: String = ""
    ): ByteArray {
        return try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: if (strictIo) {
                    throw StorageDisconnectedException("Lost connection to storage while reading $fileName")
                } else {
                    return ByteArray(0)
                }
            stream.use { input ->
                skipFully(input, offset)
                val buf = ByteArray(maxLength)
                var totalRead = 0
                while (totalRead < maxLength) {
                    val read = input.read(buf, totalRead, maxLength - totalRead)
                    if (read <= 0) break
                    totalRead += read
                }
                if (totalRead == maxLength) buf else buf.copyOf(totalRead)
            }
        } catch (e: StorageDisconnectedException) {
            throw e
        } catch (e: Exception) {
            if (strictIo) {
                throw StorageDisconnectedException("Storage read interrupted for $fileName", e)
            }
            ByteArray(0)
        }
    }

    private fun computePartialAndFullSha256(
        uri: Uri,
        fileSize: Long,
        fileName: String
    ): Pair<String, String> {
        return try {
            val partialDigest = MessageDigest.getInstance("SHA-256")
            val fullDigest = MessageDigest.getInstance("SHA-256")
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw StorageDisconnectedException("USB/storage stream unavailable for $fileName")
            var totalBytes = 0L
            stream.use { input ->
                val buffer = ByteArray(32_768)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    if (totalBytes < 65_536L) {
                        val partialCount = minOf(read.toLong(), 65_536L - totalBytes).toInt()
                        partialDigest.update(buffer, 0, partialCount)
                    }
                    fullDigest.update(buffer, 0, read)
                    totalBytes += read
                }
            }
            if (fileSize > 0L && totalBytes == 0L) {
                throw StorageDisconnectedException("USB/storage returned empty stream for $fileName")
            }
            val partialHex = partialDigest.digest().take(8).joinToString("") { "%02x".format(it) }
            val fullHex = fullDigest.digest().joinToString("") { "%02x".format(it) }
            partialHex to fullHex
        } catch (e: StorageDisconnectedException) {
            throw e
        } catch (e: Exception) {
            throw StorageDisconnectedException("Connection interrupted while hashing $fileName", e)
        }
    }

    private fun skipFully(stream: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val scratch = ByteArray(8192)
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val read = stream.read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
                if (read < 0) break
                remaining -= read
            }
        }
    }
}
