package com.maxrave.simpmusic.extras

import com.maxrave.common.Config
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.extension.plusSeconds
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.ImportProgress
import com.maxrave.domain.repository.ImportRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.kotlinytmusicscraper.YouTube
import com.maxrave.kotlinytmusicscraper.models.YouTubeLocale
import com.maxrave.ktorext.getEngine
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.Platform
import com.maxrave.simpmusic.expect.readClipboardLink
import com.maxrave.simpmusic.getPlatform
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.decodeURLQueryComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatform.getKoin
import kotlin.coroutines.cancellation.CancellationException

private const val TAG = "SpotifyImport"

/** El último enlace que ya se ofreció importar al verlo copiado: no se vuelve a preguntar por él. */
private const val LAST_LINK_KEY = "musicapr_spotify_last_link"
private const val TIDY_KEY = "musicapr_spotify_tidy"

/**
 * Musica Pr: "Traer mi música de Spotify". Vive fuera de las pantallas para que la importación siga
 * aunque se cierre la hoja o se gire el teléfono; al terminar, la hoja vuelve a salir con el resultado.
 */
object SpotifyImport {
    sealed interface Step {
        /** Los pasos y el espacio para pegar el enlace. */
        data class Guide(
            val error: String? = null,
        ) : Step

        /** Se vio un enlace de Spotify recién copiado: se pregunta antes de hacer nada. */
        data class Detected(
            val link: String,
        ) : Step

        data object Reading : Step

        data class Preview(
            val playlist: SpotifyPlaylist,
        ) : Step

        data class Matching(
            val title: String,
            val processed: Int,
            val total: Int,
        ) : Step

        data class Done(
            val title: String,
            val found: Int,
            val total: Int,
            val playlistId: Long?,
            /** Las que no se encontraron, para que el cliente las busque a mano. */
            val missing: List<String>,
            /** Las que quedaron en otra versión del mismo artista. */
            val otherVersion: List<String>,
            /** De las que faltan, las que no se pudieron buscar por la conexión. */
            val failed: Int,
        ) : Step

        /** [playlist] permite reintentar sin volver a pegar el enlace. */
        data class Failed(
            val message: String,
            val playlist: SpotifyPlaylist? = null,
        ) : Step
    }

    /** Por ahora solo en Android; la PC viene después de probarla. */
    val available: Boolean
        get() = getPlatform() == Platform.Android

    private val _step = MutableStateFlow<Step?>(null)
    val step: StateFlow<Step?> = _step.asStateFlow()

    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    /** Una lista de YouTube pegada aquí: no se importa, se abre. */
    private val _youTubePlaylist = MutableStateFlow<String?>(null)
    val youTubePlaylist: StateFlow<String?> = _youTubePlaylist.asStateFlow()

    /** Cambia cuando la Biblioteca tiene que volver a leerse. */
    private val _libraryVersion = MutableStateFlow(0)
    val libraryVersion: StateFlow<Int> = _libraryVersion.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    private val running: Boolean
        get() = job?.isActive == true && _step.value.let { it is Step.Reading || it is Step.Matching }

