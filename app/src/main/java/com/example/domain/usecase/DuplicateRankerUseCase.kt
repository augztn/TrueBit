package com.example.domain.usecase

import com.example.domain.model.AudioCodec
import com.example.domain.model.AudioTrack
import com.example.domain.model.AuthenticityVerdict
import com.example.domain.model.DuplicateGroup
import com.example.domain.model.DuplicateMatchType
import com.example.domain.model.DuplicateSensitivity
import com.example.domain.model.RankedTrackItem
import com.example.dsp.SpectrogramQualityRank
import com.example.dsp.SpectrogramReportAnalyzer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Multi-stage Duplicate Finder & Master Quality Ranker.
 *
 * Improvements:
 * - Disjoint-Set (Union-Find) transitive clustering so A~B and B~C merge into a single group.
 * - Configurable sensitivity modes (STRICT / BALANCED / BROAD).
 * - Smart tag + filename normalization (strips track numbers, copy suffixes, format tags, feat. suffixes).
 * - Unknown-artist fallback (matches untagged WAV/AIFF files by filename + acoustic fingerprint).
 * - Distinct version guard (avoids falsely merging Live / Acoustic / Remix / Instrumental editions).
 * - User manual Master override support alongside automatic Master quality ranking.
 */
class DuplicateRankerUseCase {

    private val distinctVersionTokens = listOf(
        "live", "acoustic", "remix", "instrumental", "karaoke",
        "acapella", "a capella", "demo", "radio edit", "unplugged", "orchestral"
    )

    fun buildDuplicateGroups(
        tracks: List<AudioTrack>,
        manualSelectionOverrides: Map<String, Boolean> = emptyMap(),
        sensitivity: DuplicateSensitivity = DuplicateSensitivity.BALANCED,
        manualMasterOverrides: Map<String, String> = emptyMap()
    ): List<DuplicateGroup> {
        val activeTracks = tracks.filter { !it.isQuarantined }
        if (activeTracks.size < 2) return emptyList()

        val n = activeTracks.size
        val parent = IntArray(n) { it }

        fun find(x: Int): Int {
            var cur = x
            while (parent[cur] != cur) {
                parent[cur] = parent[parent[cur]]
                cur = parent[cur]
            }
            return cur
        }

        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }

        // Precompute normalized metadata once for O(N^2) efficiency
        val normalizedTitles = Array(n) { i ->
            val t = normalizeTag(activeTracks[i].title)
            if (t.isNotBlank()) t else normalizeFilename(activeTracks[i].fileName)
        }
        val normalizedArtists = Array(n) { i -> normalizeArtist(activeTracks[i].artist) }
        val versionTags = Array(n) { i -> extractVersionModifiers(activeTracks[i]) }

        // Stage 1: Exact SHA-256 byte-identical matches (O(N))
        val hashBuckets = HashMap<String, Int>()
        for (i in 0 until n) {
            val track = activeTracks[i]
            if (track.fullSha256.isNotBlank()) {
                val key = "${track.fullSha256}_${track.fileSize}"
                val prevIdx = hashBuckets[key]
                if (prevIdx != null) {
                    union(prevIdx, i)
                } else {
                    hashBuckets[key] = i
                }
            }
        }

