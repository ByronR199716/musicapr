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
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.simpmusic.ui.component.HomeItemContentPlaylist
import com.maxrave.simpmusic.ui.theme.typo
import kotlinx.coroutines.flow.first
import org.koin.compose.koinInject

private const val SHOWN = 10

/**
 * Musica Pr: las playlists del usuario (las que creó y las que trajo de Spotify) en la pantalla
 * principal de la Biblioteca, las más nuevas primero. Antes solo se veían en su pestaña.
 * [refresh]: al cambiar, se vuelven a leer.
 */
@Composable
fun MyPlaylistsRow(
    refresh: Any?,
    onOpen: (Long) -> Unit,
    onSeeAll: () -> Unit,
) {
    val repository: LocalPlaylistRepository = koinInject()
    var playlists by remember { mutableStateOf<List<LocalPlaylistEntity>>(emptyList()) }
    LaunchedEffect(refresh) {
        playlists = repository.getAllLocalPlaylists().first().sortedByDescending { it.inLibrary }
    }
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
            items(playlists.take(SHOWN), key = { it.id }) { playlist ->
                HomeItemContentPlaylist(onClick = { onOpen(playlist.id) }, data = playlist, thumbSize = 130.dp)
            }
        }
    }
}
