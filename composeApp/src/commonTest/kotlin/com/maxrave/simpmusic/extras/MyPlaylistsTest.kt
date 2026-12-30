package com.maxrave.simpmusic.extras

import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class MyPlaylistsTest {
    private fun local(
        title: String,
        day: Int,
        youTubeId: String? = null,
        sync: Int = LocalPlaylistEntity.YouTubeSyncState.NotSynced,
    ) = LocalPlaylistEntity(id = day.toLong(), title = title, inLibrary = LocalDateTime(2026, 12, day, 0, 0), youtubePlaylistId = youTubeId, syncState = sync)

    private fun account(
        title: String,
        id: String,
    ) = PlaylistsResult("yo", id, "", "", "Playlist", emptyList(), title)

    @Test
    fun oneListWithoutRepeats() {
        val all =
            myPlaylists(
                listOf(local("Vieja", 1), local("Nueva", 9), local("Sincronizada", 5, "PL1", LocalPlaylistEntity.YouTubeSyncState.Synced)),
                listOf(account("Sincronizada", "VLPL1"), account("De mi cuenta", "VLPL2"), account("De mi cuenta", "VLPL2")),
            )
        assertEquals(
            listOf("Nueva", "Sincronizada", "Vieja", "De mi cuenta"),
            all.map { if (it is PlaylistsResult) it.title else (it as LocalPlaylistEntity).title },
        )
    }
}
