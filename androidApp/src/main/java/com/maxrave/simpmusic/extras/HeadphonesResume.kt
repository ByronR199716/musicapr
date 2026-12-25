package com.maxrave.simpmusic.extras

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.PlayerEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Musica Pr: si la música se detuvo porque se desconectaron los audífonos y vuelven a conectarse
 * en menos de 10 minutos, sigue sonando. Una pausa hecha a mano no se reanuda.
 */
object HeadphonesResume {
    private const val MAX_GAP_MS = 10 * 60 * 1000L
    private const val JUST_STOPPED_MS = 2_000L
    private var started = false

    fun start(
        context: Context,
        handler: MediaPlayerHandler,
        store: DataStoreManager,
    ) {
        if (started) return
        started = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var stoppedAt = 0L
        var noisyAt: Long? = null

        scope.launch {
            handler.controlState
                .map { it.isPlaying }
                .distinctUntilChanged()
                .collect { playing ->
                    // Si vuelve a sonar más tarde (a mano), la desconexión anterior ya no cuenta.
                    val since = noisyAt?.let { SystemClock.elapsedRealtime() - it } ?: 0L
                    if (playing && since > JUST_STOPPED_MS) noisyAt = null
                    if (!playing) stoppedAt = SystemClock.elapsedRealtime()
                }
        }

        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    val now = SystemClock.elapsedRealtime()
                    val wasPlaying = handler.controlState.value.isPlaying || now - stoppedAt < JUST_STOPPED_MS
                    noisyAt = if (wasPlaying) now else null
                }
            }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        val types =
            buildSet {
                add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
                add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
                add(AudioDeviceInfo.TYPE_USB_HEADSET)
                add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
                if (Build.VERSION.SDK_INT >= 28) add(AudioDeviceInfo.TYPE_HEARING_AID)
                if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.registerAudioDeviceCallback(
            object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                    val at = noisyAt ?: return
                    if (addedDevices.none { it.isSink && it.type in types }) return
                    noisyAt = null
                    if (SystemClock.elapsedRealtime() - at > MAX_GAP_MS) return
                    scope.launch {
                        if (store.getString(RESUME_ON_HEADPHONES_KEY).first() != "true") return@launch
                        if (!handler.controlState.value.isPlaying && handler.nowPlaying.value != null) {
                            handler.onPlayerEvent(PlayerEvent.PlayPause)
                        }
                    }
                }
            },
            Handler(Looper.getMainLooper()),
        )
    }
}
