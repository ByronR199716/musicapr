package com.maxrave.simpmusic

import com.maxrave.simpmusic.extras.SpotifyImport
import com.maxrave.simpmusic.extras.SpotifyPlaylistUnavailable
import com.maxrave.simpmusic.extras.cleanSpotifyTitle
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Musica Pr: lee listas reales de Spotify. Necesita internet: solo corre con SPOTIFY_LIVE=1. */
class SpotifyLiveTest {
    @Test
    fun readsRealPlaylists() {
        if (System.getenv("SPOTIFY_LIVE") != "1") return
        runBlocking {
            for (id in listOf("37i9dQZF1DX5Ejj0EkURtP", "37i9dQZF1DX10zKzsJ2jva")) {
                val playlist = SpotifyImport.fetch(id)
                println("LIVE ${playlist.title} | ${playlist.songs.size} | ${playlist.cover}")
                playlist.songs.take(16).forEach { println("LIVE   ${cleanSpotifyTitle(it.title)} | ${it.artists} | ${it.durationSeconds}") }
                assertTrue(playlist.songs.size >= 50 && playlist.songs.all { it.durationSeconds > 0 && it.artists.isNotEmpty() })
            }
            assertFailsWith<SpotifyPlaylistUnavailable> { SpotifyImport.fetch("0000000000000000000000") }
        }
    }
}
