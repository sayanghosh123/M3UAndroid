package com.m3u.smartphone.ui

import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.ChannelMediaTracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchLanguagePresentationTest {
    private fun channel(title: String, url: String = "https://example.invalid/1") = Channel(
        url = url,
        category = "Movies",
        title = title,
        cover = null,
        playlistUrl = "https://example.invalid/playlist.m3u",
    )

    private fun format(
        channel: Channel,
        tracksByUrl: Map<String, ChannelMediaTracks> = emptyMap(),
    ): LanguageBadgeDisplay? = formatLanguageBadge(
        resolved = resolveChannelLanguage(channel, tracksByUrl),
        audioTemplate = { "Audio: $it" },
        subsTemplate = { "Subs: $it" },
        tagTemplate = { "Tag: $it" },
        multiLabel = "Multi",
        separator = " · ",
    )

    @Test
    fun `formats verified audio and subtitle tracks`() {
        val ch = channel("Synthetic Movie", url = "https://example.invalid/vod/1")
        val tracks = mapOf(
            ch.url to ChannelMediaTracks(
                channelUrl = ch.url,
                channelId = 1,
                audioLanguages = listOf("en"),
                subtitleLanguages = listOf("en", "es"),
                source = ChannelMediaTracks.SOURCE_PLAYBACK,
                updatedAt = 1000L,
            )
        )

        val badge = format(ch, tracks)
        assertNotNull(badge)
        assertTrue(badge!!.verified)
        assertEquals("Audio: EN · Subs: EN, ES", badge.label)
    }

    @Test
    fun `formats inferred title tag and multi-sub hint`() {
        val ch = channel("FR - Le Film (MULTI-SUB)")
        val badge = format(ch)
        assertNotNull(badge)
        assertFalse(badge!!.verified)
        assertEquals("Tag: FR · Subs: Multi", badge.label)
    }

    @Test
    fun `returns null when channel has no cached or inferred language info`() {
        val ch = channel("The Usual Suspects")
        assertNull(format(ch))
    }
}
