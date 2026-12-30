package com.maxrave.simpmusic.extras

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.importdata.ImportData
import com.maxrave.domain.data.model.importdata.ImportPlaylist
import com.maxrave.domain.data.model.importdata.ImportSong
import com.maxrave.domain.data.model.searchResult.songs.Album
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.domain.utils.trackMatchScore
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.kotlinytmusicscraper.models.SongItem
import com.maxrave.kotlinytmusicscraper.models.YouTubeClient
import com.maxrave.kotlinytmusicscraper.models.YouTubeLocale
import com.maxrave.kotlinytmusicscraper.models.response.SearchResponse
import com.maxrave.kotlinytmusicscraper.pages.SearchPage
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.math.abs

/** Diferencia de duración, en segundos, con la que sigue siendo la misma grabación. */
private const val SAME_LENGTH = 3

/** Lo mismo cuando el título completo y el artista ya coinciden: hay ediciones con otra entrada o final. */
private const val CLOSE_LENGTH = 15

/** El invitado como lo escribe YouTube Music según el idioma: "(con Daft Punk)", "(feat. Sia)", "(with SZA)". */
private val GUESTS = Regex("""\s*[(\[](?:con|feat\.?|ft\.?|featuring|with)\s+([^()\[\]]+)[)\]]""", RegexOption.IGNORE_CASE)
private val GUEST_SEPARATOR = Regex("""\s*(?:,|&|\s+y\s+|\s+e\s+|\s+and\s+)\s*""", RegexOption.IGNORE_CASE)

private const val ACCENTED = "áàâäãéèêëíìîïóòôöõúùûüñç"
private const val PLAIN = "aaaaaeeeeiiiiooooouuuunc"

private fun plain(text: String): String =
    text.lowercase().map { c -> ACCENTED.indexOf(c).let { if (it >= 0) PLAIN[it] else c } }.joinToString("")

/** "Radio Edit" y parecidos: con la misma duración es la misma grabación, aunque un lado no lo diga. */
private val RADIO = Regex("""\s+-\s+radio\s+(?:edit|version|mix)\b|\s*[(\[]radio\s+(?:edit|version|mix)[)\]]""", RegexOption.IGNORE_CASE)
private val LIVE = Regex("""\ben (?:vivo|directo)\b""")

/** El título como se compara: sin invitados ni tildes, y "en vivo" igual que "live". */
private fun comparable(
    title: String,
    sameLength: Boolean,
): String = plain(cleanSpotifyTitle(title).withoutGuests().let { if (sameLength) it.replace(RADIO, "") else it }).replace(LIVE, "live")

private val YOUTUBE_JSON =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

/** YouTube frenó las búsquedas (403 o 429): insistir solo lo alarga. */
internal class SearchBlocked : Exception()

/**
 * Busca en YouTube Music sin la cuenta del usuario. Con la cuenta, YouTube cambia los resultados según
 * lo que esa persona escucha y canciones que existen no salen. Es una petición aparte: no toca la
 * sesión ni el reproductor ([locale] sí es el idioma y país de la app).
 *
 * Una sola página por búsqueda: la pantalla Buscar pide tres, y con una lista larga YouTube termina
 * bloqueando las búsquedas.
 */
