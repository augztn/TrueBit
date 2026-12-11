package com.example.dsp

import com.example.domain.model.AudioTrack
import com.example.domain.model.AuthenticityVerdict
import java.util.Locale
import kotlin.math.abs

/**
 * 6-Tier Spectrogram Authenticity & Quality Hierarchy:
 * 1. True DSD with visible ultrasonic noise shaping
 * 2. Genuine hi-res PCM
 * 3. Clean CD-quality PCM (including vintage analog-era lossless masters)
 * 4. Filtered DSD / PCM-limited hi-res
 * 5. Upsampled (fake hi-res)
 * 6. Lossy transcodes
 */
enum class SpectrogramQualityRank(
    val rankNumber: Int,
    val shortLabel: String,
    val verdictLine: String
) {
    TRUE_DSD_NOISE_SHAPED(
        rankNumber = 1,
        shortLabel = "Rank #1 · True DSD",
        verdictLine = "Authentic DSD-derived audio"
    ),
    GENUINE_HI_RES_PCM(
        rankNumber = 2,
        shortLabel = "Rank #2 · Genuine Hi-Res PCM",
        verdictLine = "Genuine hi-res PCM source"
    ),
    CLEAN_CD_QUALITY_PCM(
        rankNumber = 3,
        shortLabel = "Rank #3 · Clean CD PCM",
        verdictLine = "Genuine CD-quality source"
    ),
    FILTERED_DSD_OR_PCM_LIMITED(
        rankNumber = 4,
        shortLabel = "Rank #4 · Filtered DSD / PCM-Limited",
        verdictLine = "Filtered DSD behaving like PCM"
    ),
    UPSAMPLED_FAKE_HI_RES(
        rankNumber = 5,
        shortLabel = "Rank #5 · Fake Hi-Res",
        verdictLine = "Fake hi-res (upsampled PCM)"
    ),
    LOSSY_TRANSCODE(
        rankNumber = 6,
        shortLabel = "Rank #6 · Lossy Transcode",
        verdictLine = "Lossy (MP3/AAC) transcoded to lossless"
    )
}

data class SpectrogramAnalysisReport(
    val formatHeader: String,
    val qualityRank: SpectrogramQualityRank,
    val highFreqRegionType: String,
    val ultrasonicStatus: String,
    val isVintageAnalogRollOff: Boolean,
    val isDsdNoiseShaped: Boolean,
    val keyObservations: List<String>,
    val interpretation: String,
    val conclusion: String,
    val finalVerdict: String
) {
    fun toFormattedPlainText(): String = buildString {
        appendLine("Analysis of this spectrogram ($formatHeader):")
        appendLine()
        appendLine("Key observations:")
        keyObservations.forEach { appendLine("- $it") }
        appendLine()
        appendLine("Interpretation:")
        appendLine(interpretation)
        appendLine()
        appendLine("Conclusion:")
        appendLine(conclusion)
        appendLine()
        appendLine("Final verdict:")
        appendLine("$finalVerdict (${qualityRank.shortLabel})")
    }
}

/**
 * Evaluates a scanned AudioTrack's FFT spectrum bins using strict frequency-first spectrogram rules.
 *
 * Critical constraints enforced:
 * - Never assumes hi-res from file format/header alone.
 * - Ignores bit-depth (16-bit, 24-bit, 32-bit float) for authenticity; prioritizes frequency content.
 * - Protects vintage/analog-era recordings with smooth 10-14 kHz roll-off from false lossy verdicts.
 */
object SpectrogramReportAnalyzer {

