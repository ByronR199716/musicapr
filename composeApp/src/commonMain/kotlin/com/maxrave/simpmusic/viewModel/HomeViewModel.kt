package com.maxrave.simpmusic.viewModel

import androidx.lifecycle.viewModelScope
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.blocked.withoutBlocked
import com.maxrave.domain.data.model.home.HomeItem
import com.maxrave.domain.data.model.home.chart.Chart
import com.maxrave.domain.data.model.mood.Mood
import com.maxrave.domain.extension.now
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.DataStoreManager.Values.TRUE
import com.maxrave.domain.mediaservice.handler.PlaylistType
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.BlockedContentRepository
import com.maxrave.domain.repository.HomeRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.REPLAY_MIX_PLAYLIST_ID
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.toTrack
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.extras.HomeCache
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.atTime
import org.koin.core.component.inject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.home_most_played
import simpmusic.composeapp.generated.resources.music_video
import simpmusic.composeapp.generated.resources.new_release
import simpmusic.composeapp.generated.resources.song
import simpmusic.composeapp.generated.resources.view_count
import com.maxrave.domain.manager.NetworkPrefs
import com.maxrave.ktorext.network.AppNetwork
import kotlinx.coroutines.flow.map
import com.maxrave.domain.manager.DataStoreManager.Values.FALSE

