package com.example.domain.usecase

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
import com.example.domain.model.EnrichedAlbumMetadata

/**
 * Multi-Layered Album Categorization Engine.
 *
 * Groups tracks by Album Artist (normalizing out featured artists and unifying Compilations /
 * Soundtracks under "Various Artists" / Media Title) + Album Title, then classifies each album
 * across 3 orthogonal layers:
 * 1. Primary Structural Category (Studio Albums, Singles & EPs, Compilations, Soundtracks & OST, Live & Remix)
 * 2. Technical Lossless Audio Quality Tier (Hi-Res 24-bit+, CD 16-bit, Upsampled/Padded, Fake/Needs Upgrade)
 * 3. Smart Dynamic Collections (Era/Decade, Language/Region, Mood/Activity, Completeness Status)
 */
class AlbumCategorizerUseCase {

    fun buildCategorizedAlbums(
        tracks: List<AudioTrack>,
        enrichedMap: Map<String, EnrichedAlbumMetadata>
    ): List<CategorizedAlbumBucket> {
        if (tracks.isEmpty()) return emptyList()

        // Group tracks by normalized Album Title first, then inspect artists to avoid featured-artist splits
        val byAlbumTitle = tracks.groupBy { rawTrack ->
            rawTrack.album.ifBlank { "Unsorted Album" }.trim().lowercase()
        }

        return byAlbumTitle.map { (_, albumTracks) ->
            val displayAlbum = albumTracks.first().album.ifBlank { "Unsorted Album" }.trim()
            val primaryArtists = albumTracks
                .map { extractAlbumArtist(it.artist) }
                .filter { it.isNotBlank() }
                .distinct()

            val isMultiArtist = primaryArtists.size >= 3
            val baseAlbumArtist = when {
                isMultiArtist -> "Various Artists"
                primaryArtists.isNotEmpty() -> primaryArtists.first()
                else -> "Unknown Artist"
            }

            val albumKey = buildAlbumKey(displayAlbum, baseAlbumArtist)
            val enriched = enrichedMap[albumKey]

            val finalTitle = enriched?.canonicalAlbumTitle?.takeIf { it.isNotBlank() } ?: displayAlbum
            val finalArtist = if (isMultiArtist) {
                "Various Artists"
            } else {
                enriched?.albumArtist?.takeIf { it.isNotBlank() } ?: baseAlbumArtist
            }

            val uniqueTrackCount = albumTracks.map { it.title.lowercase().trim() }.distinct().size
            val maxTrackNumber = albumTracks.maxOfOrNull { it.trackNumber } ?: 0

            val releaseType = enriched?.releaseType?.takeIf { it != AlbumReleaseType.ALL }
                ?: classifyReleaseTypeLocally(
                    albumTitle = finalTitle,
                    albumArtist = finalArtist,
                    tracks = albumTracks,
                    uniqueTrackCount = uniqueTrackCount,
                    isMultiArtist = isMultiArtist
                )

            val qualityTier = classifyQualityTier(albumTracks)
            val releaseYear = enriched?.releaseYear ?: extractYearFromText(finalTitle, albumTracks)
            val era = AlbumEraFilter.fromYear(releaseYear)
            val language = detectLanguage(finalTitle, finalArtist, albumTracks, enriched)
            val mood = detectMood(finalTitle, albumTracks, enriched)
            val genre = enriched?.genre?.takeIf { it.isNotBlank() }
                ?: inferLocalGenre(releaseType, finalTitle, albumTracks)
            val expectedTrackCount = enriched?.expectedTrackCount
                ?: maxTrackNumber.takeIf { it > uniqueTrackCount && it <= 60 }

            val sanitizedAlbumFolder = finalTitle
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .trim()
                .ifBlank { "Unsorted Album" }
            val yearPrefix = releaseYear?.let { " ($it)" }.orEmpty()
            val folderPath = "${releaseType.folderGroup}/$sanitizedAlbumFolder$yearPrefix"

            CategorizedAlbumBucket(
                bucketId = "${releaseType.name}_$albumKey",
                albumKey = albumKey,
                title = finalTitle,
                albumArtist = finalArtist,
                releaseType = releaseType,
                qualityTier = qualityTier,
                releaseYear = releaseYear,
                era = era,
                language = language,
                mood = mood,
                genre = genre,
                recordLabel = enriched?.recordLabel.orEmpty(),
                coverArtUrl = enriched?.coverArtUrl,
                averageBpm = enriched?.averageBpm,
                expectedTrackCount = expectedTrackCount,
                metadataSource = enriched?.sourceApi ?: "Local Tags",
                targetFolderPath = folderPath,
                tracks = albumTracks.sortedWith(
                    compareBy<AudioTrack> { it.trackNumber }.thenBy { it.title.lowercase() }
                )
            )
        }.sortedWith(
            compareByDescending<CategorizedAlbumBucket> { it.unorganizedCount > 0 }
                .thenBy { it.releaseType.ordinal }
                .thenBy { it.title.lowercase() }
        )
    }