    private val client by lazy {
        HttpClient(getEngine()) {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = 20_000 }
        }
    }

    /** El botón de la Biblioteca y de "Crear". Con una importación en marcha, la muestra. */
    fun open() {
        if (!running) _step.value = Step.Guide()
        _visible.value = true
    }

    /** Cerrar la hoja no detiene una importación en marcha; [cancel] sí. */
    fun hide() {
        _visible.value = false
        if (!running) _step.value = null
    }

    fun cancel() {
        job?.cancel()
        _visible.value = false
        _step.value = null
    }

    fun youTubePlaylistOpened() {
        _youTubePlaylist.value = null
    }

    /** Texto compartido desde otra app. Devuelve false si no es de Spotify, para que siga su camino normal. */
    fun openShared(text: String): Boolean {
        if (!available) return false
        val link = findMusicLink(text)
        if (link == null || link is MusicLink.YouTubePlaylist) return false
        _visible.value = true
        if (!running) load(text)
        return true
    }

    /** Al volver a la app: si hay un enlace de lista de Spotify recién copiado, lo ofrece una sola vez. */
    suspend fun checkClipboard(store: DataStoreManager) {
        if (!available || _visible.value || _step.value != null) return
        val text = readClipboardLink(onlyIfLooksLikeLink = true) ?: return
        val key = findMusicLink(text).key() ?: return
        if (store.getString(LAST_LINK_KEY).first() == key) return
        store.putString(LAST_LINK_KEY, key)
        if (_visible.value || _step.value != null) return
        _step.value = Step.Detected(text)
        _visible.value = true
    }

    fun load(text: String) {
        val link = findMusicLink(text)
        when (link) {
            null -> {
                _step.value = Step.Guide("Ahí no hay un enlace. En Spotify abre tu playlist y toca Compartir > Copiar enlace.")
                return
            }

            is MusicLink.SpotifyOther -> {
                _step.value = Step.Guide("Ese enlace no es de una playlist. Abre la playlist completa en Spotify y copia su enlace.")
                return
            }

            is MusicLink.YouTubePlaylist -> {
                _visible.value = false
                _step.value = null
                _youTubePlaylist.value = link.id
                return
            }

            else -> {}
        }
        _step.value = Step.Reading
        job?.cancel()
        job =
            scope.launch {
                // Compartido o pegado a mano: que al volver a la app no lo ofrezca otra vez.
                link.key()?.let { getKoin().get<DataStoreManager>().putString(LAST_LINK_KEY, it) }
                val next =
                    try {
                        val id =
                            when (link) {
                                is MusicLink.SpotifyPlaylist -> link.id
                                is MusicLink.SpotifyShort -> resolveShort(link.url)
                                else -> null
                            }
                        if (id == null) {
                            Step.Guide("Ese enlace no lleva a una playlist. Abre la playlist en Spotify y copia su enlace.")
                        } else {
                            val playlist = fetch(id)
                            if (playlist.songs.isEmpty()) Step.Guide("Esa playlist está vacía.") else Step.Preview(playlist)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SpotifyPlaylistUnavailable) {
                        Step.Guide(
                            "Esa playlist es privada o ya no existe. En Spotify ábrela, toca los tres puntos (⋮) y elige " +
                                "\"Hacer pública\". Luego inténtalo otra vez.",
                        )
                    } catch (e: SpotifyPageChanged) {
                        Logger.e(TAG, "La página de Spotify no se pudo leer")
                        Step.Failed("Spotify no nos dejó leer la playlist. Inténtalo más tarde; si sigue igual, avísanos.")
                    } catch (e: Exception) {
                        Logger.e(TAG, "No se pudo leer la playlist: ${e.message}")
                        Step.Failed("No se pudo conectar con Spotify. Revisa tu internet e inténtalo otra vez.")
                    }
                _step.value = next
                _visible.value = true
            }
    }

    fun import(playlist: SpotifyPlaylist) {
        val total = playlist.songs.size
        _step.value = Step.Matching(playlist.title, 0, total)
        job?.cancel()
        job =
            scope.launch {
                val failed = Step.Failed("No se pudieron buscar las canciones. Revisa tu internet e inténtalo otra vez.", playlist)
                val next =
                    try {
                        val matches = match(playlist)
                        val tracks = matches.mapNotNull { it.track }
                        when {
                            matches.all { it.failed } -> failed
                            // Se cortó a medias: mejor seguir luego que guardar una lista incompleta.
                            matches.count { it.failed } > total / 10 ->
                                Step.Failed(
                                    "Ya buscamos ${matches.count { !it.failed }} de $total, pero YouTube pidió una pausa o se cayó el internet. " +
                                        "Espera unos minutos y toca \"Intentar otra vez\": seguimos desde ahí.",
                                    playlist,
                                )
                            tracks.isEmpty() -> done(playlist, matches, null)
                            save(playlist, tracks) -> done(playlist, matches, newestPlaylist(playlist.title))
                            else -> Step.Failed("No se pudo guardar la playlist. Inténtalo otra vez.", playlist)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Logger.e(TAG, "La importación falló: ${e.message}")
                        failed
                    }
                _step.value = next
                _visible.value = true
            }
    }

    private class Match(
        val song: SpotifySong,
        val track: Track?,
        val failed: Boolean,
        val otherVersion: Boolean = false,
    )

    /** Lo encontrado antes de un corte: "Intentar otra vez" sigue desde ahí. */
    private var partial: Pair<SpotifyPlaylist, List<Match>>? = null

    /**
     * Busca de cuatro en cuatro: más a la vez, y YouTube empieza a frenar las búsquedas. Si las frena
     * o se cae el internet, se detiene y deja las que faltan como fallidas.
     */
    private suspend fun match(playlist: SpotifyPlaylist): List<Match> {
        val total = playlist.songs.size
        val before = partial?.takeIf { it.first == playlist }?.second
        partial = null
        val matches = ArrayList<Match>(total)
        var stop = false
        playlist.songs.withIndex().chunked(4).forEach { group ->
            matches +=
                coroutineScope {
                    group
                        .map { (index, song) ->
                            async {
                                before?.getOrNull(index)?.takeUnless { it.failed }
                                    ?: if (stop) Match(song, null, failed = true) else match(song)
                            }
                        }.awaitAll()
                }
            if (matches.takeLast(group.size).all { it.failed }) stop = true
            _step.value = Step.Matching(playlist.title, matches.count { !it.failed }, total)
        }
        if (matches.any { it.failed }) partial = playlist to matches
        return matches
    }

    internal suspend fun find(
        song: SpotifySong,
        locale: YouTubeLocale,
    ): SpotifyFound? = findSpotifySong(song) { query, videos -> client.searchForSpotify(locale, query, videos) }

    private suspend fun match(song: SpotifySong): Match {
        val locale = getKoin().get<YouTube>().locale
        repeat(2) { attempt ->
            try {
                val found = find(song, locale)
                return Match(song, found?.track, failed = false, otherVersion = found?.sameRecording == false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(TAG, "Falló la búsqueda de ${song.title}: ${e.message?.take(120)}")
                // YouTube frenó las búsquedas: insistir solo lo alarga.
                if (e is SearchBlocked) return Match(song, null, failed = true)
                if (attempt == 0) delay(1_500)
            }
        }
        return Match(song, null, failed = true)
    }

    private suspend fun save(
        playlist: SpotifyPlaylist,
        tracks: List<Track>,
    ): Boolean {
        val songs = getKoin().get<SongRepository>()
        val ids = tracks.map { it.videoId }.distinct()
        // Guardar la lista y ordenar la Biblioteca van juntos: no se cortan a la mitad.
        return withContext(NonCancellable) {
            val known = songs.getSongsByListVideoId(ids).first().mapTo(HashSet()) { it.videoId }
            val end = getKoin().get<ImportRepository>().import(importFile(playlist, tracks), "").last()
            if (end is ImportProgress.Error) Logger.e(TAG, "No se guardó la lista: ${end.message}")
            // La lista ya quedó guardada: si esto falla, solo salen sueltas.
            runCatching { hideLoose(songs, ids.filterNot { it in known }) }
                .onFailure { Logger.e(TAG, "No se pudo ordenar la Biblioteca: ${it.message}") }
            end is ImportProgress.Success && end.result.playlistsCreated > 0
        }
    }

    /**
     * La Biblioteca muestra como "añadida recientemente" toda canción nueva. Las de una lista traída
     * se marcan como hace la app con las de un álbum: siguen en su lista, pero no salen sueltas.
     */
    private suspend fun hideLoose(
        songs: SongRepository,
        ids: List<String>,
    ) {
        ids.forEach { songs.setInLibrary(it, Config.REMOVED_SONG_DATE_TIME) }
        _libraryVersion.value++
    }

    /**
     * Una sola vez: esconde las canciones que las primeras versiones de prueba dejaron sueltas. Son las
     * que se guardaron junto con una lista de portada de Spotify; las que ya estaban no se tocan.
     */
    suspend fun tidyFirstImports(store: DataStoreManager) {
        if (!available || store.getString(TIDY_KEY).first() == DataStoreManager.TRUE) return
        try {
            val songs = getKoin().get<SongRepository>()
            val loose =
                getKoin().get<LocalPlaylistRepository>().getAllLocalPlaylists().first().flatMap { playlist ->
                    val cover = playlist.thumbnail.orEmpty()
                    if ("scdn.co" !in cover && "spotifycdn.com" !in cover) return@flatMap emptyList()
                    val from = playlist.inLibrary.plusSeconds(-60)
                    val to = playlist.inLibrary.plusSeconds(5)
                    songs
                        .getSongsByListVideoId(playlist.tracks.orEmpty())
                        .first()
                        .filter { it.inLibrary in from..to }
                        .map { it.videoId }
                }
            hideLoose(songs, loose.distinct())
            store.putString(TIDY_KEY, DataStoreManager.TRUE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(TAG, "No se pudo ordenar la Biblioteca: ${e.message}")
        }
    }

    private fun Match.name(): String = (song.artists.take(1) + song.title).joinToString(" – ")

    private fun done(
        playlist: SpotifyPlaylist,
        matches: List<Match>,
        playlistId: Long?,
    ) = Step.Done(
        title = playlist.title,
        found = matches.count { it.track != null },
        total = matches.size,
        playlistId = playlistId,
        missing = matches.filter { it.track == null }.map { it.name() },
        otherVersion = matches.filter { it.otherVersion }.map { it.name() },
        failed = matches.count { it.failed },
    )

    private suspend fun newestPlaylist(title: String): Long? =
        getKoin()
            .get<LocalPlaylistRepository>()
            .getAllLocalPlaylists()
            .first()
            .filter { it.title == title }
            .maxOfOrNull { it.id }

    internal suspend fun fetch(id: String): SpotifyPlaylist {
        val response = request("https://open.spotify.com/embed/playlist/$id")
        when (response.status.value) {
            200 -> {}
            400, 401, 403, 404, 410 -> throw SpotifyPlaylistUnavailable()
            else -> error("Spotify respondió ${response.status.value}")
        }
        return parseSpotifyPage(response.bodyAsText())
    }

    /** Sigue un enlace corto, solo por páginas de Spotify, hasta dar con la lista. */
    private suspend fun resolveShort(url: String): String? {
        var next = url
        repeat(5) {
            val response = request(next)
            val target = response.headers["Location"] ?: response.bodyAsText()
            val decoded = runCatching { target.decodeURLQueryComponent() }.getOrDefault(target)
            when (val link = findMusicLink(target).takeIf { it is MusicLink.SpotifyPlaylist } ?: findMusicLink(decoded)) {
                is MusicLink.SpotifyPlaylist -> return link.id
                is MusicLink.SpotifyShort -> if (link.url == next) return null else next = link.url
                else -> return null
            }
        }
        return null
    }

    private suspend fun request(url: String): HttpResponse =
        client.get(url) {
            header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36",
            )
            header("Accept-Language", "es")
        }

    private fun MusicLink?.key(): String? =
        when (this) {
            is MusicLink.SpotifyPlaylist -> id
            is MusicLink.SpotifyShort -> url
            else -> null
        }
}
