package com.m3u.smartphone.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.m3u.core.foundation.util.paging.PagingSourceRegistry
import com.m3u.core.foundation.util.paging.trackedPagerFlow
import com.m3u.data.database.model.Channel
import com.m3u.data.repository.channel.ChannelRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import javax.inject.Inject

@HiltViewModel
class SmartphoneViewModel @Inject constructor(
    private val channelRepository: ChannelRepository
): ViewModel() {
    private val pagingSourceRegistry = PagingSourceRegistry()

    val query = MutableStateFlow("")
    val channels: Flow<PagingData<Channel>> = query.flatMapLatest { query ->
        createSmartphoneChannelsPagerFlow(
            channelRepository = channelRepository,
            query = query,
            registry = pagingSourceRegistry,
        )
    }
        .cachedIn(viewModelScope)

    override fun onCleared() {
        pagingSourceRegistry.invalidateAll()
        super.onCleared()
    }
}

private fun createSmartphoneChannelsPagerFlow(
    channelRepository: ChannelRepository,
    query: String,
    registry: PagingSourceRegistry,
): Flow<PagingData<Channel>> = trackedPagerFlow(
    config = PagingConfig(15),
    registry = registry,
    pagingSourceFactory = { channelRepository.pagingAll(query) },
)