package com.maxrave.simpmusic.extras

import com.maxrave.domain.data.model.importdata.LinkImportData
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SpotifyLinksTest {
    private val id = "37i9dQZF1DX5Ejj0EkURtP"
    private val playlist = MusicLink.SpotifyPlaylist(id)

    @Test
    fun findsPlaylistLinks() {
        assertEquals(playlist, findMusicLink("https://open.spotify.com/playlist/$id?si=abc123&pi=x"))
        assertEquals(playlist, findMusicLink("https://open.spotify.com/intl-es/playlist/$id"))
        assertEquals(playlist, findMusicLink("open.spotify.com/user/ana.perez/playlist/$id"))
        assertEquals(playlist, findMusicLink("Mira esta playlist en Spotify: https://open.spotify.com/playlist/$id."))
        assertEquals(playlist, findMusicLink("spotify:playlist:$id"))
        assertEquals(MusicLink.SpotifyShort("https://spotify.link/aB3_x-9"), findMusicLink("Oye https://spotify.link/aB3_x-9 !"))
    }

    @Test
    fun tellsOtherLinksApart() {
        assertEquals(MusicLink.SpotifyOther, findMusicLink("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC"))
        assertEquals(MusicLink.YouTubePlaylist("PLabc_-1"), findMusicLink("https://music.youtube.com/playlist?list=PLabc_-1&si=z"))
        assertEquals(MusicLink.YouTubePlaylist("PL9"), findMusicLink("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL9"))
        assertNull(findMusicLink("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(findMusicLink("https://noopen.spotify.com/playlist/$id"))
        assertNull(findMusicLink("compra pan y leche"))
        assertNull(findMusicLink(null))
    }

    private fun page(pageProps: String) =
        """<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":$pageProps}}</script></html>"""

    @Test
    fun readsThePage() {
        val parsed =
            parseSpotifyPage(
                page(
                    """{"state":{"data":{"entity":{"name":"Mi lista","coverArt":{"sources":[{"url":"https://i/s","height":60},{"url":"https://i/b","height":640}]},
                    "trackList":[{"title":"BbY WOW","subtitle":"KAROL G,\u00a0Judeline","duration":225400,"isExplicit":true},{"title":"Sin datos"},{"uid":"x"}]}}}}""",
                ),
            )
        assertEquals("Mi lista", parsed.title)
        assertEquals("https://i/b", parsed.cover)
        assertEquals(
            listOf(SpotifySong("BbY WOW", listOf("KAROL G", "Judeline"), 225, true), SpotifySong("Sin datos", emptyList(), 0, false)),
            parsed.songs,
        )
        val file = Json.decodeFromString(LinkImportData.serializer(), parsed.toImportFile())
        assertEquals(file.songs.map { it.key }, file.playlists.single().keys)
        assertEquals(225, file.songs.first().durationSeconds)
    }

    @Test
    fun tellsPrivateFromChanged() {
        assertFailsWith<SpotifyPlaylistUnavailable> { parseSpotifyPage(page("""{"status":404,"title":"Page not found"}""")) }
        assertFailsWith<SpotifyPlaylistUnavailable> { parseSpotifyPage(page("""{"state":{"data":{"entity":null}}}""")) }
        assertFailsWith<SpotifyPageChanged> { parseSpotifyPage(page("{}")) }
        assertFailsWith<SpotifyPageChanged> { parseSpotifyPage("<html></html>") }
    }

    @Test
    fun cleansTitles() {
        assertEquals("Hotel California", cleanSpotifyTitle("Hotel California - 2013 Remaster"))
        assertEquals("Persiana Americana", cleanSpotifyTitle("Persiana Americana - Remasterizado 2007"))
        assertEquals("Bohemian Rhapsody", cleanSpotifyTitle("Bohemian Rhapsody (Remastered 2011)"))
        assertEquals("lovely", cleanSpotifyTitle("lovely (with Khalid)"))
        assertEquals("All The Stars", cleanSpotifyTitle("All The Stars (with SZA) - From \"Black Panther: The Album\""))
        assertEquals("Feel So Close - Radio Edit", cleanSpotifyTitle("Feel So Close - Radio Edit"))
        assertEquals("De Lejitos - Remix", cleanSpotifyTitle("De Lejitos - Remix"))
        assertEquals("(From Afar)", cleanSpotifyTitle("(From Afar)"))
    }
}
