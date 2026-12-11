package com.m3u.data.cast

import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.DataSource
import com.m3u.data.database.model.Playlist
import com.m3u.data.service.PlaybackFailureCategory
import com.m3u.data.service.PlaybackFailureCounter
import com.m3u.data.service.PlaybackFailureSource
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CastStreamResolverAndRelayTest {
    @Test
    fun `resolveForCast adapts ts to m3u8 resolves redirects injects headers and proxies hls segments`(): Unit =
        runBlocking {
            val client = OkHttpClient()
            val relayServer = CastHttpRelayServer(
                baseOkHttpClient = client,
                hostAddressProvider = { "127.0.0.1" },
            )
            val resolver = CastStreamResolver(
                baseOkHttpClient = client,
                relayServer = relayServer,
                subscriptionProviderRepository = null,
                fallbackUserAgent = "M3UAndroid/Test",
            )

            MockWebServer().use { upstream ->
                upstream.start()
                try {
                    val finalHlsUrl = upstream.url("/edge/match_42.m3u8").toString()
                    // 1. Probe HEAD hits .m3u8 URL -> 302 redirect to edge server.
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(302)
                            .addHeader("Location", finalHlsUrl)
                            .build()
                    )
                    // 2. Probe follows redirect to /edge/match_42.m3u8 -> 200 OK.
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .addHeader("Content-Type", "application/x-mpegurl")
                            .build()
                    )
                    // 3. Cast fetches local relay URL -> relay requests /live/user/pass/42.m3u8 -> 302.
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(302)
                            .addHeader("Location", finalHlsUrl)
                            .build()
                    )
                    // 4. Relay follows redirect and receives master playlist with relative segment.
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .addHeader("Content-Type", "application/x-mpegurl")
                            .body(
                                """
                                #EXTM3U
                                #EXTINF:4.0,
                                chunk_001.ts
                                """.trimIndent()
                            )
                            .build()
                    )
                    // 5. Cast fetches rewritten segment URL through relay -> upstream serves bytes.
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .addHeader("Content-Type", "video/mp2t")
                            .body("TS-SEGMENT-PAYLOAD")
                            .build()
                    )

                    val channel = Channel(
                        id = 1,
                        url = upstream.url("/live/user/pass/42.ts").toString() +
                            "|User-Agent=CustomIptvUA/9.0&Referer=https://portal.example.com/",
                        category = "Sports",
                        title = "Premier League Live",
                        cover = null,
                        playlistUrl = "xtream://test",
                    )
                    val playlist = Playlist(
                        title = "Live Sports",
                        url = "xtream://test",
                        source = DataSource.Xtream,
                    )

                    val plan = resolver.resolveForCast(channel, playlist).getOrThrow()

                    assertTrue(plan.isLive)
                    assertTrue(plan.proxiedViaLocalRelay)
                    assertEquals(CastStreamAdapter.MIME_HLS, plan.contentType)
                    assertTrue(plan.castUrl.startsWith("http://127.0.0.1:"))

                    // Simulated Chromecast fetching the playlist via the local relay.
                    val playlistBody = client.newCall(
                        Request.Builder().url(plan.castUrl).build()
                    ).execute().use { resp ->
                        assertEquals(200, resp.code)
                        resp.body.string()
                    }
                    val rewrittenSegmentUrl = playlistBody
                        .lineSequence()
                        .first { it.startsWith("http://") }
                    assertTrue(rewrittenSegmentUrl.contains("/asset?u="))

                    // Simulated Chromecast fetching the rewritten child TS segment via relay.
                    val segmentBytes = client.newCall(
                        Request.Builder().url(rewrittenSegmentUrl).build()
                    ).execute().use { resp ->
                        assertEquals(200, resp.code)
                        resp.body.string()
                    }
                    assertEquals("TS-SEGMENT-PAYLOAD", segmentBytes)

                    // Verify upstream received custom User-Agent & Referer on relay requests.
                    val recorded = List(5) { upstream.takeRequest() }
                    assertTrue(
                        recorded.all { req ->
                            req.headers["User-Agent"] == "CustomIptvUA/9.0" &&
                                req.headers["Referer"] == "https://portal.example.com/"
                        }
                    )
                } finally {
                    relayServer.stop()
                }
            }
        }

    @Test
    fun `resolveForCast sends custom headers on relay upstream request and uses direct url when unnecessary`(): Unit =
        runBlocking {
            val client = OkHttpClient()
            val relayServer = CastHttpRelayServer(
                baseOkHttpClient = client,
                hostAddressProvider = { "127.0.0.1" },
            )
            val resolver = CastStreamResolver(
                baseOkHttpClient = client,
                relayServer = relayServer,
                subscriptionProviderRepository = null,
                fallbackUserAgent = "M3UAndroid/Test",
            )

            MockWebServer().use { upstream ->
                upstream.start()
                try {
                    // Direct clean HLS stream: no redirects, default headers.
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .addHeader("Content-Type", "application/x-mpegurl")
                            .build()
                    )

                    val directUrl = upstream.url("/direct/channel.m3u8").toString()
                    val directChannel = Channel(
                        id = 2,
                        url = directUrl,
                        category = "News",
                        title = "World News",
                        cover = null,
                        playlistUrl = "http://example.com/list.m3u",
                    )
                    val directPlan = resolver.resolveForCast(directChannel, playlist = null).getOrThrow()

                    assertFalse(directPlan.proxiedViaLocalRelay)
                    assertEquals(directUrl, directPlan.castUrl)
                    assertEquals(CastStreamAdapter.MIME_HLS, directPlan.contentType)
                    assertTrue(directPlan.isLive)

                    // Now test fallback when .m3u8 returns 404 while original .ts returns 200.
                    upstream.takeRequest() // consume previous request
                    upstream.enqueue(MockResponse.Builder().code(404).build()) // probe .m3u8
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .addHeader("Content-Type", "video/mp2t")
                            .build()
                    ) // probe fallback .ts
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .addHeader("Content-Type", "video/mp2t")
                            .body("RAW-TS")
                            .build()
                    ) // relay GET .ts

                    val customUaChannel = Channel(
                        id = 3,
                        url = upstream.url("/fallback/99.ts").toString(),
                        category = "Sports",
                        title = "Football 4K",
                        cover = null,
                        playlistUrl = "http://example.com/list.m3u",
                    )
                    val customPlaylist = Playlist(
                        title = "IPTV",
                        url = "http://example.com/list.m3u",
                        userAgent = "PlayerCustomUA/3.1",
                    )

                    val relayPlan = resolver.resolveForCast(customUaChannel, customPlaylist).getOrThrow()
                    assertTrue(relayPlan.proxiedViaLocalRelay)

                    val fetched = client.newCall(
                        Request.Builder().url(relayPlan.castUrl).build()
                    ).execute().use { it.body.string() }
                    assertEquals("RAW-TS", fetched)

                    // Check the recorded upstream requests included PlayerCustomUA/3.1
                    val req1 = upstream.takeRequest()
                    val req2 = upstream.takeRequest()
                    val req3 = upstream.takeRequest()
                    assertEquals("PlayerCustomUA/3.1", req1.headers["User-Agent"])
                    assertEquals("PlayerCustomUA/3.1", req2.headers["User-Agent"])
                    assertEquals("PlayerCustomUA/3.1", req3.headers["User-Agent"])
                } finally {
                    relayServer.stop()
                }
            }
        }

    @Test
    fun `relay server and resolver inherit TiviMate user agent when playlist omits headers`(): Unit =
        runBlocking {
            val client = OkHttpClient()
            val relayServer = CastHttpRelayServer(
                baseOkHttpClient = client,
                hostAddressProvider = { "127.0.0.1" },
            )
            val resolver = CastStreamResolver(
                baseOkHttpClient = client,
                relayServer = relayServer,
                subscriptionProviderRepository = null,
            )

            MockWebServer().use { upstream ->
                upstream.start()
                try {
                    val redirectedTarget = upstream.url("/edge/stream.m3u8").toString()
                    // Probe 302 -> 200 triggers relay even without custom playlist headers.
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(302)
                            .addHeader("Location", redirectedTarget)
                            .build()
                    )
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .addHeader("Content-Type", "application/x-mpegurl")
                            .build()
                    )
                    // Relay fetch 302 -> 200
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(302)
                            .addHeader("Location", redirectedTarget)
                            .build()
                    )
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .addHeader("Content-Type", "application/x-mpegurl")
                            .body("#EXTM3U\n#EXTINF:4.0,\nseg0.ts\n")
                            .build()
                    )
                    // Direct relayServer session with empty headers map
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .addHeader("Content-Type", "video/mp2t")
                            .body("DIRECT-RELAY-BYTES")
                            .build()
                    )

                    val channel = Channel(
                        id = 7,
                        url = upstream.url("/live/u/p/7.ts").toString(),
                        category = "Sports",
                        title = "Sport Channel",
                        cover = null,
                        playlistUrl = "http://provider.test/list.m3u",
                    )
                    val plan = resolver.resolveForCast(channel, playlist = null).getOrThrow()
                    assertTrue(plan.proxiedViaLocalRelay)

                    client.newCall(Request.Builder().url(plan.castUrl).build()).execute().use { resp ->
                        assertEquals(200, resp.code)
                    }

                    val directRelayUrl = relayServer.registerStream(
                        upstreamUrl = upstream.url("/raw/video.ts").toString(),
                        headers = emptyMap(),
                        isHls = false,
                    )!!
                    client.newCall(Request.Builder().url(directRelayUrl).build()).execute().use { resp ->
                        assertEquals(200, resp.code)
                        assertEquals("DIRECT-RELAY-BYTES", resp.body.string())
                    }

                    val requests = List(5) { upstream.takeRequest() }
                    assertTrue(requests.all { it.headers["User-Agent"] == "TiviMate/4.7.0" })
                } finally {
                    relayServer.stop()
                }
            }
        }

    @Test
    fun `resolveForCast recovers cleanly when HEAD returns 405 and Range GET returns 200`(): Unit =
        runBlocking {
            val client = OkHttpClient()
            val counter = PlaybackFailureCounter()
            val relayServer = CastHttpRelayServer(
                baseOkHttpClient = client,
                hostAddressProvider = { "127.0.0.1" },
                failureCounter = counter,
            )
            val resolver = CastStreamResolver(
                baseOkHttpClient = client,
                relayServer = relayServer,
                subscriptionProviderRepository = null,
                fallbackUserAgent = "M3UAndroid/Test",
                failureCounter = counter,
            )

            MockWebServer().use { upstream ->
                upstream.start()
                try {
                    upstream.enqueue(MockResponse.Builder().code(405).build())
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .addHeader("Content-Type", "application/x-mpegurl")
                            .body("#EXTM3U\n")
                            .build()
                    )

                    val streamUrl = upstream.url("/synthetic/channel.m3u8").toString()
                    val channel = Channel(
                        id = 10,
                        url = streamUrl,
                        category = "Synthetic",
                        title = "HEAD 405 Fallback Channel",
                        cover = null,
                        playlistUrl = "http://synthetic.test/list.m3u",
                    )

                    val plan = resolver.resolveForCast(channel, playlist = null).getOrThrow()
                    assertEquals(streamUrl, plan.castUrl)
                    assertEquals(CastStreamAdapter.MIME_HLS, plan.contentType)
                    assertFalse(plan.proxiedViaLocalRelay)

                    val headReq = upstream.takeRequest()
                    val getReq = upstream.takeRequest()
                    assertEquals("HEAD", headReq.method)
                    assertEquals("GET", getReq.method)
                    assertEquals("bytes=0-0", getReq.headers["Range"])

                    val counts = counter.snapshot()
                    assertEquals(0, counts.castProbeCount)
                    assertEquals(0, counts.directPlaybackCount)
                } finally {
                    relayServer.stop()
                }
            }
        }

    @Test
    fun `resolveForCast classifies HEAD 405 followed by GET 502 failure under cast probe only`(): Unit =
        runBlocking {
            val client = OkHttpClient()
            val counter = PlaybackFailureCounter()
            val relayServer = CastHttpRelayServer(
                baseOkHttpClient = client,
                hostAddressProvider = { "127.0.0.1" },
                failureCounter = counter,
            )
            val resolver = CastStreamResolver(
                baseOkHttpClient = client,
                relayServer = relayServer,
                subscriptionProviderRepository = null,
                fallbackUserAgent = "M3UAndroid/Test",
                failureCounter = counter,
            )

            MockWebServer().use { upstream ->
                upstream.start()
                try {
                    upstream.enqueue(MockResponse.Builder().code(405).build())
                    upstream.enqueue(MockResponse.Builder().code(502).build())

                    val channel = Channel(
                        id = 11,
                        url = upstream.url("/synthetic/failing.m3u8").toString(),
                        category = "Synthetic",
                        title = "HEAD 405 GET 502 Channel",
                        cover = null,
                        playlistUrl = "http://synthetic.test/list.m3u",
                    )

                    val plan = resolver.resolveForCast(channel, playlist = null).getOrThrow()
                    assertEquals(CastStreamAdapter.MIME_HLS, plan.contentType)

                    val counts = counter.snapshot()
                    assertEquals(1, counts.castProbeCount)
                    assertEquals(0, counts.directPlaybackCount)
                    assertEquals(
                        1,
                        counts.bySourceAndCategory[PlaybackFailureSource.CAST_PROBE to PlaybackFailureCategory.UPSTREAM_HTTP_SERVER_ERROR],
                    )
                } finally {
                    relayServer.stop()
                }
            }
        }

    @Test
    fun `resolveForCast and relay classify nonstandard HTTP 999 status separately`(): Unit =
        runBlocking {
            val client = OkHttpClient()
            val counter = PlaybackFailureCounter()
            val relayServer = CastHttpRelayServer(
                baseOkHttpClient = client,
                hostAddressProvider = { "127.0.0.1" },
                failureCounter = counter,
            )
            val resolver = CastStreamResolver(
                baseOkHttpClient = client,
                relayServer = relayServer,
                subscriptionProviderRepository = null,
                fallbackUserAgent = "M3UAndroid/Test",
                failureCounter = counter,
            )

            MockWebServer().use { upstream ->
                upstream.start()
                try {
                    upstream.enqueue(MockResponse.Builder().code(999).build())
                    upstream.enqueue(MockResponse.Builder().code(999).build())

                    val channel = Channel(
                        id = 12,
                        url = upstream.url("/synthetic/nonstandard.m3u8").toString(),
                        category = "Synthetic",
                        title = "HTTP 999 Channel",
                        cover = null,
                        playlistUrl = "http://synthetic.test/list.m3u",
                    )
                    val playlist = Playlist(
                        title = "Synthetic",
                        url = "http://synthetic.test/list.m3u",
                        userAgent = "SyntheticUA/1.0",
                    )

                    val plan = resolver.resolveForCast(channel, playlist).getOrThrow()
                    assertTrue(plan.proxiedViaLocalRelay)

                    client.newCall(Request.Builder().url(plan.castUrl).build()).execute().use { resp ->
                        assertEquals(999, resp.code)
                    }

                    val counts = counter.snapshot()
                    assertEquals(1, counts.castProbeCount)
                    assertEquals(1, counts.castRelayCount)
                    assertEquals(0, counts.directPlaybackCount)
                    assertEquals(
                        1,
                        counts.bySourceAndCategory[PlaybackFailureSource.CAST_PROBE to PlaybackFailureCategory.UPSTREAM_HTTP_NONSTANDARD],
                    )
                    assertEquals(
                        1,
                        counts.bySourceAndCategory[PlaybackFailureSource.CAST_RELAY to PlaybackFailureCategory.UPSTREAM_HTTP_NONSTANDARD],
                    )
                } finally {
                    relayServer.stop()
                }
            }
        }

    @Test
    fun `resolveForCast and relay classify streaming timeouts under cast sources`(): Unit =
        runBlocking {
            val client = OkHttpClient()
            val counter = PlaybackFailureCounter()
            val relayServer = CastHttpRelayServer(
                baseOkHttpClient = client,
                hostAddressProvider = { "127.0.0.1" },
                failureCounter = counter,
                connectTimeoutSeconds = 1L,
                readTimeoutSeconds = 1L,
            )
            val resolver = CastStreamResolver(
                baseOkHttpClient = client,
                relayServer = relayServer,
                subscriptionProviderRepository = null,
                fallbackUserAgent = "M3UAndroid/Test",
                failureCounter = counter,
                probeTimeoutSeconds = 1L,
            )

            MockWebServer().use { upstream ->
                upstream.start()
                try {
                    // HEAD probe stalls past 1s read timeout -> Range GET also stalls past 1s.
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .headersDelay(2, TimeUnit.SECONDS)
                            .build()
                    )
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .headersDelay(2, TimeUnit.SECONDS)
                            .build()
                    )
                    // Relay upstream request also stalls past 1s read timeout.
                    upstream.enqueue(
                        MockResponse.Builder()
                            .code(200)
                            .headersDelay(2, TimeUnit.SECONDS)
                            .build()
                    )

                    val channel = Channel(
                        id = 13,
                        url = upstream.url("/synthetic/slow.m3u8").toString(),
                        category = "Synthetic",
                        title = "Slow Stream",
                        cover = null,
                        playlistUrl = "http://synthetic.test/list.m3u",
                    )
                    val playlist = Playlist(
                        title = "Synthetic",
                        url = "http://synthetic.test/list.m3u",
                        userAgent = "SyntheticUA/1.0",
                    )

                    val plan = resolver.resolveForCast(channel, playlist).getOrThrow()
                    assertTrue(plan.proxiedViaLocalRelay)

                    client.newCall(Request.Builder().url(plan.castUrl).build()).execute().use { resp ->
                        assertEquals(502, resp.code)
                    }

                    val counts = counter.snapshot()
                    assertEquals(1, counts.castProbeCount)
                    assertEquals(1, counts.castRelayCount)
                    assertEquals(0, counts.directPlaybackCount)
                    assertEquals(
                        1,
                        counts.bySourceAndCategory[PlaybackFailureSource.CAST_PROBE to PlaybackFailureCategory.NETWORK_TIMEOUT],
                    )
                    assertEquals(
                        1,
                        counts.bySourceAndCategory[PlaybackFailureSource.CAST_RELAY to PlaybackFailureCategory.NETWORK_TIMEOUT],
                    )
                } finally {
                    relayServer.stop()
                }
            }
        }

    @Test
    fun `resolveForCast and relay classify aborted connections under cast sources`(): Unit =
        runBlocking {
            val client = OkHttpClient.Builder()
                .retryOnConnectionFailure(false)
                .build()
            val counter = PlaybackFailureCounter()
            val relayServer = CastHttpRelayServer(
                baseOkHttpClient = client,
                hostAddressProvider = { "127.0.0.1" },
                failureCounter = counter,
            )
            val resolver = CastStreamResolver(
                baseOkHttpClient = client,
                relayServer = relayServer,
                subscriptionProviderRepository = null,
                fallbackUserAgent = "M3UAndroid/Test",
                failureCounter = counter,
            )

            MockWebServer().use { upstream ->
                upstream.start()
                try {
                    // HEAD returns 405 -> Range GET socket closes immediately (aborted connection).
                    upstream.enqueue(MockResponse.Builder().code(405).build())
                    upstream.enqueue(
                        MockResponse.Builder()
                            .onResponseStart(SocketEffect.CloseSocket())
                            .build()
                    )
                    // Relay upstream socket also closes immediately.
                    upstream.enqueue(
                        MockResponse.Builder()
                            .onResponseStart(SocketEffect.CloseSocket())
                            .build()
                    )

                    val channel = Channel(
                        id = 14,
                        url = upstream.url("/synthetic/aborted.m3u8").toString(),
                        category = "Synthetic",
                        title = "Aborted Stream",
                        cover = null,
                        playlistUrl = "http://synthetic.test/list.m3u",
                    )
                    val playlist = Playlist(
                        title = "Synthetic",
                        url = "http://synthetic.test/list.m3u",
                        userAgent = "SyntheticUA/1.0",
                    )

                    val plan = resolver.resolveForCast(channel, playlist).getOrThrow()
                    assertTrue(plan.proxiedViaLocalRelay)

                    client.newCall(Request.Builder().url(plan.castUrl).build()).execute().use { resp ->
                        assertEquals(502, resp.code)
                    }

                    val counts = counter.snapshot()
                    assertEquals(1, counts.castProbeCount)
                    assertEquals(1, counts.castRelayCount)
                    assertEquals(0, counts.directPlaybackCount)
                    assertEquals(
                        1,
                        counts.bySourceAndCategory[PlaybackFailureSource.CAST_PROBE to PlaybackFailureCategory.CONNECTION_ABORTED],
                    )
                    assertEquals(
                        1,
                        counts.bySourceAndCategory[PlaybackFailureSource.CAST_RELAY to PlaybackFailureCategory.CONNECTION_ABORTED],
                    )
                } finally {
                    relayServer.stop()
                }
            }
        }
}
