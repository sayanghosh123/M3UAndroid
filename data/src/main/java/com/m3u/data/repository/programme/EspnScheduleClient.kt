package com.m3u.data.repository.programme

import com.m3u.data.api.ProviderOkhttpClient
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import kotlin.time.Clock

internal data class EspnLeagueEndpoint(
    val sport: SportPreset,
    val sportPath: String,
    val leagueSlug: String,
    val displayName: String,
) {
    val scoreboardPath: String
        get() = "apis/site/v2/sports/$sportPath/$leagueSlug/scoreboard"
}

internal object EspnScheduleCatalog {
    val endpoints: List<EspnLeagueEndpoint> = listOf(
        // Football
        EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "eng.1", "Premier League"),
        EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "uefa.champions", "UEFA Champions League"),
        EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "uefa.europa", "UEFA Europa League"),
        EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "esp.1", "La Liga"),
        EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "ita.1", "Serie A"),
        EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "ger.1", "Bundesliga"),
        EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "fra.1", "Ligue 1"),
        EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "eng.fa", "FA Cup"),
        EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "eng.league_cup", "Carabao Cup"),
        EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "aus.1", "A-League"),
        EspnLeagueEndpoint(SportPreset.FOOTBALL, "soccer", "usa.1", "MLS"),
        // Basketball
        EspnLeagueEndpoint(SportPreset.BASKETBALL, "basketball", "nba", "NBA"),
        EspnLeagueEndpoint(SportPreset.BASKETBALL, "basketball", "wnba", "WNBA"),
        // Motorsport
        EspnLeagueEndpoint(SportPreset.MOTORSPORT, "racing", "f1", "Formula 1"),
        EspnLeagueEndpoint(SportPreset.MOTORSPORT, "racing", "irl", "IndyCar"),
        EspnLeagueEndpoint(SportPreset.MOTORSPORT, "racing", "nascar", "NASCAR"),
        // Combat
        EspnLeagueEndpoint(SportPreset.COMBAT, "mma", "ufc", "UFC"),
        // Tennis
        EspnLeagueEndpoint(SportPreset.TENNIS, "tennis", "atp", "ATP"),
        EspnLeagueEndpoint(SportPreset.TENNIS, "tennis", "wta", "WTA"),
        // Cricket
        EspnLeagueEndpoint(SportPreset.CRICKET, "cricket", "8676", "International Cricket"),
        EspnLeagueEndpoint(SportPreset.CRICKET, "cricket", "8048", "IPL"),
        EspnLeagueEndpoint(SportPreset.CRICKET, "cricket", "8044", "Big Bash League"),
    )

    fun defaultDurationMs(sport: SportPreset): Long = when (sport) {
        SportPreset.FOOTBALL -> 135L * 60L * 1000L
        SportPreset.BASKETBALL -> 150L * 60L * 1000L
        SportPreset.MOTORSPORT -> 180L * 60L * 1000L
        SportPreset.COMBAT -> 240L * 60L * 1000L
        SportPreset.TENNIS -> 180L * 60L * 1000L
        SportPreset.CRICKET -> 480L * 60L * 1000L
        SportPreset.ALL_SPORTS -> 150L * 60L * 1000L
    }
}

