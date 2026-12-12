package com.m3u.smartphone.ui.business.epg

import com.m3u.data.repository.programme.CuratedMatch
import com.m3u.data.repository.programme.MatchBroadcastSource
import com.m3u.data.repository.programme.ScheduleFetchStatus
import com.m3u.data.repository.programme.SportPreset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsUiStateTest {
    @Test
    fun `default preset is ALL_SPORTS`() {
        assertEquals(SportPreset.ALL_SPORTS, DEFAULT_SPORTS_PRESET)
    }

    @Test
    fun `emits loading state before first repository result and on mode switch`() = runBlocking {
        withTimeout(5_000L) {
            val mode = MutableStateFlow(SportsTimeMode.LIVE)
            val liveGate = CompletableDeferred<List<CuratedMatch>>()
            val soonGate = CompletableDeferred<List<CuratedMatch>>()
            val emissions = Channel<SportsUiState>(Channel.UNLIMITED)

            val sampleMatch = CuratedMatch(
                id = "ch:1",
                title = "Sky Sports Main Event",
                homeTeam = null,
                awayTeam = null,
                competition = "UK | Sports",
                start = 0L,
                end = 0L,
                isLive = true,
                iconUrl = null,
                sources = listOf(
                    MatchBroadcastSource(
                        channelId = 1,
                        channelTitle = "Sky Sports Main Event",
                        channelGroup = "UK | Sports",
                        playlistTitle = "Main",
                        streamUrl = "http://provider.test/live/1.ts",
                        qualityLabel = "FHD",
                        qualityRank = 30,
                        curated = false,
                    )
                ),
            )

            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                mode.observeSportsUiState { currentMode ->
                    flow {
                        when (currentMode) {
                            SportsTimeMode.LIVE -> emit(liveGate.await())
                            SportsTimeMode.SOON -> emit(soonGate.await())
                        }
                    }
                }.collect(emissions::send)
            }

            // Initial loading state while LIVE query runs
            val initial = emissions.receive()
            assertTrue(initial.isLoading)
            assertTrue(initial.matches.isEmpty())

            // LIVE query completes
            liveGate.complete(listOf(sampleMatch))
            val loadedLive = emissions.receive()
            assertFalse(loadedLive.isLoading)
            assertEquals(1, loadedLive.matches.size)

            // Switch to SOON -> loading state before SOON result arrives
            mode.value = SportsTimeMode.SOON
            val loadingSoon = emissions.receive()
            assertTrue(loadingSoon.isLoading)

            // SOON query completes with empty list
            soonGate.complete(emptyList())
            val loadedSoon = emissions.receive()
            assertFalse(loadedSoon.isLoading)
            assertTrue(loadedSoon.matches.isEmpty())

            job.cancel()
        }
    }

    @Test
    fun `propagates unavailable schedule status for fallback banner`() = runBlocking {
        withTimeout(5_000L) {
            val mode = MutableStateFlow(SportsTimeMode.LIVE)
            val status = MutableStateFlow(ScheduleFetchStatus.UNAVAILABLE)
            val emissions = Channel<SportsUiState>(Channel.UNLIMITED)

            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                mode.observeSportsUiState(
                    scheduleStatus = status,
                ) {
                    flow { emit(emptyList()) }
                }.collect(emissions::send)
            }

            val initial = emissions.receive()
            assertTrue(initial.isLoading)

            val loaded = emissions.receive()
            assertFalse(loaded.isLoading)
            assertEquals(ScheduleFetchStatus.UNAVAILABLE, loaded.scheduleStatus)

            status.value = ScheduleFetchStatus.AVAILABLE
            val refreshed = emissions.receive()
            assertEquals(ScheduleFetchStatus.AVAILABLE, refreshed.scheduleStatus)

            job.cancel()
        }
    }
}
