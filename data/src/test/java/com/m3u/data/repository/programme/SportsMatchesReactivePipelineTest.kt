package com.m3u.data.repository.programme

import com.m3u.data.database.model.Programme
import com.m3u.data.database.model.SportsChannelCandidate
import com.m3u.data.database.model.SportsProgrammeCandidate
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SportsMatchesReactivePipelineTest {
    @Test
    fun `clock ticks and preset changes do not re-subscribe to sports channel query`() = runBlocking {
        withTimeout(5_000L) {
            val channelSubscriptions = AtomicInteger(0)
            val programmeSubscriptions = AtomicInteger(0)
            val clock = MutableSharedFlow<Long>(replay = 1)
            val preset = MutableStateFlow(SportPreset.ALL_SPORTS)

            val skySports = SportsChannelCandidate(
                channelId = 1,
                channelTitle = "Sky Sports Main Event FHD",
                channelGroup = "UK | Sports",
                channelUrl = "http://provider.test/live/1.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Main",
                playlistUrl = "http://provider.test/xtream?type=live",
            )
            val footballChannel = SportsChannelCandidate(
                channelId = 2,
                channelTitle = "Premier League TV HD",
                channelGroup = "UK | Football",
                channelUrl = "http://provider.test/live/2.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Main",
                playlistUrl = "http://provider.test/xtream?type=live",
            )

            val sportsChannelsFlow = flow {
                channelSubscriptions.incrementAndGet()
                emit(listOf(skySports, footballChannel))
            }

            val now0 = 1_000_000_000L
            val programmesFlowFactory: (Long, Long) -> kotlinx.coroutines.flow.Flow<List<SportsProgrammeCandidate>> =
                { _, _ ->
                    flow {
                        programmeSubscriptions.incrementAndGet()
                        emit(
                            listOf(
                                SportsProgrammeCandidate(
                                    programme = Programme(
                                        channelId = "p1",
                                        epgUrl = "http://epg.test/xml",
                                        start = now0 - 60_000L,
                                        end = now0 + 30_000L,
                                        title = "Arsenal vs Chelsea",
                                        description = "",
                                        categories = listOf("Football"),
                                    ),
                                    channelId = 3,
                                    channelTitle = "TNT Sports 1",
                                    channelGroup = "UK | Sports",
                                    channelUrl = "http://provider.test/live/3.ts",
                                    playlistTitle = "Main",
                                    playlistUrl = "http://provider.test/xtream?type=live",
                                )
                            )
                        )
                    }
                }

            val emissions = Channel<List<CuratedMatch>>(Channel.UNLIMITED)
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                observeReactiveSportsMatches(
                    clock = clock,
                    windowDurationMs = 0L,
                    preset = preset,
                    includeLiveUnscheduledChannels = true,
                    upcomingOnly = false,
                    observeProgrammesInWindow = programmesFlowFactory,
                    observeCuratedEventsInWindow = { _, _ -> flowOf(emptyList()) },
                    observeSportsChannels = { sportsChannelsFlow },
                ).collect(emissions::send)
            }

            clock.emit(now0)
            val first = emissions.receive()
            assertEquals(3, first.size)
            assertEquals(1, channelSubscriptions.get())
            assertEquals(1, programmeSubscriptions.get())

            // Advance clock by 1 minute (past programme end, still within 15-min DB bucket)
            clock.emit(now0 + 60_000L)
            val afterTick = emissions.receive()
            assertEquals(2, afterTick.size)
            assertEquals(1, channelSubscriptions.get())
            assertEquals(1, programmeSubscriptions.get())

            // Switch preset to FOOTBALL -> should NOT re-subscribe to channels
            preset.value = SportPreset.FOOTBALL
            val footballOnly = emissions.receive()
            assertEquals(1, footballOnly.size)
            assertEquals(2, footballOnly.single().sources.single().channelId)
            assertEquals(1, channelSubscriptions.get())

            // Switch back to ALL_SPORTS
            preset.value = SportPreset.ALL_SPORTS
            val allAgain = emissions.receive()
            assertTrue(allAgain.size == 2)
            assertEquals(1, channelSubscriptions.get())

            job.cancel()
        }
    }
}
