package com.maxrave.simpmusic.extras

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.toTrack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.lastOrNull

private const val MIX_SIZE = 23
private const val MAX_PER_ARTIST = 3

/**
 * Musica Pr: mix inteligente (la lógica de SpotMusic). Toma los relacionados de YouTube y los
 * reordena según tus Me gusta y lo que escuchaste hace poco.
 */
internal suspend fun buildSmartMix(
    videoId: String,
    songRepository: SongRepository,
    analyticsRepository: AnalyticsRepository,
): List<Track> {
    val seed = songRepository.getSongById(videoId).first()?.toTrack() ?: return emptyList()
    val related =
        songRepository.getRelatedData(videoId).lastOrNull()?.data?.first.orEmpty()
    val liked = songRepository.getLikedSongs().first()
    val recentIds =
        analyticsRepository
            .getPlaybackEventsByOffset(0, 40)
            .first()
            .map { it.videoId }
            .distinct()
            .take(20)
    val recent = if (recentIds.isEmpty()) emptyList() else songRepository.getSongsByListVideoId(recentIds).first()

    fun artistCounts(songs: List<SongEntity>) =
        songs.flatMap { it.artistName.orEmpty() }.groupingBy { it.trim().lowercase() }.eachCount()

    val likedArtists = artistCounts(liked)
    val recentArtists = artistCounts(recent)
    val likedIds = liked.mapTo(HashSet()) { it.videoId }
    val justPlayed = recentIds.take(3).toHashSet()

    fun artistOf(track: Track) =
        track.artists
            ?.firstOrNull()
            ?.name
            ?.trim()
            ?.lowercase()
            .orEmpty()

    fun keyOf(track: Track) = track.title.trim().lowercase() to artistOf(track)

    val ranked =
        related
            .filter { it.videoId.isNotBlank() && it.videoId != videoId }
            .distinctBy { it.videoId }
            .mapIndexed { index, track ->
                val artist = artistOf(track)
                var score = -index
                score += (recentArtists[artist] ?: 0).coerceAtMost(2)
                score += (likedArtists[artist] ?: 0).coerceAtMost(2)
                if (track.videoId in likedIds) score += 2
                if (track.videoId in justPlayed) score -= 3
                track to score
            }.sortedByDescending { it.second }
            .map { it.first }

    val seen = hashSetOf(keyOf(seed))
    val perArtist = HashMap<String, Int>()
    val mix = mutableListOf(seed)
    for (track in ranked) {
        if (mix.size >= MIX_SIZE) break
        val artist = artistOf(track)
        if (artist.isNotEmpty() && (perArtist[artist] ?: 0) >= MAX_PER_ARTIST) continue
        if (!seen.add(keyOf(track))) continue
        perArtist[artist] = (perArtist[artist] ?: 0) + 1
        mix += track
    }
    return if (mix.size > 1) mix else emptyList()
}
