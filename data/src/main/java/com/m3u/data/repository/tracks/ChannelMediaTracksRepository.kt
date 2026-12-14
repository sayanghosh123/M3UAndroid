package com.m3u.data.repository.tracks

import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.ChannelMediaTracks
import kotlinx.coroutines.flow.Flow

interface ChannelMediaTracksRepository {
    fun observeAll(): Flow<Map<String, ChannelMediaTracks>>

    suspend fun getByChannelUrl(channelUrl: String): ChannelMediaTracks?

    suspend fun recordPlaybackTracks(
        channelUrl: String,
        channelId: Int,
        audioLanguages: Collection<String>,
        subtitleLanguages: Collection<String>,
    )

    suspend fun probeXtreamChannels(
        channels: List<Channel>,
        maxCount: Int = DEFAULT_MAX_PROBE_COUNT,
    )

    companion object {
        const val DEFAULT_MAX_PROBE_COUNT = 15
    }
}
