package com.maxrave.simpmusic.extras

import com.maxrave.domain.data.model.importdata.LinkImportData
import com.maxrave.domain.data.model.importdata.LinkImportPlaylist
import com.maxrave.domain.data.model.importdata.LinkImportSong
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** Musica Pr: los enlaces que entiende "Traer mi música de Spotify". */
sealed interface MusicLink {
    data class SpotifyPlaylist(
        val id: String,
    ) : MusicLink

    /** Enlace corto (spotify.link): hay que abrirlo para saber a qué lleva. */
    data class SpotifyShort(
        val url: String,
    ) : MusicLink

    /** Es de Spotify, pero de una canción, un álbum, un artista… */
    data object SpotifyOther : MusicLink

    data class YouTubePlaylist(
        val id: String,
    ) : MusicLink
}

private val SPOTIFY_PLAYLIST =
    Regex("""(?:^|[^\w.-])open\.spotify\.com/(?:intl-[A-Za-z-]+/)?(?:embed/)?(?:user/[^/\s]+/)?playlist/([A-Za-z0-9]{22})(?![A-Za-z0-9])""")
private val SPOTIFY_URI = Regex("""spotify:(?:user:[^:\s]+:)?playlist:([A-Za-z0-9]{22})(?![A-Za-z0-9])""")
private val SPOTIFY_SHORT = Regex("""https?://(?:spotify\.link|spoti\.fi|spotify\.app\.link)/[A-Za-z0-9_-]+""")
private val SPOTIFY_ANY = Regex("""(?:^|[^\w.-])open\.spotify\.com/|(?:^|\s)spotify:""")
private val YOUTUBE_PLAYLIST =
    Regex("""(?:^|[^\w.-])(?:(?:www\.|m\.|music\.)?youtube\.com/(?:playlist|watch)|youtu\.be/[\w-]+)\?(?:[^\s#]*&)?list=([A-Za-z0-9_-]{2,128})""")

/** El primer enlace útil dentro de un texto (compartir suele agregar palabras alrededor). */
fun findMusicLink(text: String?): MusicLink? {
    val value = text?.take(8_192) ?: return null
    (SPOTIFY_PLAYLIST.find(value) ?: SPOTIFY_URI.find(value))?.let { return MusicLink.SpotifyPlaylist(it.groupValues[1]) }
    SPOTIFY_SHORT.find(value)?.let { return MusicLink.SpotifyShort(it.value) }
    if (SPOTIFY_ANY.containsMatchIn(value)) return MusicLink.SpotifyOther
    return YOUTUBE_PLAYLIST.find(value)?.let { MusicLink.YouTubePlaylist(it.groupValues[1]) }
}

data class SpotifyPlaylist(
    val title: String,
    val cover: String?,
    val songs: List<SpotifySong>,
)

data class SpotifySong(
    val title: String,
    val artists: List<String>,
    val durationSeconds: Int,
    val explicit: Boolean,
)

/** Spotify muestra como mucho esta cantidad de canciones de una lista en su página pública. */
const val SPOTIFY_PAGE_LIMIT = 100

/** La lista es privada, se borró o no existe. */
class SpotifyPlaylistUnavailable : Exception()

/** Spotify cambió su página y ya no se entiende. */
class SpotifyPageChanged : Exception()

/** Lee la página pública que Spotify ofrece para mostrar una lista en otras webs (open.spotify.com/embed). */
fun parseSpotifyPage(html: String): SpotifyPlaylist {
    val json =
        html
            .substringAfter("id=\"__NEXT_DATA__\"", "")
            .substringAfter('>', "")
            .substringBefore("</script>", "")
    if (json.isEmpty()) throw SpotifyPageChanged()
    val root = runCatching { Json.parseToJsonElement(json) }.getOrElse { throw SpotifyPageChanged() }
    val page = root["props"]["pageProps"]
    val data = page["state"]["data"]
    val entity = data["entity"] as? JsonObject
    if (entity == null) {
        // Una lista privada o borrada llega con el aviso de error de Spotify en vez de los datos.
        val missing = (data as? JsonObject)?.containsKey("entity") == true || page["status"] != null || page["title"] != null
        throw if (missing) SpotifyPlaylistUnavailable() else SpotifyPageChanged()
    }
    val rows = entity["trackList"] as? JsonArray ?: throw SpotifyPageChanged()
    val songs =
        rows.mapNotNull { row ->
            val title = row["title"].text() ?: return@mapNotNull null
            SpotifySong(
                title = title,
                artists =
                    row["subtitle"]
                        .text()
                        .orEmpty()
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() },
                // Viene en milésimas.
                durationSeconds = ((row["duration"] as? JsonPrimitive)?.intOrNull ?: 0).let { (it + 500) / 1000 },
                explicit = (row["isExplicit"] as? JsonPrimitive)?.booleanOrNull == true,
            )
        }
    if (songs.isEmpty() && rows.isNotEmpty()) throw SpotifyPageChanged()
    return SpotifyPlaylist(
        title = entity["name"].text() ?: entity["title"].text() ?: "Playlist de Spotify",
        // La portada más grande; las listas de Spotify traen una sola, sin medidas.
        cover =
            (entity["coverArt"]["sources"] as? JsonArray)
                ?.maxByOrNull { (it["height"] as? JsonPrimitive)?.intOrNull ?: 0 }["url"]
                .text()
                ?.takeIf { it.startsWith("https://") },
        songs = songs,
    )
}

/**
 * La lista en el formato que ya sabe importar la app ([LinkImportData]): ella busca cada canción en
 * YouTube Music, compara versión, título, artista y duración, y guarda la lista.
 */
fun SpotifyPlaylist.toImportFile(): String =
    Json.encodeToString(
        LinkImportData.serializer(),
        LinkImportData(
            songs =
                songs.mapIndexed { index, song ->
                    LinkImportSong(
                        key = index.toString(),
                        title = cleanSpotifyTitle(song.title),
                        artistName = song.artists.ifEmpty { null },
                        durationSeconds = song.durationSeconds,
                        isExplicit = song.explicit,
                    )
                },
            playlists = listOf(LinkImportPlaylist(title = title, thumbnail = cover, keys = songs.indices.map { it.toString() })),
        ),
    )

private val REMASTER = Regex("""\s+-\s+(?:\d{4}\s+)?(?:digital(?:ly)?\s+)?remaster(?:ed|izado|izada|izados)?\b.*$|\s*[(\[][^()\[\]]*remaster[^()\[\]]*[)\]]""", RegexOption.IGNORE_CASE)
private val SOUNDTRACK = Regex("""\s+-\s+from\s+["“].*$|\s*[(\[]from\s+[^()\[\]]*[)\]]""", RegexOption.IGNORE_CASE)
private val GUEST = Regex("""\s*[(\[]with\s+[^()\[\]]*[)\]]""", RegexOption.IGNORE_CASE)

/**
 * Quita lo que Spotify agrega al título y YouTube Music no escribe igual ("- Remastered 2011",
 * "(with Khalid)", "- From …"), que haría parecer distinta a la misma canción. Lo que indica otra
 * versión (remix, live, radio edit…) se queda.
 */
fun cleanSpotifyTitle(title: String): String =
    title
        .replace(REMASTER, "")
        .replace(SOUNDTRACK, "")
        .replace(GUEST, "")
        .trim()
        .ifEmpty { title }

private operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.let { (it as Map<String, JsonElement>)[key] }

private fun JsonElement?.text(): String? =
    (this as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.contentOrNull
        // Spotify separa los artistas con un espacio especial.
        ?.replace('\u00a0', ' ')
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
