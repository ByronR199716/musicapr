package com.maxrave.simpmusic.extras

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.simpmusic.Platform
import com.maxrave.simpmusic.getPlatform
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

private const val DONE_KEY = "musicapr_history_defaults"
private const val PENDING = "pending"
private const val DONE = "done"

// Las claves con las que `core` guarda los dos ajustes; sin valor = nadie los tocó.
private const val GOOGLE_KEY = "send_back_to_google"
private const val LOCAL_KEY = "local_tracking_enabled"
private const val SMART_DOWNLOADS_KEY = "smart_downloads_enabled"

/**
 * Musica Pr: los dos historiales vienen encendidos. `core` los trae apagados y no se toca, así que se
 * encienden aquí una sola vez, y solo los que el usuario nunca cambió. El aviso lo cuenta y deja
 * apagarlos; sale hasta que se responde.
 */
@Composable
fun HistoryDefaultsNotice() {
    val store: DataStoreManager = koinInject()
    val scope = rememberCoroutineScope()
    val isAndroid = getPlatform() == Platform.Android
    var show by remember { mutableStateOf(false) }
    var turnedOn by remember { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(Unit) {
        HiddenSettings.apply(store)
        // Descargas inteligentes, encendidas mientras nadie las haya tocado (apagarlas en Ajustes se respeta).
        // Escogen las canciones del historial local y descargan solo con Wi-Fi.
        if (isAndroid && store.getString(SMART_DOWNLOADS_KEY).first() == null) store.setSmartDownloadsEnabled(true)
        val saved = store.getString(DONE_KEY).first()
        if (saved == DONE) return@LaunchedEffect
        val ours =
            if (saved == null) {
                listOf(GOOGLE_KEY, LOCAL_KEY).filter { store.getString(it).first() == null }
            } else {
                // El aviso quedó sin responder: no se cuentan los que ya apagó en Ajustes.
                saved.substringAfter(':', "").split(',').filter {
                    it.isNotEmpty() && store.getString(it).first() != DataStoreManager.FALSE
                }
            }
        if (ours.isEmpty()) {
            store.putString(DONE_KEY, DONE)
            return@LaunchedEffect
        }
        // Se anota antes de encender: si la app se cierra a mitad, la próxima vez se completa.
        store.putString(DONE_KEY, ours.joinToString(",", prefix = "$PENDING:"))
        ours.forEach { store.setHistory(it, true) }
        turnedOn = ours.toSet()
        show = true
    }

    if (!show) return

    fun answer(keep: Boolean) {
        show = false
        scope.launch {
            if (!keep) turnedOn.forEach { store.setHistory(it, false) }
            store.putString(DONE_KEY, DONE)
        }
    }
    AlertDialog(
        // Tocar afuera o "atrás" solo lo cierra: vuelve a salir la próxima vez.
        onDismissRequest = { show = false },
        title = { Text("Recomendaciones a tu gusto") },
        text = {
            Text(
                buildString {
                    append("Para recomendarte mejor música, la app ahora recuerda lo que escuchas")
                    if (LOCAL_KEY in turnedOn) append(if (isAndroid) " en este teléfono" else " en esta computadora")
                    append(".")
                    if (GOOGLE_KEY in turnedOn) {
                        append("\n\nSi inicias sesión en YouTube, también se guarda en el historial de tu cuenta de Google.")
                    }
                    if (isAndroid && LOCAL_KEY in turnedOn) {
                        append("\n\nCon Wi-Fi, también descarga sola las canciones que más escuchas para oírlas sin internet.")
                    }
                    append("\n\nPuedes cambiarlo cuando quieras en Ajustes.")
                },
            )
        },
        confirmButton = { TextButton(onClick = { answer(true) }) { Text("Entendido") } },
        dismissButton = { TextButton(onClick = { answer(false) }) { Text("Desactivar") } },
    )
}

private suspend fun DataStoreManager.setHistory(
    key: String,
    on: Boolean,
) = when (key) {
    GOOGLE_KEY -> setSendBackToGoogle(on)
    else -> setLocalTrackingEnabled(on)
}