    fun analyzeTrack(track: AudioTrack): SpectrogramAnalysisReport {
        val sampleRateKhzStr = if (track.sampleRateHz % 1000 == 0) {
            "${track.sampleRateHz / 1000} kHz"
        } else {
            String.format(Locale.US, "%.1f kHz", track.sampleRateHz / 1000f)
        }
        val nyquistHz = (track.sampleRateHz / 2).coerceAtLeast(1)
        val cutoffKhz = track.spectralCutoffHz / 1000f
        val cutoffStr = String.format(Locale.US, "%.1f kHz", cutoffKhz)
        val formatHeader = "${track.codec.label}, $sampleRateKhzStr, ${track.bitrateKbps} kbps"

        val bins = track.spectrumBinsDb
        val metrics = inspectDisplayBins(bins, track.sampleRateHz)

        val profileLower = track.transcodeProfile.lowercase(Locale.US)
        val isDsdNoiseShaped = profileLower.contains("dsd-derived") ||
            (track.sampleRateHz >= 88_200 && metrics.hasRisingUltrasonicNoise)
        val isFilteredDsd = profileLower.contains("filtered dsd")
        val isVintageAnalog = profileLower.contains("analog") || profileLower.contains("vintage") ||
            (track.verdict == AuthenticityVerdict.TRUE_LOSSLESS && cutoffKhz in 9.5f..15.5f && !metrics.hasSharpShelf)

        val qualityRank = when {
            track.verdict == AuthenticityVerdict.FAKE_TRANSCODE ->
                SpectrogramQualityRank.LOSSY_TRANSCODE
            isDsdNoiseShaped ->
                SpectrogramQualityRank.TRUE_DSD_NOISE_SHAPED
            isFilteredDsd ->
                SpectrogramQualityRank.FILTERED_DSD_OR_PCM_LIMITED
            track.verdict == AuthenticityVerdict.UPSAMPLED ->
                SpectrogramQualityRank.UPSAMPLED_FAKE_HI_RES
            track.sampleRateHz > 48_000 && track.hasUltrasonicEnergy && track.spectralCutoffHz > 22_000 ->
                SpectrogramQualityRank.GENUINE_HI_RES_PCM
            else ->
                SpectrogramQualityRank.CLEAN_CD_QUALITY_PCM
        }

        val highFreqRegionType = when {
            isDsdNoiseShaped -> "Smooth rising ultrasonic noise shaping band (>20-25 kHz)"
            qualityRank == SpectrogramQualityRank.LOSSY_TRANSCODE -> "Sharp shelf / blocky upper cutoff into dead void"
            qualityRank == SpectrogramQualityRank.UPSAMPLED_FAKE_HI_RES -> "Empty (void) above ~20-22 kHz"
            qualityRank == SpectrogramQualityRank.FILTERED_DSD_OR_PCM_LIMITED -> "Clean low-pass filter roll-off near ~20 kHz, quiet above"
            qualityRank == SpectrogramQualityRank.GENUINE_HI_RES_PCM -> "Clean extended harmonic energy above 20 kHz"
            isVintageAnalog -> "Smooth gradual natural roll-off (no digital artifacts)"
            else -> "Natural acoustic roll-off near Nyquist without brick-wall shelf"
        }

        val ultrasonicStatus = when {
            track.sampleRateHz <= 48_000 ->
                "Not applicable for $sampleRateKhzStr container (Nyquist limit ${String.format(Locale.US, "%.2f kHz", nyquistHz / 1000f)})"
            isDsdNoiseShaped ->
                "Present — continuous DSD noise-shaping band rising from ~22 kHz toward Nyquist"
            qualityRank == SpectrogramQualityRank.GENUINE_HI_RES_PCM ->
                "Present — meaningful musical/harmonic energy extends above 20 kHz to $cutoffStr"
            qualityRank == SpectrogramQualityRank.FILTERED_DSD_OR_PCM_LIMITED ->
                "Absent — cleanly low-pass filtered around ~20 kHz with no lossy artifacts"
            else ->
                "Absent — ultrasonic region above 22 kHz is empty (noise floor ${String.format(Locale.US, "%.0f dB", metrics.ultrasonicAvgDb)})"
        }

        val harmonicNote = when {
            qualityRank == SpectrogramQualityRank.LOSSY_TRANSCODE ->
                "Harmonic continuity breaks abruptly at $cutoffStr with a steep drop into digital silence."
            isVintageAnalog ->
                "Harmonic density tapers smoothly above ~10-14 kHz with continuous analog noise floor and no digital artifacts."
            isDsdNoiseShaped ->
                "Dense continuous audible spectrum up to 20 kHz transitioning into smooth sigma-delta ultrasonic noise."
            qualityRank == SpectrogramQualityRank.GENUINE_HI_RES_PCM ->
                "Continuous harmonic density from bass through treble with organic extension past 20 kHz."
            else ->
                "Continuous harmonic density across the full audible band up to $cutoffStr with natural top-end taper."
        }

        val observations = listOf(
            "Observed spectral cutoff: $cutoffStr (container Nyquist: ${String.format(Locale.US, "%.2f kHz", nyquistHz / 1000f)}).",
            "Ultrasonic content (>20 kHz): $ultrasonicStatus.",
            "High-frequency region texture: $highFreqRegionType.",
            harmonicNote
        )

        val interpretation = when (qualityRank) {
            SpectrogramQualityRank.TRUE_DSD_NOISE_SHAPED ->
                "A smooth, continuously rising noise band beginning around 20-25 kHz is the defining signature of 1-bit sigma-delta DSD noise shaping converted into a high-rate PCM container. Audible frequencies remain intact with zero lossy encoding artifacts."
            SpectrogramQualityRank.GENUINE_HI_RES_PCM ->
                "Frequency energy continues cleanly past the 20-22 kHz CD boundary without rising DSD noise shaping or an artificial brick-wall shelf. This confirms genuine high-resolution PCM capture/mastering rather than an upsampled CD file."
            SpectrogramQualityRank.CLEAN_CD_QUALITY_PCM -> if (isVintageAnalog) {
                "Upper frequencies taper smoothly around $cutoffStr without a vertical brick-wall shelf or blocky lossy textures. This gradual roll-off is characteristic of vintage tape or analog recording equipment rather than MP3/AAC compression."
            } else {
                "Energy extends cleanly to ~$cutoffStr covering the full audible spectrum with a natural top-end roll-off and no sharp lossy shelf below 20 kHz. Bit-depth header values are ignored for authenticity; spectral evidence confirms clean PCM quality."
            }
            SpectrogramQualityRank.FILTERED_DSD_OR_PCM_LIMITED ->
                "Although stored in a $sampleRateKhzStr container, a clean low-pass filter limits bandwidth around ~20 kHz without ultrasonic noise or lossy artifacts. This behavior matches heavily low-pass filtered DSD or PCM-limited hi-res mastering."
            SpectrogramQualityRank.UPSAMPLED_FAKE_HI_RES ->
                "The container declares a high sample rate ($sampleRateKhzStr), yet meaningful frequency content terminates sharply near ~20-22 kHz leaving the ultrasonic band empty. This indicates a standard 44.1/48 kHz PCM source that was upsampled."
            SpectrogramQualityRank.LOSSY_TRANSCODE -> {
                val originHint = when {
                    track.spectralCutoffHz <= 14_500 -> "low-bitrate MP3/AAC (~12-14 kHz cutoff)"
                    track.spectralCutoffHz <= 17_200 -> "typical high-bitrate MP3 (~16 kHz cutoff)"
                    else -> "high-bitrate 256-320 kbps MP3/AAC (~19.5-20.5 kHz cutoff)"
                }
                "An abrupt vertical cutoff near $cutoffStr followed by a dead high-frequency floor matches a $originHint psychoacoustic encoder, even though the audio is currently wrapped in a ${track.codec.label} container."
            }
        }

        val conclusion = when (qualityRank) {
            SpectrogramQualityRank.TRUE_DSD_NOISE_SHAPED ->
                "Genuine high-resolution audio derived from an authentic DSD master."
            SpectrogramQualityRank.GENUINE_HI_RES_PCM ->
                "Genuine high-resolution PCM audio with verified extended bandwidth."
            SpectrogramQualityRank.CLEAN_CD_QUALITY_PCM -> if (isVintageAnalog) {
                "Genuine lossless transfer of a bandwidth-limited analog/vintage master (not lossy)."
            } else {
                "Genuine lossless CD-quality PCM audio."
            }
            SpectrogramQualityRank.FILTERED_DSD_OR_PCM_LIMITED ->
                "Clean lossless source, but ultrasonically bandwidth-limited (~20 kHz low-pass filtered)."
            SpectrogramQualityRank.UPSAMPLED_FAKE_HI_RES ->
                "Standard PCM audio upsampled into a hi-res container (fake hi-res)."
            SpectrogramQualityRank.LOSSY_TRANSCODE ->
                "Fake lossless — lossy-encoded origin transcoded into ${track.codec.label}."
        }

        val finalVerdict = when {
            qualityRank == SpectrogramQualityRank.LOSSY_TRANSCODE ->
                "Lossy (MP3/AAC) transcoded to ${track.codec.label}"
            qualityRank == SpectrogramQualityRank.CLEAN_CD_QUALITY_PCM && isVintageAnalog ->
                "Genuine lossless (vintage analog-era master)"
            else -> qualityRank.verdictLine
        }

        return SpectrogramAnalysisReport(
            formatHeader = formatHeader,
            qualityRank = qualityRank,
            highFreqRegionType = highFreqRegionType,
            ultrasonicStatus = ultrasonicStatus,
            isVintageAnalogRollOff = isVintageAnalog,
            isDsdNoiseShaped = isDsdNoiseShaped,
            keyObservations = observations,
            interpretation = interpretation,
            conclusion = conclusion,
            finalVerdict = finalVerdict
        )
    }

