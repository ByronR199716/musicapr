package com.maxrave.simpmusic.extras

import com.maxrave.common.Config.REMOVED_SONG_DATE_TIME
import com.maxrave.domain.data.entities.SearchHistory
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.repository.SongRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import org.koin.core.Koin
import org.koin.dsl.module

/**
 * Musica Pr: sesión privada. Mientras está encendida no se guarda historial (reproducciones,
 * búsquedas, más escuchadas) ni se envía a YouTube, Last.fm o ListenBrainz.
 * Se envuelven las interfaces de `core` porque ese submódulo no se modifica.
 */
object PrivateSession {
    private const val KEY = "musicapr_private_session"
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> get() = _enabled
    private var store: DataStoreManager? = null

    suspend fun set(value: Boolean) {
        _enabled.value = value
        store?.putString(KEY, value.toString())
    }

    /** Llamar dentro de startKoin, justo después de cargar los módulos. */
    fun install(koin: Koin) {
        // El orden importa: primero los ajustes, para que los repositorios ya reciban el envoltorio.
        val baseStore = koin.get<DataStoreManager>()
        store = baseStore
        _enabled.value = runBlocking { baseStore.getString(KEY).first() } == "true"
        koin.loadModules(listOf(module { single<DataStoreManager> { PrivateDataStore(baseStore) } }))
        val analytics = koin.get<AnalyticsRepository>()
        koin.loadModules(listOf(module { single<AnalyticsRepository> { PrivateAnalytics(analytics) } }))
        val songs = koin.get<SongRepository>()
        koin.loadModules(listOf(module { single<SongRepository> { PrivateSongs(songs) } }))
        val search = koin.get<SearchRepository>()
        koin.loadModules(listOf(module { single<SearchRepository> { PrivateSearch(search) } }))
    }

    private fun Flow<String>.offWhilePrivate(): Flow<String> =
        combine(this, enabled) { value, private -> if (private) DataStoreManager.FALSE else value }

    private class PrivateDataStore(
        private val base: DataStoreManager,
    ) : DataStoreManager by base {
        override val sendBackToGoogle: Flow<String> get() = base.sendBackToGoogle.offWhilePrivate()
        override val lastfmScrobbleEnabled: Flow<String> get() = base.lastfmScrobbleEnabled.offWhilePrivate()
        override val listenBrainzScrobbleEnabled: Flow<String> get() = base.listenBrainzScrobbleEnabled.offWhilePrivate()
    }

    private class PrivateAnalytics(
        private val base: AnalyticsRepository,
    ) : AnalyticsRepository by base {
        override suspend fun insertPlaybackEvent(
            videoId: String,
            channelIds: List<String>,
            albumBrowseId: String?,
            durationSecond: Long,
            listenedSecond: Long,
        ): Flow<Long> =
            if (enabled.value) {
                flowOf(0L)
            } else {
                base.insertPlaybackEvent(videoId, channelIds, albumBrowseId, durationSecond, listenedSecond)
            }
    }

    private class PrivateSongs(
        private val base: SongRepository,
    ) : SongRepository by base {
        // Una canción nueva se guarda igual (el reproductor la necesita), pero con fecha antigua.
        override fun insertSong(songEntity: SongEntity): Flow<Long> =
            base.insertSong(if (enabled.value) songEntity.copy(inLibrary = REMOVED_SONG_DATE_TIME) else songEntity)

        override suspend fun updateListenCount(videoId: String) {
            if (!enabled.value) base.updateListenCount(videoId)
        }

        override fun updateSongInLibrary(
            inLibrary: LocalDateTime,
            videoId: String,
        ): Flow<Int> = if (enabled.value) flowOf(0) else base.updateSongInLibrary(inLibrary, videoId)
    }

    private class PrivateSearch(
        private val base: SearchRepository,
    ) : SearchRepository by base {
        override fun insertSearchHistory(searchHistory: SearchHistory): Flow<Long> =
            if (enabled.value) flowOf(0L) else base.insertSearchHistory(searchHistory)
    }
}
