package com.m3u.business.playlist

import androidx.lifecycle.SavedStateHandle
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.DataSource
import com.m3u.data.database.model.Playlist
import com.m3u.data.database.model.StreamKind
import com.m3u.data.parser.xtream.XtreamEpisodeInfo
import com.m3u.data.parser.xtream.XtreamInput
import com.m3u.data.service.MediaCommand
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaylistSeriesNavigationTest {
    private val account1SeriesUrl = XtreamInput.encodeToPlaylistUrl(
        XtreamInput(
            basicUrl = "http://provider-one.example:8080",
            username = "synthetic-user-1",
            password = "synthetic-pass-1",
            type = DataSource.Xtream.TYPE_SERIES,
        )
    )
    private val account1LiveUrl = XtreamInput.encodeToPlaylistUrl(
        XtreamInput(
            basicUrl = "http://provider-one.example:8080",
            username = "synthetic-user-1",
            password = "synthetic-pass-1",
            type = DataSource.Xtream.TYPE_LIVE,
        )
    )
    private val account1VodUrl = XtreamInput.encodeToPlaylistUrl(
        XtreamInput(
            basicUrl = "http://provider-one.example:8080",
            username = "synthetic-user-1",
            password = "synthetic-pass-1",
            type = DataSource.Xtream.TYPE_VOD,
        )
    )
    private val account2SeriesUrl = XtreamInput.encodeToPlaylistUrl(
        XtreamInput(
            basicUrl = "http://provider-two.example:8080",
            username = "synthetic-user-2",
            password = "synthetic-pass-2",
            type = DataSource.Xtream.TYPE_SERIES,
        )
    )

    private val seriesA = Channel(
        id = 101,
        url = "http://provider-one.example:8080/series/synthetic-user-1/synthetic-pass-1/501",
        category = "Drama",
        title = "Synthetic Series A",
        playlistUrl = account1SeriesUrl,
        relationId = "501",
        kind = StreamKind.SERIES,
    )
    private val seriesB = Channel(
        id = 102,
        url = "http://provider-one.example:8080/series/synthetic-user-1/synthetic-pass-1/502",
        category = "Sci-Fi",
        title = "Synthetic Series B",
        playlistUrl = account1SeriesUrl,
        relationId = "502",
        kind = StreamKind.SERIES,
    )
    private val account2SeriesA = Channel(
        id = 201,
        url = "http://provider-two.example:8080/series/synthetic-user-2/synthetic-pass-2/501",
        category = "Drama",
        title = "Synthetic Series A",
        playlistUrl = account2SeriesUrl,
        relationId = "501",
        kind = StreamKind.SERIES,
    )
    private val liveChannel = Channel(
        id = 103,
        url = "http://provider-one.example:8080/live/synthetic-user-1/synthetic-pass-1/601.ts",
        category = "News",
        title = "Synthetic Live News",
        playlistUrl = account1LiveUrl,
        relationId = "news.1",
        kind = StreamKind.LIVE,
    )
    private val movieChannel = Channel(
        id = 104,
        url = "http://provider-one.example:8080/movie/synthetic-user-1/synthetic-pass-1/701.mkv",
        category = "Action",
        title = "Synthetic Movie",
        playlistUrl = account1VodUrl,
        relationId = "701",
        kind = StreamKind.MOVIE,
    )

    private val playlists = mapOf(
        account1SeriesUrl to Playlist(
            title = "Account 1 Series",
            url = account1SeriesUrl,
            source = DataSource.Xtream,
        ),
        account1LiveUrl to Playlist(
            title = "Account 1 Live",
            url = account1LiveUrl,
            source = DataSource.Xtream,
        ),
        account2SeriesUrl to Playlist(
            title = "Account 2 Series",
            url = account2SeriesUrl,
            source = DataSource.Xtream,
        ),
    )

    private val channels = mapOf(
        seriesA.id to seriesA,
        seriesB.id to seriesB,
        account2SeriesA.id to account2SeriesA,
        liveChannel.id to liveChannel,
        movieChannel.id to movieChannel,
    )

    @Test
    fun `series navigation route contains only non-sensitive channel id`() {
        val route = PlaylistNavigation.createSeriesRoute(seriesA.id)

        assertEquals("playlist_series_route/101", route)
        assertFalse("synthetic-user-1" in route)
        assertFalse("synthetic-pass-1" in route)
        assertFalse("provider-one.example" in route)
    }

    @Test
    fun `typed stream kind detection distinguishes xtream series from live movie and other sources`() {
        val encodedXtreamSeriesUrl = XtreamInput.encodeToPlaylistUrl(
            XtreamInput(
                basicUrl = "http://provider-one.example:8080",
                username = "user name",
                password = "p@ss/word+1",
                type = DataSource.Xtream.TYPE_SERIES,
            )
        )
        val encodedSeriesChannel = seriesA.copy(playlistUrl = encodedXtreamSeriesUrl)
        val uppercaseTypeSeriesChannel = seriesA.copy(
            playlistUrl = account1SeriesUrl.replace("xtream_type=series", "xtream_type=SERIES")
        )
        val legacyXtreamSeriesChannel = seriesA.copy(kind = StreamKind.LIVE)
        val m3uSeriesEpisode = Channel(
            id = 301,
            url = "https://m3u.example/series/show/s01e01.mkv",
            category = "Series",
            title = "Show S01E01",
            playlistUrl = "https://m3u.example/playlist.m3u",
            kind = StreamKind.SERIES,
        )
        val m3uWithMisleadingQuery = Channel(
            id = 302,
            url = "https://m3u.example/live/ch1.m3u8",
            category = "Live",
            title = "Misleading Query Channel",
            playlistUrl = "https://m3u.example/playlist.m3u?type=series",
            kind = StreamKind.LIVE,
        )
        val importedChannel = Channel(
            id = 303,
            url = "https://m3u.example/vod/ep1.mp4",
            category = "Imported",
            title = "Imported Series",
            playlistUrl = Playlist.URL_IMPORTED,
            kind = StreamKind.SERIES,
        )

        assertTrue(seriesA.shouldOpenSeriesEpisodes())
        assertTrue(encodedSeriesChannel.shouldOpenSeriesEpisodes())
        assertTrue(uppercaseTypeSeriesChannel.shouldOpenSeriesEpisodes())
        assertTrue(legacyXtreamSeriesChannel.shouldOpenSeriesEpisodes())

        assertFalse(liveChannel.shouldOpenSeriesEpisodes())
        assertFalse(movieChannel.shouldOpenSeriesEpisodes())
        assertFalse(m3uSeriesEpisode.shouldOpenSeriesEpisodes())
        assertFalse(m3uWithMisleadingQuery.shouldOpenSeriesEpisodes())
        assertFalse(importedChannel.shouldOpenSeriesEpisodes())
    }

    @Test
    fun `selecting series A from synthetic multi-series source opens series A and builds XtreamEpisode command`() = runBlocking {
        val handle = SavedStateHandle(
            mapOf(PlaylistNavigation.TYPE_CHANNEL_ID to seriesA.id)
        )
        val emittedMessages = mutableListOf<PlaylistMessage>()
        val controller = PlaylistSeriesSelectionController(
            savedStateHandle = handle,
            getChannel = { channels[it] },
            getPlaylist = { playlists[it] },
            onMessage = { emittedMessages += it },
        )

        val result = controller.restoreIfNeeded()

        assertTrue(result is SeriesSelectionResult.OpenSeries)
        assertEquals(seriesA, controller.series.value)
        assertEquals(account1SeriesUrl, handle.get<String>(PlaylistNavigation.TYPE_URL))
        assertTrue(emittedMessages.isEmpty())

        val episode = XtreamEpisodeInfo(
            id = "9001",
            episodeNum = "1",
            title = "Pilot",
            containerExtension = "mkv",
        )
        val command = MediaCommand.XtreamEpisode(
            channelId = requireNotNull(controller.series.value).id,
            episode = episode,
        )
        assertEquals(seriesA.id, command.channelId)
        assertEquals(episode, command.episode)
    }

    @Test
    fun `series from different xtream accounts do not cross-select`() = runBlocking {
        val handleAccount2 = SavedStateHandle(
            mapOf(PlaylistNavigation.TYPE_CHANNEL_ID to account2SeriesA.id)
        )
        val controller = PlaylistSeriesSelectionController(
            savedStateHandle = handleAccount2,
            getChannel = { channels[it] },
            getPlaylist = { playlists[it] },
            onMessage = {},
        )

        controller.restoreIfNeeded()

        assertEquals(account2SeriesA, controller.series.value)
        assertEquals(account2SeriesUrl, handleAccount2.get<String>(PlaylistNavigation.TYPE_URL))
    }

    @Test
    fun `missing channel or removed playlist falls back safely without crashing`() = runBlocking {
        val missingChannelHandle = SavedStateHandle(
            mapOf(PlaylistNavigation.TYPE_CHANNEL_ID to 9999)
        )
        val missingChannelMessages = mutableListOf<PlaylistMessage>()
        val missingChannelController = PlaylistSeriesSelectionController(
            savedStateHandle = missingChannelHandle,
            getChannel = { channels[it] },
            getPlaylist = { playlists[it] },
            onMessage = { missingChannelMessages += it },
        )

        val missingChannelResult = missingChannelController.restoreIfNeeded()

        assertEquals(SeriesSelectionResult.NotFound, missingChannelResult)
        assertNull(missingChannelController.series.value)
        assertEquals(
            PlaylistNavigation.INVALID_CHANNEL_ID,
            missingChannelHandle.get<Int>(PlaylistNavigation.TYPE_CHANNEL_ID),
        )
        assertEquals(
            listOf<PlaylistMessage>(PlaylistMessage.ChannelNotFound),
            missingChannelMessages,
        )

        val orphanedSeries = seriesA.copy(
            id = 555,
            playlistUrl = "http://removed.example:8080/player_api.php?username=u&password=p&xtream_type=series",
        )
        val missingPlaylistHandle = SavedStateHandle(
            mapOf(PlaylistNavigation.TYPE_CHANNEL_ID to orphanedSeries.id)
        )
        val missingPlaylistMessages = mutableListOf<PlaylistMessage>()
        val missingPlaylistController = PlaylistSeriesSelectionController(
            savedStateHandle = missingPlaylistHandle,
            getChannel = { if (it == orphanedSeries.id) orphanedSeries else null },
            getPlaylist = { playlists[it] },
            onMessage = { missingPlaylistMessages += it },
        )

        val missingPlaylistResult = missingPlaylistController.restoreIfNeeded()

        assertEquals(SeriesSelectionResult.NotFound, missingPlaylistResult)
        assertNull(missingPlaylistController.series.value)
        assertEquals(
            listOf<PlaylistMessage>(PlaylistMessage.ChannelNotFound),
            missingPlaylistMessages,
        )
    }

    @Test
    fun `selected series survives configuration recreation and stays closed after dismiss`() = runBlocking {
        val originalHandle = SavedStateHandle(
            mapOf(PlaylistNavigation.TYPE_CHANNEL_ID to seriesA.id)
        )
        val originalController = PlaylistSeriesSelectionController(
            savedStateHandle = originalHandle,
            getChannel = { channels[it] },
            getPlaylist = { playlists[it] },
            onMessage = {},
        )
        originalController.restoreIfNeeded()
        assertEquals(seriesA, originalController.series.value)

        // Simulate configuration recreation while EpisodesBottomSheet is open
        val recreatedHandleOpen = SavedStateHandle(
            originalHandle.keys().associateWith { key -> originalHandle.get<Any?>(key) }
        )
        val recreatedControllerOpen = PlaylistSeriesSelectionController(
            savedStateHandle = recreatedHandleOpen,
            getChannel = { channels[it] },
            getPlaylist = { playlists[it] },
            onMessage = {},
        )
        recreatedControllerOpen.restoreIfNeeded()
        assertEquals(seriesA, recreatedControllerOpen.series.value)
        assertEquals(account1SeriesUrl, recreatedHandleOpen.get<String>(PlaylistNavigation.TYPE_URL))

        // Dismiss sheet and simulate another configuration recreation
        recreatedControllerOpen.dismissSeries()
        assertNull(recreatedControllerOpen.series.value)

        val recreatedHandleClosed = SavedStateHandle(
            recreatedHandleOpen.keys().associateWith { key -> recreatedHandleOpen.get<Any?>(key) }
        )
        val recreatedControllerClosed = PlaylistSeriesSelectionController(
            savedStateHandle = recreatedHandleClosed,
            getChannel = { channels[it] },
            getPlaylist = { playlists[it] },
            onMessage = {},
        )
        recreatedControllerClosed.restoreIfNeeded()
        assertNull(recreatedControllerClosed.series.value)
        assertEquals(account1SeriesUrl, recreatedHandleClosed.get<String>(PlaylistNavigation.TYPE_URL))
    }

    @Test
    fun `setup plays non-series channel directly without opening series sheet`() = runBlocking {
        val handle = SavedStateHandle()
        val playedCommands = mutableListOf<MediaCommand>()
        val controller = PlaylistSeriesSelectionController(
            savedStateHandle = handle,
            getChannel = { channels[it] },
            getPlaylist = { playlists[it] },
            onMessage = {},
        )

        controller.setup(liveChannel.id) { playedCommands += it }

        assertNull(controller.series.value)
        assertEquals(account1LiveUrl, handle.get<String>(PlaylistNavigation.TYPE_URL))
        assertEquals(listOf<MediaCommand>(MediaCommand.Common(liveChannel.id)), playedCommands)
    }
}
