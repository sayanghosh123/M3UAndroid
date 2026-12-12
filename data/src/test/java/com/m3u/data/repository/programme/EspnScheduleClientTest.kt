package com.m3u.data.repository.programme

import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class EspnScheduleClientTest {

    @Test
    fun `parses football basketball f1 ufc tennis and cricket scoreboards`() {
        val footballEndpoint = EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "eng.1", "Premier League")
        val footballJson = """
            {
              "leagues": [{ "name": "English Premier League" }],
              "events": [
                {
                  "id": "epl-1",
                  "date": "2026-03-01T14:00Z",
                  "name": "Crystal Palace at Manchester United",
                  "status": { "type": { "state": "in", "completed": false } },
                  "competitions": [
                    {
                      "id": "epl-1",
                      "date": "2026-03-01T14:00Z",
                      "competitors": [
                        { "homeAway": "home", "team": { "displayName": "Manchester United" } },
                        { "homeAway": "away", "team": { "displayName": "Crystal Palace" } }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val football = EspnScoreboardParser.parse(footballJson, footballEndpoint)
        assertEquals(1, football.size)
        assertEquals("English Premier League", football[0].competition)
        assertEquals("Manchester United", football[0].homeTeam)
        assertEquals("Crystal Palace", football[0].awayTeam)
        assertEquals(ScheduleEventStatus.LIVE, football[0].status)

        val nbaEndpoint = EspnLeagueEndpoint(SportPreset.BASKETBALL, "basketball", "nba", "NBA")
        val nbaJson = """
            {
              "leagues": [{ "name": "NBA" }],
              "events": [
                {
                  "id": "nba-1",
                  "date": "2026-03-01T23:30:00Z",
                  "status": { "type": { "state": "pre", "completed": false } },
                  "competitions": [
                    {
                      "id": "nba-1",
                      "competitors": [
                        { "homeAway": "home", "team": { "displayName": "Boston Celtics" } },
                        { "homeAway": "away", "team": { "displayName": "Los Angeles Lakers" } }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val nba = EspnScoreboardParser.parse(nbaJson, nbaEndpoint)
        assertEquals(1, nba.size)
        assertEquals(SportPreset.BASKETBALL, nba[0].sport)
        assertEquals("Boston Celtics", nba[0].homeTeam)
        assertEquals("Los Angeles Lakers", nba[0].awayTeam)
        assertEquals(ScheduleEventStatus.PRE, nba[0].status)

        val f1Endpoint = EspnLeagueEndpoint(SportPreset.MOTORSPORT, "racing", "f1", "Formula 1")
        val f1Json = """
            {
              "leagues": [{ "name": "Formula 1" }],
              "events": [
                {
                  "id": "f1-1",
                  "date": "2026-03-08T04:00Z",
                  "name": "Australian Grand Prix",
                  "status": { "type": { "state": "pre", "completed": false } },
                  "competitions": [
                    {
                      "id": "f1-race",
                      "competitors": [
                        { "athlete": { "displayName": "Max Verstappen" } },
                        { "athlete": { "displayName": "Lando Norris" } },
                        { "athlete": { "displayName": "Charles Leclerc" } }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val f1 = EspnScoreboardParser.parse(f1Json, f1Endpoint)
        assertEquals(1, f1.size)
        assertEquals("Australian Grand Prix", f1[0].title)
        assertNull(f1[0].homeTeam)
        assertNull(f1[0].awayTeam)

        val ufcEndpoint = EspnLeagueEndpoint(SportPreset.COMBAT, "mma", "ufc", "UFC")
        val ufcJson = """
            {
              "leagues": [{ "name": "UFC" }],
              "events": [
                {
                  "id": "ufc-315",
                  "date": "2026-03-01T03:00Z",
                  "name": "UFC 315",
                  "competitions": [
                    {
                      "id": "bout-1",
                      "date": "2026-03-01T04:00Z",
                      "status": { "type": { "state": "in", "completed": false } },
                      "competitors": [
                        { "athlete": { "displayName": "Alex Pereira" } },
                        { "athlete": { "displayName": "Magomed Ankalaev" } }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val ufc = EspnScoreboardParser.parse(ufcJson, ufcEndpoint)
        assertEquals(1, ufc.size)
        assertEquals("Alex Pereira", ufc[0].homeTeam)
        assertEquals("Magomed Ankalaev", ufc[0].awayTeam)
        assertEquals(ScheduleEventStatus.LIVE, ufc[0].status)

        val tennisEndpoint = EspnLeagueEndpoint(SportPreset.TENNIS, "tennis", "atp", "ATP")
        val tennisJson = """
            {
              "leagues": [{ "name": "ATP" }],
              "events": [
                {
                  "id": "atp-1",
                  "date": "2026-03-01T15:00Z",
                  "name": "Indian Wells",
                  "groupings": [
                    {
                      "competitions": [
                        {
                          "id": "match-1",
                          "date": "2026-03-01T16:00Z",
                          "status": { "type": { "state": "pre", "completed": false } },
                          "competitors": [
                            { "athlete": { "displayName": "Carlos Alcaraz" } },
                            { "athlete": { "displayName": "Jannik Sinner" } }
                          ]
                        }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val tennis = EspnScoreboardParser.parse(tennisJson, tennisEndpoint)
        assertEquals(1, tennis.size)
        assertEquals("Carlos Alcaraz", tennis[0].homeTeam)
        assertEquals("Jannik Sinner", tennis[0].awayTeam)

        val cricketEndpoint = EspnLeagueEndpoint(SportPreset.CRICKET, "cricket", "8676", "International Cricket")
        val cricketJson = """
            {
              "leagues": [{ "name": "ICC Champions Trophy" }],
              "events": [
                {
                  "id": "crk-1",
                  "date": "2026-03-01T09:00Z",
                  "status": { "type": { "state": "post", "completed": true } },
                  "competitions": [
                    {
                      "id": "crk-1",
                      "competitors": [
                        { "homeAway": "home", "team": { "displayName": "India" } },
                        { "homeAway": "away", "team": { "displayName": "Australia" } }
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val cricket = EspnScoreboardParser.parse(cricketJson, cricketEndpoint)
        assertEquals(1, cricket.size)
        assertEquals("India", cricket[0].homeTeam)
        assertEquals("Australia", cricket[0].awayTeam)
        assertEquals(ScheduleEventStatus.POST, cricket[0].status)
    }

    @Test
    fun `partial endpoint failures still yield available schedule and honor cache plus manual refresh`() = runBlocking {
        MockWebServer().use { server ->
            val eplHits = AtomicInteger(0)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    return when (request.target) {
                        "/apis/site/v2/sports/soccer/eng.1/scoreboard" -> {
                            eplHits.incrementAndGet()
                            MockResponse.Builder()
                                .code(200)
                                .body(
                                    """
                                    {
                                      "leagues": [{ "name": "Premier League" }],
                                      "events": [{
                                        "id": "1",
                                        "date": "2026-03-01T14:00Z",
                                        "status": { "type": { "state": "in" } },
                                        "competitions": [{
                                          "id": "1",
                                          "competitors": [
                                            { "homeAway": "home", "team": { "displayName": "Manchester United" } },
                                            { "homeAway": "away", "team": { "displayName": "Crystal Palace" } }
                                          ]
                                        }]
                                      }]
                                    }
                                    """.trimIndent()
                                )
                                .build()
                        }
                        else -> MockResponse.Builder().code(404).build()
                    }
                }
            }
            server.start()
            val fakeNow = AtomicLong(1_700_000_000_000L)
            val client = EspnScheduleClient(
                okHttpClient = OkHttpClient(),
                baseUrl = server.url("/").toString(),
                endpoints = listOf(
                    EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "eng.1", "Premier League"),
                    EspnLeagueEndpoint(SportPreset.CRICKET, "cricket", "8676", "International Cricket"),
                ),
                cacheTtlMs = 10L * 60L * 1000L,
                perRequestTimeoutMs = 2_000L,
                nowProvider = { fakeNow.get() },
            )

            val first = client.ensureFresh(fakeNow.get())
            assertEquals(ScheduleFetchStatus.AVAILABLE, first.status)
            assertEquals(1, first.succeededLeagues)
            assertEquals(1, first.failedLeagues)
            assertEquals(1, first.events.size)
            assertEquals(1, eplHits.get())

            // Within 10-minute cache window -> should NOT re-fetch
            fakeNow.addAndGet(5L * 60L * 1000L)
            client.ensureFresh(fakeNow.get())
            assertEquals(1, eplHits.get())

            // Manual refresh -> bypasses cache
            client.refresh()
            assertEquals(2, eplHits.get())
        }
    }

    @Test
    fun `all endpoints failing produces unavailable schedule status`() = runBlocking {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    MockResponse.Builder().code(503).build()
            }
            server.start()
            val client = EspnScheduleClient(
                okHttpClient = OkHttpClient(),
                baseUrl = server.url("/").toString(),
                endpoints = listOf(
                    EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "eng.1", "Premier League"),
                    EspnLeagueEndpoint(SportPreset.BASKETBALL, "basketball", "nba", "NBA"),
                ),
                cacheTtlMs = 10L * 60L * 1000L,
                perRequestTimeoutMs = 2_000L,
                nowProvider = { 1_700_000_000_000L },
            )

            val snapshot = client.refresh()
            assertEquals(ScheduleFetchStatus.UNAVAILABLE, snapshot.status)
            assertTrue(snapshot.events.isEmpty())
            assertEquals(0, snapshot.succeededLeagues)
            assertEquals(2, snapshot.failedLeagues)
        }
    }
}