    fun applySmartFilters(
        buckets: List<CategorizedAlbumBucket>,
        filters: AlbumSmartFilterState
    ): List<CategorizedAlbumBucket> {
        return buckets.filter { bucket ->
            (filters.releaseType == AlbumReleaseType.ALL || bucket.releaseType == filters.releaseType) &&
                (filters.qualityTier == AudioQualityTier.ALL || bucket.qualityTier == filters.qualityTier) &&
                (filters.era == AlbumEraFilter.ALL || bucket.era == filters.era) &&
                (filters.language == AlbumLanguage.ALL || bucket.language == filters.language) &&
                (filters.mood == AlbumMood.ALL || bucket.mood == filters.mood) &&
                when (filters.completeness) {
                    AlbumCompletenessFilter.ALL -> true
                    AlbumCompletenessFilter.COMPLETE -> bucket.isComplete
                    AlbumCompletenessFilter.INCOMPLETE -> !bucket.isComplete
                }
        }
    }

    fun buildAlbumKey(albumTitle: String, albumArtist: String): String {
        val normAlbum = albumTitle.lowercase().replace(Regex("[^a-z0-9]"), "")
        val normArtist = extractAlbumArtist(albumArtist).lowercase().replace(Regex("[^a-z0-9]"), "")
        return "${normArtist}_$normAlbum"
    }

    /**
     * Extracts clean Album Artist by stripping featured collaborators ("feat.", "ft.", "&", ",")
     * so featured tracks never split one album into multiple artist folders.
     */
    fun extractAlbumArtist(rawArtist: String): String {
        val cleaned = rawArtist
            .replace(Regex("\\s*(feat\\.?|ft\\.?|featuring|with)\\s+.*$", RegexOption.IGNORE_CASE), "")
            .trim()
        return cleaned.ifBlank { "Unknown Artist" }
    }

    private fun classifyReleaseTypeLocally(
        albumTitle: String,
        albumArtist: String,
        tracks: List<AudioTrack>,
        uniqueTrackCount: Int,
        isMultiArtist: Boolean
    ): AlbumReleaseType {
        val combined = buildString {
            append(albumTitle.lowercase())
            append(' ')
            append(albumArtist.lowercase())
            tracks.take(4).forEach {
                append(' ')
                append(it.title.lowercase())
                append(' ')
                append(it.fileName.lowercase())
            }
        }

        val ostKeywords = listOf(
            "ost", "soundtrack", "motion picture", "original score", "movie", "film",
            "cinema", "anime", "game score", "theme", "overture", "interstellar", "dune", "inception"
        )
        if (ostKeywords.any { combined.contains(it) }) {
            return AlbumReleaseType.SOUNDTRACK_OST
        }

        val liveRemixKeywords = listOf(
            "live at", "live in", "(live)", "[live]", "unplugged", "concert",
            "remix", "remixes", "acoustic session", "mtv unplugged"
        )
        if (liveRemixKeywords.any { combined.contains(it) }) {
            return AlbumReleaseType.LIVE_REMIX
        }

        val compilationKeywords = listOf(
            "greatest hits", "best of", "anthology", "essential", "collection",
            "compilation", "various artists", "hits of", "top 20", "retrospective"
        )
        if (isMultiArtist || compilationKeywords.any { combined.contains(it) }) {
            return AlbumReleaseType.COMPILATION
        }

        if (combined.contains(" - ep") || combined.contains(" ep") || combined.contains("single") || uniqueTrackCount in 1..4) {
            return AlbumReleaseType.SINGLE_EP
        }

        return AlbumReleaseType.STUDIO_ALBUM
    }

    private fun classifyQualityTier(tracks: List<AudioTrack>): AudioQualityTier {
        val hasTrueHiRes = tracks.any {
            it.verdict == AuthenticityVerdict.TRUE_LOSSLESS &&
                !it.isZeroPadded &&
                (it.effectiveBitDepth >= 24 || (it.sampleRateHz >= 88_200 && it.hasUltrasonicEnergy))
        }
        if (hasTrueHiRes) return AudioQualityTier.HI_RES_LOSSLESS

        val hasTrueCd = tracks.any {
            it.verdict == AuthenticityVerdict.TRUE_LOSSLESS && !it.isZeroPadded
        }
        if (hasTrueCd) return AudioQualityTier.CD_LOSSLESS

        val hasUpsampledOrPadded = tracks.any {
            it.verdict == AuthenticityVerdict.UPSAMPLED || it.isZeroPadded
        }
        if (hasUpsampledOrPadded) return AudioQualityTier.UPSAMPLED_PADDED

        return AudioQualityTier.NEEDS_UPGRADE
    }