        // Stage 2: Transitive Acoustic Fingerprint + Normalized Metadata + ISRC matching
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                if (find(i) == find(j)) continue
                if (areSameSongAcousticallyAndByTag(
                        a = activeTracks[i],
                        b = activeTracks[j],
                        normTitleA = normalizedTitles[i],
                        normTitleB = normalizedTitles[j],
                        normArtistA = normalizedArtists[i],
                        normArtistB = normalizedArtists[j],
                        versionA = versionTags[i],
                        versionB = versionTags[j],
                        sensitivity = sensitivity
                    )
                ) {
                    union(i, j)
                }
            }
        }

        // Gather transitive connected components of size >= 2
        val clusters = LinkedHashMap<Int, MutableList<AudioTrack>>()
        for (i in 0 until n) {
            val root = find(i)
            clusters.getOrPut(root) { mutableListOf() }.add(activeTracks[i])
        }

        return clusters.values
            .filter { it.size > 1 }
            .map { clusterTracks ->
                val stableSignature = clusterTracks
                    .map { it.fileUri }
                    .sorted()
                    .joinToString("|")
                    .hashCode()
                    .toString()
                val groupId = "dup_group_$stableSignature"
                val matchType = classifyClusterMatchType(clusterTracks)
                rankCluster(
                    groupId = groupId,
                    clusterTracks = clusterTracks,
                    matchType = matchType,
                    manualOverrides = manualSelectionOverrides,
                    preferredMasterUri = manualMasterOverrides[groupId]
                )
            }
            .sortedWith(
                compareByDescending<DuplicateGroup> { it.reclaimableBytes }
                    .thenByDescending { it.redundantItems.size }
                    .thenBy { it.canonicalTitle.lowercase() }
            )
    }

    private fun classifyClusterMatchType(cluster: List<AudioTrack>): DuplicateMatchType {
        val allSameHash = cluster.all {
            it.fullSha256.isNotBlank() && it.fullSha256 == cluster.first().fullSha256 && it.fileSize == cluster.first().fileSize
        }
        if (allSameHash) return DuplicateMatchType.EXACT_SHA256

        if (cluster.any { it.verdict == AuthenticityVerdict.FAKE_TRANSCODE }) {
            return DuplicateMatchType.ACOUSTIC_TRANSCODE
        }

        val bitDepths = cluster.map { it.effectiveBitDepth }.distinct()
        val containerDepths = cluster.map { it.containerBitDepth }.distinct()
        if (bitDepths.size > 1 || containerDepths.size > 1 || cluster.any { it.isZeroPadded }) {
            return DuplicateMatchType.ACOUSTIC_BIT_DEPTH
        }
        return DuplicateMatchType.ACOUSTIC_CONTAINER
    }

    private fun rankCluster(
        groupId: String,
        clusterTracks: List<AudioTrack>,
        matchType: DuplicateMatchType,
        manualOverrides: Map<String, Boolean>,
        preferredMasterUri: String?
    ): DuplicateGroup {
        val scored = clusterTracks.map { track ->
            track to computeMasterScore(track)
        }.sortedByDescending { it.second }

        val masterPair = if (preferredMasterUri != null) {
            scored.firstOrNull { it.first.fileUri == preferredMasterUri } ?: scored.first()
        } else {
            scored.first()
        }

        val masterTrack = masterPair.first
        val masterScore = masterPair.second
        val isManualMaster = preferredMasterUri != null && preferredMasterUri == masterTrack.fileUri

        val masterRanked = RankedTrackItem(
            track = masterTrack,
            isMaster = true,
            masterScore = masterScore,
            downgradeReason = if (isManualMaster) {
                "Pinned Master (${masterTrack.effectiveBitDepth}-bit / ${masterTrack.sampleRateSummary})"
            } else {
                "Best Master (${masterTrack.effectiveBitDepth}-bit / ${masterTrack.sampleRateSummary})"
            },
            selectedForDeletion = false
        )

        val redundantItems = scored
            .filter { it.first.fileUri != masterTrack.fileUri }
            .map { (track, score) ->
                val reason = explainDowngradeReason(master = masterTrack, candidate = track)
                val isSelected = manualOverrides[track.fileUri] ?: true
                RankedTrackItem(
                    track = track,
                    isMaster = false,
                    masterScore = score,
                    downgradeReason = reason,
                    selectedForDeletion = isSelected
                )
            }

        val avgSimilarity = redundantItems.map { item ->
            if (item.track.fullSha256.isNotBlank() && item.track.fullSha256 == masterTrack.fullSha256) {
                100
            } else {
                (cosineSimilarity(masterTrack.acousticFingerprint, item.track.acousticFingerprint) * 100f)
                    .toInt()
                    .coerceIn(78, 100)
            }
        }.average().toInt().coerceIn(80, 100)

        return DuplicateGroup(
            groupId = groupId,
            canonicalTitle = masterTrack.title,
            canonicalArtist = masterTrack.artist,
            matchType = matchType,
            similarityPercent = if (matchType == DuplicateMatchType.EXACT_SHA256) 100 else avgSimilarity,
            masterItem = masterRanked,
            redundantItems = redundantItems
        )
    }

    /**
     * Master Selection Hierarchy (Spectrogram Authenticity Quality Ranking):
     * 1. True DSD with visible ultrasonic noise shaping
     * 2. Genuine hi-res PCM (verified extended bandwidth >20 kHz)
     * 3. Clean CD-quality PCM (and vintage analog-era lossless masters)
     * 4. Filtered DSD / PCM-limited hi-res (~20 kHz clean low-pass)
     * 5. Upsampled (fake hi-res)
     * 6. Lossy transcodes (MP3/AAC wrapped in lossless container)
     *
     * Note: Frequency/spectral authenticity takes strict priority; bit-depth is never used to
     * downgrade authenticity and acts only as a secondary tie-breaker within the same spectral tier.
     */
    fun computeMasterScore(track: AudioTrack): Int {
        val report = SpectrogramReportAnalyzer.analyzeTrack(track)
        var score = when (report.qualityRank) {
            SpectrogramQualityRank.TRUE_DSD_NOISE_SHAPED -> 60_000
            SpectrogramQualityRank.GENUINE_HI_RES_PCM -> 50_000
            SpectrogramQualityRank.CLEAN_CD_QUALITY_PCM -> 40_000
            SpectrogramQualityRank.FILTERED_DSD_OR_PCM_LIMITED -> 30_000
            SpectrogramQualityRank.UPSAMPLED_FAKE_HI_RES -> 18_000
            SpectrogramQualityRank.LOSSY_TRANSCODE -> 5_000
        }

        // Tie-breaker 1: Verified Effective Sample Rate (only credited if not upsampled)
        val creditedSampleRate = if (report.qualityRank == SpectrogramQualityRank.UPSAMPLED_FAKE_HI_RES) {
            44_100
        } else {
            track.effectiveSampleRateHz
        }
        score += (creditedSampleRate / 50)

        // Tie-breaker 2: Integrity, Authenticity Score, Metadata & Codec Tagging Support
        if (track.crcVerified) score += 800
        score += track.authenticityScore * 5
        if (track.hasEmbeddedArtwork) score += 250
        if (track.isrc.isNotBlank()) score += 150
        score += (track.bitrateKbps / 20).coerceAtMost(400)

        // Tie-breaker 3: Container format preference when spectral quality is identical
        score += when (track.codec) {
            AudioCodec.FLAC -> 120
            AudioCodec.WAVPACK -> 100
            AudioCodec.ALAC -> 95
            AudioCodec.AIFF -> 80
            AudioCodec.WAV -> 75
            AudioCodec.APE -> 70
        }

        return score
    }

    private fun explainDowngradeReason(master: AudioTrack, candidate: AudioTrack): String {
        if (candidate.fullSha256.isNotBlank() && candidate.fullSha256 == master.fullSha256) {
            return "Exact Byte Copy (SHA-256)"
        }
        val masterRank = SpectrogramReportAnalyzer.analyzeTrack(master).qualityRank
        val candidateRank = SpectrogramReportAnalyzer.analyzeTrack(candidate).qualityRank

        if (candidateRank == SpectrogramQualityRank.LOSSY_TRANSCODE) {
            return "Rank #6 · Lossy Transcode (${candidate.spectralCutoffHz / 1000f} kHz cutoff)"
        }
        if (candidateRank == SpectrogramQualityRank.UPSAMPLED_FAKE_HI_RES) {
            return "Rank #5 · Fake Hi-Res (Upsampled ${candidate.sampleRateHz / 1000} kHz)"
        }
        if (candidateRank.rankNumber > masterRank.rankNumber) {
            return "${candidateRank.shortLabel} vs ${masterRank.shortLabel}"
        }
        if (candidate.effectiveSampleRateHz < master.effectiveSampleRateHz) {
            return "Lower Sample Rate (${candidate.sampleRateSummary})"
        }
        if (!candidate.hasEmbeddedArtwork && master.hasEmbeddedArtwork) {
            return "Missing Cover Art / Tags"
        }
        return "Redundant ${candidate.codec.label} Copy"
    }

    fun areSameSongAcousticallyAndByTag(
        a: AudioTrack,
        b: AudioTrack,
        sensitivity: DuplicateSensitivity = DuplicateSensitivity.BALANCED
    ): Boolean {
        return areSameSongAcousticallyAndByTag(
            a = a,
            b = b,
            normTitleA = normalizeTag(a.title).ifBlank { normalizeFilename(a.fileName) },
            normTitleB = normalizeTag(b.title).ifBlank { normalizeFilename(b.fileName) },
            normArtistA = normalizeArtist(a.artist),
            normArtistB = normalizeArtist(b.artist),
            versionA = extractVersionModifiers(a),
            versionB = extractVersionModifiers(b),
            sensitivity = sensitivity
        )
    }

    private fun areSameSongAcousticallyAndByTag(
        a: AudioTrack,
        b: AudioTrack,
        normTitleA: String,
        normTitleB: String,
        normArtistA: String,
        normArtistB: String,
        versionA: Set<String>,
        versionB: Set<String>,
        sensitivity: DuplicateSensitivity
    ): Boolean {
        if (a.fullSha256.isNotBlank() && a.fullSha256 == b.fullSha256) return true

        val maxDurationDiffMs = when (sensitivity) {
            DuplicateSensitivity.STRICT -> 1200L
            DuplicateSensitivity.BALANCED -> 2500L
            DuplicateSensitivity.BROAD -> 4500L
        }
        val durationDiffMs = abs(a.durationMs - b.durationMs)
        if (durationDiffMs > maxDurationDiffMs) return false

        val acousticSim = cosineSimilarity(a.acousticFingerprint, b.acousticFingerprint)

        // Protect genuinely distinct editions (Live vs Studio, Remix vs Original) unless acoustically near-identical
        if (versionA != versionB && acousticSim < 0.97f) return false

        // Strong ISRC match
        val isrcMatches = a.isrc.isNotBlank() && a.isrc.equals(b.isrc, ignoreCase = true)
        if (isrcMatches && acousticSim >= 0.80f) return true

        val titleSim = max(
            levenshteinSimilarity(normTitleA, normTitleB),
            tokenOverlapSimilarity(normTitleA, normTitleB)
        )

        val unknownArtist = normArtistA.isBlank() || normArtistB.isBlank() ||
            normArtistA == "unknown" || normArtistB == "unknown" ||
            normArtistA == "various" || normArtistB == "various"
        val artistSim = if (unknownArtist) 0.82f else levenshteinSimilarity(normArtistA, normArtistB)

        return when (sensitivity) {
            DuplicateSensitivity.STRICT -> {
                (titleSim >= 0.88f && artistSim >= 0.82f && acousticSim >= 0.92f) ||
                    (acousticSim >= 0.98f && titleSim >= 0.72f)
            }
            DuplicateSensitivity.BALANCED -> {
                (titleSim >= 0.76f && artistSim >= 0.72f && acousticSim >= 0.84f) ||
                    (acousticSim >= 0.95f && titleSim >= 0.58f) ||
                    (titleSim >= 0.94f && artistSim >= 0.85f && durationDiffMs <= 1200L && acousticSim >= 0.75f)
            }
            DuplicateSensitivity.BROAD -> {
                (titleSim >= 0.70f && artistSim >= 0.65f && acousticSim >= 0.76f) ||
                    (acousticSim >= 0.91f && titleSim >= 0.45f) ||
                    (titleSim >= 0.88f && durationDiffMs <= 2000L && acousticSim >= 0.70f)
            }
        }
    }

    private fun extractVersionModifiers(track: AudioTrack): Set<String> {
        val combined = "${track.title} ${track.fileName}".lowercase()
        return distinctVersionTokens.filterTo(mutableSetOf()) { token ->
            Regex("\\b${Regex.escape(token)}\\b").containsMatchIn(combined)
        }
    }

    fun normalizeTag(raw: String): String {
        return raw.lowercase()
            .replace(Regex("^\\s*\\d{1,3}[\\s._-]+"), "") // strip leading track numbers: "01 - ", "03. "
            .replace(Regex("\\(.*?\\)|\\[.*?\\]"), " ")   // strip (Remastered), [24-bit], (Copy), (1)
            .replace(Regex("\\b(feat|ft|featuring)\\.?\\s+.*$"), " ")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(
                Regex("\\b(remaster|remastered|master|copy|duplicate|lossless|hi\\s*res|hires|24bit|16bit|32bit|44\\s*1khz|48khz|88\\s*2khz|96khz|192khz|flac|wav|alac|aiff|ape|wv|cd|web|vinyl)\\b"),
                " "
            )
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun normalizeFilename(fileName: String): String {
        val withoutExt = fileName.substringBeforeLast('.')
        return normalizeTag(withoutExt)
    }

    private fun normalizeArtist(raw: String): String {
        val cleaned = raw.lowercase()
            .replace(Regex("\\b(feat|ft|featuring)\\.?\\s+.*$"), " ")
            .replace(Regex("\\b(unknown artist|various artists|artist)\\b"), "unknown")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned.ifBlank { "unknown" }
    }

    private fun tokenOverlapSimilarity(s1: String, s2: String): Float {
        if (s1.isBlank() || s2.isBlank()) return 0f
        val tokensA = s1.split(' ').filter { it.length >= 2 }.toSet()
        val tokensB = s2.split(' ').filter { it.length >= 2 }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return 0f
        val intersection = tokensA.intersect(tokensB).size
        val union = tokensA.union(tokensB).size
        return intersection.toFloat() / union.toFloat()
    }

    fun levenshteinSimilarity(s1: String, s2: String): Float {
        if (s1 == s2) return 1.0f
        if (s1.isEmpty() || s2.isEmpty()) return 0.0f

        val maxLen = max(s1.length, s2.length)
        val dp = IntArray(s2.length + 1) { it }
        for (i in 1..s1.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..s2.length) {
                val temp = dp[j]
                val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + cost)
                prev = temp
            }
        }
        return (1.0f - dp[s2.length].toFloat() / maxLen.toFloat()).coerceIn(0f, 1f)
    }

    fun cosineSimilarity(vecA: List<Float>, vecB: List<Float>): Float {
        if (vecA.isEmpty() || vecB.isEmpty()) return 0f
        val size = min(vecA.size, vecB.size)
        var dot = 0.0
        var magA = 0.0
        var magB = 0.0
        for (i in 0 until size) {
            val a = vecA[i].toDouble()
            val b = vecB[i].toDouble()
            dot += a * b
            magA += a * a
            magB += b * b
        }
        val denom = sqrt(magA) * sqrt(magB)
        return if (denom <= 1e-9) 0f else (dot / denom).toFloat().coerceIn(0f, 1f)
    }
}
