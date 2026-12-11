package com.example.domain.model

/**
 * Layer 1: Primary Structural Release Categories.
 */
enum class AlbumReleaseType(val label: String, val shortLabel: String, val folderGroup: String) {
    ALL("All Releases", "All", ""),
    STUDIO_ALBUM("Studio Albums", "Studio", "Studio Albums"),
    SINGLE_EP("Singles & EPs", "Singles & EPs", "Singles & EPs"),
    COMPILATION("Compilations", "Compilations", "Compilations"),
    SOUNDTRACK_OST("Soundtracks & OST", "Soundtracks", "Soundtracks"),
    LIVE_REMIX("Live & Remix", "Live & Remix", "Live & Remix")
}

/**
 * Layer 2: Technical Lossless & Quality Tiers.
 */
enum class AudioQualityTier(val label: String, val shortLabel: String) {
    ALL("All Quality", "All"),
    HI_RES_LOSSLESS("Hi-Res Lossless (24-bit+)", "Hi-Res"),
    CD_LOSSLESS("CD Quality (16-bit)", "CD 16-bit"),
    UPSAMPLED_PADDED("Upsampled / Padded", "Padded"),
    NEEDS_UPGRADE("Fake / Needs Upgrade", "Upgrade")
}

/**
 * Layer 3A: Smart Dynamic Era / Decade Filter.
 */
enum class AlbumEraFilter(val label: String) {
    ALL("All Eras"),
    DECADE_2020S("2020s"),
    DECADE_2010S("2010s"),
    DECADE_2000S("2000s"),
    DECADE_1990S("1990s"),
    CLASSIC("Classic (<1990)");

    companion object {
        fun fromYear(year: Int?): AlbumEraFilter {
            if (year == null || year <= 0) return DECADE_2020S
            return when {
                year >= 2020 -> DECADE_2020S
                year >= 2010 -> DECADE_2010S
                year >= 2000 -> DECADE_2000S
                year >= 1990 -> DECADE_1990S
                else -> CLASSIC
            }
        }
    }
}

/**
 * Layer 3B: Multilingual / Regional Library Filter.
 */
enum class AlbumLanguage(val label: String) {
    ALL("All Languages"),
    ENGLISH("English"),
    MALAYALAM("Malayalam"),
    TAMIL("Tamil"),
    HINDI("Hindi"),
    INSTRUMENTAL("Instrumental / Other")
}

/**
 * Layer 3C: Mood & Activity Smart Collection Filter.
 */
enum class AlbumMood(val label: String) {
    ALL("All Moods"),
    FOCUS("Focus"),
    CHILL("Chill"),
    WORKOUT("Workout"),
    LATE_NIGHT("Late Night")
}

/**
 * Layer 3D: Album Tracklist Completeness Filter.
 */
enum class AlbumCompletenessFilter(val label: String) {
    ALL("All Status"),
    COMPLETE("Complete"),
    INCOMPLETE("Incomplete")
}

/**
 * Cached metadata enriched from zero-key public APIs (MusicBrainz, iTunes Search, Deezer).
 */
data class EnrichedAlbumMetadata(
    val albumKey: String,
    val canonicalAlbumTitle: String,
    val albumArtist: String,
    val releaseType: AlbumReleaseType,
    val releaseYear: Int?,
    val genre: String,
    val recordLabel: String,
    val expectedTrackCount: Int?,
    val coverArtUrl: String?,
    val averageBpm: Int?,
    val languageHint: String,
    val moodTags: String,
    val sourceApi: String,
    val updatedAtMs: Long
)

/**
 * Rich multi-layered album bucket built from Album Artist + Album Title + Release Year,
 * combining local lossless DSP telemetry with optional MusicBrainz / iTunes / Deezer enrichment.
 */
data class CategorizedAlbumBucket(
    val bucketId: String,
    val albumKey: String,
    val title: String,
    val albumArtist: String,
    val releaseType: AlbumReleaseType,
    val qualityTier: AudioQualityTier,
    val releaseYear: Int?,
    val era: AlbumEraFilter,
    val language: AlbumLanguage,
    val mood: AlbumMood,
    val genre: String,
    val recordLabel: String,
    val coverArtUrl: String?,
    val averageBpm: Int?,
    val expectedTrackCount: Int?,
    val metadataSource: String,
    val targetFolderPath: String,
    val tracks: List<AudioTrack>
) {
    val totalSizeBytes: Long
        get() = tracks.sumOf { it.fileSize }

    val unorganizedCount: Int
        get() = tracks.count { !isTrackInTargetFolder(it) }

    val isAllOrganized: Boolean
        get() = tracks.isNotEmpty() && unorganizedCount == 0

    val uniqueSongCount: Int
        get() = tracks.map { it.title.lowercase().trim() }.distinct().size

    val isComplete: Boolean
        get() = when {
            expectedTrackCount != null && expectedTrackCount > 0 -> uniqueSongCount >= expectedTrackCount
            releaseType == AlbumReleaseType.SINGLE_EP -> uniqueSongCount >= 1
            else -> uniqueSongCount >= 6
        }

    val completenessBadgeText: String
        get() = when {
            expectedTrackCount != null && expectedTrackCount > 0 && !isComplete ->
                "$uniqueSongCount/$expectedTrackCount tracks"
            isComplete -> "Complete"
            else -> "Incomplete ($uniqueSongCount)"
        }

    private fun isTrackInTargetFolder(track: AudioTrack): Boolean {
        val cleanTarget = targetFolderPath.trim('/').lowercase()
        val currentPath = track.folderName.replace('\\', '/').trim('/').lowercase()
        val lastSeg = targetFolderPath.substringAfterLast('/').lowercase()
        return currentPath.endsWith(cleanTarget) || currentPath.substringAfterLast('/') == lastSeg
    }
}

data class AlbumSmartFilterState(
    val releaseType: AlbumReleaseType = AlbumReleaseType.ALL,
    val qualityTier: AudioQualityTier = AudioQualityTier.ALL,
    val era: AlbumEraFilter = AlbumEraFilter.ALL,
    val language: AlbumLanguage = AlbumLanguage.ALL,
    val mood: AlbumMood = AlbumMood.ALL,
    val completeness: AlbumCompletenessFilter = AlbumCompletenessFilter.ALL
) {
    val activeDynamicFilterCount: Int
        get() = listOf(
            qualityTier != AudioQualityTier.ALL,
            era != AlbumEraFilter.ALL,
            language != AlbumLanguage.ALL,
            mood != AlbumMood.ALL,
            completeness != AlbumCompletenessFilter.ALL
        ).count { it }
}