internal object EspnScoreboardParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun parse(
        payload: String,
        endpoint: EspnLeagueEndpoint,
    ): List<ScheduledSportsEvent> {
        if (payload.isBlank()) return emptyList()
        val response = json.decodeFromString(EspnScoreboardResponse.serializer(), payload)
        val leagueName = response.leagues.firstOrNull()?.name?.takeIf { it.isNotBlank() }
            ?: endpoint.displayName
        val defaultDurationMs = EspnScheduleCatalog.defaultDurationMs(endpoint.sport)
        val results = mutableListOf<ScheduledSportsEvent>()

        response.events.forEach { event ->
            val eventStartMs = parseIsoEpochMs(event.date)
            val eventStatus = mapStatus(event.status?.type)
            val competitions = buildList {
                addAll(event.competitions)
                event.groupings.forEach { grouping -> addAll(grouping.competitions) }
            }

            if (competitions.isEmpty()) {
                val title = event.name?.takeIf { it.isNotBlank() } ?: return@forEach
                val startMs = eventStartMs ?: return@forEach
                results += ScheduledSportsEvent(
                    id = "${endpoint.leagueSlug}:${event.id.orEmpty().ifBlank { title }}",
                    sport = endpoint.sport,
                    leagueSlug = endpoint.leagueSlug,
                    competition = leagueName,
                    title = title,
                    homeTeam = null,
                    awayTeam = null,
                    startEpochMs = startMs,
                    endEpochMs = startMs + defaultDurationMs,
                    status = eventStatus,
                )
                return@forEach
            }

            competitions.forEachIndexed { index, comp ->
                val startMs = parseIsoEpochMs(comp.date) ?: eventStartMs ?: return@forEachIndexed
                val status = comp.status?.type?.let(::mapStatus) ?: eventStatus
                val (homeTeam, awayTeam) = extractCompetitors(comp.competitors, endpoint.sport)
                val compTitle = when {
                    homeTeam != null && awayTeam != null -> "$homeTeam vs $awayTeam"
                    !event.name.isNullOrBlank() -> event.name
                    !event.shortName.isNullOrBlank() -> event.shortName
                    else -> return@forEachIndexed
                }
                val idSuffix = comp.id?.takeIf { it.isNotBlank() }
                    ?: event.id?.takeIf { it.isNotBlank() }?.let { "$it#$index" }
                    ?: "$compTitle#$index"
                results += ScheduledSportsEvent(
                    id = "${endpoint.leagueSlug}:$idSuffix",
                    sport = endpoint.sport,
                    leagueSlug = endpoint.leagueSlug,
                    competition = leagueName,
                    title = compTitle,
                    homeTeam = homeTeam,
                    awayTeam = awayTeam,
                    startEpochMs = startMs,
                    endEpochMs = startMs + defaultDurationMs,
                    status = status,
                )
            }
        }

        return results.distinctBy { it.id }
    }

    private fun extractCompetitors(
        competitors: List<EspnCompetitorDto>,
        sport: SportPreset,
    ): Pair<String?, String?> {
        if (sport == SportPreset.MOTORSPORT || competitors.size != 2) {
            return null to null
        }
        val home = competitors.firstOrNull { it.homeAway.equals("home", ignoreCase = true) }
        val away = competitors.firstOrNull { it.homeAway.equals("away", ignoreCase = true) }
        val first = home ?: competitors[0]
        val second = away ?: competitors[1]
        val homeName = first.resolvedName()
        val awayName = second.resolvedName()
        if (homeName.isNullOrBlank() || awayName.isNullOrBlank()) {
            return null to null
        }
        return homeName to awayName
    }

    private fun EspnCompetitorDto.resolvedName(): String? =
        team?.displayName?.takeIf { it.isNotBlank() }
            ?: team?.shortDisplayName?.takeIf { it.isNotBlank() }
            ?: team?.name?.takeIf { it.isNotBlank() }
            ?: athlete?.displayName?.takeIf { it.isNotBlank() }
            ?: athlete?.shortName?.takeIf { it.isNotBlank() }

    private fun mapStatus(type: EspnStatusTypeDto?): ScheduleEventStatus {
        val state = type?.state?.lowercase()
        return when {
            state == "in" -> ScheduleEventStatus.LIVE
            state == "post" || type?.completed == true -> ScheduleEventStatus.POST
            else -> ScheduleEventStatus.PRE
        }
    }

    internal fun parseIsoEpochMs(raw: String?): Long? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }
            .recoverCatching { Instant.parse(trimmed).toEpochMilli() }
            .getOrNull()
    }
}

@Serializable
private data class EspnScoreboardResponse(
    val leagues: List<EspnLeagueDto> = emptyList(),
    val events: List<EspnEventDto> = emptyList(),
)

@Serializable
private data class EspnLeagueDto(
    val name: String? = null,
    val shortName: String? = null,
    val abbreviation: String? = null,
)

@Serializable
private data class EspnEventDto(
    val id: String? = null,
    val date: String? = null,
    val name: String? = null,
    val shortName: String? = null,
    val status: EspnStatusDto? = null,
    val competitions: List<EspnCompetitionDto> = emptyList(),
    val groupings: List<EspnGroupingDto> = emptyList(),
)

@Serializable
private data class EspnGroupingDto(
    val competitions: List<EspnCompetitionDto> = emptyList(),
)

@Serializable
private data class EspnCompetitionDto(
    val id: String? = null,
    val date: String? = null,
    val status: EspnStatusDto? = null,
    val competitors: List<EspnCompetitorDto> = emptyList(),
)

@Serializable
private data class EspnCompetitorDto(
    val homeAway: String? = null,
    val team: EspnTeamDto? = null,
    val athlete: EspnAthleteDto? = null,
)

@Serializable
private data class EspnTeamDto(
    val displayName: String? = null,
    val shortDisplayName: String? = null,
    val name: String? = null,
    val abbreviation: String? = null,
)

@Serializable
private data class EspnAthleteDto(
    val displayName: String? = null,
    val shortName: String? = null,
    @SerialName("fullName")
    val fullName: String? = null,
)

@Serializable
private data class EspnStatusDto(
    val type: EspnStatusTypeDto? = null,
)

@Serializable
private data class EspnStatusTypeDto(
    val state: String? = null,
    val completed: Boolean = false,
)