    private data class DisplayBinMetrics(
        val ultrasonicAvgDb: Float,
        val hasRisingUltrasonicNoise: Boolean,
        val hasSharpShelf: Boolean
    )

    private fun inspectDisplayBins(bins: List<Float>, sampleRateHz: Int): DisplayBinMetrics {
        if (bins.size < 8) {
            return DisplayBinMetrics(
                ultrasonicAvgDb = -95f,
                hasRisingUltrasonicNoise = false,
                hasSharpShelf = false
            )
        }
        val nyquistHz = (sampleRateHz / 2f).coerceAtLeast(1000f)
        val hzPerDisplayBin = nyquistHz / bins.size.toFloat()

        var maxAdjacentDrop = 0f
        for (i in 1 until bins.size) {
            val drop = bins[i - 1] - bins[i]
            if (drop > maxAdjacentDrop) maxAdjacentDrop = drop
        }

        if (sampleRateHz <= 48_000) {
            return DisplayBinMetrics(
                ultrasonicAvgDb = -95f,
                hasRisingUltrasonicNoise = false,
                hasSharpShelf = maxAdjacentDrop >= 22f
            )
        }

        val lowUltraStart = (22_000f / hzPerDisplayBin).toInt().coerceIn(0, bins.lastIndex - 3)
        val lowUltraEnd = (28_000f / hzPerDisplayBin).toInt().coerceIn(lowUltraStart + 1, bins.lastIndex - 2)
        val highUltraStart = (30_000f / hzPerDisplayBin).toInt().coerceIn(lowUltraEnd, bins.lastIndex - 1)
        val highUltraEnd = (minOf(nyquistHz * 0.94f, 46_000f) / hzPerDisplayBin).toInt()
            .coerceIn(highUltraStart, bins.lastIndex)

        val lowAvg = bins.subList(lowUltraStart, lowUltraEnd + 1).average().toFloat()
        val highAvg = bins.subList(highUltraStart, highUltraEnd + 1).average().toFloat()
        val allUltraAvg = bins.subList(lowUltraStart, highUltraEnd + 1).average().toFloat()

        // Smoothness check for DSD noise shaping (low bin-to-bin jitter + rising trend >25 kHz)
        var jitterSum = 0f
        var jitterCount = 0
        for (i in (highUltraStart + 1)..highUltraEnd) {
            jitterSum += abs(bins[i] - bins[i - 1])
            jitterCount++
        }
        val avgJitter = if (jitterCount > 0) jitterSum / jitterCount else 10f
        val hasRisingDsd = (highAvg - lowAvg) >= 5.5f && highAvg > -84f && avgJitter < 4.5f

        return DisplayBinMetrics(
            ultrasonicAvgDb = allUltraAvg,
            hasRisingUltrasonicNoise = hasRisingDsd,
            hasSharpShelf = maxAdjacentDrop >= 22f
        )
    }
}
