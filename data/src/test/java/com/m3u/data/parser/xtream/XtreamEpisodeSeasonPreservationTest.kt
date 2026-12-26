package com.m3u.data.parser.xtream

import dev.oxyroid.parser.xtream.XtreamChannelInfo as ParserXtreamChannelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class XtreamEpisodeSeasonPreservationTest {
    @Test
    fun `resolveXtreamEpisodeSeason prefers explicit season over map key and title`() {
        val season = resolveXtreamEpisodeSeason(
            explicitSeason = "3",
            seasonKey = "2",
            title = "Sample Show - S01E01",
        )
        assertEquals("3", season)
    }

    @Test
    fun `resolveXtreamEpisodeSeason falls back to map key when explicit season is blank`() {
        val season = resolveXtreamEpisodeSeason(
            explicitSeason = "   ",
            seasonKey = "2",
            title = "Sample Show - S01E01",
        )
        assertEquals("2", season)
    }

    @Test
    fun `resolveXtreamEpisodeSeason falls back to title SxxEyy when map key is blank`() {
        assertEquals(
            "2",
            resolveXtreamEpisodeSeason(
                explicitSeason = null,
                seasonKey = "",
                title = "Sample Show - S02E01 - Pilot",
            ),
        )
        assertEquals(
            "10",
            resolveXtreamEpisodeSeason(
                explicitSeason = null,
                seasonKey = " ",
                title = "Sample.Show.s10e04.1080p",
            ),
        )
        assertEquals(
            "0",
            resolveXtreamEpisodeSeason(
                explicitSeason = null,
                seasonKey = null,
                title = "S00E01 Holiday Special",
            ),
        )
    }

    @Test
    fun `resolveXtreamEpisodeSeason returns null when season is missing and avoids false matches`() {
        assertNull(
            resolveXtreamEpisodeSeason(
                explicitSeason = null,
                seasonKey = null,
                title = "Pilot Episode",
            ),
        )
        assertNull(
            resolveXtreamEpisodeSeason(
                explicitSeason = null,
                seasonKey = "",
                title = "Retro PS2 Documentary",
            ),
        )
    }

    @Test
    fun `toXtreamEpisodeInfoList preserves map keys and falls back to title or null`() {
        val channelInfo = ParserXtreamChannelInfo(
            episodes = linkedMapOf(
                "1" to listOf(
                    ParserXtreamChannelInfo.Episode(
                        containerExtension = "mkv",
                        episodeNum = "1",
                        id = "101",
                        title = "Episode One",
                    ),
                ),
                "2" to listOf(
                    ParserXtreamChannelInfo.Episode(
                        containerExtension = "mp4",
                        episodeNum = "1",
                        id = "201",
                        title = "Season Two Premiere",
                    ),
                ),
                "" to listOf(
                    ParserXtreamChannelInfo.Episode(
                        containerExtension = "mkv",
                        episodeNum = "3",
                        id = "303",
                        title = "Sample Show S03E03",
                    ),
                    ParserXtreamChannelInfo.Episode(
                        containerExtension = "mkv",
                        episodeNum = "4",
                        id = "304",
                        title = "Untitled Bonus",
                    ),
                ),
            ),
        )

        val episodes = channelInfo.toXtreamEpisodeInfoList()

        assertEquals(4, episodes.size)
        assertEquals("1", episodes[0].season)
        assertEquals("2", episodes[1].season)
        assertEquals("3", episodes[2].season)
        assertNull(episodes[3].season)
    }
}
