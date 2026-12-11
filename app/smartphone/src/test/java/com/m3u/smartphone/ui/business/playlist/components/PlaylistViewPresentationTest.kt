package com.m3u.smartphone.ui.business.playlist.components

import com.m3u.core.foundation.architecture.preferences.VodPlaylistViewMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaylistViewPresentationTest {

    @Test
    fun `view mode toggle is scoped to vod and series playlists`() {
        assertTrue(shouldShowVodViewModeToggle(isVodOrSeriesPlaylist = true))
        assertFalse(shouldShowVodViewModeToggle(isVodOrSeriesPlaylist = false))
    }

    @Test
    fun `vod playlist switches between poster and descriptive list presentations`() {
        assertEquals(
            ChannelItemPresentation.POSTER,
            resolveChannelItemPresentation(
                isVodOrSeriesPlaylist = true,
                viewMode = VodPlaylistViewMode.POSTERS,
                noPictureMode = false,
            ),
        )
        assertEquals(
            ChannelItemPresentation.DESCRIPTIVE_LIST,
            resolveChannelItemPresentation(
                isVodOrSeriesPlaylist = true,
                viewMode = VodPlaylistViewMode.LIST,
                noPictureMode = false,
            ),
        )
    }

    @Test
    fun `no picture mode preserves fallback for posters and keeps descriptive list layout`() {
        assertEquals(
            ChannelItemPresentation.STANDARD_ROW,
            resolveChannelItemPresentation(
                isVodOrSeriesPlaylist = true,
                viewMode = VodPlaylistViewMode.POSTERS,
                noPictureMode = true,
            ),
        )
        assertEquals(
            ChannelItemPresentation.DESCRIPTIVE_LIST,
            resolveChannelItemPresentation(
                isVodOrSeriesPlaylist = true,
                viewMode = VodPlaylistViewMode.LIST,
                noPictureMode = true,
            ),
        )
    }

    @Test
    fun `live playlist always uses standard row regardless of vod view mode`() {
        assertEquals(
            ChannelItemPresentation.STANDARD_ROW,
            resolveChannelItemPresentation(
                isVodOrSeriesPlaylist = false,
                viewMode = VodPlaylistViewMode.LIST,
                noPictureMode = false,
            ),
        )
        assertEquals(
            ChannelItemPresentation.STANDARD_ROW,
            resolveChannelItemPresentation(
                isVodOrSeriesPlaylist = false,
                viewMode = VodPlaylistViewMode.POSTERS,
                noPictureMode = false,
            ),
        )
    }

    @Test
    fun `gallery column count uses single column for vod list and preserves poster grid`() {
        assertEquals(
            1,
            resolveGalleryColumnCount(
                isVodOrSeriesPlaylist = true,
                viewMode = VodPlaylistViewMode.LIST,
                rowCount = 3,
                noPictureMode = false,
            ),
        )
        assertEquals(
            1,
            resolveGalleryColumnCount(
                isVodOrSeriesPlaylist = true,
                viewMode = VodPlaylistViewMode.LIST,
                rowCount = 3,
                noPictureMode = true,
            ),
        )
        assertEquals(
            4,
            resolveGalleryColumnCount(
                isVodOrSeriesPlaylist = true,
                viewMode = VodPlaylistViewMode.POSTERS,
                rowCount = 2,
                noPictureMode = false,
            ),
        )
        assertEquals(
            2,
            resolveGalleryColumnCount(
                isVodOrSeriesPlaylist = true,
                viewMode = VodPlaylistViewMode.POSTERS,
                rowCount = 2,
                noPictureMode = true,
            ),
        )
        assertEquals(
            2,
            resolveGalleryColumnCount(
                isVodOrSeriesPlaylist = false,
                viewMode = VodPlaylistViewMode.LIST,
                rowCount = 2,
                noPictureMode = false,
            ),
        )
    }

    @Test
    fun `descriptive list thumbnail respects no picture mode and missing covers`() {
        assertTrue(
            shouldShowDescriptiveListThumbnail(
                noPictureMode = false,
                cover = "https://example.invalid/posters/sample-series.jpg",
            ),
        )
        assertFalse(
            shouldShowDescriptiveListThumbnail(
                noPictureMode = true,
                cover = "https://example.invalid/posters/sample-series.jpg",
            ),
        )
        assertFalse(
            shouldShowDescriptiveListThumbnail(
                noPictureMode = false,
                cover = null,
            ),
        )
        assertFalse(
            shouldShowDescriptiveListThumbnail(
                noPictureMode = false,
                cover = "   ",
            ),
        )
    }

    @Test
    fun `descriptive list supporting text uses only available local metadata without fabricating synopsis`() {
        assertNull(
            resolveDescriptiveListSupportingText(
                category = "   ",
                recentlyText = null,
                programmeText = null,
            ),
        )
        assertEquals(
            "Sci-Fi Anthology",
            resolveDescriptiveListSupportingText(
                category = "  Sci-Fi Anthology  ",
                recentlyText = null,
                programmeText = null,
            ),
        )
        assertEquals(
            "Sci-Fi Anthology · 2d",
            resolveDescriptiveListSupportingText(
                category = "Sci-Fi Anthology",
                recentlyText = "2d",
                programmeText = "[20:00] Pilot Episode",
            ),
        )
        assertEquals(
            "Documentary · [20:00] Ocean Currents",
            resolveDescriptiveListSupportingText(
                category = "Documentary",
                recentlyText = null,
                programmeText = "[20:00] Ocean Currents",
            ),
        )
        assertEquals(
            "never played",
            resolveDescriptiveListSupportingText(
                category = "",
                recentlyText = "never played",
                programmeText = null,
            ),
        )
    }
}
