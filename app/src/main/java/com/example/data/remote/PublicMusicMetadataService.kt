package com.example.data.remote

import com.example.domain.model.AlbumReleaseType
import com.example.domain.model.EnrichedAlbumMetadata
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Zero-API-Key Public Music Metadata Service.
 * Queries public read-only endpoints with polite rate throttling:
 * 1. iTunes Search API (clean album title, primary genre, release date, total track count, 600px cover art)
 * 2. MusicBrainz Public API (standardized release-group primary/secondary types, original release year, tags;
 *    strictly enforces custom User-Agent header & 1 request/sec throttle)
 * 3. Deezer Public API (cover art fallback, track count, record label/genre & BPM)
 */
class PublicMusicMetadataService {

    companion object {
        private const val USER_AGENT = "TrueBitAudioCleaner/1.0 (https://github.com/truebit-audio)"
        private const val CONNECT_TIMEOUT_MS = 6_000
        private const val READ_TIMEOUT_MS = 6_000
        private const val MUSICBRAINZ_MIN_INTERVAL_MS = 1_100L
    }

    private val mbRateMutex = Mutex()
    private var lastMusicBrainzCallMs = 0L

    suspend fun enrichAlbum(
        albumKey: String,
        albumTitle: String,
        albumArtist: String,
        localTrackCount: Int
    ): EnrichedAlbumMetadata? = withContext(Dispatchers.IO) {
        val cleanAlbum = albumTitle.trim()
        val cleanArtist = albumArtist.takeUnless {
            it.equals("Unknown Artist", ignoreCase = true) || it.equals("Various Artists", ignoreCase = true)
        }?.trim().orEmpty()

        if (cleanAlbum.isBlank()) return@withContext null

        val itunes = runCatching { queryItunes(cleanAlbum, cleanArtist) }.getOrNull()
        val musicBrainz = runCatching { queryMusicBrainz(cleanAlbum, cleanArtist) }.getOrNull()
        val deezer = if (itunes?.coverArtUrl.isNullOrBlank() || itunes?.expectedTrackCount == null) {
            runCatching { queryDeezer(cleanAlbum, cleanArtist) }.getOrNull()
        } else {
            runCatching { queryDeezerBpmAndLabel(cleanAlbum, cleanArtist) }.getOrNull()
        }

        if (itunes == null && musicBrainz == null && deezer == null) {
            return@withContext null
        }

        val sources = buildList {
            if (musicBrainz != null) add("MusicBrainz")
            if (itunes != null) add("iTunes")
            if (deezer != null) add("Deezer")
        }.joinToString(" + ")

        val resolvedYear = listOfNotNull(musicBrainz?.year, itunes?.year, deezer?.year)
            .filter { it in 1920..2030 }
            .minOrNull() // prefer earliest Original Release Year over remaster date

        val resolvedTrackCount = itunes?.expectedTrackCount
            ?: deezer?.expectedTrackCount
            ?: musicBrainz?.expectedTrackCount

        val resolvedReleaseType = musicBrainz?.releaseType
            ?: inferReleaseTypeFromApi(
                albumTitle = itunes?.title ?: cleanAlbum,
                genre = itunes?.genre ?: deezer?.genre.orEmpty(),
                trackCount = resolvedTrackCount ?: localTrackCount
            )

        val resolvedGenre = itunes?.genre?.takeIf { it.isNotBlank() }
            ?: musicBrainz?.genre?.takeIf { it.isNotBlank() }
            ?: deezer?.genre?.takeIf { it.isNotBlank() }
            ?: "Lossless Audio"

        val resolvedCover = itunes?.coverArtUrl?.takeIf { it.isNotBlank() }
            ?: deezer?.coverArtUrl?.takeIf { it.isNotBlank() }

        val resolvedLabel = deezer?.label?.takeIf { it.isNotBlank() }
            ?: itunes?.label?.takeIf { it.isNotBlank() }
            ?: ""

        EnrichedAlbumMetadata(
            albumKey = albumKey,
            canonicalAlbumTitle = itunes?.title?.takeIf { it.isNotBlank() } ?: cleanAlbum,
            albumArtist = itunes?.artist?.takeIf { it.isNotBlank() } ?: albumArtist,
            releaseType = resolvedReleaseType,
            releaseYear = resolvedYear,
            genre = resolvedGenre,
            recordLabel = resolvedLabel,
            expectedTrackCount = resolvedTrackCount,
            coverArtUrl = resolvedCover,
            averageBpm = deezer?.bpm,
            languageHint = itunes?.country ?: "",
            moodTags = listOfNotNull(musicBrainz?.tags, resolvedGenre).joinToString(","),
            sourceApi = sources,
            updatedAtMs = System.currentTimeMillis()
        )
    }

