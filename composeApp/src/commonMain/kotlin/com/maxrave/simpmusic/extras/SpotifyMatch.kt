package com.maxrave.simpmusic.extras

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.importdata.ImportData
import com.maxrave.domain.data.model.importdata.ImportPlaylist
import com.maxrave.domain.data.model.importdata.ImportSong
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.domain.utils.trackMatchScore
import kotlinx.serialization.json.Json
import kotlin.math.abs

/** Diferencia de duración, en segundos, con la que sigue siendo la misma grabación. */
private const val SAME_LENGTH = 3

/** Lo mismo cuando el título completo y el artista ya coinciden: hay ediciones con otra entrada o final. */
private const val CLOSE_LENGTH = 10

/** El invitado como lo escribe YouTube Music según el idioma: "(con Daft Punk)", "(feat. Sia)", "(with SZA)". */
private val GUESTS = Regex("""\s*[(\[](?:con|feat\.?|ft\.?|featuring|with)\s+([^()\[\]]+)[)\]]""", RegexOption.IGNORE_CASE)
private val GUEST_SEPARATOR = Regex("""\s*(?:,|&|\s+y\s+|\s+e\s+|\s+and\s+)\s*""", RegexOption.IGNORE_CASE)

private const val ACCENTED = "áàâäãéèêëíìîïóòôöõúùûüñç"
private const val PLAIN = "aaaaaeeeeiiiiooooouuuunc"

private fun plain(text: String): String =
    text.lowercase().map { c -> ACCENTED.indexOf(c).let { if (it >= 0) PLAIN[it] else c } }.joinToString("")

/**
 * Musica Pr: el buscador de coincidencias de la app (core) no conoce el "(con …)" que YouTube Music
 * usa en español, y descartaba la canción correcta. Aquí se comparan los títulos sin el invitado.
 */
internal fun pickSpotifyMatch(
    song: SpotifySong,
    candidates: List<Track>,
    lengthTolerance: Int = SAME_LENGTH,
    wholeTitle: Boolean = false,
): Track? {
    val title = plain(cleanSpotifyTitle(song.title).withoutGuests())
    val artists = song.artists.map(::plain)
    return candidates
        .mapNotNull { candidate ->
            val seconds = candidate.durationSeconds ?: 0
            val gap = if (song.durationSeconds <= 0 || seconds <= 0) 0 else abs(seconds - song.durationSeconds)
            if (gap > lengthTolerance) return@mapNotNull null
            val guests = GUESTS.findAll(candidate.title).flatMap { it.groupValues[1].split(GUEST_SEPARATOR) }
            val theirs = (candidate.artists.orEmpty().map { it.name } + guests).map(::plain)
            val score = trackMatchScore(title, artists, plain(cleanSpotifyTitle(candidate.title).withoutGuests()), theirs)
            if (score <= 0f || (wholeTitle && score < 0.99f)) null else Triple(candidate, score, gap)
        }.sortedWith(compareByDescending<Triple<Track, Float, Int>> { it.second }.thenBy { if (wholeTitle) it.third else 0 })
        .firstOrNull()
        ?.first
}

private fun String.withoutGuests(): String = replace(GUESTS, "").trim().ifEmpty { this }

/**
 * Busca una canción de Spotify en YouTube Music. Con [search] (texto, si se buscan videos) devuelve
 * los resultados, o lanza un error si no hubo conexión. Nunca toma "el primero que salga": una canción
 * equivocada en la lista es peor que una que falta.
 */
internal suspend fun findSpotifySong(
    song: SpotifySong,
    search: suspend (query: String, videos: Boolean) -> List<Track>,
): Track? {
    val title = cleanSpotifyTitle(song.title).withoutGuests()
    val queries =
        listOf(
            listOfNotNull(title, song.artists.firstOrNull()).joinToString(" "),
            (listOf(title) + song.artists.take(3)).joinToString(" "),
        ).distinct()
    for (query in queries) {
        val songs = search(query, false)
        pickSpotifyMatch(song, songs)?.let { return it }
        pickSpotifyMatch(song, songs, CLOSE_LENGTH, wholeTitle = true)?.let { return it }
    }
    return pickSpotifyMatch(song, search(queries.first(), true))
}

/** La lista con las canciones ya encontradas, en el formato que la app sabe guardar ([ImportData]). */
internal fun importFile(
    playlist: SpotifyPlaylist,
    found: List<Track>,
): String {
    val songs = found.distinctBy { it.videoId }
    return Json.encodeToString(
        ImportData.serializer(),
        ImportData(
            songs =
                songs.map { track ->
                    val row = track.copy(thumbnails = track.thumbnails?.ifEmpty { null }).toSongEntity()
                    ImportSong(
                        videoId = row.videoId,
                        title = row.title,
                        artistName = row.artistName,
                        artistId = track.artists?.mapNotNull { it.id }?.takeIf { it.size == row.artistName?.size },
                        albumName = row.albumName,
                        albumId = row.albumId,
                        duration = row.duration,
                        durationSeconds = row.durationSeconds,
                        isExplicit = row.isExplicit,
                        thumbnails = row.thumbnails,
                        videoType = row.videoType,
                    )
                },
            playlists = listOf(ImportPlaylist(title = playlist.title, thumbnail = playlist.cover, videoIds = songs.map { it.videoId })),
        ),
    )
}
