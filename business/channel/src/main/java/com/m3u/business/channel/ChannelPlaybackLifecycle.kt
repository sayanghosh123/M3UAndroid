package com.m3u.business.channel

import android.graphics.Rect
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.m3u.data.service.PlayerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

internal class ChannelPlaybackLifecycle(
    playerFlow: Flow<Player?>,
    playbackStateFlow: Flow<Int>,
    sizeFlow: Flow<Rect>,
    playbackExceptionFlow: Flow<PlaybackException?>,
    isPlayingFlow: Flow<Boolean>,
    scope: CoroutineScope,
    private val stopDlnaSearch: () -> Unit,
    private val releasePlayer: () -> Unit,
) {
    constructor(
        playerManager: PlayerManager,
        scope: CoroutineScope,
        stopDlnaSearch: () -> Unit,
    ) : this(
        playerFlow = playerManager.player,
        playbackStateFlow = playerManager.playbackState,
        sizeFlow = playerManager.size,
        playbackExceptionFlow = playerManager.playbackException,
        isPlayingFlow = playerManager.isPlaying,
        scope = scope,
        stopDlnaSearch = stopDlnaSearch,
        releasePlayer = playerManager::release,
    )

    private val _playerState = MutableStateFlow(PlayerState())
    val playerState: StateFlow<PlayerState> = _playerState.asStateFlow()

    private val observeJob: Job = scope.launch {
        combine(
            playerFlow,
            playbackStateFlow,
            sizeFlow,
            playbackExceptionFlow,
            isPlayingFlow,
        ) { player, playState, videoSize, playbackException, isPlaying ->
            PlayerState(
                playState = playState,
                videoSize = videoSize,
                playerError = playbackException,
                player = player,
                isPlaying = isPlaying,
            )
        }.collect { state ->
            _playerState.value = state
        }
    }

    fun destroy() {
        _playerState.value = PlayerState()
        runCatching { stopDlnaSearch() }
        runCatching { releasePlayer() }
    }

    fun clear() {
        observeJob.cancel()
        destroy()
    }
}