@Singleton
internal class EspnScheduleClient internal constructor(
    okHttpClient: OkHttpClient,
    private val baseUrl: String,
    private val endpoints: List<EspnLeagueEndpoint>,
    private val cacheTtlMs: Long,
    private val perRequestTimeoutMs: Long,
    private val nowProvider: () -> Long,
) : SportsScheduleProvider {

    @Inject
    constructor(
        @ProviderOkhttpClient okHttpClient: OkHttpClient,
    ) : this(
        okHttpClient = okHttpClient,
        baseUrl = DEFAULT_ESPN_BASE_URL,
        endpoints = EspnScheduleCatalog.endpoints,
        cacheTtlMs = DEFAULT_CACHE_TTL_MS,
        perRequestTimeoutMs = DEFAULT_REQUEST_TIMEOUT_MS,
        nowProvider = { Clock.System.now().toEpochMilliseconds() },
    )

    private val timber = Timber.tag("EspnScheduleClient")
    private val fetchMutex = Mutex()
    private val concurrencyLimit = Semaphore(MAX_CONCURRENT_REQUESTS)

    private val boundedClient: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(perRequestTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(perRequestTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(perRequestTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    private val _schedule = MutableStateFlow(
        SportsScheduleSnapshot(
            events = emptyList(),
            status = ScheduleFetchStatus.LOADING,
            fetchedAtMs = 0L,
        )
    )
    override val schedule: StateFlow<SportsScheduleSnapshot> = _schedule.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    override val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    override suspend fun ensureFresh(nowMs: Long): SportsScheduleSnapshot {
        val current = _schedule.value
        if (
            current.status == ScheduleFetchStatus.AVAILABLE &&
            current.fetchedAtMs > 0L &&
            (nowMs - current.fetchedAtMs) < cacheTtlMs
        ) {
            return current
        }
        return fetchAll(force = false)
    }

    override suspend fun refresh(): SportsScheduleSnapshot = fetchAll(force = true)

    private suspend fun fetchAll(force: Boolean): SportsScheduleSnapshot = fetchMutex.withLock {
        val nowMs = nowProvider()
        val current = _schedule.value
        if (
            !force &&
            current.status == ScheduleFetchStatus.AVAILABLE &&
            current.fetchedAtMs > 0L &&
            (nowMs - current.fetchedAtMs) < cacheTtlMs
        ) {
            return current
        }

        _isRefreshing.value = true
        val startedAtNs = System.nanoTime()
        try {
            val leagueResults = withContext(Dispatchers.IO) {
                coroutineScope {
                    endpoints.map { endpoint ->
                        async {
                            concurrencyLimit.withPermit {
                                fetchSingleLeague(endpoint)
                            }
                        }
                    }.awaitAll()
                }
            }

            var succeeded = 0
            var failed = 0
            val events = mutableListOf<ScheduledSportsEvent>()
            leagueResults.forEach { result ->
                if (result.succeeded) {
                    succeeded++
                    events.addAll(result.events)
                } else {
                    failed++
                }
            }

            val completedAtMs = nowProvider()
            val status = if (succeeded > 0) {
                ScheduleFetchStatus.AVAILABLE
            } else {
                ScheduleFetchStatus.UNAVAILABLE
            }
            val snapshot = SportsScheduleSnapshot(
                events = events.distinctBy { it.id },
                status = status,
                fetchedAtMs = completedAtMs,
                succeededLeagues = succeeded,
                failedLeagues = failed,
            )
            _schedule.value = snapshot

            val elapsedMs = (System.nanoTime() - startedAtNs) / 1_000_000L
            timber.i(
                "espnSchedule status=%s events=%d succeededLeagues=%d failedLeagues=%d elapsedMs=%d",
                status.name,
                snapshot.events.size,
                succeeded,
                failed,
                elapsedMs,
            )
            snapshot
        } finally {
            _isRefreshing.value = false
        }
    }

    private suspend fun fetchSingleLeague(endpoint: EspnLeagueEndpoint): LeagueFetchResult {
        val url = "${baseUrl.trimEnd('/')}/${endpoint.scoreboardPath}"
        val result = withTimeoutOrNull(perRequestTimeoutMs + TIMEOUT_GRACE_MS) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .build()
                boundedClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withTimeoutOrNull LeagueFetchResult(
                            succeeded = false,
                            events = emptyList(),
                        )
                    }
                    val body = response.body.string()
                    val parsed = EspnScoreboardParser.parse(body, endpoint)
                    LeagueFetchResult(
                        succeeded = true,
                        events = parsed,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                LeagueFetchResult(succeeded = false, events = emptyList())
            } catch (_: Exception) {
                LeagueFetchResult(succeeded = false, events = emptyList())
            }
        }
        return result ?: LeagueFetchResult(succeeded = false, events = emptyList())
    }

    private data class LeagueFetchResult(
        val succeeded: Boolean,
        val events: List<ScheduledSportsEvent>,
    )

    companion object {
        const val DEFAULT_ESPN_BASE_URL = "https://site.api.espn.com"
        const val DEFAULT_CACHE_TTL_MS = 10L * 60L * 1000L
        const val DEFAULT_REQUEST_TIMEOUT_MS = 6_000L
        private const val TIMEOUT_GRACE_MS = 500L
        private const val MAX_CONCURRENT_REQUESTS = 6
    }
}
