package com.m3u.data.repository.playlist

import android.content.ContextWrapper
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.room.DatabaseConfiguration
import androidx.room.InvalidationTracker
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.work.WorkManager
import com.m3u.core.foundation.architecture.preferences.PlaylistStrategy
import com.m3u.core.foundation.architecture.preferences.PreferencesKeys
import com.m3u.data.api.ApiModule
import com.m3u.data.database.M3UDatabase
import com.m3u.data.database.dao.ChannelDao
import com.m3u.data.database.dao.ChannelMediaTracksDao
import com.m3u.data.database.dao.ColorSchemeDao
import com.m3u.data.database.dao.CuratedEventDao
import com.m3u.data.database.dao.EpisodeDao
import com.m3u.data.database.dao.PlaylistDao
import com.m3u.data.database.dao.ProgrammeDao
import com.m3u.data.database.dao.ProviderDao
import com.m3u.data.database.dao.WatchHistoryDao
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.ChannelMetadataBase
import com.m3u.data.database.model.DataSource
import com.m3u.data.database.model.Playlist
import com.m3u.data.database.model.StreamKind
import com.m3u.data.parser.m3u.M3UData
import com.m3u.data.parser.m3u.M3UParser
import com.m3u.data.parser.m3u.M3UParserImpl
import com.m3u.data.parser.xtream.XtreamInput
import com.m3u.data.parser.xtream.XtreamParser
import com.m3u.data.parser.xtream.XtreamParserImpl
import com.m3u.data.repository.extension.ExtensionContributionRunCoordinator
import com.m3u.data.repository.extension.ExtensionContributionScheduler
import com.m3u.data.repository.provider.ProviderLifecycleCoordinator
import com.m3u.data.repository.provider.SubscriptionProviderRepository
import com.m3u.data.service.AppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

class PlaylistEmptyRefreshGuardTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `m3u suspicious empty refresh preserves existing channels favourites hidden flags progress and metadata`() =
        runBlocking {
            val harness = createHarness(playlistStrategy = PlaylistStrategy.ALL)
            MockWebServer().use { server ->
                server.start()
                val playlistUrl = server.url("/live.m3u").toString()
                val existingPlaylist = Playlist(
                    title = "Sports & News",
                    url = playlistUrl,
                    source = DataSource.M3U,
                )
                val existingChannels = listOf(
                    Channel(
                        id = 1,
                        url = "https://stream.example/fav.ts",
                        category = "Sports",
                        title = "Fav Sport HD",
                        playlistUrl = playlistUrl,
                        favourite = true,
                        hidden = false,
                        seen = 1_700_000_000L,
                        relationId = "sport-1",
                        kind = StreamKind.LIVE,
                    ),
                    Channel(
                        id = 2,
                        url = "https://stream.example/hidden.ts",
                        category = "News",
                        title = "Hidden News",
                        playlistUrl = playlistUrl,
                        favourite = false,
                        hidden = true,
                        seen = 0L,
                        relationId = "news-2",
                        kind = StreamKind.LIVE,
                    ),
                    Channel(
                        id = 3,
                        url = "https://stream.example/regular.ts",
                        category = "Movies",
                        title = "Regular Movie",
                        playlistUrl = playlistUrl,
                        favourite = false,
                        hidden = false,
                        seen = 1_700_000_500L,
                        relationId = "movie-3",
                        kind = StreamKind.MOVIE,
                    ),
                )
                harness.seed(existingPlaylist, existingChannels)

                // Upstream returns HTTP 200 with an empty playlist / HTML block page
                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .body("#EXTM3U\n")
                        .build()
                )

                val error = runCatching {
                    harness.repository.m3uOrThrow(
                        title = "Sports & News",
                        url = playlistUrl,
                        callback = {},
                    )
                }.exceptionOrNull()

                assertNotNull("Expected suspicious empty M3U refresh to fail", error)
                val emptyError = error as? EmptyPlaylistRefreshException
                assertNotNull("Expected EmptyPlaylistRefreshException, got $error", emptyError)
                assertEquals("m3u", emptyError?.source)
                assertEquals(3, emptyError?.preservedChannelCount)
                assertEquals(listOf(200), emptyError?.httpStatuses)
                assertEquals(existingChannels, harness.channelsFor(playlistUrl))
                assertEquals(3, harness.metadataBasesFor(playlistUrl).size)
                assertEquals(existingPlaylist, harness.playlist(playlistUrl))
                assertTrue(harness.scheduler.cancelled.isEmpty())
                assertTrue(harness.scheduler.enqueued.isEmpty())
            }
        }

    @Test
    fun `m3u header-only payload with KEEP strategy preserves all existing channels and metadata`() =
        runBlocking {
            val harness = createHarness(playlistStrategy = PlaylistStrategy.KEEP)
            MockWebServer().use { server ->
                server.start()
                val playlistUrl = server.url("/header-only.m3u").toString()
                val existingPlaylist = Playlist(
                    title = "Main M3U",
                    url = playlistUrl,
                    source = DataSource.M3U,
                )
                val existingChannels = listOf(
                    Channel(
                        id = 1,
                        url = "https://stream.example/fav.ts",
                        category = "Sports",
                        title = "Fav Channel",
                        playlistUrl = playlistUrl,
                        favourite = true,
                        hidden = false,
                        seen = 1_700_000_111L,
                        relationId = "ch-1",
                        kind = StreamKind.LIVE,
                    ),
                    Channel(
                        id = 2,
                        url = "https://stream.example/regular.ts",
                        category = "Entertainment",
                        title = "Regular Channel",
                        playlistUrl = playlistUrl,
                        favourite = false,
                        hidden = false,
                        seen = 1_700_000_222L,
                        relationId = "ch-2",
                        kind = StreamKind.LIVE,
                    ),
                )
                harness.seed(existingPlaylist, existingChannels)

                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .body("#EXTM3U\n#EXTINF:-1,Orphaned Entry Without Stream URL\n")
                        .build()
                )

                val error = runCatching {
                    harness.repository.m3uOrThrow("Main M3U", playlistUrl) {}
                }.exceptionOrNull()

                assertNotNull("Expected header-only M3U refresh to fail, got null", error)
                assertTrue("Expected EmptyPlaylistRefreshException, got $error", error is EmptyPlaylistRefreshException)
                assertEquals(existingChannels, harness.channelsFor(playlistUrl))
                assertEquals(2, harness.metadataBasesFor(playlistUrl).size)
            }
        }

    @Test
    fun `m3u new legitimately empty playlist succeeds without error`() =
        runBlocking {
            val harness = createHarness(playlistStrategy = PlaylistStrategy.ALL)
            MockWebServer().use { server ->
                server.start()
                val playlistUrl = server.url("/empty-new.m3u").toString()
                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .body("#EXTM3U\n")
                        .build()
                )

                val error = runCatching {
                    harness.repository.m3uOrThrow("New Empty", playlistUrl) {}
                }.exceptionOrNull()

                assertNull("Expected genuinely empty new M3U playlist to succeed", error)
                assertEquals("New Empty", harness.playlist(playlistUrl)?.title)
                assertTrue(harness.channelsFor(playlistUrl).isEmpty())
            }
        }

    @Test
    fun `m3u valid non-empty refresh replaces channels and preserves favourites and hidden under KEEP`() =
        runBlocking {
            val harness = createHarness(playlistStrategy = PlaylistStrategy.KEEP)
            MockWebServer().use { server ->
                server.start()
                val playlistUrl = server.url("/valid.m3u").toString()
                val existingPlaylist = Playlist(
                    title = "Valid M3U",
                    url = playlistUrl,
                    source = DataSource.M3U,
                )
                val existingChannels = listOf(
                    Channel(
                        id = 1,
                        url = "https://stream.example/fav.ts",
                        category = "Sports",
                        title = "Fav Sport",
                        playlistUrl = playlistUrl,
                        favourite = true,
                        hidden = false,
                        seen = 1_700_000_999L,
                        relationId = "fav-id",
                        kind = StreamKind.LIVE,
                    ),
                    Channel(
                        id = 2,
                        url = "https://stream.example/old.ts",
                        category = "Old",
                        title = "Old Channel",
                        playlistUrl = playlistUrl,
                        favourite = false,
                        hidden = false,
                        seen = 0L,
                        relationId = "old-id",
                        kind = StreamKind.LIVE,
                    ),
                )
                harness.seed(existingPlaylist, existingChannels)

                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .body(
                            """
                            #EXTM3U
                            #EXTINF:-1 tvg-id="fav-id" group-title="Sports",Fav Sport Updated
                            https://stream.example/fav-updated.ts
                            #EXTINF:-1 tvg-id="new-id" group-title="News",Brand New Channel
                            https://stream.example/new.ts
                            """.trimIndent()
                        )
                        .build()
                )

                harness.repository.m3uOrThrow("Valid M3U", playlistUrl) {}

                val updated = harness.channelsFor(playlistUrl)
                assertEquals(2, updated.size)
                val fav = updated.single { it.relationId == "fav-id" }
                assertTrue(fav.favourite)
                assertEquals(1_700_000_999L, fav.seen)
                assertNotNull(updated.singleOrNull { it.relationId == "new-id" })
                assertNull(updated.singleOrNull { it.relationId == "old-id" })
                assertEquals(listOf(playlistUrl), harness.scheduler.enqueued)
            }
        }

    @Test
    fun `m3u network error truncated parse cancellation and interrupted commit preserve existing data`() =
        runBlocking {
            val existingChannelsFor: (String) -> List<Channel> = { playlistUrl ->
                listOf(
                    Channel(
                        id = 1,
                        url = "https://stream.example/keep.ts",
                        category = "Sports",
                        title = "Keep Me",
                        playlistUrl = playlistUrl,
                        favourite = true,
                        hidden = false,
                        seen = 1_700_002_000L,
                        relationId = "keep-1",
                        kind = StreamKind.LIVE,
                    ),
                )
            }

            // 1. Network HTTP 500
            run {
                val harness = createHarness(playlistStrategy = PlaylistStrategy.ALL)
                MockWebServer().use { server ->
                    server.start()
                    val url = server.url("/err.m3u").toString()
                    val existing = existingChannelsFor(url)
                    harness.seed(Playlist("NetErr", url, source = DataSource.M3U), existing)
                    server.enqueue(MockResponse.Builder().code(500).body("Server Error").build())

                    val err = runCatching { harness.repository.m3uOrThrow("NetErr", url) {} }.exceptionOrNull()
                    assertTrue(err is IOException)
                    assertEquals(existing, harness.channelsFor(url))
                    assertEquals(1, harness.metadataBasesFor(url).size)
                }
            }

            // 2. Truncated / failing parser mid-stream
            run {
                val failingParser = object : M3UParser {
                    override fun parse(input: InputStream) = flow {
                        emit(
                            M3UData(
                                id = "partial-1",
                                name = "Partial",
                                cover = "",
                                group = "Test",
                                title = "Partial Channel",
                                url = "https://stream.example/partial.ts",
                                duration = -1.0,
                            )
                        )
                        throw IOException("Truncated M3U stream")
                    }
                }
                val harness = createHarness(
                    playlistStrategy = PlaylistStrategy.ALL,
                    m3uParser = failingParser,
                )
                MockWebServer().use { server ->
                    server.start()
                    val url = server.url("/truncated.m3u").toString()
                    val existing = existingChannelsFor(url)
                    harness.seed(Playlist("Truncated", url, source = DataSource.M3U), existing)
                    server.enqueue(MockResponse.Builder().code(200).body("#EXTM3U\n").build())

                    val err = runCatching { harness.repository.m3uOrThrow("Truncated", url) {} }.exceptionOrNull()
                    assertTrue(err is IOException)
                    assertEquals(existing, harness.channelsFor(url))
                    assertEquals(1, harness.metadataBasesFor(url).size)
                }
            }

            // 3. Coroutine cancellation during staging
            run {
                val harness = createHarness(playlistStrategy = PlaylistStrategy.ALL)
                MockWebServer().use { server ->
                    server.start()
                    val url = server.url("/cancel.m3u").toString()
                    val existing = existingChannelsFor(url)
                    harness.seed(Playlist("Cancel", url, source = DataSource.M3U), existing)
                    val body = buildString {
                        appendLine("#EXTM3U")
                        repeat(120) { idx ->
                            appendLine("""#EXTINF:-1 tvg-id="c-$idx" group-title="Live",Channel $idx""")
                            appendLine("https://stream.example/c-$idx.ts")
                        }
                    }
                    server.enqueue(MockResponse.Builder().code(200).body(body).build())

                    val job = async {
                        harness.repository.m3uOrThrow("Cancel", url) { count ->
                            if (count > 0) {
                                throw CancellationException("User cancelled sync")
                            }
                        }
                    }
                    val err = runCatching { job.await() }.exceptionOrNull()
                    assertTrue(err is CancellationException)
                    assertEquals(existing, harness.channelsFor(url))
                    assertEquals(1, harness.metadataBasesFor(url).size)
                }
            }

            // 4. Interrupted staged import during DB commit transaction
            run {
                val harness = createHarness(
                    playlistStrategy = PlaylistStrategy.ALL,
                    onInsertBatch = { throw IllegalStateException("Disk full mid-commit") },
                )
                MockWebServer().use { server ->
                    server.start()
                    val url = server.url("/interrupted.m3u").toString()
                    val existing = existingChannelsFor(url)
                    harness.seed(Playlist("Interrupted", url, source = DataSource.M3U), existing)
                    server.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .body(
                                """
                                #EXTM3U
                                #EXTINF:-1 tvg-id="new-1" group-title="Live",New Channel
                                https://stream.example/new-1.ts
                                """.trimIndent()
                            )
                            .build()
                    )

                    val err = runCatching { harness.repository.m3uOrThrow("Interrupted", url) {} }.exceptionOrNull()
                    assertTrue("Expected IllegalStateException, got $err", err is IllegalStateException)
                    assertEquals(existing, harness.channelsFor(url))
                    assertEquals(1, harness.metadataBasesFor(url).size)
                }
            }
        }

    @Test
    fun `xtream type-scoped suspicious empty refresh preserves existing channels favourites hidden flags progress and metadata`() =
        runBlocking {
            val harness = createHarness(playlistStrategy = PlaylistStrategy.ALL)
            MockWebServer().use { server ->
                server.start()
                val baseUrl = server.url("/").toString().trimEnd('/')
                val input = XtreamInput(
                    basicUrl = baseUrl,
                    username = "demo-user",
                    password = "demo-password",
                    type = DataSource.Xtream.TYPE_LIVE,
                )
                val livePlaylistUrl = XtreamInput.encodeToPlaylistUrl(
                    input = input,
                    serverProtocol = "http",
                    port = server.port,
                )
                val existingPlaylist = Playlist(
                    title = "Xtream Live",
                    url = livePlaylistUrl,
                    source = DataSource.Xtream,
                )
                val existingChannels = listOf(
                    Channel(
                        id = 10,
                        url = "$baseUrl/live/demo-user/demo-password/101.ts",
                        category = "Sports",
                        title = "Match Day HD",
                        playlistUrl = livePlaylistUrl,
                        favourite = true,
                        hidden = false,
                        seen = 1_700_001_000L,
                        relationId = "101",
                        kind = StreamKind.LIVE,
                    ),
                    Channel(
                        id = 11,
                        url = "$baseUrl/live/demo-user/demo-password/102.ts",
                        category = "News",
                        title = "World News",
                        playlistUrl = livePlaylistUrl,
                        favourite = false,
                        hidden = true,
                        seen = 0L,
                        relationId = "102",
                        kind = StreamKind.LIVE,
                    ),
                )
                harness.seed(existingPlaylist, existingChannels)

                // getXtreamOutput calls: info + live_categories (for type=live)
                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .body(
                            """{"user_info":{"allowed_output_formats":["ts"]},"server_info":{"server_protocol":"http","port":"${server.port}"}}"""
                        )
                        .build()
                )
                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .body("""[{"category_id":"1","category_name":"Sports"}]""")
                        .build()
                )
                // parse call for live streams returns empty array
                server.enqueue(
                    MockResponse.Builder()
                        .code(200)
                        .body("[]")
                        .build()
                )

                val error = runCatching {
                    harness.repository.xtreamOrThrow(
                        title = "Xtream Live",
                        basicUrl = baseUrl,
                        username = "demo-user",
                        password = "demo-password",
                        type = DataSource.Xtream.TYPE_LIVE,
                        callback = {},
                    )
                }.exceptionOrNull()

                assertNotNull("Expected suspicious empty Xtream refresh to fail", error)
                val emptyError = error as? EmptyPlaylistRefreshException
                assertNotNull("Expected EmptyPlaylistRefreshException, got $error", emptyError)
                assertEquals("xtream", emptyError?.source)
                assertEquals(2, emptyError?.preservedChannelCount)
                assertEquals(listOf(DataSource.Xtream.TYPE_LIVE), emptyError?.affectedPlaylistTypes)
                assertEquals(existingChannels, harness.channelsFor(livePlaylistUrl))
                assertEquals(2, harness.metadataBasesFor(livePlaylistUrl).size)
                assertEquals(existingPlaylist, harness.playlist(livePlaylistUrl))
                assertTrue(harness.scheduler.cancelled.isEmpty())
                assertTrue(harness.scheduler.enqueued.isEmpty())
            }
        }

    @Test
    fun `xtream full refresh with one populated type returning empty rejects atomically without partial replacement`() =
        runBlocking {
            val harness = createHarness(playlistStrategy = PlaylistStrategy.ALL)
            MockWebServer().use { server ->
                server.start()
                val baseUrl = server.url("/").toString().trimEnd('/')
                val liveUrl = XtreamInput.encodeToPlaylistUrl(
                    XtreamInput(baseUrl, "demo", "pass", DataSource.Xtream.TYPE_LIVE),
                    serverProtocol = "http",
                    port = server.port,
                )
                val vodUrl = XtreamInput.encodeToPlaylistUrl(
                    XtreamInput(baseUrl, "demo", "pass", DataSource.Xtream.TYPE_VOD),
                    serverProtocol = "http",
                    port = server.port,
                )
                val existingLive = listOf(
                    Channel(
                        id = 20,
                        url = "$baseUrl/live/demo/pass/201.ts",
                        category = "Sports",
                        title = "Old Live",
                        playlistUrl = liveUrl,
                        favourite = true,
                        relationId = "201",
                        kind = StreamKind.LIVE,
                    ),
                )
                val existingVod = listOf(
                    Channel(
                        id = 21,
                        url = "$baseUrl/movie/demo/pass/301.mp4",
                        category = "Movies",
                        title = "Saved Movie",
                        playlistUrl = vodUrl,
                        favourite = true,
                        seen = 1_700_005_000L,
                        relationId = "301",
                        kind = StreamKind.MOVIE,
                    ),
                )
                harness.seed(Playlist("Xtream Live", liveUrl, source = DataSource.Xtream), existingLive)
                harness.seed(Playlist("Xtream VOD", vodUrl, source = DataSource.Xtream), existingVod)

                // getXtreamOutput for type=null: info + live_categories + vod_categories + series_categories
                enqueueXtreamInfo(server)
                server.enqueue(MockResponse.Builder().code(200).body("""[{"category_id":"1","category_name":"Sports"}]""").build())
                server.enqueue(MockResponse.Builder().code(200).body("""[{"category_id":"2","category_name":"Movies"}]""").build())
                server.enqueue(MockResponse.Builder().code(200).body("[]").build())
                // parse for type=null: live returns 1 new channel, vod returns empty [], series returns []
                server.enqueue(
                    MockResponse.Builder().code(200).body(
                        """[{"stream_id":202,"name":"New Live","category_id":"1"}]"""
                    ).build()
                )
                server.enqueue(MockResponse.Builder().code(200).body("[]").build())
                server.enqueue(MockResponse.Builder().code(200).body("[]").build())

                val error = runCatching {
                    harness.repository.xtreamOrThrow("Xtream", baseUrl, "demo", "pass", type = null) {}
                }.exceptionOrNull()

                val emptyError = error as? EmptyPlaylistRefreshException
                assertNotNull("Expected EmptyPlaylistRefreshException, got $error", emptyError)
                assertEquals(listOf(DataSource.Xtream.TYPE_VOD), emptyError?.affectedPlaylistTypes)
                assertEquals(1, emptyError?.preservedChannelCount)
                // Neither live nor vod should be mutated
                assertEquals(existingLive, harness.channelsFor(liveUrl))
                assertEquals(existingVod, harness.channelsFor(vodUrl))
                assertEquals(1, harness.metadataBasesFor(liveUrl).size)
                assertEquals(1, harness.metadataBasesFor(vodUrl).size)
            }
        }

    @Test
    fun `xtream allows legitimately empty individual categories and unpopulated types`() =
        runBlocking {
            val harness = createHarness(playlistStrategy = PlaylistStrategy.KEEP)
            MockWebServer().use { server ->
                server.start()
                val baseUrl = server.url("/").toString().trimEnd('/')
                val liveUrl = XtreamInput.encodeToPlaylistUrl(
                    XtreamInput(baseUrl, "demo", "pass", DataSource.Xtream.TYPE_LIVE),
                    serverProtocol = "http",
                    port = server.port,
                )
                val existingLive = listOf(
                    Channel(
                        id = 30,
                        url = "$baseUrl/live/demo/pass/401.ts",
                        category = "Sports",
                        title = "Fav Match",
                        playlistUrl = liveUrl,
                        favourite = true,
                        relationId = "401",
                        kind = StreamKind.LIVE,
                    ),
                )
                // Only live was populated; vod and series were never populated (0 channels).
                harness.seed(Playlist("Xtream", liveUrl, source = DataSource.Xtream), existingLive)

                enqueueXtreamInfo(server)
                // Two live categories: "Sports" has channels, "Empty Category" has 0 channels.
                server.enqueue(
                    MockResponse.Builder().code(200).body(
                        """[{"category_id":"1","category_name":"Sports"},{"category_id":"99","category_name":"Empty Category"}]"""
                    ).build()
                )
                server.enqueue(MockResponse.Builder().code(200).body("[]").build())
                server.enqueue(MockResponse.Builder().code(200).body("[]").build())
                // parse: live returns channels only in category 1 (category 99 is empty); vod and series are empty
                server.enqueue(
                    MockResponse.Builder().code(200).body(
                        """[{"stream_id":401,"name":"Fav Match","category_id":"1"},{"stream_id":402,"name":"Another Match","category_id":"1"}]"""
                    ).build()
                )
                server.enqueue(MockResponse.Builder().code(200).body("[]").build())
                server.enqueue(MockResponse.Builder().code(200).body("[]").build())

                harness.repository.xtreamOrThrow("Xtream", baseUrl, "demo", "pass", type = null) {}

                val updatedLive = harness.channelsFor(liveUrl)
                assertEquals(2, updatedLive.size)
                assertTrue(updatedLive.single { it.relationId == "401" }.favourite)
                assertNotNull(updatedLive.singleOrNull { it.title == "Another Match" && it.category == "Sports" })
            }
        }

    @Test
    fun `xtream new legitimately empty playlist succeeds while http 403 empty new import fails`() =
        runBlocking {
            // 1. Legitimately empty new Xtream playlist (all HTTP 200, 0 items)
            run {
                val harness = createHarness(playlistStrategy = PlaylistStrategy.ALL)
                MockWebServer().use { server ->
                    server.start()
                    val baseUrl = server.url("/").toString().trimEnd('/')
                    val liveUrl = XtreamInput.encodeToPlaylistUrl(
                        XtreamInput(baseUrl, "demo", "pass", DataSource.Xtream.TYPE_LIVE),
                        serverProtocol = "http",
                        port = server.port,
                    )
                    enqueueXtreamInfo(server)
                    server.enqueue(MockResponse.Builder().code(200).body("[]").build())
                    server.enqueue(MockResponse.Builder().code(200).body("[]").build())

                    val err = runCatching {
                        harness.repository.xtreamOrThrow(
                            "New Empty Xtream",
                            baseUrl,
                            "demo",
                            "pass",
                            type = DataSource.Xtream.TYPE_LIVE,
                        ) {}
                    }.exceptionOrNull()

                    assertNull("Expected legitimately empty new Xtream playlist to succeed", err)
                    assertEquals("New Empty Xtream", harness.playlist(liveUrl)?.title)
                    assertTrue(harness.channelsFor(liveUrl).isEmpty())
                }
            }

            // 2. New Xtream import where stream endpoint returns HTTP 403 (0 items) -> must fail
            run {
                val harness = createHarness(playlistStrategy = PlaylistStrategy.ALL)
                MockWebServer().use { server ->
                    server.start()
                    val baseUrl = server.url("/").toString().trimEnd('/')
                    val liveUrl = XtreamInput.encodeToPlaylistUrl(
                        XtreamInput(baseUrl, "demo", "pass", DataSource.Xtream.TYPE_LIVE),
                        serverProtocol = "http",
                        port = server.port,
                    )
                    enqueueXtreamInfo(server)
                    server.enqueue(MockResponse.Builder().code(200).body("[]").build())
                    server.enqueue(MockResponse.Builder().code(403).body("Forbidden").build())

                    val err = runCatching {
                        harness.repository.xtreamOrThrow(
                            "Blocked New Xtream",
                            baseUrl,
                            "demo",
                            "pass",
                            type = DataSource.Xtream.TYPE_LIVE,
                        ) {}
                    }.exceptionOrNull()

                    val emptyError = err as? EmptyPlaylistRefreshException
                    assertNotNull("Expected HTTP 403 empty Xtream import to fail", emptyError)
                    assertTrue(403 in emptyError!!.httpStatuses)
                    assertNull(harness.playlist(liveUrl))
                }
            }
        }

    @Test
    fun `xtream network failure and interrupted staged commit preserve existing channels and metadata`() =
        runBlocking {
            // 1. Network failure during getXtreamOutput
            run {
                val harness = createHarness(playlistStrategy = PlaylistStrategy.ALL)
                MockWebServer().use { server ->
                    server.start()
                    val baseUrl = server.url("/").toString().trimEnd('/')
                    val liveUrl = XtreamInput.encodeToPlaylistUrl(
                        XtreamInput(baseUrl, "demo", "pass", DataSource.Xtream.TYPE_LIVE),
                        serverProtocol = "http",
                        port = server.port,
                    )
                    val existing = listOf(
                        Channel(
                            id = 40,
                            url = "$baseUrl/live/demo/pass/501.ts",
                            category = "Sports",
                            title = "Preserved Live",
                            playlistUrl = liveUrl,
                            favourite = true,
                            seen = 1_700_009_000L,
                            relationId = "501",
                            kind = StreamKind.LIVE,
                        ),
                    )
                    harness.seed(Playlist("Xtream NetErr", liveUrl, source = DataSource.Xtream), existing)
                    server.enqueue(MockResponse.Builder().code(500).body("Internal Error").build())

                    val err = runCatching {
                        harness.repository.xtreamOrThrow(
                            "Xtream NetErr",
                            baseUrl,
                            "demo",
                            "pass",
                            type = DataSource.Xtream.TYPE_LIVE,
                        ) {}
                    }.exceptionOrNull()

                    assertNotNull(err)
                    assertEquals(existing, harness.channelsFor(liveUrl))
                    assertEquals(1, harness.metadataBasesFor(liveUrl).size)
                }
            }

            // 2. Interrupted staged commit transaction on Xtream
            run {
                val harness = createHarness(
                    playlistStrategy = PlaylistStrategy.ALL,
                    onInsertBatch = { throw IllegalStateException("Interrupted DB commit") },
                )
                MockWebServer().use { server ->
                    server.start()
                    val baseUrl = server.url("/").toString().trimEnd('/')
                    val liveUrl = XtreamInput.encodeToPlaylistUrl(
                        XtreamInput(baseUrl, "demo", "pass", DataSource.Xtream.TYPE_LIVE),
                        serverProtocol = "http",
                        port = server.port,
                    )
                    val existing = listOf(
                        Channel(
                            id = 41,
                            url = "$baseUrl/live/demo/pass/502.ts",
                            category = "Sports",
                            title = "Preserved Live 2",
                            playlistUrl = liveUrl,
                            favourite = true,
                            hidden = true,
                            seen = 1_700_009_100L,
                            relationId = "502",
                            kind = StreamKind.LIVE,
                        ),
                    )
                    harness.seed(Playlist("Xtream Interrupted", liveUrl, source = DataSource.Xtream), existing)
                    enqueueXtreamInfo(server)
                    server.enqueue(MockResponse.Builder().code(200).body("""[{"category_id":"1","category_name":"Sports"}]""").build())
                    server.enqueue(
                        MockResponse.Builder().code(200).body(
                            """[{"stream_id":503,"name":"Incoming Live","category_id":"1"}]"""
                        ).build()
                    )

                    val err = runCatching {
                        harness.repository.xtreamOrThrow(
                            "Xtream Interrupted",
                            baseUrl,
                            "demo",
                            "pass",
                            type = DataSource.Xtream.TYPE_LIVE,
                        ) {}
                    }.exceptionOrNull()

                    assertTrue("Expected IllegalStateException, got $err", err is IllegalStateException)
                    assertEquals(existing, harness.channelsFor(liveUrl))
                    assertEquals(1, harness.metadataBasesFor(liveUrl).size)
                }
            }
        }

    private fun enqueueXtreamInfo(server: MockWebServer) {
        server.enqueue(
            MockResponse.Builder()
                .code(200)
                .body(
                    """{"user_info":{"allowed_output_formats":["ts"]},"server_info":{"server_protocol":"http","port":"${server.port}"}}"""
                )
                .build()
        )
    }

    private fun createHarness(
        @PlaylistStrategy playlistStrategy: Int = PlaylistStrategy.ALL,
        okHttpClient: OkHttpClient = ApiModule.provideOkhttpClient(),
        m3uParser: M3UParser = M3UParserImpl(),
        xtreamParser: XtreamParser = XtreamParserImpl(okHttpClient),
        onInsertBatch: ((List<Channel>) -> Unit)? = null,
    ): TestHarness {
        val store = InMemoryStore(onInsertBatch = onInsertBatch)
        val playlistDao = store.createPlaylistDao()
        val channelDao = store.createChannelDao()
        val database = FakeM3UDatabase(store, playlistDao, channelDao)
        val cacheDir = tempFolder.newFolder("cache-${System.nanoTime()}")
        val context = object : ContextWrapper(null) {
            override fun getCacheDir(): File = cacheDir
        }
        val settings = FakeSettings(playlistStrategy)
        val scheduler = RecordingScheduler()
        val repository = PlaylistRepositoryImpl(
            playlistDao = playlistDao,
            channelDao = channelDao,
            providerDao = unsupportedProxy(),
            database = database,
            providerLifecycleCoordinator = ProviderLifecycleCoordinator(),
            programmeDao = unsupportedProxy(),
            okHttpClient = okHttpClient,
            m3uParser = m3uParser,
            xtreamParser = xtreamParser,
            workManager = unsupportedWorkManager(),
            context = context,
            settings = settings,
            subscriptionProviderRepository = unsupportedProxy(),
            extensionContributionScheduler = scheduler,
            extensionContributionRunCoordinator = ExtensionContributionRunCoordinator(),
            appLogger = null,
        )
        return TestHarness(
            store = store,
            repository = repository,
            scheduler = scheduler,
        )
    }

    private class TestHarness(
        val store: InMemoryStore,
        val repository: PlaylistRepositoryImpl,
        val scheduler: RecordingScheduler,
    ) {
        fun seed(playlist: Playlist, channels: List<Channel>) {
            store.playlists[playlist.url] = playlist
            store.channels.addAll(channels)
            channels.forEach { channel ->
                val ref = channel.relationId?.takeIf(String::isNotBlank) ?: return@forEach
                store.metadataBases[channel.playlistUrl to ref] = ChannelMetadataBase(
                    playlistUrl = channel.playlistUrl,
                    channelReference = ref,
                    title = channel.title,
                    category = channel.category,
                )
            }
        }

        fun playlist(url: String): Playlist? = store.playlists[url]

        fun channelsFor(playlistUrl: String): List<Channel> =
            store.channels.filter { it.playlistUrl == playlistUrl }

        fun metadataBasesFor(playlistUrl: String): List<ChannelMetadataBase> =
            store.metadataBases.values.filter { it.playlistUrl == playlistUrl }
    }

    private class InMemoryStore(
        private val onInsertBatch: ((List<Channel>) -> Unit)? = null,
    ) {
        val playlists = LinkedHashMap<String, Playlist>()
        val channels = mutableListOf<Channel>()
        val metadataBases = LinkedHashMap<Pair<String, String>, ChannelMetadataBase>()

        private var snapshotPlaylists: LinkedHashMap<String, Playlist>? = null
        private var snapshotChannels: MutableList<Channel>? = null
        private var snapshotMetadata: LinkedHashMap<Pair<String, String>, ChannelMetadataBase>? = null
        private var transactionDepth = 0
        private var transactionSuccessful = false

        fun beginTransaction() {
            if (transactionDepth == 0) {
                snapshotPlaylists = LinkedHashMap(playlists)
                snapshotChannels = channels.toMutableList()
                snapshotMetadata = LinkedHashMap(metadataBases)
                transactionSuccessful = false
            }
            transactionDepth++
        }

        fun setTransactionSuccessful() {
            transactionSuccessful = true
        }

        fun endTransaction() {
            transactionDepth--
            if (transactionDepth == 0) {
                if (!transactionSuccessful) {
                    playlists.clear()
                    playlists.putAll(snapshotPlaylists.orEmpty())
                    channels.clear()
                    channels.addAll(snapshotChannels.orEmpty())
                    metadataBases.clear()
                    metadataBases.putAll(snapshotMetadata.orEmpty())
                }
                snapshotPlaylists = null
                snapshotChannels = null
                snapshotMetadata = null
            }
        }

        fun createPlaylistDao(): PlaylistDao =
            Proxy.newProxyInstance(
                PlaylistDao::class.java.classLoader,
                arrayOf(PlaylistDao::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "get" -> playlists[args[0] as String]
                    "insertOrReplace" -> {
                        val playlist = args[0] as Playlist
                        playlists[playlist.url] = playlist
                        1L
                    }
                    "updateUrl" -> {
                        val oldUrl = args[0] as String
                        val newUrl = args[1] as String
                        if (oldUrl != newUrl && playlists.containsKey(oldUrl)) {
                            val existing = playlists.remove(oldUrl)!!
                            playlists[newUrl] = existing.copy(url = newUrl)
                            for (i in channels.indices) {
                                if (channels[i].playlistUrl == oldUrl) {
                                    channels[i] = channels[i].copy(playlistUrl = newUrl)
                                }
                            }
                        }
                        Unit
                    }
                    "toString" -> "InMemoryPlaylistDao"
                    else -> throw UnsupportedOperationException("PlaylistDao.${method.name}")
                }
            } as PlaylistDao

        fun createChannelDao(): ChannelDao =
            Proxy.newProxyInstance(
                ChannelDao::class.java.classLoader,
                arrayOf(ChannelDao::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "getCountByPlaylistUrl" -> {
                        val url = args[0] as String
                        channels.count { it.playlistUrl == url }
                    }
                    "getByPlaylistUrl" -> {
                        val url = args[0] as String
                        channels.filter { it.playlistUrl == url }
                    }
                    "deleteByPlaylistUrl" -> {
                        val url = args[0] as String
                        channels.removeAll { it.playlistUrl == url }
                        Unit
                    }
                    "deleteByPlaylistUrlIgnoreFavOrHidden" -> {
                        val url = args[0] as String
                        channels.removeAll { it.playlistUrl == url && !it.favourite && !it.hidden }
                        Unit
                    }
                    "getFavOrHiddenRelationIdsByPlaylistUrl" -> {
                        @Suppress("UNCHECKED_CAST")
                        val urls = (args[0] as Array<String>).toSet()
                        channels
                            .filter {
                                it.relationId != null &&
                                    it.playlistUrl in urls &&
                                    (it.favourite || it.hidden)
                            }
                            .mapNotNull(Channel::relationId)
                    }
                    "getFavOrHiddenUrlsByPlaylistUrlNotContainsRelationId" -> {
                        @Suppress("UNCHECKED_CAST")
                        val urls = (args[0] as Array<String>).toSet()
                        channels
                            .filter {
                                it.relationId == null &&
                                    it.playlistUrl in urls &&
                                    (it.favourite || it.hidden)
                            }
                            .map(Channel::url)
                    }
                    "insertOrReplaceAll" -> {
                        @Suppress("UNCHECKED_CAST")
                        val incoming = (args[0] as Array<Channel>).toList()
                        onInsertBatch?.invoke(incoming)
                        incoming.forEach { channel ->
                            val assigned = if (channel.id == 0) {
                                val nextId = (channels.maxOfOrNull(Channel::id) ?: 0) + 1
                                channel.copy(id = nextId)
                            } else {
                                channels.removeAll { it.id == channel.id }
                                channel
                            }
                            channels.add(assigned)
                            val ref = assigned.relationId?.takeIf(String::isNotBlank)
                            if (ref != null) {
                                metadataBases[assigned.playlistUrl to ref] = ChannelMetadataBase(
                                    playlistUrl = assigned.playlistUrl,
                                    channelReference = ref,
                                    title = assigned.title,
                                    category = assigned.category,
                                )
                            }
                        }
                        Unit
                    }
                    "deleteOrphanedMetadata" -> {
                        val url = args[0] as String
                        val liveRefs = channels
                            .asSequence()
                            .filter { it.playlistUrl == url }
                            .mapNotNull(Channel::relationId)
                            .toSet()
                        val before = metadataBases.size
                        metadataBases.keys.removeAll { (plUrl, ref) ->
                            plUrl == url && ref !in liveRefs
                        }
                        before - metadataBases.size
                    }
                    "getMetadataBases" -> {
                        val url = args[0] as String
                        metadataBases.values.filter { it.playlistUrl == url }
                    }
                    "toString" -> "InMemoryChannelDao"
                    else -> throw UnsupportedOperationException("ChannelDao.${method.name}")
                }
            } as ChannelDao
    }

    private class FakeM3UDatabase(
        private val store: InMemoryStore,
        private val playlistDao: PlaylistDao,
        private val channelDao: ChannelDao,
    ) : M3UDatabase() {
        private val directExecutor = Executor { runnable -> runnable.run() }

        init {
            setRoomField("internalTransactionExecutor", directExecutor)
            setRoomField("internalQueryExecutor", directExecutor)
        }

        private fun setRoomField(name: String, value: Any) {
            var clazz: Class<*>? = javaClass.superclass
            while (clazz != null) {
                val field = runCatching { clazz.getDeclaredField(name) }.getOrNull()
                if (field != null) {
                    field.isAccessible = true
                    field.set(this, value)
                    return
                }
                clazz = clazz.superclass
            }
        }

        @Deprecated("Deprecated in RoomDatabase")
        override fun beginTransaction() {
            store.beginTransaction()
        }

        @Deprecated("Deprecated in RoomDatabase")
        override fun setTransactionSuccessful() {
            store.setTransactionSuccessful()
        }

        @Deprecated("Deprecated in RoomDatabase")
        override fun endTransaction() {
            store.endTransaction()
        }

        override fun channelDao(): ChannelDao = channelDao
        override fun playlistDao(): PlaylistDao = playlistDao
        override fun episodeDao(): EpisodeDao = unsupportedProxy()
        override fun programmeDao(): ProgrammeDao = unsupportedProxy()
        override fun colorSchemeDao(): ColorSchemeDao = unsupportedProxy()
        override fun providerDao(): ProviderDao = unsupportedProxy()
        override fun curatedEventDao(): CuratedEventDao = unsupportedProxy()
        override fun watchHistoryDao(): WatchHistoryDao = unsupportedProxy()
        override fun channelMediaTracksDao(): ChannelMediaTracksDao = unsupportedProxy()
        override fun clearAllTables() = Unit

        @Deprecated("Deprecated in RoomDatabase")
        override fun createOpenHelper(config: DatabaseConfiguration): SupportSQLiteOpenHelper =
            throw UnsupportedOperationException()

        override fun createInvalidationTracker(): InvalidationTracker =
            throw UnsupportedOperationException()
    }

    private class FakeSettings(
        @PlaylistStrategy playlistStrategy: Int,
    ) : DataStore<Preferences> {
        private val state = MutableStateFlow<Preferences>(
            mutablePreferencesOf(PreferencesKeys.PLAYLIST_STRATEGY to playlistStrategy)
        )

        override val data: Flow<Preferences> = state

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences {
            val updated = transform(state.value)
            state.value = updated
            return updated
        }
    }

    private class RecordingScheduler : ExtensionContributionScheduler {
        val enqueued = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        override suspend fun enqueue(playlistUrl: String) {
            enqueued.add(playlistUrl)
        }

        override suspend fun cancel(playlistUrl: String) {
            cancelled.add(playlistUrl)
        }
    }

    companion object {
        private inline fun <reified T> unsupportedProxy(): T =
            Proxy.newProxyInstance(
                T::class.java.classLoader,
                arrayOf(T::class.java),
            ) { _, method, _ ->
                if (method.name == "toString") return@newProxyInstance "Unsupported(${T::class.simpleName})"
                throw UnsupportedOperationException("${T::class.simpleName}.${method.name}")
            } as T

        private fun unsupportedWorkManager(): WorkManager {
            val unsafeClass = Class.forName("sun.misc.Unsafe")
            val field = unsafeClass.getDeclaredField("theUnsafe")
            field.isAccessible = true
            val unsafe = field.get(null)
            val allocate = unsafeClass.getMethod("allocateInstance", Class::class.java)
            val implClass = Class.forName("androidx.work.impl.WorkManagerImpl")
            return allocate.invoke(unsafe, implClass) as WorkManager
        }
    }
}
