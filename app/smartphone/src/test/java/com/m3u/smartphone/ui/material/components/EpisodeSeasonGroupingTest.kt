package com.m3u.smartphone.ui.material.components

import com.m3u.data.parser.xtream.XtreamEpisodeInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpisodeSeasonGroupingTest {
    private fun episode(
        id: String,
        title: String,
        season: String? = null,
        episodeNum: String = "1",
    ): XtreamEpisodeInfo = XtreamEpisodeInfo(
        containerExtension = "mkv",
        episodeNum = episodeNum,
        id = id,
        title = title,
        season = season,
    )

    @Test
    fun `numeric seasons sort ascending rather than lexicographically`() {
        val groups = groupEpisodesBySeason(
            listOf(
                episode(id = "10", title = "Ep 1", season = "10"),
                episode(id = "2", title = "Ep 1", season = "2"),
                episode(id = "1", title = "Ep 1", season = "1"),
                episode(id = "1b", title = "Ep 2", season = "01", episodeNum = "2"),
            ),
        )

        assertEquals(listOf("1", "2", "10"), groups.map { it.key })
        assertEquals(
            listOf(
                EpisodeSeasonLabel.Numbered(1),
                EpisodeSeasonLabel.Numbered(2),
                EpisodeSeasonLabel.Numbered(10),
            ),
            groups.map { it.label },
        )
        assertEquals(listOf("1", "1b"), groups.first().episodes.map { it.id })
    }

    @Test
    fun `specials and non-numeric seasons are ordered cleanly after numbered seasons`() {
        val groups = groupEpisodesBySeason(
            listOf(
                episode(id = "u", title = "Unknown Clip", season = null),
                episode(id = "ova", title = "OVA 1", season = "OVA"),
                episode(id = "s0", title = "Behind the Scenes", season = "0"),
                episode(id = "s0b", title = "Holiday Special", season = "Specials"),
                episode(id = "s2", title = "Ep 1", season = "2"),
                episode(id = "s1", title = "Ep 1", season = "1"),
                episode(id = "bonus", title = "Bonus 1", season = "Bonus"),
            ),
        )

        assertEquals(
            listOf(
                EpisodeSeasonLabel.Numbered(1),
                EpisodeSeasonLabel.Numbered(2),
                EpisodeSeasonLabel.Specials,
                EpisodeSeasonLabel.Custom("Bonus"),
                EpisodeSeasonLabel.Custom("OVA"),
                EpisodeSeasonLabel.Other,
            ),
            groups.map { it.label },
        )
        assertEquals(listOf("s0", "s0b"), groups[2].episodes.map { it.id })
    }

    @Test
    fun `single-season and empty lists produce fewer than two groups`() {
        assertTrue(groupEpisodesBySeason(emptyList()).isEmpty())

        val singleSeason = groupEpisodesBySeason(
            listOf(
                episode(id = "1", title = "Ep 1", season = "1", episodeNum = "1"),
                episode(id = "2", title = "Ep 2", season = "Season 1", episodeNum = "2"),
            ),
        )
        assertEquals(1, singleSeason.size)
        assertEquals(2, singleSeason.single().episodes.size)

        val unlabelledSingleGroup = groupEpisodesBySeason(
            listOf(
                episode(id = "1", title = "Pilot", season = null, episodeNum = "1"),
                episode(id = "2", title = "Second", season = null, episodeNum = "2"),
            ),
        )
        assertEquals(1, unlabelledSingleGroup.size)
        assertEquals(EpisodeSeasonLabel.Other, unlabelledSingleGroup.single().label)
    }

    @Test
    fun `resolveSelectedSeasonKey preserves valid selection and falls back safely`() {
        val groups = groupEpisodesBySeason(
            listOf(
                episode(id = "s0", title = "Special", season = "0"),
                episode(id = "s1", title = "Ep 1", season = "1"),
                episode(id = "s2", title = "Ep 1", season = "2"),
            ),
        )

        assertEquals("1", resolveSelectedSeasonKey(groups, selectedKey = null))
        assertEquals("2", resolveSelectedSeasonKey(groups, selectedKey = "2"))
        assertEquals("1", resolveSelectedSeasonKey(groups, selectedKey = "99"))
        assertNull(resolveSelectedSeasonKey(emptyList(), selectedKey = "1"))
    }

    @Test
    fun `formatEpisodeSeasonLabel formats each label kind`() {
        val format = { label: EpisodeSeasonLabel ->
            formatEpisodeSeasonLabel(
                label = label,
                numberedLabel = { "Season $it" },
                specialsLabel = "Specials",
                otherLabel = "Other",
            )
        }

        assertEquals("Season 2", format(EpisodeSeasonLabel.Numbered(2)))
        assertEquals("Specials", format(EpisodeSeasonLabel.Specials))
        assertEquals("OVA", format(EpisodeSeasonLabel.Custom("OVA")))
        assertEquals("Other", format(EpisodeSeasonLabel.Other))
    }
}
