package com.maxrave.simpmusic.extras

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.importdata.ImportData
import com.maxrave.domain.data.model.searchResult.songs.Artist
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

    private fun track(
        title: String,
        seconds: Int,
        vararg artists: String,
    ) = Track(null, artists.map { Artist("id", it) }, "", seconds, true, false, null, null, title, title + seconds, null, null, null, null)

    @Test
    fun understandsSpanishGuests() {
        val song = SpotifySong("Starboy", listOf("The Weeknd", "Daft Punk"), 230, false)
        val right = track("Starboy (con Daft Punk)", 231, "The Weeknd")
        assertEquals(right, pickSpotifyMatch(song, listOf(track("Starboy", 276, "Piano Project"), right)))
        val feat = SpotifySong("Outside (feat. Ellie Goulding)", listOf("Calvin Harris", "Ellie Goulding"), 227, false)
        assertEquals("Outside (con Ellie Goulding)", pickSpotifyMatch(feat, listOf(track("Outside", 227, "Cardi B"), track("Outside (con Ellie Goulding)", 228, "Calvin Harris")))?.title)
        assertNull(pickSpotifyMatch(song, listOf(track("Starboy (Remix) (con Daft Punk)", 230, "The Weeknd"))))
    }

    @Test
    fun knowsTheSameRecording() {
        val factoria = SpotifySong("Todavia - Radio Edit", listOf("La Factoria"), 203, false)
        assertEquals("Todavía", pickSpotifyMatch(factoria, listOf(track("Todavía", 204, "LA FACTORIA")))?.title)
        val live = SpotifySong("Labios Rotos - En Vivo", listOf("Zoé"), 250, false)
        assertEquals("Labios Rotos (Live)", pickSpotifyMatch(live, listOf(track("Labios Rotos", 250, "Zoé"), track("Labios Rotos (Live)", 251, "Zoé")))?.title)
        assertNull(pickSpotifyMatch(SpotifySong("Labios Rotos", listOf("Zoé"), 250, false), listOf(track("Labios Rotos (En Vivo)", 251, "Zoé"))))
    }

    @Test
    fun avoidsTributeBands() {
        val song = SpotifySong("Under Pressure - Remastered 2011", listOf("Queen", "David Bowie"), 237, false)
        assertNull(pickSpotifyMatch(song, listOf(track("Under Pressure", 230, "Dream Queen")), 10, wholeTitle = true))
        assertEquals("Under Pressure (con David Bowie)", pickSpotifyMatch(song, listOf(track("Under Pressure", 237, "Dream Queen"), track("Under Pressure (con David Bowie)", 238, "Queen")))?.title)
    }

    @Test
    fun asksInSeveralWays() {
        assertEquals(
            listOf("Juan En La Ciudad Ricardo Richie Ray", "Juan En La Ciudad Bobby Cruz", "Juan En La Ciudad"),
            spotifyQueries(SpotifySong("Juan En La Ciudad", listOf("Ricardo \"Richie\" Ray", "Bobby Cruz"), 273, false)),
        )
        assertEquals(listOf("Con quién andará KAROL G", "Con quién andará"), spotifyQueries(SpotifySong("Con quién andará?", listOf("KAROL G"), 182, false)))
        assertEquals(listOf("???"), spotifyQueries(SpotifySong("???", emptyList(), 0, false)))
    }

    @Test
    fun savesTheFoundOnes() {
        val file = Json.decodeFromString(ImportData.serializer(), importFile(SpotifyPlaylist("Mi lista", null, emptyList()), listOf(track("A", 1, "X"), track("B", 2, "Y"), track("A", 1, "X"))))
        assertEquals(listOf("A1", "B2"), file.playlists.single().videoIds)
        assertEquals(listOf("A1", "B2"), file.songs.map { it.videoId })
    }
}