class HomeViewModel(
    private val dataStoreManager: DataStoreManager,
    private val homeRepository: HomeRepository,
    private val blockedContentRepository: BlockedContentRepository,
) : BaseViewModel() {
    private val _homeItemList: MutableStateFlow<List<HomeItem>> =
        MutableStateFlow(arrayListOf())
    val homeItemList: StateFlow<List<HomeItem>> = _homeItemList

    private var _homeListState = MutableStateFlow<ListState>(ListState.IDLE)
    val homeListState: StateFlow<ListState> = _homeListState

    private var _continuation = MutableStateFlow<String?>(null)
    val continuation: StateFlow<String?> = _continuation

    private val _exploreMoodItem: MutableStateFlow<Mood?> = MutableStateFlow(null)
    val exploreMoodItem: StateFlow<Mood?> = _exploreMoodItem
    private val _accountInfo: MutableStateFlow<Pair<String?, String?>?> = MutableStateFlow(null)
    val accountInfo: StateFlow<Pair<String?, String?>?> = _accountInfo

    private var homeJob: Job? = null
    private var chartJob: Job? = null
    private var continueJob: Job? = null

    // Musica Pr: el Inicio nuevo que llegó mientras el usuario ya usaba el guardado (HomeCache).
    private var pendingHome: HomePage? = null
    private var showingSaved = false
    private var homeUntouched = true

    private class HomePage(
        val items: List<HomeItem>,
        val background: String?,
    )

    /** Todo lo que cambia el Inicio: si algo de esto cambia, se vuelve a pedir. */
    private data class HomeSource(
        val location: String,
        val language: String,
        val cookie: String,
        val params: String?,
    )

    val showSnackBarErrorState = MutableSharedFlow<String>()

    private val _chart: MutableStateFlow<Chart?> = MutableStateFlow(null)
    val chart: StateFlow<Chart?> = _chart
    private val _newRelease: MutableStateFlow<List<HomeItem>> = MutableStateFlow(arrayListOf())
    val newRelease: StateFlow<List<HomeItem>> = _newRelease
    var regionCodeChart: MutableStateFlow<String?> = MutableStateFlow(null)

    val loading = MutableStateFlow<Boolean>(true)
    val loadingChart = MutableStateFlow<Boolean>(true)

    private val _songEntity: MutableStateFlow<SongEntity?> = MutableStateFlow(null)
    val songEntity: StateFlow<SongEntity?> = _songEntity

    private var _params: MutableStateFlow<String?> = MutableStateFlow(null)
    val params: StateFlow<String?> = _params

    private val analyticsRepository: AnalyticsRepository by inject()
    private val songRepository: SongRepository by inject()
    private val _mostPlayed: MutableStateFlow<List<SongEntity>> = MutableStateFlow(emptyList())
    val mostPlayed: StateFlow<List<SongEntity>> = _mostPlayed

    // For showing alert that should log in to YouTube
    private val _showLogInAlert: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val showLogInAlert: StateFlow<Boolean> = _showLogInAlert

    val dataSyncId =
        dataStoreManager
            .dataSyncId
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    private val _mainHomeThumbnail: MutableStateFlow<String?> = MutableStateFlow(null)
    val mainHomeThumbnail: StateFlow<String?> = _mainHomeThumbnail

    // The page background image YouTube sends with Home, null when it sends none.
    private val _homeBackground: MutableStateFlow<String?> = MutableStateFlow(null)
    val homeBackground: StateFlow<String?> = _homeBackground

    // Downloaded music only: Home shows its own state instead of the feed.
    private val _offlineOnly = MutableStateFlow(false)
    val offlineOnly: StateFlow<Boolean> = _offlineOnly

    fun turnOffOfflineOnly() {
        viewModelScope.launch { dataStoreManager.putString(NetworkPrefs.OFFLINE_ONLY, FALSE) }
    }

    init {
        if (runBlocking { dataStoreManager.cookie.first() }.isEmpty() &&
            runBlocking {
                dataStoreManager.shouldShowLogInRequiredAlert.first() == TRUE
            }
        ) {
            _showLogInAlert.update { true }
        }
        viewModelScope.launch {
            dataStoreManager.getString(NetworkPrefs.OFFLINE_ONLY).map { it == TRUE }.distinctUntilChanged().collect { on ->
                val wasOn = _offlineOnly.value
                _offlineOnly.value = on
                if (wasOn && !on) {
                    // The network gate opens when AppNetwork hears of it, which can be a moment after this.
                    AppNetwork.settings.first { !it.offlineOnly }
                    getHomeItemList(params.value)
                }
            }
        }
        // Musica Pr: mientras falten para llenar la cuadrícula, se revisa con cada canción que cambia.
        viewModelScope.launch {
            mediaPlayerHandler.nowPlayingState.map { it.songEntity?.videoId }.distinctUntilChanged().collect {
                if (_mostPlayed.value.size < MOST_PLAYED_COUNT) loadMostPlayed()
            }
        }
        // A page arrives without what was blocked before it; this takes out what is blocked while it is up.
        viewModelScope.launch {
            blockedContentRepository.blocked.collect { blocked ->
                _homeItemList.update { it.withoutBlocked(blocked) }
                _newRelease.update { it.withoutBlocked(blocked) }
            }
        }
        viewModelScope.launch {
            // Musica Pr: una sola petición por cambio. Antes había cinco avisos por separado y al abrir la
            // app cada uno pedía el Inicio completo, cancelando el anterior.
            launch {
                var last: HomeSource? = null
                combine(
                    dataStoreManager.location,
                    dataStoreManager.language,
                    dataStoreManager.cookie,
                    params,
                ) { location, language, cookie, params ->
                    HomeSource(location, language, cookie, params)
                }.distinctUntilChanged().collectLatest { source ->
                    val before = last
                    if (before != null && before.copy(params = source.params) != source) {
                        // Cuenta, región o idioma nuevos con la app abierta: `core` los aplica por su lado.
                        loading.value = true
                        delay(1000)
                    }
                    last = source
                    if (before?.cookie != source.cookie) emitAccountInfo()
                    if (before == null && source.params == null) showSavedHome()
                    getHomeItemList(source.params, keepShown = before == null && showingSaved)
                }
            }
            homeItemList.collectLatest { list ->
                _mainHomeThumbnail.value =
                    list
                        .firstOrNull()
                        ?.contents
                        ?.firstOrNull()
                        ?.thumbnails
                        ?.lastOrNull()
                        ?.url
            }
        }
    }

    private suspend fun emitAccountInfo() {
        _accountInfo.emit(
            Pair(
                dataStoreManager.getString("AccountName").first(),
                dataStoreManager.getString("AccountThumbUrl").first(),
            ),
        )
    }

    /** De quién es el Inicio guardado. Solo se guarda este resumen, nunca la cookie. */
    private suspend fun homeOwner(): String {
        val account = dataStoreManager.cookie.first() + "|" + dataStoreManager.pageId.first() + "|" + dataStoreManager.authUser.first()
        return "${account.hashCode()}|${account.length}|${dataStoreManager.location.first()}|${dataStoreManager.language.first()}"
    }

    private suspend fun showSavedHome() {
        val saved = HomeCache.read(homeOwner()) ?: return
        val items = saved.shelves.withoutBlocked(blockedContentRepository.blocked.first())
        if (items.isEmpty()) return
        showingSaved = true
        _homeItemList.value = items
        _homeBackground.value = saved.background
        loading.value = false
    }

    /**
     * La pantalla avisa si sigue arriba del todo y sin que nadie la haya tocado: solo así se cambia el
     * Inicio guardado por el nuevo delante del usuario.
     */
    fun setHomeUntouched(untouched: Boolean) {
        homeUntouched = untouched
    }

    /** El Inicio vuelve a mostrarse: buen momento para poner el nuevo que estaba esperando. */
    fun onHomeShown(atTop: Boolean) {
        loadMostPlayed()
        if (atTop) pendingHome?.let { showHome(it) }
    }

    private fun showHome(page: HomePage) {
        pendingHome = null
        showingSaved = false
        _homeItemList.value = page.items.distinct()
        _homeBackground.value = page.background
    }

    /** Lo más escuchado de la última semana, luego del último mes y, si falta, de siempre. */
    private fun loadMostPlayed() {
        viewModelScope.launch {
            val blocked = blockedContentRepository.blocked.first()
            val recent = loadReplayMixSongs(analyticsRepository, songRepository)
            // Con poco historial (una instalación nueva) cuenta también lo de hoy.
            val songs =
                (if (recent.size < MOST_PLAYED_COUNT) recent + playedToday() + songRepository.getMostPlayedSongs().first() else recent)
                    .distinctBy { it.videoId }
                    .filterNot { blocked.blocks(it.toTrack()) }
                    .take(MOST_PLAYED_COUNT)
            // De dos en dos, para que la cuadrícula no quede con un hueco.
            _mostPlayed.value = songs.take(songs.size - songs.size % 2)
        }
    }

    private suspend fun playedToday(): List<SongEntity> {
        val today = now()
        val ids =
            analyticsRepository
                .queryTopPlayedSongsInRange(today.date.atTime(0, 0), today)
                .first()
                .map { it.videoId }
        return if (ids.isEmpty()) emptyList() else songRepository.getSongsByListVideoId(ids).first()
    }

    /**
     * Suena la que se tocó y detrás canciones parecidas, en un orden distinto cada vez, como en Spotify.
     * Las otras más escuchadas no entran, que son las que se repetían; solo se usan si YouTube no responde.
     * Al acabarse sigue la radio de la última, que por el orden al azar tampoco es siempre la misma.
     */
    fun playMostPlayed(song: SongEntity) {
        val track = song.toTrack()
        val others = _mostPlayed.value.filter { it.videoId != song.videoId }
        setQueueData(
            QueueData.Data(
                listTracks = arrayListOf(track),
                firstPlayedTrack = track,
                playlistId = REPLAY_MIX_PLAYLIST_ID,
                playlistName = getString(Res.string.home_most_played),
                playlistType = PlaylistType.RADIO,
                continuation = null,
            ),
        )
        mostPlayedJob?.cancel()
        mostPlayedJob =
            viewModelScope.launch {
                mediaPlayerHandler.loadMediaItem(track, MOST_PLAYED_CLICK)
                // En ese caso el reproductor la rechazó y avisó: no hay nada que poner detrás.
                if (track.isExplicit && dataStoreManager.explicitContentEnabled.first() == FALSE) return@launch
                val known = others.map { it.videoId }.toSet() + song.videoId
                val radio =
                    songRepository
                        .getRelatedData(song.videoId)
                        .catch { Logger.w(tag, "Most played radio: ${it.message}") }
                        .firstOrNull()
                        ?.data
                        ?.first
                        .orEmpty()
                        .filter { it.videoId !in known }
                        .distinctBy { it.videoId }
                val next = radio.ifEmpty { others.map { it.toTrack() } }.shuffled()
                // Mientras llegaba la radio se pudo haber puesto otra cosa.
                val queue = mediaPlayerHandler.queueData.value?.data
                if (queue?.playlistId == REPLAY_MIX_PLAYLIST_ID && queue.firstPlayedTrack == track && next.isNotEmpty()) {
                    mediaPlayerHandler.loadMoreCatalog(next.toCollection(arrayListOf()))
                }
            }
    }

    private var mostPlayedJob: Job? = null

    fun doneShowLogInAlert(neverShowAgain: Boolean = false) {
        viewModelScope.launch {
            _showLogInAlert.update { false }
            if (neverShowAgain) {
                dataStoreManager.setShouldShowLogInRequiredAlert(false)
            }
        }
    }

    /**
     * [keepShown] deja en pantalla el Inicio guardado mientras llega el nuevo, en vez del esqueleto gris.
     * Musica Pr: el Inicio se muestra apenas llega; géneros, rankings y estrenos entran cada uno por su
     * cuenta. Antes se esperaba a los cuatro, y el más lento retrasaba todo.
     */
    fun getHomeItemList(
        params: String? = null,
        keepShown: Boolean = false,
    ) {
        homeJob?.cancel()
        continueJob?.cancel()
        pendingHome = null
        if (!keepShown) {
            showingSaved = false
            loading.value = true
        }
        _homeListState.value = ListState.LOADING
        homeJob =
            viewModelScope.launch {
                launch {
                    homeRepository
                        .getMoodAndMomentsData()
                        .catch { Logger.w(tag, "Moods: ${it.message}") }
                        .collect { _exploreMoodItem.value = (it as? Resource.Success)?.data }
                }
                launch {
                    homeRepository
                        .getNewRelease(
                            getString(Res.string.new_release),
                            getString(Res.string.music_video),
                        ).catch { Logger.w(tag, "New releases: ${it.message}") }
                        .collect { _newRelease.value = (it as? Resource.Success)?.data ?: listOf() }
                }
                launch { exploreChart(dataStoreManager.chartKey.first()) }

                val owner = homeOwner()
                var home = requestHome(params)
                if (home !is Resource.Success) {
                    delay(RETRY_DELAY_MS)
                    home = requestHome(params)
                }
                val data = home.data
                if (home is Resource.Success && data != null) {
                    val page = HomePage(data.second, data.third)
                    if (showingSaved && !homeUntouched) pendingHome = page else showHome(page)
                    _continuation.value = data.first
                    if (params == null && page.items.isNotEmpty()) {
                        launch { HomeCache.write(owner, page.items, page.background) }
                    }
                } else {
                    Logger.w(tag, "getHomeItemList: ${home.message}")
                    _continuation.value = null
                    // Sin internet se muestra el aviso de siempre, salvo que ya esté usando el guardado.
                    if (!showingSaved || homeUntouched) {
                        showingSaved = false
                        _homeItemList.value = listOf()
                    }
                }
                _homeListState.value =
                    if (continuation.value.isNullOrEmpty()) ListState.PAGINATION_EXHAUST else ListState.IDLE
                loading.value = false
                if (dataStoreManager.cookie.first().isNotEmpty()) emitAccountInfo()
                if (home is Resource.Error) home.message?.let { showSnackBarErrorState.emit(it) }
            }
    }

    private suspend fun requestHome(params: String?): Resource<Triple<String?, List<HomeItem>, String?>> =
        homeRepository
            .getHomeData(
                params,
                getString(Res.string.view_count),
                getString(Res.string.song),
            ).catch { emit(Resource.Error(it.message.toString())) }
            .firstOrNull() ?: Resource.Error("Home could not be read")

    /** A shelf's "Play all": YouTube's own finite queue of that shelf's songs. */
    fun playAll(item: HomeItem) {
        item.playAllEndpoint?.let { playFromEndpoint(it, item.title) }
    }

    fun getContinueHomeItem(continuation: String?) {
        if (_homeListState.value != ListState.IDLE) return
        if (continuation.isNullOrEmpty()) {
            _homeListState.value = ListState.PAGINATION_EXHAUST
            return
        }
        log("Get more home item with continuation: $continuation")
        _homeListState.value = ListState.PAGINATING
        continueJob =
            viewModelScope.launch {
                var home = requestMoreHome(continuation)
                // Musica Pr: con mala señal se insiste dos veces antes de dar la lista por terminada.
                for (attempt in 1..2) {
                    if (home is Resource.Success) break
                    delay(RETRY_DELAY_MS * attempt)
                    home = requestMoreHome(continuation)
                }
                val data = home.data
                if (home is Resource.Success && data != null) {
                    // Las filas nuevas siguen a las que están en pantalla: ya no se cambian por las otras.
                    pendingHome = null
                    // distinct: dos filas idénticas tendrían la misma clave en la lista y la app se cerraría.
                    _homeItemList.update { (it + data.second).distinct() }
                    val next = data.first?.takeIf { it.isNotEmpty() && it != continuation }
                    _continuation.value = next
                    _homeListState.value = if (next == null) ListState.PAGINATION_EXHAUST else ListState.IDLE
                } else {
                    _continuation.value = null
                    _homeListState.value = ListState.PAGINATION_EXHAUST
                    Logger.w(tag, "getContinueHomeItem: ${home.message}")
                    showSnackBarErrorState.emit(home.message ?: "Unknown error")
                }
            }
    }

    private suspend fun requestMoreHome(continuation: String): Resource<Pair<String?, List<HomeItem>>> =
        homeRepository
            .getHomeDataContinue(
                continuation,
                getString(Res.string.view_count),
                getString(Res.string.song),
            ).catch { emit(Resource.Error(it.message.toString())) }
            .firstOrNull() ?: Resource.Error("Home could not be read")

    fun exploreChart(region: String) {
        chartJob?.cancel()
        chartJob =
            viewModelScope.launch {
                loadingChart.value = true
                regionCodeChart.value = region
                val values =
                    homeRepository
                        .getChartData(region)
                        .catch { Logger.w(tag, "Chart: ${it.message}") }
                        .firstOrNull()
                dataStoreManager.setChartKey(region)
                _chart.value = (values as? Resource.Success)?.data
                loadingChart.value = false
            }
    }

    fun setParams(params: String?) {
        _params.value = params
    }

    override fun onCleared() {
        super.onCleared()
        homeJob?.cancel()
    }

    companion object {
        private const val RETRY_DELAY_MS = 1500L
        private const val MOST_PLAYED_COUNT = 10

        // Un tipo propio: con los de siempre el reproductor pone detrás la radio en su orden fijo.
        private const val MOST_PLAYED_CLICK = "MOST_PLAYED_CLICK"

        // Home params
        const val HOME_PARAMS_RELAX = "ggM8SgQIBxADSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_SLEEP = "ggM8SgQIBxABSgQIBRADSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_ENERGIZE = "ggM8SgQIBxABSgQIBRABSgQICRADSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_SAD = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChADSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_ROMANCE = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRADSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_FEEL_GOOD = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBADSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_WORKOUT = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBADSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_PARTY = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhADSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_COMMUTE = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxADSgQIBhAB"
        const val HOME_PARAMS_FOCUS = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAD"
    }
}