    private fun extractYearFromText(albumTitle: String, tracks: List<AudioTrack>): Int? {
        val regex = Regex("\\b(19[5-9]\\d|20[0-2]\\d)\\b")
        regex.find(albumTitle)?.value?.toIntOrNull()?.let { return it }
        for (track in tracks) {
            regex.find(track.fileName)?.value?.toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun detectLanguage(
        title: String,
        artist: String,
        tracks: List<AudioTrack>,
        enriched: EnrichedAlbumMetadata?
    ): AlbumLanguage {
        val blob = buildString {
            append(title).append(' ').append(artist).append(' ')
            tracks.take(4).forEach { append(it.title).append(' ').append(it.fileName).append(' ') }
            if (enriched != null) append(enriched.genre).append(' ').append(enriched.moodTags)
        }

        // Check Unicode script ranges first
        if (blob.any { it in '\u0D00'..'\u0D7F' }) return AlbumLanguage.MALAYALAM
        if (blob.any { it in '\u0B80'..'\u0BFF' }) return AlbumLanguage.TAMIL
        if (blob.any { it in '\u0900'..'\u097F' }) return AlbumLanguage.HINDI

        val lower = blob.lowercase()
        val malayalamHints = listOf("malayalam", "mollywood", "sushin", "rex vijayan", "vidyasagar", "premam", "kumbalangi", "aavesham", "manjummel")
        if (malayalamHints.any { lower.contains(it) }) return AlbumLanguage.MALAYALAM

        val tamilHints = listOf("tamil", "kollywood", "anirudh", "ilayaraja", "ilaiyaraaja", "yuvan", "harris jayaraj", "vikram", "kaithi")
        if (tamilHints.any { lower.contains(it) }) return AlbumLanguage.TAMIL

        val hindiHints = listOf("hindi", "bollywood", "arijit", "pritam", "amit trivedi", "shreya ghoshal", "a.r. rahman", "ar rahman")
        if (hindiHints.any { lower.contains(it) }) return AlbumLanguage.HINDI

        if (lower.contains("instrumental") || lower.contains("orchestra") || lower.contains("symphony") ||
            lower.contains("piano") || lower.contains("nocturne") || lower.contains("score")
        ) {
            return AlbumLanguage.INSTRUMENTAL
        }

        return AlbumLanguage.ENGLISH
    }

    private fun detectMood(
        title: String,
        tracks: List<AudioTrack>,
        enriched: EnrichedAlbumMetadata?
    ): AlbumMood {
        val bpm = enriched?.averageBpm
        if (bpm != null) {
            return when {
                bpm >= 122 -> AlbumMood.WORKOUT
                bpm >= 98 -> AlbumMood.FOCUS
                bpm <= 78 -> AlbumMood.LATE_NIGHT
                else -> AlbumMood.CHILL
            }
        }

        val combined = "$title ${enriched?.genre.orEmpty()} ${enriched?.moodTags.orEmpty()}".lowercase()
        return when {
            combined.contains("midnight") || combined.contains("night") || combined.contains("nocturne") ||
                combined.contains("ambient") || combined.contains("jazz") -> AlbumMood.LATE_NIGHT
            combined.contains("rock") || combined.contains("metal") || combined.contains("edm") ||
                combined.contains("dance") || combined.contains("electronic") || combined.contains("workout") -> AlbumMood.WORKOUT
            combined.contains("classical") || combined.contains("score") || combined.contains("soundtrack") ||
                combined.contains("piano") || combined.contains("instrumental") -> AlbumMood.FOCUS
            else -> {
                // Use acoustic dynamic range (DR) as a subtle local mood cue
                val avgDr = tracks.map { it.dynamicRangeDb }.average()
                if (avgDr >= 13.0) AlbumMood.FOCUS else AlbumMood.CHILL
            }
        }
    }

    private fun inferLocalGenre(
        releaseType: AlbumReleaseType,
        title: String,
        tracks: List<AudioTrack>
    ): String {
        val lower = "$title ${tracks.firstOrNull()?.artist.orEmpty()}".lowercase()
        return when {
            releaseType == AlbumReleaseType.SOUNDTRACK_OST -> "Soundtrack"
            lower.contains("jazz") || lower.contains("quartet") -> "Jazz"
            lower.contains("nocturne") || lower.contains("symphony") || lower.contains("piano") -> "Classical"
            lower.contains("electronic") || lower.contains("synth") -> "Electronic"
            lower.contains("acoustic") -> "Acoustic"
            else -> "Lossless Audio"
        }
    }
}
