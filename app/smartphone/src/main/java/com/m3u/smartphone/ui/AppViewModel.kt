package com.m3u.smartphone.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.filter
import androidx.paging.insertHeaderItem
import androidx.paging.map as pagingMap
import androidx.work.WorkManager
import com.m3u.business.playlist.ChannelWithProgramme
import com.m3u.core.foundation.architecture.preferences.PreferredLanguage
import com.m3u.core.foundation.architecture.preferences.PreferencesKeys
import com.m3u.core.foundation.architecture.preferences.Settings
import com.m3u.core.foundation.architecture.preferences.flowOf
import com.m3u.core.foundation.util.paging.PagingSourceRegistry
import com.m3u.core.foundation.util.paging.trackedPagerFlow
import com.m3u.data.api.TvApiDelegate
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.ChannelMediaTracks
import com.m3u.data.language.ChannelLanguageFilterMode
import com.m3u.data.repository.channel.ChannelRepository
import com.m3u.data.repository.extension.ExtensionContributionRepository
import com.m3u.data.repository.playlist.PlaylistRepository
import com.m3u.data.repository.tracks.ChannelMediaTracksRepository
import com.m3u.data.repository.tv.ConnectionToTvValue
import com.m3u.data.repository.tv.TvRepository
import com.m3u.data.tv.model.RemoteDirection
import com.m3u.data.tv.model.TvInfo
import com.m3u.data.worker.SubscriptionWorker
import com.m3u.smartphone.ui.common.connect.RemoteControlSheetValue
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
@OptIn(FlowPreview::class)
class AppViewModel @Inject constructor(
    private val playlistRepository: PlaylistRepository,
    private val channelRepository: ChannelRepository,
    private val channelMediaTracksRepository: ChannelMediaTracksRepository,
    private val extensionContributionRepository: ExtensionContributionRepository,
    private val settings: Settings,
    private val workManager: WorkManager,
    private val tvRepository: TvRepository,
    private val tvApi: TvApiDelegate,
) : ViewModel() {
    var searchQuery = mutableStateOf("")
    var languageFilterMode by mutableStateOf(ChannelLanguageFilterMode.ALL)
    var includeUntaggedInLanguageFilter by mutableStateOf(false)

    val preferredLanguage: StateFlow<String> = settings
        .flowOf(PreferencesKeys.PREFERRED_LANGUAGE)
        .map(PreferredLanguage::normalize)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, PreferredLanguage.defaultCode())

    val mediaTracksByUrl: StateFlow<Map<String, ChannelMediaTracks>> = channelMediaTracksRepository
        .observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyMap())

    private val languageFilterState: Flow<SearchLanguageFilterState> = combine(
        preferredLanguage,
        snapshotFlow { languageFilterMode },
        snapshotFlow { includeUntaggedInLanguageFilter },
    ) { preferred, mode, includeUntagged ->
        SearchLanguageFilterState(
            preferredLanguage = preferred,
            mode = mode,
            includeUntagged = includeUntagged,
        )
    }.distinctUntilChanged()

    private var xtreamProbeJob: Job? = null

    private val searchQueries = snapshotFlow { searchQuery.value }
        .map(String::trim)
        .debounce(SEARCH_DEBOUNCE_MILLIS)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    private val pagingSourceRegistry = PagingSourceRegistry()

    private val localSearchResults: Flow<PagingData<ChannelWithProgramme>> = searchQueries
        .flatMapLatest { query ->
            if (query.isBlank()) {
                flowOf(PagingData.empty())
            } else {
                createLocalSearchPagerFlow(
                    channelRepository = channelRepository,
                    query = query,
                    registry = pagingSourceRegistry,
                )
            }
        }
        // Cache before the combine below, not after.
        //
        // A PagingData straight out of a Pager can only ever be collected once.
        // combine re-emits the latest value of every source whenever any single
        // one of them changes, and extensionSearchResults always emits twice per
        // query — an empty placeholder, then the actual results. That hands the
        // same PagingData downstream a second time, and Paging throws:
        //
        //   IllegalStateException: Attempt to collect twice from pageEventFlow
        //
        // The crash killed the process on the first keystroke, which is why
        // searching looked like it simply returned nothing.
        //
        // cachedIn turns the stream into a multicast one that tolerates being
        // collected again; the filter and insertHeaderItem below are re-applied
        // on each collection, which is exactly what we want.
        .cachedIn(viewModelScope)

    private val extensionSearchResults = searchQueries
        .mapLatestSearchResults { query ->
            val contributions = extensionContributionRepository.search(query, SEARCH_RESULT_LIMIT)
            contributions
                .map { contribution -> contribution.channel }
                .distinctBy { channel -> channel.id }
        }
        .flowOn(Dispatchers.IO)

    val channels: Flow<PagingData<ChannelWithProgramme>> = combine(
        searchQueries,
        localSearchResults,
        extensionSearchResults,
        languageFilterState,
        mediaTracksByUrl,
    ) { query, local, extensionResults, filterState, tracksByUrl ->
        val promotedChannels = extensionResults.itemsFor(query)
        val promotedIds = promotedChannels.mapTo(mutableSetOf()) { channel -> channel.id }
        val merged = promotedChannels.asReversed().fold(
            local.filter { item -> item.channel.id !in promotedIds }
        ) { paging, channel ->
            paging.insertHeaderItem(
                item = ChannelWithProgramme(channel = channel, programme = null)
            )
        }
        if (filterState.mode == ChannelLanguageFilterMode.ALL) {
            merged
        } else {
            merged.filter { item ->
                resolveChannelLanguage(item.channel, tracksByUrl).shouldInclude(
                    preferredLanguage = filterState.preferredLanguage,
                    mode = filterState.mode,
                    includeUntagged = filterState.includeUntagged,
                )
            }
        }
    }

    fun probeVisibleSearchResults(visibleChannels: List<Channel>) {
        if (visibleChannels.isEmpty() || searchQuery.value.isBlank()) return
        xtreamProbeJob?.cancel()
        xtreamProbeJob = viewModelScope.launch {
            channelMediaTracksRepository.probeXtreamChannels(
                channels = visibleChannels,
                maxCount = ChannelMediaTracksRepository.DEFAULT_MAX_PROBE_COUNT,
            )
        }
    }

    private fun refreshProgrammes() {
        viewModelScope.launch {
            val playlists = playlistRepository.getAllAutoRefresh()
            playlists.forEach { playlist ->
                SubscriptionWorker.epg(
                    workManager = workManager,
                    playlistUrl = playlist.url,
                    ignoreCache = true
                )
            }
        }
    }

    var code by mutableStateOf("")
    var isConnectSheetVisible by mutableStateOf(false)
    private var connectedTv by mutableStateOf<TvInfo?>(null)
    private var connectionToTvValue by mutableStateOf<ConnectionToTvValue>(ConnectionToTvValue.Idle())
    private var connectToTvJob: Job? = null
    private val timber = Timber.tag("RemoteControlVM")

    init {
        refreshProgrammes()
        tvRepository.connected
            .onEach {
                timber.d("connected tv changed: $it")
                connectedTv = it
            }
            .launchIn(viewModelScope)
    }

    val remoteControlSheetValue: RemoteControlSheetValue
        get() = connectedTv
            ?.let { RemoteControlSheetValue.DPad(it) }
            ?: RemoteControlSheetValue.Prepare(
                code = code,
                searchingOrConnecting = connectionToTvValue is ConnectionToTvValue.Searching ||
                        connectionToTvValue is ConnectionToTvValue.Connecting,
                subtitle = (connectionToTvValue as? ConnectionToTvValue.Idle)?.reason,
                timedOut = connectionToTvValue is ConnectionToTvValue.Timeout
            )

    fun checkTvCodeOnSmartphone() {
        val pin = code.toIntOrNull() ?: return
        timber.d("connect clicked, pin=$pin, previousState=${connectionToTvValue::class.simpleName}")
        connectToTvJob?.cancel()
        connectToTvJob = tvRepository
            .connectToTv(pin)
            .onEach { value ->
                timber.d("connect state: ${value::class.simpleName}, value=$value")
                connectionToTvValue = value
            }
            .launchIn(viewModelScope)
    }

    fun forgetTvCodeOnSmartphone() {
        timber.d("forget tv code")
        code = ""
        connectionToTvValue = ConnectionToTvValue.Idle()
        connectToTvJob?.cancel()
        connectToTvJob = null
        viewModelScope.launch { tvRepository.disconnectToTv() }
    }

    fun onRemoteDirection(direction: RemoteDirection) {
        timber.d("remote direction: $direction")
        viewModelScope.launch { tvApi.remoteDirection(direction.value) }
    }

    override fun onCleared() {
        connectToTvJob?.cancel()
        connectToTvJob = null
        pagingSourceRegistry.invalidateAll()
        super.onCleared()
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MILLIS = 300L
        const val SEARCH_RESULT_LIMIT = 50
    }
}

internal fun createLocalSearchPagerFlow(
    channelRepository: ChannelRepository,
    query: String,
    registry: PagingSourceRegistry,
): Flow<PagingData<ChannelWithProgramme>> = trackedPagerFlow(
    config = PagingConfig(
        pageSize = 20,
        enablePlaceholders = false,
        prefetchDistance = 5,
    ),
    registry = registry,
    pagingSourceFactory = { channelRepository.search(query) },
).map { data ->
    data.pagingMap { channel ->
        ChannelWithProgramme(
            channel = channel,
            programme = null,
        )
    }
}

internal fun <T> Flow<String>.mapLatestSearchResults(
    search: suspend (query: String) -> List<T>,
): Flow<QuerySearchResults<T>> = flatMapLatest { query ->
    flow {
        emit(QuerySearchResults(query, emptyList()))
        if (query.isNotBlank()) {
            emit(QuerySearchResults(query, search(query)))
        }
    }
}

internal data class QuerySearchResults<T>(
    val query: String,
    val items: List<T>,
)

internal fun <T> QuerySearchResults<T>.itemsFor(query: String): List<T> =
    items.takeIf { this.query == query }.orEmpty()