    private data class PartialLookup(
        val title: String? = null,
        val artist: String? = null,
        val releaseType: AlbumReleaseType? = null,
        val year: Int? = null,
        val genre: String? = null,
        val label: String? = null,
        val expectedTrackCount: Int? = null,
        val coverArtUrl: String? = null,
        val bpm: Int? = null,
        val country: String? = null,
        val tags: String? = null
    )

    private fun queryItunes(album: String, artist: String): PartialLookup? {
        val term = URLEncoder.encode(if (artist.isNotBlank()) "$artist $album" else album, "UTF-8")
        val url = "https://itunes.apple.com/search?term=$term&entity=album&limit=3"
        val body = httpGet(url) ?: return null
        val json = JSONObject(body)
        val results = json.optJSONArray("results") ?: return null
        if (results.length() == 0) return null

        val first = results.getJSONObject(0)
        val releaseDate = first.optString("releaseDate")
        val year = releaseDate.take(4).toIntOrNull()
        val art100 = first.optString("artworkUrl100")
        val hiResArt = if (art100.isNotBlank()) art100.replace("100x100bb", "600x600bb") else null
        val trackCount = first.optInt("trackCount", 0).takeIf { it > 0 }

        return PartialLookup(
            title = first.optString("collectionName").takeIf { it.isNotBlank() },
            artist = first.optString("artistName").takeIf { it.isNotBlank() },
            year = year,
            genre = first.optString("primaryGenreName").takeIf { it.isNotBlank() },
            label = first.optString("copyright").take(40).takeIf { it.isNotBlank() },
            expectedTrackCount = trackCount,
            coverArtUrl = hiResArt,
            country = first.optString("country").takeIf { it.isNotBlank() }
        )
    }

    private suspend fun queryMusicBrainz(album: String, artist: String): PartialLookup? {
        // Strictly enforce MusicBrainz 1 call/sec policy
        mbRateMutex.withLock {
            val elapsed = System.currentTimeMillis() - lastMusicBrainzCallMs
            if (elapsed < MUSICBRAINZ_MIN_INTERVAL_MS) {
                delay(MUSICBRAINZ_MIN_INTERVAL_MS - elapsed)
            }
            lastMusicBrainzCallMs = System.currentTimeMillis()
        }

        val lucene = buildString {
            append("releasegroup:\"")
            append(album.replace("\"", ""))
            append("\"")
            if (artist.isNotBlank()) {
                append(" AND artist:\"")
                append(artist.replace("\"", ""))
                append("\"")
            }
        }
        val encoded = URLEncoder.encode(lucene, "UTF-8")
        val url = "https://musicbrainz.org/ws/2/release-group/?query=$encoded&fmt=json&limit=2"
        val body = httpGet(url) ?: return null
        val json = JSONObject(body)
        val groups = json.optJSONArray("release-groups") ?: return null
        if (groups.length() == 0) return null

        val first = groups.getJSONObject(0)
        val primaryType = first.optString("primary-type").lowercase()
        val secondaryArray = first.optJSONArray("secondary-types")
        val secondaryTypes = buildSet {
            if (secondaryArray != null) {
                for (i in 0 until secondaryArray.length()) {
                    add(secondaryArray.optString(i).lowercase())
                }
            }
        }

        val mappedType = when {
            "soundtrack" in secondaryTypes -> AlbumReleaseType.SOUNDTRACK_OST
            "compilation" in secondaryTypes -> AlbumReleaseType.COMPILATION
            "live" in secondaryTypes || "remix" in secondaryTypes -> AlbumReleaseType.LIVE_REMIX
            primaryType == "single" || primaryType == "ep" -> AlbumReleaseType.SINGLE_EP
            primaryType == "album" -> AlbumReleaseType.STUDIO_ALBUM
            else -> null
        }

        val year = first.optString("first-release-date").take(4).toIntOrNull()
        val tagsArray = first.optJSONArray("tags")
        val tagNames = buildList {
            if (tagsArray != null) {
                for (i in 0 until minOf(tagsArray.length(), 5)) {
                    val name = tagsArray.optJSONObject(i)?.optString("name")
                    if (!name.isNullOrBlank()) add(name)
                }
            }
        }

        return PartialLookup(
            title = first.optString("title").takeIf { it.isNotBlank() },
            releaseType = mappedType,
            year = year,
            genre = tagNames.firstOrNull()?.replaceFirstChar { it.uppercase() },
            tags = tagNames.joinToString(",")
        )
    }

