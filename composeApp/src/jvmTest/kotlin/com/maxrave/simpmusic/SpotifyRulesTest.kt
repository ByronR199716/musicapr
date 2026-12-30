package com.maxrave.simpmusic

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.simpmusic.extras.SpotifySong
import com.maxrave.simpmusic.extras.findSpotifySong
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Musica Pr: cuánto se puede aflojar la búsqueda sin traer otra canción. */
class SpotifyRulesTest {
    private fun track(
        title: String,
        seconds: Int,
        vararg artists: String,
    ) = Track(null, artists.map { Artist("id", it) }, "", seconds, true, false, null, null, title, title + seconds, null, null, null, null)

    @Test
    fun looserRulesKeepTheArtist() =
        runBlocking<Unit> {
            suspend fun find(
                song: SpotifySong,
                songs: List<Track>,
                videos: List<Track> = emptyList(),
            ) = findSpotifySong(song) { _, video -> if (video) videos else songs }

            val fuente = SpotifySong("Hay Una Fuente En Mí", listOf("Palabra en Acción", "Juan Carlos Alvarado"), 273, false)
            val live = track("Hay Una Fuente En Mí (En Vivo)", 274, "Palabra En Acción", "Juan Carlos Alvarado")
            find(fuente, listOf(track("Hay una Fuente en Mi", 276, "Iglesia Cristiana"), live)).let {
                assertEquals(live, it?.track)
                assertEquals(true, it?.sameRecording)
            }
            val upload = track("Hay Una Fuente En Mi Palabra En Accion", 275, "Mauricio")
            assertEquals(upload, find(fuente, emptyList(), listOf(track("Hay una fuente en mi pista Palabra en Acción", 274, "X"), upload))?.track)
            // Otra canción del mismo artista, o la misma por otro, no sirven.
            val soledad = SpotifySong("En mi soledad", listOf("Raza De Campeones Conectados"), 229, false)
            assertNull(find(soledad, listOf(track("Misericordia", 229, "Raza De Campeones Conectados"), track("En mi soledad", 229, "Jay Murrieta"))))
            val layla = SpotifySong("Layla - 40th Anniversary Version / 2010 Remastered", listOf("Derek & The Dominos"), 424, false)
            val album = track("Layla", 470, "Derek & The Dominos")
            find(layla, listOf(track("Layla (Karaoke)", 424, "Derek & The Dominos"), album)).let {
                assertEquals(album, it?.track)
                assertEquals(false, it?.sameRecording)
            }
        }
}
