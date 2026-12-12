package com.m3u.data.repository.programme

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Clock

enum class ScheduleEventStatus {
    LIVE,
    PRE,
    POST,
}

enum class ScheduleFetchStatus {
    LOADING,
    AVAILABLE,
    UNAVAILABLE,
}

@Immutable
data class ScheduledSportsEvent(
    val id: String,
    val sport: SportPreset,
    val leagueSlug: String,
    val competition: String,
    val title: String,
    val homeTeam: String?,
    val awayTeam: String?,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val status: ScheduleEventStatus,
)

@Immutable
data class SportsScheduleSnapshot(
    val events: List<ScheduledSportsEvent> = emptyList(),
    val status: ScheduleFetchStatus = ScheduleFetchStatus.AVAILABLE,
    val fetchedAtMs: Long = 0L,
    val succeededLeagues: Int = 0,
    val failedLeagues: Int = 0,
)

interface SportsScheduleProvider {
    val schedule: StateFlow<SportsScheduleSnapshot>
    val isRefreshing: StateFlow<Boolean>

    suspend fun ensureFresh(
        nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    ): SportsScheduleSnapshot

    suspend fun refresh(): SportsScheduleSnapshot
}
