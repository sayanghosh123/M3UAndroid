package com.m3u.data.service.internal

import android.graphics.Rect
import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.Playlist
import com.m3u.data.service.ExternalPlaybackTarget
import com.m3u.data.service.MediaCommand
import com.m3u.data.service.PlayerManager
import com.m3u.data.service.PlayerTelemetrySnapshot
import com.m3u.data.service.currentTracks
import com.m3u.data.service.tracks
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PlayerLifecycleCleanupTest {

    @Test
    fun `releaseActive removes listener stops and releases player releases extractor and clears state`() {
        val playerFlow = MutableStateFlow<FakeManagedPlayer?>(null)
        val slot = ActivePlayerSlot<FakeManagedPlayer, FakeListener, FakeExtractor>(
            playerFlow = playerFlow,
            removeListener = { player, listener -> player.removeListener(listener) },
            stopPlayer = { it.stop() },
            releasePlayer = { it.release() },
            releaseExtractor = { it.release() },
        )

        val extractor = FakeExtractor()
        val prepared = slot.prepare(
            generation = 1L,
            runIfCurrent = { _, action -> action(); true },
            createListener = { FakeListener(it) },
            createPlayer = { listener -> FakeManagedPlayer(id = 1).also { it.addListener(listener) } },
            extractor = extractor,
            onPrepared = { it.preparedCount++ },
        )

        assertNotNull(prepared)
        assertSame(prepared, playerFlow.value)
        assertSame(prepared, slot.playerForGeneration(1L))
        assertEquals(1, prepared.listeners.size)
        assertEquals(1, prepared.preparedCount)

        slot.releaseActive()

        assertNull(playerFlow.value)
        assertNull(slot.playerForGeneration(1L))
        assertTrue(prepared.listeners.isEmpty(), "Player listener must be unregistered on release")
        assertEquals(1, prepared.stopCount)
        assertEquals(1, prepared.releaseCount)
        assertEquals(1, extractor.releaseCount, "MediaExtractor must be released on player release")
    }

    @Test
    fun `releaseActive still clears player reference and releases extractor when stop or release throws`() {
        val playerFlow = MutableStateFlow<FakeManagedPlayer?>(null)
        val slot = ActivePlayerSlot<FakeManagedPlayer, FakeListener, FakeExtractor>(
            playerFlow = playerFlow,
            removeListener = { player, listener -> player.removeListener(listener) },
            stopPlayer = { throw IllegalStateException("stop failed") },
            releasePlayer = { it.release() },
            releaseExtractor = { it.release() },
        )

        val extractor = FakeExtractor()
        val prepared = slot.prepare(
            generation = 1L,
            runIfCurrent = { _, action -> action(); true },
            createListener = { FakeListener(it) },
            createPlayer = { listener -> FakeManagedPlayer(id = 1).also { it.addListener(listener) } },
            extractor = extractor,
            onPrepared = {},
        )
        assertNotNull(prepared)

        runCatching { slot.releaseActive() }

        assertNull(playerFlow.value, "player Flow must be cleared even if stop() throws")
        assertNull(slot.playerForGeneration(1L))
        assertTrue(prepared.listeners.isEmpty())
        assertEquals(1, extractor.releaseCount)
    }

    @Test
    fun `prepare for new generation releases previous player listener and extractor`() {
        val playerFlow = MutableStateFlow<FakeManagedPlayer?>(null)
        val slot = ActivePlayerSlot<FakeManagedPlayer, FakeListener, FakeExtractor>(
            playerFlow = playerFlow,
            removeListener = { player, listener -> player.removeListener(listener) },
            stopPlayer = { it.stop() },
            releasePlayer = { it.release() },
            releaseExtractor = { it.release() },
        )

        val firstExtractor = FakeExtractor()
        val firstPlayer = slot.prepare(
            generation = 1L,
            runIfCurrent = { _, action -> action(); true },
            createListener = { FakeListener(it) },
            createPlayer = { listener -> FakeManagedPlayer(id = 1).also { it.addListener(listener) } },
            extractor = firstExtractor,
            onPrepared = {},
        )
        assertNotNull(firstPlayer)

        val secondExtractor = FakeExtractor()
        val secondPlayer = slot.prepare(
            generation = 2L,
            runIfCurrent = { _, action -> action(); true },
            createListener = { FakeListener(it) },
            createPlayer = { listener -> FakeManagedPlayer(id = 2).also { it.addListener(listener) } },
            extractor = secondExtractor,
            onPrepared = {},
        )

        assertNotNull(secondPlayer)
        assertSame(secondPlayer, playerFlow.value)
        assertEquals(1, firstPlayer.stopCount)
        assertEquals(1, firstPlayer.releaseCount)
        assertTrue(firstPlayer.listeners.isEmpty())
        assertEquals(1, firstExtractor.releaseCount)
        assertEquals(0, secondExtractor.releaseCount)
    }

    @Test
    fun `prepare for same generation reuses player and releases replaced extractor`() {
        val playerFlow = MutableStateFlow<FakeManagedPlayer?>(null)
        val slot = ActivePlayerSlot<FakeManagedPlayer, FakeListener, FakeExtractor>(
            playerFlow = playerFlow,
            removeListener = { player, listener -> player.removeListener(listener) },
            stopPlayer = { it.stop() },
            releasePlayer = { it.release() },
            releaseExtractor = { it.release() },
        )

        val firstExtractor = FakeExtractor()
        val firstPlayer = slot.prepare(
            generation = 5L,
            runIfCurrent = { _, action -> action(); true },
            createListener = { FakeListener(it) },
            createPlayer = { listener -> FakeManagedPlayer(id = 5).also { it.addListener(listener) } },
            extractor = firstExtractor,
            onPrepared = { it.preparedCount++ },
        )

        val retryExtractor = FakeExtractor()
        val reusedPlayer = slot.prepare(
            generation = 5L,
            runIfCurrent = { _, action -> action(); true },
            createListener = { FakeListener(it) },
            createPlayer = { error("Should reuse existing player for same generation") },
            extractor = retryExtractor,
            onPrepared = { it.preparedCount++ },
        )

        assertSame(firstPlayer, reusedPlayer)
        assertEquals(2, firstPlayer?.preparedCount)
        assertEquals(1, firstExtractor.releaseCount, "Previous extractor must be released on retry")
        assertEquals(0, retryExtractor.releaseCount)
    }

    @Test
    fun `prepare for stale generation releases extractor without creating player`() {
        val playerFlow = MutableStateFlow<FakeManagedPlayer?>(null)
        val slot = ActivePlayerSlot<FakeManagedPlayer, FakeListener, FakeExtractor>(
            playerFlow = playerFlow,
            removeListener = { player, listener -> player.removeListener(listener) },
            stopPlayer = { it.stop() },
            releasePlayer = { it.release() },
            releaseExtractor = { it.release() },
        )

        var created = false
        val staleExtractor = FakeExtractor()
        val result = slot.prepare(
            generation = 1L,
            runIfCurrent = { _, _ -> false },
            createListener = { FakeListener(it) },
            createPlayer = {
                created = true
                FakeManagedPlayer(id = 99)
            },
            extractor = staleExtractor,
            onPrepared = {},
        )

        assertNull(result)
        assertNull(playerFlow.value)
        assertEquals(false, created)
        assertEquals(1, staleExtractor.releaseCount, "Stale extractor must be released immediately")
    }

    @Test
    fun `tracks and currentTracks flows clean up tracksGroups subscriptions on cancellation`() = runBlocking {
        val manager = FakeTracksPlayerManager()
        assertEquals(0, manager.tracksGroups.subscriptionCount.value)

        val tracksJob = launch {
            manager.tracks.collect { }
        }
        val currentTracksJob = launch {
            manager.currentTracks.collect { }
        }

        withTimeout(2_000L) {
            while (manager.tracksGroups.subscriptionCount.value < 2) {
                delay(10L)
            }
        }
        assertEquals(2, manager.tracksGroups.subscriptionCount.value)

        tracksJob.cancelAndJoin()
        currentTracksJob.cancelAndJoin()

        withTimeout(2_000L) {
            while (manager.tracksGroups.subscriptionCount.value != 0) {
                delay(10L)
            }
        }
        assertEquals(0, manager.tracksGroups.subscriptionCount.value)
        assertEquals(emptyMap(), manager.tracks.first())
        assertEquals(emptyMap(), manager.currentTracks.first())
    }

    private data class FakeListener(val generation: Long)

    private class FakeExtractor {
        var releaseCount = 0
        fun release() {
            releaseCount++
        }
    }

    private class FakeManagedPlayer(val id: Int) {
        val listeners = mutableListOf<FakeListener>()
        var preparedCount = 0
        var stopCount = 0
        var releaseCount = 0

        fun addListener(listener: FakeListener) {
            listeners += listener
        }

        fun removeListener(listener: FakeListener) {
            listeners -= listener
        }

        fun stop() {
            stopCount++
        }

        fun release() {
            releaseCount++
        }
    }

    private class FakeTracksPlayerManager : PlayerManager {
        override val player: StateFlow<ExoPlayer?> = MutableStateFlow(null)
        override val size: StateFlow<Rect> = MutableStateFlow(Rect())
        override val playbackState: StateFlow<Int> = MutableStateFlow(Player.STATE_IDLE)
        override val playbackException: StateFlow<PlaybackException?> = MutableStateFlow(null)
        override val isPlaying: StateFlow<Boolean> = MutableStateFlow(false)
        override val telemetrySnapshot: StateFlow<PlayerTelemetrySnapshot> =
            MutableStateFlow(PlayerTelemetrySnapshot())
        override val tracksGroups = MutableStateFlow<List<Tracks.Group>>(emptyList())
        override val cacheSpace: Flow<Long> = emptyFlow()
        override val cwPosition: MutableSharedFlow<Long> = MutableSharedFlow(replay = 1)
        override val channel: StateFlow<Channel?> = MutableStateFlow(null)
        override val playlist: StateFlow<Playlist?> = MutableStateFlow(null)

        override suspend fun play(command: MediaCommand, applyContinueWatching: Boolean) = Unit
        override suspend fun replay() = Unit
        override fun release() {
            tracksGroups.value = emptyList()
        }

        override fun clearCache() = Unit
        override fun chooseTrack(group: TrackGroup, index: Int) = Unit
        override fun clearTrack(type: Int) = Unit
        override suspend fun reloadThumbnail(channelUrl: String): Uri? = null
        override suspend fun syncThumbnail(channelUrl: String): Uri? = null
        override fun pauseOrContinue(value: Boolean) = Unit
        override fun updateSpeed(race: Float) = Unit
        override suspend fun recordVideo(uri: Uri) = Unit
        override suspend fun onResetPlayback(channelUrl: String) = Unit
        override suspend fun getCwPosition(channelUrl: String): Long = -1L
        override suspend fun resolveExternalPlaybackTarget(command: MediaCommand): ExternalPlaybackTarget? = null
    }
}
