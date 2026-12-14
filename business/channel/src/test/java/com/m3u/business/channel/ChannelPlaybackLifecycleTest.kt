package com.m3u.business.channel

import android.graphics.Rect
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class ChannelPlaybackLifecycleTest {

    @Test
    fun `destroy synchronously clears retained player before scope cancellation and releases playerManager`() = runBlocking {
        val fakePlayer = fakePlayer()
        val playerFlow = MutableStateFlow<Player?>(fakePlayer)
        val playbackStateFlow = MutableStateFlow(Player.STATE_READY)
        val sizeFlow = MutableStateFlow(Rect())
        val exceptionFlow = MutableStateFlow<PlaybackException?>(null)
        val isPlayingFlow = MutableStateFlow(true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var dlnaStops = 0
        var releaseCount = 0
        val lifecycle = ChannelPlaybackLifecycle(
            playerFlow = playerFlow,
            playbackStateFlow = playbackStateFlow,
            sizeFlow = sizeFlow,
            playbackExceptionFlow = exceptionFlow,
            isPlayingFlow = isPlayingFlow,
            scope = scope,
            stopDlnaSearch = { dlnaStops++ },
            releasePlayer = {
                releaseCount++
                playerFlow.value = null
                playbackStateFlow.value = Player.STATE_IDLE
                isPlayingFlow.value = false
            },
        )

        withTimeout(2_000L) {
            while (lifecycle.playerState.value.player !== fakePlayer) {
                delay(10L)
            }
        }
        assertSame(fakePlayer, lifecycle.playerState.value.player)

        // Exact PlayerActivity.onDestroy() sequence: destroy() immediately followed by scope cancellation
        lifecycle.destroy()
        scope.cancel()

        assertNull(
            lifecycle.playerState.value.player,
            "playerState must synchronously drop Player reference on destroy() before scope cancellation",
        )
        assertEquals(Player.STATE_IDLE, lifecycle.playerState.value.playState)
        assertEquals(false, lifecycle.playerState.value.isPlaying)
        assertEquals(1, releaseCount)
        assertEquals(1, dlnaStops)
    }

    @Test
    fun `clear stops observing playerManager and releases active player on ViewModel onCleared`() = runBlocking {
        val firstPlayer = fakePlayer()
        val secondPlayer = fakePlayer()
        val playerFlow = MutableStateFlow<Player?>(firstPlayer)
        val playbackStateFlow = MutableStateFlow(Player.STATE_IDLE)
        val sizeFlow = MutableStateFlow(Rect())
        val exceptionFlow = MutableStateFlow<PlaybackException?>(null)
        val isPlayingFlow = MutableStateFlow(false)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var dlnaStops = 0
        var releaseCount = 0
        val lifecycle = ChannelPlaybackLifecycle(
            playerFlow = playerFlow,
            playbackStateFlow = playbackStateFlow,
            sizeFlow = sizeFlow,
            playbackExceptionFlow = exceptionFlow,
            isPlayingFlow = isPlayingFlow,
            scope = scope,
            stopDlnaSearch = { dlnaStops++ },
            releasePlayer = {
                releaseCount++
                playerFlow.value = null
            },
        )

        withTimeout(2_000L) {
            while (lifecycle.playerState.value.player !== firstPlayer) {
                delay(10L)
            }
        }

        lifecycle.clear()

        assertNull(lifecycle.playerState.value.player)
        assertEquals(1, releaseCount)
        assertEquals(1, dlnaStops)

        // Emitting a new player after clear() must never be captured by a cleared ViewModel
        playerFlow.value = secondPlayer
        delay(50L)
        assertNull(lifecycle.playerState.value.player)
        scope.cancel()
    }

    private fun fakePlayer(): Player = Proxy.newProxyInstance(
        Player::class.java.classLoader,
        arrayOf(Player::class.java),
    ) { proxy, method, args ->
        when (method.name) {
            "toString" -> "FakePlayer"
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.firstOrNull()
            else -> when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                java.lang.Float.TYPE -> 0f
                java.lang.Double.TYPE -> 0.0
                else -> null
            }
        }
    } as Player
}
