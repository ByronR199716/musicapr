package com.maxrave.simpmusic.extras

import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.utils.trackMatchScore
import com.maxrave.simpmusic.ui.navigation.destination.list.AlbumDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.ArtistDestination
import com.maxrave.simpmusic.viewModel.SharedViewModel
import kotlinx.coroutines.flow.firstOrNull

/**
 * Musica Pr: a dónde lleva tocar el nombre de la canción que suena: su álbum y, si no tiene, la página de
 * su artista. Devuelve null solo si no hay ninguno de los dos.
 */
suspend fun SearchRepository.pageOfPlayingSong(viewModel: SharedViewModel): Any? {
    val playing = viewModel.nowPlayingState.value
    val screen = viewModel.nowPlayingScreenData.value
    val song = playing?.songEntity
    val albumId =
        song?.albumId?.takeIf { it.isNotBlank() }
            ?: playing?.track?.album?.id?.takeIf { it.isNotBlank() }
            // Ni la canción guardada ni la cola traen el álbum: se busca en YouTube Music.
            ?: findAlbumId(song?.videoId ?: playing?.track?.videoId, screen.nowPlayingTitle, screen.artistName)
    if (albumId != null) return AlbumDestination(browseId = albumId)
    val artistId =
        song?.artistId?.firstOrNull { it.isNotBlank() }
            ?: playing?.track?.artists?.firstNotNullOfOrNull { artist -> artist.id?.takeIf { it.isNotBlank() } }
            ?: screen.songInfoData?.authorId?.takeIf { it.isNotBlank() }
    return artistId?.let { ArtistDestination(channelId = it) }
}

/** El álbum de una canción que no lo trae guardado: esa misma canción en la búsqueda o, si no sale, la que coincide en título y artista. */
private suspend fun SearchRepository.findAlbumId(
    videoId: String?,
    title: String,
    artist: String,
): String? {
    if (title.isBlank()) return null
    val songs =
        getSearchDataSong("$title $artist")
            .firstOrNull()
            ?.data
            .orEmpty()
            .filter { !it.album?.id.isNullOrBlank() }
    val match =
        songs.find { it.videoId == videoId }
            ?: songs
                .map { it to trackMatchScore(title, artist.split(",", "&"), it.title.orEmpty(), it.artists.orEmpty().map { a -> a.name }) }
                .filter { it.second > 0f }
                .maxByOrNull { it.second }
                ?.first
    return match?.album?.id
}
