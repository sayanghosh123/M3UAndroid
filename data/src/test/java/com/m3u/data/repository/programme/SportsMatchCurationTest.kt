package com.m3u.data.repository.programme

import com.m3u.data.database.model.Programme
import com.m3u.data.database.model.SportsChannelCandidate
import com.m3u.data.database.model.SportsProgrammeCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsMatchCurationTest {
    @Test
    fun `groups multi-channel broadcasts and unscheduled ppv feed for same fixture`() {
        val now = 1_000_000_000L
        val epgProgrammes = listOf(
            SportsProgrammeCandidate(
                programme = Programme(
                    channelId = "sky.epl",
                    epgUrl = "http://epg.test/xml",
                    start = now - 600_000L,
                    end = now + 4_800_000L,
                    title = "Premier League: Arsenal vs Chelsea",
                    description = "Live match coverage",
                    categories = listOf("Football"),
                ),
                channelId = 101,
                channelTitle = "Sky Sports Premier League FHD",
                channelGroup = "UK | Sports",
                channelUrl = "http://provider.test/live/u/p/101.ts",
                playlistTitle = "Main IPTV",
                playlistUrl = "http://provider.test/playlist.m3u",
            ),
            SportsProgrammeCandidate(
                programme = Programme(
                    channelId = "bein.1",
                    epgUrl = "http://epg.test/xml",
                    start = now - 300_000L,
                    end = now + 5_100_000L,
                    title = "LIVE - Arsenal v Chelsea [4K]",
                    description = "English Premier League",
                    categories = listOf("Soccer"),
                ),
                channelId = 102,
                channelTitle = "beIN SPORTS 1 4K 50fps",
                channelGroup = "VIP Football",
                channelUrl = "http://provider.test/live/u/p/102.ts",
                playlistTitle = "Main IPTV",
                playlistUrl = "http://provider.test/playlist.m3u",
            ),
            SportsProgrammeCandidate(
                programme = Programme(
                    channelId = "espn.nba",
                    epgUrl = "http://epg.test/xml",
                    start = now - 600_000L,
                    end = now + 3_600_000L,
                    title = "NBA: Lakers vs Celtics",
                    description = "Regular season basketball",
                    categories = listOf("Basketball"),
                ),
                channelId = 201,
                channelTitle = "ESPN HD",
                channelGroup = "US | Sports",
                channelUrl = "http://provider.test/live/u/p/201.ts",
                playlistTitle = "Main IPTV",
                playlistUrl = "http://provider.test/playlist.m3u",
            ),
        )
        val ppvChannels = listOf(
            SportsChannelCandidate(
                channelId = 103,
                channelTitle = "PPV 04 | Arsenal x Chelsea HD",
                channelGroup = "UK EPL PPV",
                channelUrl = "http://provider.test/live/u/p/103.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Main IPTV",
                playlistUrl = "http://provider.test/playlist.m3u",
            ),
        )

        val footballMatches = SportsMatchCuration.curateMatches(
            programmes = epgProgrammes,
            sportsChannels = ppvChannels,
            curatedEvents = emptyList(),
            preset = SportPreset.FOOTBALL,
            now = now,
            includeLiveUnscheduledChannels = true,
            upcomingOnly = false,
        )

        assertEquals(1, footballMatches.size)
        val match = footballMatches.single()
        assertEquals("Arsenal", match.homeTeam)
        assertEquals("Chelsea", match.awayTeam)
        assertEquals("Premier League", match.competition)
        assertTrue(match.isLive)
        assertEquals(listOf(102, 101, 103), match.sources.map { it.channelId })
        assertEquals("4K 50fps", match.sources[0].qualityLabel)
        assertEquals("FHD", match.sources[1].qualityLabel)
        assertEquals("HD", match.sources[2].qualityLabel)

        val basketballMatches = SportsMatchCuration.curateMatches(
            programmes = epgProgrammes,
            sportsChannels = ppvChannels,
            curatedEvents = emptyList(),
            preset = SportPreset.BASKETBALL,
            now = now,
            includeLiveUnscheduledChannels = true,
            upcomingOnly = false,
        )
        assertEquals(1, basketballMatches.size)
        assertEquals("Lakers", basketballMatches.single().homeTeam)
        assertEquals("Celtics", basketballMatches.single().awayTeam)
    }

    @Test
    fun `upcoming mode excludes active live fixtures and unscheduled channels`() {
        val now = 2_000_000_000L
        val epgProgrammes = listOf(
            SportsProgrammeCandidate(
                programme = Programme(
                    channelId = "c1",
                    epgUrl = "http://epg.test/xml",
                    start = now - 10_000L,
                    end = now + 3_000_000L,
                    title = "Liverpool vs Man City",
                    description = "Premier League",
                    categories = listOf("Football"),
                ),
                channelId = 1,
                channelTitle = "Sky Sports HD",
                channelGroup = "UK Sports",
                channelUrl = "http://provider.test/1.ts",
                playlistTitle = "Main",
                playlistUrl = "http://provider.test/p.m3u",
            ),
            SportsProgrammeCandidate(
                programme = Programme(
                    channelId = "c2",
                    epgUrl = "http://epg.test/xml",
                    start = now + 1_800_000L,
                    end = now + 7_200_000L,
                    title = "UEFA Champions League: Real Madrid vs Bayern Munich",
                    description = "Semi Final",
                    categories = listOf("Football"),
                ),
                channelId = 2,
                channelTitle = "TNT Sports 1 FHD",
                channelGroup = "UK Sports",
                channelUrl = "http://provider.test/2.ts",
                playlistTitle = "Main",
                playlistUrl = "http://provider.test/p.m3u",
            ),
        )

        val upcoming = SportsMatchCuration.curateMatches(
            programmes = epgProgrammes,
            sportsChannels = emptyList(),
            curatedEvents = emptyList(),
            preset = SportPreset.FOOTBALL,
            now = now,
            includeLiveUnscheduledChannels = false,
            upcomingOnly = true,
        )

        assertEquals(1, upcoming.size)
        val match = upcoming.single()
        assertFalse(match.isLive)
        assertEquals("Real Madrid", match.homeTeam)
        assertEquals("Bayern Munich", match.awayTeam)
        assertEquals("UEFA Champions League", match.competition)
    }

    @Test
    fun `all sports preset includes unscheduled live channels from both sports groups and country groups`() {
        val now = 3_000_000_000L
        val channels = listOf(
            SportsChannelCandidate(
                channelId = 10,
                channelTitle = "Sky Sports Main Event FHD",
                channelGroup = "UK | Sports",
                channelUrl = "http://provider.test/live/10.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Xtream Live",
                playlistUrl = "http://provider.test/xtream?type=live",
            ),
            SportsChannelCandidate(
                channelId = 11,
                channelTitle = "ESPN HD",
                channelGroup = "US | Entertainment",
                channelUrl = "http://provider.test/live/11.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Xtream Live",
                playlistUrl = "http://provider.test/xtream?type=live",
            ),
            SportsChannelCandidate(
                channelId = 12,
                channelTitle = "DAZN 1 FHD",
                channelGroup = "DE | Regional",
                channelUrl = "http://provider.test/live/12.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Xtream Live",
                playlistUrl = "http://provider.test/xtream?type=live",
            ),
            SportsChannelCandidate(
                channelId = 13,
                channelTitle = "IPL Live 1",
                channelGroup = "India | HD",
                channelUrl = "http://provider.test/live/13.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Xtream Live",
                playlistUrl = "http://provider.test/xtream?type=live",
            ),
            SportsChannelCandidate(
                channelId = 14,
                channelTitle = "UEFA TV HD",
                channelGroup = "EU | General",
                channelUrl = "http://provider.test/live/14.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Xtream Live",
                playlistUrl = "http://provider.test/xtream?type=live",
            ),
            SportsChannelCandidate(
                channelId = 15,
                channelTitle = "BBC One HD",
                channelGroup = "UK | General",
                channelUrl = "http://provider.test/live/15.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Xtream Live",
                playlistUrl = "http://provider.test/xtream?type=live",
            ),
        )

        val allSports = SportsMatchCuration.curateMatches(
            programmes = emptyList(),
            sportsChannels = channels,
            curatedEvents = emptyList(),
            preset = SportPreset.ALL_SPORTS,
            now = now,
            includeLiveUnscheduledChannels = true,
            upcomingOnly = false,
        )

        assertEquals(
            setOf(10, 11, 12, 13, 14),
            allSports.flatMap { it.sources }.map { it.channelId }.toSet(),
        )
        assertTrue(allSports.all { it.isLinearChannel })
        assertTrue(allSports.all { it.badge == MatchBadge.CHANNEL })
        assertTrue(allSports.none { it.isLive })
    }

    @Test
    fun `soon mode excludes unscheduled live channels even under all sports preset`() {
        val now = 3_000_000_000L
        val channels = listOf(
            SportsChannelCandidate(
                channelId = 10,
                channelTitle = "Sky Sports Main Event FHD",
                channelGroup = "UK | Sports",
                channelUrl = "http://provider.test/live/10.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Xtream Live",
                playlistUrl = "http://provider.test/xtream?type=live",
            ),
        )

        val soon = SportsMatchCuration.curateMatches(
            programmes = emptyList(),
            sportsChannels = channels,
            curatedEvents = emptyList(),
            preset = SportPreset.ALL_SPORTS,
            now = now,
            includeLiveUnscheduledChannels = false,
            upcomingOnly = true,
        )

        assertTrue(soon.isEmpty())
    }

    @Test
    fun `canonical team aliases normalize common football and nba short names`() {
        assertEquals(
            SportsMatchCuration.canonicalTeamKey("Man Utd"),
            SportsMatchCuration.canonicalTeamKey("Manchester United"),
        )
        assertEquals(
            SportsMatchCuration.canonicalTeamKey("Man United"),
            SportsMatchCuration.canonicalTeamKey("Manchester United FC"),
        )
        assertEquals(
            SportsMatchCuration.canonicalTeamKey("Spurs"),
            SportsMatchCuration.canonicalTeamKey("Tottenham Hotspur"),
        )
        assertEquals(
            SportsMatchCuration.canonicalTeamKey("Wolves"),
            SportsMatchCuration.canonicalTeamKey("Wolverhampton Wanderers"),
        )
        assertEquals(
            SportsMatchCuration.canonicalTeamKey("Nott'm Forest"),
            SportsMatchCuration.canonicalTeamKey("Nottingham Forest"),
        )
        assertEquals(
            SportsMatchCuration.canonicalTeamKey("PSG"),
            SportsMatchCuration.canonicalTeamKey("Paris Saint-Germain"),
        )
        assertEquals(
            SportsMatchCuration.canonicalTeamKey("Inter"),
            SportsMatchCuration.canonicalTeamKey("Inter Milan"),
        )
        assertEquals(
            SportsMatchCuration.canonicalTeamKey("Atlético"),
            SportsMatchCuration.canonicalTeamKey("Atletico Madrid"),
        )
        assertEquals(
            SportsMatchCuration.canonicalTeamKey("Bayern"),
            SportsMatchCuration.canonicalTeamKey("Bayern Munich"),
        )
        assertEquals(
            SportsMatchCuration.canonicalFixtureKey("Crystal Palace", "Man Utd"),
            SportsMatchCuration.canonicalFixtureKey("Manchester United", "Crystal Palace"),
        )
    }

    @Test
    fun `eliminates stale ppv channels and groups verified live and upcoming feeds with linear channels separated`() {
        val now = 1_700_000_000_000L
        val schedule = SportsScheduleSnapshot(
            status = ScheduleFetchStatus.AVAILABLE,
            fetchedAtMs = now,
            succeededLeagues = 2,
            events = listOf(
                ScheduledSportsEvent(
                    id = "eng.1:1",
                    sport = SportPreset.FOOTBALL,
                    leagueSlug = "eng.1",
                    competition = "English Premier League",
                    title = "Manchester United vs Crystal Palace",
                    homeTeam = "Manchester United",
                    awayTeam = "Crystal Palace",
                    startEpochMs = now - 20 * 60_000L,
                    endEpochMs = now + 90 * 60_000L,
                    status = ScheduleEventStatus.LIVE,
                ),
                ScheduledSportsEvent(
                    id = "eng.1:2",
                    sport = SportPreset.FOOTBALL,
                    leagueSlug = "eng.1",
                    competition = "English Premier League",
                    title = "Tottenham Hotspur vs Wolverhampton Wanderers",
                    homeTeam = "Tottenham Hotspur",
                    awayTeam = "Wolverhampton Wanderers",
                    startEpochMs = now + 2 * 60 * 60_000L,
                    endEpochMs = now + 4 * 60 * 60_000L,
                    status = ScheduleEventStatus.PRE,
                ),
            ),
        )

        val channels = listOf(
            // Live match - two provider PPV feeds with different aliases & order
            SportsChannelCandidate(
                channelId = 1,
                channelTitle = "AU (STAN 58) | Crystal Palace v Manchester United FHD",
                channelGroup = "AU | Stan Sport",
                channelUrl = "http://provider.test/1.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Main IPTV",
                playlistUrl = "http://provider.test/p.m3u",
            ),
            SportsChannelCandidate(
                channelId = 2,
                channelTitle = "UK | EPL PPV 01: Man Utd vs Crystal Palace 4K",
                channelGroup = "UK | EPL PPV",
                channelUrl = "http://provider.test/2.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Main IPTV",
                playlistUrl = "http://provider.test/p.m3u",
            ),
            // Upcoming match in 2h using aliases
            SportsChannelCandidate(
                channelId = 3,
                channelTitle = "UK | EPL PPV 02: Spurs v Wolves HD",
                channelGroup = "UK | EPL PPV",
                channelUrl = "http://provider.test/3.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Main IPTV",
                playlistUrl = "http://provider.test/p.m3u",
            ),
            // Stale PPV from an old matchweek (NOT in schedule)
            SportsChannelCandidate(
                channelId = 4,
                channelTitle = "UK | EPL PPV 09: Hull City v Tottenham FHD",
                channelGroup = "UK | EPL PPV",
                channelUrl = "http://provider.test/4.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Main IPTV",
                playlistUrl = "http://provider.test/p.m3u",
            ),
            // 24/7 linear sports channel (no fixture)
            SportsChannelCandidate(
                channelId = 5,
                channelTitle = "Sky Sports Main Event FHD",
                channelGroup = "UK | Sports",
                channelUrl = "http://provider.test/5.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Main IPTV",
                playlistUrl = "http://provider.test/p.m3u",
            ),
        )

        val liveResults = SportsMatchCuration.curateMatches(
            programmes = emptyList(),
            sportsChannels = channels,
            curatedEvents = emptyList(),
            preset = SportPreset.ALL_SPORTS,
            now = now,
            includeLiveUnscheduledChannels = true,
            upcomingOnly = false,
            scheduleSnapshot = schedule,
        )

        // Expect 1 verified LIVE match (with 2 grouped feeds) + 1 linear channel; stale Hull City v Tottenham eliminated!
        assertEquals(2, liveResults.size)
        val liveMatch = liveResults[0]
        assertFalse(liveMatch.isLinearChannel)
        assertTrue(liveMatch.isLive)
        assertEquals(MatchBadge.LIVE, liveMatch.badge)
        assertEquals("English Premier League", liveMatch.competition)
        assertEquals("Manchester United", liveMatch.homeTeam)
        assertEquals("Crystal Palace", liveMatch.awayTeam)
        assertEquals(now - 20 * 60_000L, liveMatch.start)
        assertEquals(listOf(2, 1), liveMatch.sources.map { it.channelId })

        val linearChannel = liveResults[1]
        assertTrue(linearChannel.isLinearChannel)
        assertFalse(linearChannel.isLive)
        assertEquals(MatchBadge.CHANNEL, linearChannel.badge)
        assertEquals(5, linearChannel.sources.single().channelId)

        // Starting soon mode: Spurs vs Wolves verified upcoming; stale Hull City v Tottenham and linear channel excluded!
        val soonResults = SportsMatchCuration.curateMatches(
            programmes = emptyList(),
            sportsChannels = channels,
            curatedEvents = emptyList(),
            preset = SportPreset.FOOTBALL,
            now = now,
            includeLiveUnscheduledChannels = false,
            upcomingOnly = true,
            scheduleSnapshot = schedule,
        )
        assertEquals(1, soonResults.size)
        val upcoming = soonResults.single()
        assertFalse(upcoming.isLive)
        assertFalse(upcoming.isLinearChannel)
        assertEquals(MatchBadge.SCHEDULED, upcoming.badge)
        assertEquals("Tottenham Hotspur", upcoming.homeTeam)
        assertEquals("Wolverhampton Wanderers", upcoming.awayTeam)
        assertEquals(now + 2 * 60 * 60_000L, upcoming.start)
        assertEquals(listOf(3), upcoming.sources.map { it.channelId })
    }

    @Test
    fun `offline schedule fallback keeps unscheduled ppv channels as unverified without live badge`() {
        val now = 1_700_000_000_000L
        val unavailable = SportsScheduleSnapshot(
            status = ScheduleFetchStatus.UNAVAILABLE,
            fetchedAtMs = now,
            succeededLeagues = 0,
            failedLeagues = 5,
        )
        val channels = listOf(
            SportsChannelCandidate(
                channelId = 41,
                channelTitle = "AU (STAN 58) | Crystal Palace v Manchester United FHD",
                channelGroup = "AU | Stan Sport",
                channelUrl = "http://provider.test/41.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Main IPTV",
                playlistUrl = "http://provider.test/p.m3u",
            ),
            SportsChannelCandidate(
                channelId = 42,
                channelTitle = "beIN Sports 1 HD",
                channelGroup = "VIP Sports",
                channelUrl = "http://provider.test/42.ts",
                channelCover = null,
                relationId = null,
                playlistTitle = "Main IPTV",
                playlistUrl = "http://provider.test/p.m3u",
            ),
        )

        val fallbackResults = SportsMatchCuration.curateMatches(
            programmes = emptyList(),
            sportsChannels = channels,
            curatedEvents = emptyList(),
            preset = SportPreset.ALL_SPORTS,
            now = now,
            includeLiveUnscheduledChannels = true,
            upcomingOnly = false,
            scheduleSnapshot = unavailable,
        )

        assertEquals(2, fallbackResults.size)
        val ppvCard = fallbackResults[0]
        assertFalse(ppvCard.isLinearChannel)
        assertFalse(ppvCard.isLive)
        assertEquals(MatchBadge.UNVERIFIED, ppvCard.badge)
        assertEquals("Crystal Palace", ppvCard.homeTeam)
        assertEquals("Manchester United", ppvCard.awayTeam)

        val linearCard = fallbackResults[1]
        assertTrue(linearCard.isLinearChannel)
        assertFalse(linearCard.isLive)
        assertEquals(MatchBadge.CHANNEL, linearCard.badge)
    }
}
