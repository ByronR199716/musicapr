package com.maxrave.simpmusic.extras

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.type.PlaylistType
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.simpmusic.ui.component.HomeItemContentPlaylist
import com.maxrave.simpmusic.ui.theme.typo
import kotlinx.coroutines.flow.first
import org.koin.compose.koinInject

/**
 * Musica Pr: todas las playlists del usuario en una sola lista: las que creó, las que trajo de Spotify
 * (las más nuevas primero) y las de su cuenta de YouTube. Una local sincronizada con la cuenta sale una vez.
 */
internal fun myPlaylists(
    local: List<LocalPlaylistEntity>,
    youTube: List<PlaylistsResult>,
): List<PlaylistType> {
    val synced =
        local
            .filter { it.syncState != LocalPlaylistEntity.YouTubeSyncState.NotSynced }
            .mapNotNullTo(HashSet()) { it.youtubePlaylistId?.removePrefix("VL") }
    return local.sortedByDescending { it.inLibrary } +
        youTube.distinctBy { it.browseId }.filterNot { it.browseId.removePrefix("VL") in synced }
}

/**
 * Musica Pr: [myPlaylists] en la pantalla principal de la Biblioteca. Antes solo se veían en sus pestañas.
 * [refresh]: al cambiar, se vuelven a leer las del teléfono.
 */
@Composable
fun MyPlaylistsRow(
    refresh: Any?,
    youTube: List<PlaylistsResult>,
    onOpen: (PlaylistType) -> Unit,
    onSeeAll: () -> Unit,
) {
    val repository: LocalPlaylistRepository = koinInject()
    var local by remember { mutableStateOf<List<LocalPlaylistEntity>>(emptyList()) }
    LaunchedEffect(refresh) {
        local = repository.getAllLocalPlaylists().first()
    }
    val playlists = remember(local, youTube) { myPlaylists(local, youTube) }
    if (playlists.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 15.dp, start = 10.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Mis playlists",
                style = typo().headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onSeeAll) {
                Text("Ver todas", style = typo().bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 2.dp)) {
            items(playlists, key = { if (it is PlaylistsResult) it.browseId else "local_${(it as LocalPlaylistEntity).id}" }) { playlist ->
                HomeItemContentPlaylist(onClick = { onOpen(playlist) }, data = playlist, thumbSize = 130.dp)
            }
        }
    }
}