internal suspend fun HttpClient.searchForSpotify(
    locale: YouTubeLocale,
    query: String,
    videos: Boolean,
): List<Track> {
    val web = YouTubeClient.WEB_REMIX
    val filter = if (videos) YouTube.SearchFilter.FILTER_VIDEO else YouTube.SearchFilter.FILTER_SONG
    val body =
        buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", web.clientName)
                    put("clientVersion", web.clientVersion)
                    put("gl", locale.gl)
                    put("hl", locale.hl)
                }
            }
            put("query", query)
            put("params", filter.value)
        }
    val response =
        post("https://music.youtube.com/youtubei/v1/search?prettyPrint=false") {
            header("User-Agent", web.userAgent)
            header("X-YouTube-Client-Name", "67")
            header("X-YouTube-Client-Version", web.clientVersion)
            header("Origin", "https://music.youtube.com")
            header("Referer", "https://music.youtube.com/")
            setBody(TextContent(body.toString(), ContentType.Application.Json))
        }
    when (response.status.value) {
        200 -> {}
        403, 429 -> throw SearchBlocked()
        else -> error("YouTube respondió ${response.status.value}")
    }
    val contents =
        YOUTUBE_JSON.decodeFromString(SearchResponse.serializer(), response.bodyAsText()).contents
            ?: error("YouTube respondió sin resultados")
    return contents.tabbedSearchResultsRenderer
        ?.tabs
        ?.firstOrNull()
        ?.tabRenderer
        ?.content
        ?.sectionListRenderer
        ?.contents
        ?.lastOrNull { it.musicShelfRenderer != null }
        ?.musicShelfRenderer
        ?.contents
        .orEmpty()
        .mapNotNull { SearchPage.toYTItem(it.musicResponsiveListItemRenderer) }
        .filterIsInstance<SongItem>()
        .filterNot { it.isLive }
        .map { item ->
            val seconds = item.duration ?: 0
            Track(
                album = item.album?.let { Album(id = it.id, name = it.name) },
                artists = item.artists.map { Artist(id = it.id, name = it.name) },
                duration = if (seconds > 0) "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}" else "",
                durationSeconds = seconds,
                isAvailable = true,
                isExplicit = item.explicit,
                likeStatus = "",
                thumbnails = listOf(Thumbnail(544, item.thumbnail, 544)),
                title = item.title,
                videoId = item.id,
                videoType = item.musicVideoType ?: "",
                category = null,
                feedbackTokens = null,
                resultType = null,
            )
        }
}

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
    val artists = song.artists.map(::plain)
    return candidates
        .mapNotNull { candidate ->
            val seconds = candidate.durationSeconds ?: 0
            val gap = if (song.durationSeconds <= 0 || seconds <= 0) 0 else abs(seconds - song.durationSeconds)
            if (gap > lengthTolerance) return@mapNotNull null
            val guests = GUESTS.findAll(candidate.title).flatMap { it.groupValues[1].split(GUEST_SEPARATOR) }
            val theirs = (candidate.artists.orEmpty().map { it.name } + guests).map(::plain)
            val sameLength = seconds > 0 && song.durationSeconds > 0 && gap <= SAME_LENGTH
            val score = trackMatchScore(comparable(song.title, sameLength), artists, comparable(candidate.title, sameLength), theirs)
            // "Queen" y "Dream Queen" se parecen, pero una es la banda y la otra un tributo.
            val sameArtist = artists.any { mine -> theirs.any { nameWords(it) == nameWords(mine) } }
            when {
                score <= 0f -> null
                wholeTitle && (score < 0.99f || !sameArtist) -> null
                else -> Triple(candidate, if (sameArtist) score + 1f else score, gap)
            }
        }.sortedWith(compareByDescending<Triple<Track, Float, Int>> { it.second }.thenBy { if (wholeTitle) it.third else 0 })
        .firstOrNull()
        ?.first
}

private fun nameWords(name: String): Set<String> = name.split(Regex("[^\\p{L}\\p{N}]+")).filterTo(HashSet()) { it.isNotEmpty() }

private fun String.withoutGuests(): String = replace(GUESTS, "").trim().ifEmpty { this }

/** Comillas y signos que YouTube no necesita: con ellos en la búsqueda, la canción sale más abajo o no sale. */
private val SEARCH_NOISE = Regex("[^\\p{L}\\p{N}\\p{M}\\s'’&.$-]+")
private val SPACES = Regex("\\s+")

private fun searchable(text: String): String = text.replace(SEARCH_NOISE, " ").replace(SPACES, " ").trim().ifEmpty { text }

/**
 * Las formas de preguntar por una canción, de la más segura a la más abierta: con el artista, con el
 * otro artista y solo el título. YouTube no responde siempre igual, y lo que una no trae lo trae otra.
 */
internal fun spotifyQueries(song: SpotifySong): List<String> {
    val title = searchable(cleanSpotifyTitle(song.title).withoutGuests())
    return (song.artists.take(2).map { "$title ${searchable(it)}" } + title).distinct()
}

/**
 * Busca una canción de Spotify en YouTube Music. Con [search] (texto, si se buscan videos) devuelve
 * los resultados, o lanza un error si no hubo conexión. Solo sigue preguntando si aún no aparece, y
 * nunca toma "el primero que salga": una canción equivocada en la lista es peor que una que falta.
 */
internal suspend fun findSpotifySong(
    song: SpotifySong,
    search: suspend (query: String, videos: Boolean) -> List<Track>,
): Track? {
    val queries = spotifyQueries(song)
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