    private fun queryDeezer(album: String, artist: String): PartialLookup? {
        val query = URLEncoder.encode(if (artist.isNotBlank()) "$artist $album" else album, "UTF-8")
        val url = "https://api.deezer.com/search/album?q=$query&limit=2"
        val body = httpGet(url) ?: return null
        val json = JSONObject(body)
        val data = json.optJSONArray("data") ?: return null
        if (data.length() == 0) return null

        val first = data.getJSONObject(0)
        val albumId = first.optLong("id", 0L)
        val detail = if (albumId > 0L) runCatching { queryDeezerAlbumDetail(albumId) }.getOrNull() else null

        return PartialLookup(
            title = first.optString("title").takeIf { it.isNotBlank() },
            artist = first.optJSONObject("artist")?.optString("name")?.takeIf { it.isNotBlank() },
            expectedTrackCount = first.optInt("nb_tracks", 0).takeIf { it > 0 },
            coverArtUrl = first.optString("cover_big").takeIf { it.isNotBlank() }
                ?: first.optString("cover_medium").takeIf { it.isNotBlank() },
            year = detail?.year,
            label = detail?.label,
            genre = detail?.genre,
            bpm = detail?.bpm
        )
    }

    private fun queryDeezerBpmAndLabel(album: String, artist: String): PartialLookup? {
        val query = URLEncoder.encode(if (artist.isNotBlank()) "$artist $album" else album, "UTF-8")
        val url = "https://api.deezer.com/search/album?q=$query&limit=1"
        val body = httpGet(url) ?: return null
        val data = JSONObject(body).optJSONArray("data") ?: return null
        if (data.length() == 0) return null
        val albumId = data.getJSONObject(0).optLong("id", 0L)
        if (albumId <= 0L) return null
        return runCatching { queryDeezerAlbumDetail(albumId) }.getOrNull()
    }

    private fun queryDeezerAlbumDetail(albumId: Long): PartialLookup? {
        val body = httpGet("https://api.deezer.com/album/$albumId") ?: return null
        val json = JSONObject(body)
        val year = json.optString("release_date").take(4).toIntOrNull()
        val label = json.optString("label").takeIf { it.isNotBlank() }
        val genres = json.optJSONObject("genres")?.optJSONArray("data")
        val genre = genres?.optJSONObject(0)?.optString("name")?.takeIf { it.isNotBlank() }
        val cover = json.optString("cover_big").takeIf { it.isNotBlank() }
        val trackCount = json.optInt("nb_tracks", 0).takeIf { it > 0 }
        return PartialLookup(
            year = year,
            label = label,
            genre = genre,
            coverArtUrl = cover,
            expectedTrackCount = trackCount
        )
    }

    private fun inferReleaseTypeFromApi(
        albumTitle: String,
        genre: String,
        trackCount: Int
    ): AlbumReleaseType {
        val combined = "$albumTitle $genre".lowercase()
        return when {
            combined.contains("soundtrack") || combined.contains("ost") || combined.contains("motion picture") ||
                combined.contains("score") || combined.contains("anime") -> AlbumReleaseType.SOUNDTRACK_OST
            combined.contains("greatest hits") || combined.contains("best of") ||
                combined.contains("compilation") || combined.contains("anthology") -> AlbumReleaseType.COMPILATION
            combined.contains("live") || combined.contains("unplugged") ||
                combined.contains("remix") -> AlbumReleaseType.LIVE_REMIX
            combined.contains(" - ep") || combined.contains(" - single") || trackCount in 1..6 ->
                AlbumReleaseType.SINGLE_EP
            else -> AlbumReleaseType.STUDIO_ALBUM
        }
    }

    private fun httpGet(urlString: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            if (connection.responseCode in 200..299) {
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
