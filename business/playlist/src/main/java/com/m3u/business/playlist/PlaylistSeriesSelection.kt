package com.m3u.business.playlist

import androidx.lifecycle.SavedStateHandle
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.Playlist
import com.m3u.data.database.model.isSeries
import com.m3u.data.service.MediaCommand
import kotlinx.coroutines.flow.MutableStateFlow

internal sealed interface SeriesSelectionResult {
    data class OpenSeries(
        val playlistUrl: String,
        val channel: Channel,
    ) : SeriesSelectionResult

    data class PlayChannel(
        val playlistUrl: String,
        val channel: Channel,
    ) : SeriesSelectionResult

    data object NotFound : SeriesSelectionResult
}

internal suspend fun resolveSeriesSelection(
    channelId: Int,
    getChannel: suspend (Int) -> Channel?,
    getPlaylist: suspend (String) -> Playlist?,
): SeriesSelectionResult {
    if (channelId <= 0) return SeriesSelectionResult.NotFound
    val channel = getChannel(channelId) ?: return SeriesSelectionResult.NotFound
    val playlist = getPlaylist(channel.playlistUrl) ?: return SeriesSelectionResult.NotFound
    if (playlist.url != channel.playlistUrl) return SeriesSelectionResult.NotFound
    return if (playlist.isSeries) {
        SeriesSelectionResult.OpenSeries(
            playlistUrl = playlist.url,
            channel = channel,
        )
    } else {
        SeriesSelectionResult.PlayChannel(
            playlistUrl = playlist.url,
            channel = channel,
        )
    }
}

internal class PlaylistSeriesSelectionController(
    private val savedStateHandle: SavedStateHandle,
    private val getChannel: suspend (Int) -> Channel?,
    private val getPlaylist: suspend (String) -> Playlist?,
    private val onMessage: (PlaylistMessage) -> Unit,
) {
    val series = MutableStateFlow<Channel?>(null)

    suspend fun restoreIfNeeded(): SeriesSelectionResult? {
        val channelId = savedStateHandle.get<Int>(PlaylistNavigation.TYPE_CHANNEL_ID)
            ?: PlaylistNavigation.INVALID_CHANNEL_ID
        if (channelId == PlaylistNavigation.INVALID_CHANNEL_ID) {
            return null
        }
        return applyResolution(channelId = channelId, onPlayMediaCommand = null)
    }

    suspend fun setup(
        channelId: Int,
        onPlayMediaCommand: (MediaCommand) -> Unit,
    ): SeriesSelectionResult = applyResolution(
        channelId = channelId,
        onPlayMediaCommand = onPlayMediaCommand,
    )

    fun selectSeries(channel: Channel) {
        series.value = channel
        savedStateHandle[PlaylistNavigation.TYPE_CHANNEL_ID] = channel.id
    }

    fun dismissSeries() {
        series.value = null
        savedStateHandle[PlaylistNavigation.TYPE_CHANNEL_ID] = PlaylistNavigation.INVALID_CHANNEL_ID
    }

    private suspend fun applyResolution(
        channelId: Int,
        onPlayMediaCommand: ((MediaCommand) -> Unit)?,
    ): SeriesSelectionResult {
        val result = resolveSeriesSelection(
            channelId = channelId,
            getChannel = getChannel,
            getPlaylist = getPlaylist,
        )
        when (result) {
            is SeriesSelectionResult.OpenSeries -> {
                savedStateHandle[PlaylistNavigation.TYPE_URL] = result.playlistUrl
                savedStateHandle[PlaylistNavigation.TYPE_CHANNEL_ID] = result.channel.id
                series.value = result.channel
            }

            is SeriesSelectionResult.PlayChannel -> {
                savedStateHandle[PlaylistNavigation.TYPE_URL] = result.playlistUrl
                savedStateHandle[PlaylistNavigation.TYPE_CHANNEL_ID] =
                    PlaylistNavigation.INVALID_CHANNEL_ID
                series.value = null
                onPlayMediaCommand?.invoke(MediaCommand.Common(result.channel.id))
            }

            SeriesSelectionResult.NotFound -> {
                savedStateHandle[PlaylistNavigation.TYPE_CHANNEL_ID] =
                    PlaylistNavigation.INVALID_CHANNEL_ID
                series.value = null
                onMessage(PlaylistMessage.ChannelNotFound)
            }
        }
        return result
    }
}
