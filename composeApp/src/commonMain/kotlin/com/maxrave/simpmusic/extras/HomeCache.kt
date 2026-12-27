package com.maxrave.simpmusic.extras

import com.maxrave.data.io.fileDir
import com.maxrave.domain.data.model.home.Content
import com.maxrave.domain.data.model.home.HomeItem
import com.maxrave.domain.data.model.searchResult.songs.Album
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.data.model.streams.YouTubeWatchEndpoint
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Musica Pr: el último Inicio que mandó YouTube, para mostrarlo al abrir mientras llega el nuevo.
 *
 * Un solo archivo, con la primera página nada más. [read] lo devuelve solo si es de la misma cuenta,
 * región e idioma (`owner`): el Inicio es personal y no debe verse en otra cuenta.
 */
object HomeCache {
    class Page(
        val shelves: List<HomeItem>,
        val background: String?,
    )

    private const val TAG = "HomeCache"
    private val json = Json { ignoreUnknownKeys = true }

    private fun file() = File(fileDir(), "musicapr_home.json")

    suspend fun read(owner: String): Page? =
        withContext(Dispatchers.IO) {
            try {
                val file = file()
                if (!file.exists()) return@withContext null
                val saved = json.decodeFromString<SavedHome>(file.readText())
                if (saved.owner != owner || saved.shelves.isEmpty()) return@withContext null
                Page(saved.shelves.map { it.toModel() }, saved.background)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Saved Home not readable: ${e.message}")
                null
            }
        }

    suspend fun write(
        owner: String,
        shelves: List<HomeItem>,
        background: String?,
    ) = withContext(Dispatchers.IO) {
        try {
            val file = file()
            file.parentFile?.mkdirs()
            // Primero a un archivo aparte: si la app se cierra a mitad, el anterior queda entero.
            val part = File(file.path + ".part")
            part.writeText(json.encodeToString(SavedHome.serializer(), SavedHome(owner, background, shelves.map { it.toSaved() })))
            if (!part.renameTo(file)) {
                file.delete()
                part.renameTo(file)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Home not saved: ${e.message}")
        }
    }
}

// Copias de los modelos de `core`, que no se pueden guardar directamente y no se tocan.

@Serializable
private data class SavedHome(
    val owner: String,
    val background: String? = null,
    val shelves: List<SavedShelf>,
)

@Serializable
private data class SavedShelf(
    val title: String,
    val subtitle: String? = null,
    val thumbnail: List<Thumbnail>? = null,
    val channelId: String? = null,
    val more: SavedMore? = null,
    val itemsPerColumn: Int? = null,
    val playAll: SavedWatch? = null,
    val cards: List<SavedCard>,
)

@Serializable
private data class SavedMore(
    val browseId: String,
    val params: String? = null,
    val pageType: String? = null,
)

@Serializable
private data class SavedWatch(
    val videoId: String? = null,
    val playlistId: String? = null,
    val playlistSetVideoId: String? = null,
    val params: String? = null,
    val index: Int? = null,
    val musicVideoType: String? = null,
)

@Serializable
private data class SavedCard(
    val album: Album? = null,
    val artists: List<Artist>? = null,
    val description: String? = null,
    val isExplicit: Boolean? = null,
    val playlistId: String? = null,
    val browseId: String? = null,
    val thumbnails: List<Thumbnail> = emptyList(),
    val title: String,
    val videoId: String? = null,
    val views: String? = null,
    val durationSeconds: Int? = null,
    val radio: String? = null,
    val videoType: String? = null,
    val isLive: Boolean = false,
    val play: SavedWatch? = null,
)

private fun YouTubeWatchEndpoint.toSaved() =
    SavedWatch(
        videoId = videoId,
        playlistId = playlistId,
        playlistSetVideoId = playlistSetVideoId,
        params = params,
        index = index,
        musicVideoType = watchEndpointMusicSupportedConfigs?.watchEndpointMusicConfig?.musicVideoType,
    )

private fun SavedWatch.toModel() =
    YouTubeWatchEndpoint(
        videoId = videoId,
        playlistId = playlistId,
        playlistSetVideoId = playlistSetVideoId,
        params = params,
        index = index,
        watchEndpointMusicSupportedConfigs =
            musicVideoType?.let {
                YouTubeWatchEndpoint.WatchEndpointMusicSupportedConfigs(
                    YouTubeWatchEndpoint.WatchEndpointMusicSupportedConfigs.WatchEndpointMusicConfig(it),
                )
            },
    )

private fun HomeItem.toSaved() =
    SavedShelf(
        title = title,
        subtitle = subtitle,
        thumbnail = thumbnail,
        channelId = channelId,
        more = moreEndpoint?.let { SavedMore(it.browseId, it.params, it.pageType) },
        itemsPerColumn = itemsPerColumn,
        playAll = playAllEndpoint?.toSaved(),
        cards = contents.filterNotNull().map { it.toSaved() },
    )

private fun SavedShelf.toModel() =
    HomeItem(
        contents = cards.map { it.toModel() },
        title = title,
        subtitle = subtitle,
        thumbnail = thumbnail,
        channelId = channelId,
        moreEndpoint = more?.let { HomeItem.MoreEndpoint(it.browseId, it.params, it.pageType) },
        itemsPerColumn = itemsPerColumn,
        playAllEndpoint = playAll?.toModel(),
    )

private fun Content.toSaved() =
    SavedCard(
        album = album,
        artists = artists,
        description = description,
        isExplicit = isExplicit,
        playlistId = playlistId,
        browseId = browseId,
        thumbnails = thumbnails,
        title = title,
        videoId = videoId,
        views = views,
        durationSeconds = durationSeconds,
        radio = radio,
        videoType = videoType,
        isLive = isLive,
        play = playEndpoint?.toSaved(),
    )

private fun SavedCard.toModel() =
    Content(
        album = album,
        artists = artists,
        description = description,
        isExplicit = isExplicit,
        playlistId = playlistId,
        browseId = browseId,
        thumbnails = thumbnails,
        title = title,
        videoId = videoId,
        views = views,
        durationSeconds = durationSeconds,
        radio = radio,
        videoType = videoType,
        isLive = isLive,
        playEndpoint = play?.toModel(),
    )
