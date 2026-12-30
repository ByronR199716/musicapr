package com.maxrave.simpmusic.extras

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.simpmusic.expect.readClipboardLink
import com.maxrave.simpmusic.ui.component.EndOfModalBottomSheet
import com.maxrave.simpmusic.ui.component.SheetHandle
import com.maxrave.simpmusic.ui.component.SheetSurface
import com.maxrave.simpmusic.ui.icon.CheckCircle
import com.maxrave.simpmusic.ui.icon.Download
import com.maxrave.simpmusic.ui.icon.Error
import com.maxrave.simpmusic.ui.icon.KeyboardArrowRight
import com.maxrave.simpmusic.ui.icon.QueueMusic
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.navigation.destination.list.AlbumDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.LocalPlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.PlaylistDestination
import com.maxrave.simpmusic.ui.theme.typo
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

/** El verde del ícono de SpotMusic. */
private val Green = Color(0xFF00E640)

/** Musica Pr: la hoja "Traer mi música de Spotify" y el aviso cuando hay un enlace copiado. Una sola en toda la app. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyImportHost(navController: NavController) {
    if (!SpotifyImport.available) return
    val store: DataStoreManager = koinInject()
    val visible by SpotifyImport.visible.collectAsStateWithLifecycle()
    val step by SpotifyImport.step.collectAsStateWithLifecycle()
    val youTubePlaylist by SpotifyImport.youTubePlaylist.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { SpotifyImport.tidyFirstImports(store) }

    // Android solo deja leer lo copiado cuando la app está al frente y con el foco.
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) {
        if (!focused) return@LaunchedEffect
        delay(500)
        SpotifyImport.checkClipboard(store)
    }

    LaunchedEffect(youTubePlaylist) {
        val id = youTubePlaylist ?: return@LaunchedEffect
        SpotifyImport.youTubePlaylistOpened()
        if (id.startsWith("OLAK5uy_")) {
            navController.navigate(AlbumDestination(browseId = id))
        } else {
            navController.navigate(PlaylistDestination(playlistId = if (id.startsWith("VL")) id else "VL$id"))
        }
    }

    val current = step
    if (!visible || current == null) return
    ModalBottomSheet(
        onDismissRequest = SpotifyImport::hide,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color.Transparent,
        contentColor = Color.Transparent,
        dragHandle = null,
        scrimColor = Color.Black.copy(alpha = .5f),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        SheetSurface(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.ime.exclude(WindowInsets.navigationBars))
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SheetHandle()
                when (current) {
                    is SpotifyImport.Step.Guide -> Guide(current.error)
                    is SpotifyImport.Step.Detected -> Detected(current.link)
                    is SpotifyImport.Step.Reading -> Reading()
                    is SpotifyImport.Step.Preview -> Preview(current.playlist)
                    is SpotifyImport.Step.Matching -> Matching(current)
                    is SpotifyImport.Step.Done -> {
                        Done(current) { id ->
                            SpotifyImport.hide()
                            navController.navigate(LocalPlaylistDestination(id))
                        }
                    }
                    is SpotifyImport.Step.Failed -> Failed(current)
                }
                EndOfModalBottomSheet()
            }
        }
    }
}

/** La tarjeta que va arriba en la Biblioteca. */
@Composable
fun SpotifyImportCard() {
    Row(
        modifier =
            Modifier
                .padding(start = 10.dp, end = 10.dp, top = 10.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = SpotifyImport::open)
                .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Badge(SimpIcons.Download, 44)
        Column(Modifier.weight(1f)) {
            Text("Traer mi música de Spotify", style = typo().titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "Copia el enlace de tu playlist y listo",
                style = typo().bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(SimpIcons.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Guide(error: String?) {
    var link by remember { mutableStateOf("") }
    var pasteError by remember(error) { mutableStateOf<String?>(null) }
    Title("Traer mi música de Spotify")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GuideStep(1, "Abre tu playlist en Spotify", "Debe ser pública: tres puntos (⋮) > Hacer pública.")
        GuideStep(2, "Toca Compartir > Copiar enlace", "O elige SpotMusic en la lista de apps para compartir.")
        GuideStep(3, "Vuelve aquí y toca Pegar enlace", "Buscamos tus canciones y te creamos la playlist.")
    }
    (pasteError ?: error)?.let { ErrorText(it) }
    MainButton("Pegar enlace") {
        val copied = readClipboardLink(onlyIfLooksLikeLink = false)
        if (copied.isNullOrBlank()) {
            pasteError = "No hay nada copiado. Copia el enlace de tu playlist en Spotify y vuelve."
        } else {
            SpotifyImport.load(copied)
        }
    }
    OutlinedTextField(
        value = link,
        onValueChange = { link = it },
        label = { Text("O escribe el enlace aquí") },
        singleLine = true,
        trailingIcon = {
            if (link.isNotBlank()) {
                TextButton(onClick = { SpotifyImport.load(link) }) { Text("Buscar") }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Detected(link: String) {
    Badge(SimpIcons.QueueMusic, 64)
    Title("Encontramos un enlace de Spotify")
    Body("Acabas de copiar una playlist. ¿La traemos a SpotMusic?")
    MainButton("Sí, traerla") { SpotifyImport.load(link) }
    SecondButton("Ahora no", SpotifyImport::hide)
}

@Composable
private fun Reading() {
    Title("Abriendo tu playlist…")
    CircularProgressIndicator(Modifier.padding(16.dp), color = Green)
    SecondButton("Cancelar", SpotifyImport::cancel)
}

@Composable
private fun Preview(playlist: SpotifyPlaylist) {
    if (playlist.cover != null) {
        AsyncImage(
            model = playlist.cover,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(150.dp).clip(RoundedCornerShape(12.dp)),
        )
    } else {
        Badge(SimpIcons.QueueMusic, 64)
    }
    Title(playlist.title)
    Body(songs(playlist.songs.size))
    if (playlist.songs.size >= SPOTIFY_PAGE_LIMIT) {
        Body(
            "Spotify solo deja ver las primeras $SPOTIFY_PAGE_LIMIT canciones. Si tu playlist tiene más, " +
                "divídela en varias y trae cada una.",
        )
    }
    MainButton("Traer a mi biblioteca") { SpotifyImport.import(playlist) }
    SecondButton("Cancelar", SpotifyImport::hide)
}

@Composable
private fun Matching(step: SpotifyImport.Step.Matching) {
    Title("Buscando tus canciones…")
    Body(step.title)
    LinearProgressIndicator(
        progress = { if (step.total > 0) step.processed.toFloat() / step.total else 0f },
        modifier = Modifier.fillMaxWidth(),
        color = Green,
    )
    Body("${step.processed} de ${step.total}")
    MainButton("Seguir usando la app", SpotifyImport::hide)
    Body("Te avisamos cuando esté lista. No cierres la app.")
    SecondButton("Cancelar", SpotifyImport::cancel)
}

@Composable
private fun Done(
    step: SpotifyImport.Step.Done,
    onOpen: (Long) -> Unit,
) {
    if (step.found == 0) {
        Icon(SimpIcons.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(64.dp))
        Title("No encontramos esas canciones")
        Body("Ninguna de las ${step.total} canciones está en YouTube Music, así que no se creó la playlist.")
        MainButton("Entendido", SpotifyImport::hide)
        return
    }
    Icon(SimpIcons.CheckCircle, contentDescription = null, tint = Green, modifier = Modifier.size(64.dp))
    Title("¡Lista! Ya está en tu biblioteca")
    Body("${step.title}: encontramos ${step.found} de ${songs(step.total)}.")
    if (step.otherVersion.isNotEmpty()) {
        Body("En estas pusimos otra versión del mismo artista:")
        SongNames(step.otherVersion)
    }
    if (step.found < step.total) {
        Body(if (step.failed > 0) "Algunas no se pudieron buscar porque falló el internet. Faltaron:" else "Estas no las encontramos:")
        SongNames(step.missing)
    }
    val id = step.playlistId
    if (id != null) {
        MainButton("Ver mi playlist") { onOpen(id) }
        SecondButton("Traer otra", SpotifyImport::open)
    } else {
        MainButton("Entendido", SpotifyImport::hide)
    }
}

@Composable
private fun SongNames(names: List<String>) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 130.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        names.forEach { Text("• $it", style = typo().bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun Failed(step: SpotifyImport.Step.Failed) {
    Icon(SimpIcons.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(64.dp))
    Title("No se pudo traer")
    Body(step.message)
    val playlist = step.playlist
    MainButton("Intentar otra vez") { if (playlist != null) SpotifyImport.import(playlist) else SpotifyImport.open() }
    SecondButton("Cerrar", SpotifyImport::hide)
}

private fun songs(count: Int): String = if (count == 1) "1 canción" else "$count canciones"

@Composable
private fun Title(text: String) {
    Text(
        text,
        style = typo().titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun Body(text: String) {
    Text(text, style = typo().bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

@Composable
private fun ErrorText(text: String) {
    Text(text, style = typo().bodyMedium, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
}

@Composable
private fun MainButton(
    text: String,
    onClick: () -> Unit,
) {
    // El estilo de la app trae su propio gris para el texto: sin color aquí, no se lee sobre el botón.
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(50.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.Black),
    ) { Text(text, style = typo().titleSmall, color = Color.Black) }
}

@Composable
private fun SecondButton(
    text: String,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(text, color = MaterialTheme.colorScheme.onSurface) }
}

@Composable
private fun GuideStep(
    number: Int,
    title: String,
    detail: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(Green), contentAlignment = Alignment.Center) {
            Text("$number", style = typo().titleSmall, color = Color.Black)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = typo().titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, style = typo().bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Badge(
    icon: ImageVector,
    size: Int,
) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(Green), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = Color.Black, modifier = Modifier.size((size * .55f).dp))
    }
}
