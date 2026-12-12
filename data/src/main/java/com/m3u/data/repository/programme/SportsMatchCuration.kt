package com.m3u.data.repository.programme

import androidx.compose.runtime.Immutable
import com.m3u.data.database.model.CuratedEventResult
import com.m3u.data.database.model.SportsChannelCandidate
import com.m3u.data.database.model.SportsProgrammeCandidate
import java.text.Normalizer
import java.util.Locale

enum class SportPreset(
    val id: String,
    val keywords: List<String>,
    val excludeKeywords: List<String> = emptyList(),
) {
    ALL_SPORTS(
        id = "all",
        keywords = listOf(
            "sport", "football", "soccer", "basketball", "nba", "nfl", "nhl", "mlb",
            "cricket", "tennis", "rugby", "mma", "ufc", "boxing", "motorsport",
            "formula 1", "f1", "motogp", "nascar", "golf", "cycling", "athletics",
        ),
    ),
    FOOTBALL(
        id = "football",
        keywords = listOf(
            "football",
            "soccer",
            "premier league",
            "epl",
            "champions league",
            "ucl",
            "europa league",
            "conference league",
            "la liga",
            "laliga",
            "serie a",
            "bundesliga",
            "ligue 1",
            "fa cup",
            "carabao",
            "efl",
            "championship",
            "mls",
            "world cup",
            "euro 20",
            "nations league",
            "copa ",
            "libertadores",
            "eredivisie",
            "primeira liga",
            "brasileir",
            "saudi pro",
            "spfl",
            "futebol",
            "futbol",
            "calcio",
            "fußball",
            "super league",
        ),
        excludeKeywords = listOf(
            "american football",
            "nfl",
            "ncaa football",
            "college football",
            "cfl",
            "afl",
            "gaelic football",
            "rugby",
            "nba",
            "wnba",
            "euroleague",
            "basketball",
            "formula 1",
            "f1",
            "motogp",
            "nascar",
            "ufc",
            "mma",
            "boxing",
            "wwe",
            "tennis",
            "atp",
            "wta",
            "wimbledon",
            "cricket",
            "ipl",
            "nhl",
            "hockey",
            "mlb",
            "baseball",
            "golf",
        ),
    ),
    BASKETBALL(
        id = "basketball",
        keywords = listOf("basketball", "nba", "wnba", "euroleague", "ncaa basketball", "fiba", "nbl"),
    ),
    MOTORSPORT(
        id = "motorsport",
        keywords = listOf("formula 1", "f1", "motogp", "nascar", "indycar", "rally", "wrc", "motorsport", "grand prix"),
    ),
    COMBAT(
        id = "combat",
        keywords = listOf("ufc", "mma", "boxing", "fight night", "bellator", "pfl", "wwe", "aew"),
    ),
    TENNIS(
        id = "tennis",
        keywords = listOf("tennis", "atp", "wta", "wimbledon", "roland garros", "us open", "australian open", "grand slam"),
    ),
    CRICKET(
        id = "cricket",
        keywords = listOf("cricket", "ipl", "t20", "odi", "test match", "ashes", "bbl", "psl", "the hundred"),
    ),
}

@Immutable
data class MatchBroadcastSource(
    val channelId: Int,
    val channelTitle: String,
    val channelGroup: String,
    val playlistTitle: String,
    val streamUrl: String,
    val qualityLabel: String?,
    val qualityRank: Int,
    val curated: Boolean,
)

enum class MatchBadge {
    LIVE,
    SCHEDULED,
    UNVERIFIED,
    CHANNEL,
}

@Immutable
data class CuratedMatch(
    val id: String,
    val title: String,
    val homeTeam: String?,
    val awayTeam: String?,
    val competition: String?,
    val start: Long,
    val end: Long,
    val isLive: Boolean,
    val iconUrl: String?,
    val sources: List<MatchBroadcastSource>,
    val badge: MatchBadge = if (isLive) MatchBadge.LIVE else MatchBadge.SCHEDULED,
    val isLinearChannel: Boolean = false,
)

internal data class ParsedFixture(
    val homeTeam: String,
    val awayTeam: String,
    val competitionHint: String?,
) {
    val displayTitle: String get() = "$homeTeam vs $awayTeam"
    val normalizedKey: String get() = SportsMatchCuration.canonicalFixtureKey(homeTeam, awayTeam)
}

private data class IntermediateBroadcast(
    val key: String,
    val title: String,
    val homeTeam: String?,
    val awayTeam: String?,
    val competition: String?,
    val start: Long,
    val end: Long,
    val isLive: Boolean,
    val iconUrl: String?,
    val hasFixture: Boolean,
    val isScheduled: Boolean,
    val badge: MatchBadge,
    val isLinearChannel: Boolean,
    val source: MatchBroadcastSource,
)

object SportsMatchCuration {
    private val SPORTS_CHANNEL_OR_EPG_KEYWORDS = (
        SportPreset.entries.flatMap { it.keywords } +
            listOf("uefa", "bein", "dazn", "espn", "sky sports", "tsn")
        ).distinct()

    private val BRACKET_TAG_REGEX = Regex("""(\[[^\]]*]|\([^)]*\))""")
    private val LEADING_LIVE_REGEX = Regex("""^(?:live|replay|hd|fhd|uhd|4k)\s*[:|\-]\s*""", RegexOption.IGNORE_CASE)
    private val LEADING_SLOT_REGEX = Regex("""^(?:[A-Z]{2,4}\s+)?(?:EPL|UCL|PPV|VIP|SPORT|CH|LIVE)?\s*\d{1,3}\s*[:|\-]\s*""", RegexOption.IGNORE_CASE)
    private val LEADING_TIME_REGEX = Regex("""^(?:\d{1,2}[:.]\d{2}\s*(?:am|pm|gmt|utc|cet|est|bst)?\s*[:|\-]?\s*)""", RegexOption.IGNORE_CASE)
    private val QUALITY_SUFFIX_REGEX = Regex("""\b(?:4K|UHD|2160p?|FHD|1080p?|HD|720p?|SD|480p?|HEVC|H\.?265|50FPS|60FPS|RAW|BACKUP)\b""", RegexOption.IGNORE_CASE)
    private val PRIMARY_MATCHUP_REGEX = Regex("""^(.+?)\s+(?:vs\.?|v\.?|x|@)\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val DASH_MATCHUP_REGEX = Regex("""^(.+?)\s+[-–—]\s+(.+)$""")
    private val NON_MATCH_DASH_TERMS = listOf(
        "live", "highlights", "replay", "pre-show", "post-match", "analysis",
        "studio", "show", "news", "magazine", "review", "preview", "qualifying",
        "practice", "race", "main event", "press conference", "special",
    )
    private val SLOT_PREFIX_NOISE_REGEX = Regex("""^(?:[A-Z]{2,4}(?:\s+[A-Z]{2,4})?|\w+\s+\d{1,3}|LIVE|PPV|VIP|CH\s*\d+)$""", RegexOption.IGNORE_CASE)
    private val COMBINING_DIACRITICS_REGEX = Regex("""\p{InCombiningDiacriticalMarks}+""")

    private const val LIVE_LEAD_WINDOW_MS = 15L * 60L * 1000L
    private const val LIVE_TRAIL_WINDOW_MS = 3L * 60L * 60L * 1000L
    private const val UPCOMING_WINDOW_MS = 12L * 60L * 60L * 1000L

    private val TEAM_ALIASES: Map<String, String> = mapOf(
        // Premier League & UK football
        "manutd" to "manchesterunited",
        "manunited" to "manchesterunited",
        "manchesterutd" to "manchesterunited",
        "mufc" to "manchesterunited",
        "mancity" to "manchestercity",
        "mcfc" to "manchestercity",
        "spurs" to "tottenhamhotspur",
        "tottenham" to "tottenhamhotspur",
        "thfc" to "tottenhamhotspur",
        "wolves" to "wolverhamptonwanderers",
        "wolverhampton" to "wolverhamptonwanderers",
        "nottmforest" to "nottinghamforest",
        "nottforest" to "nottinghamforest",
        "forest" to "nottinghamforest",
        "newcastle" to "newcastleunited",
        "newcastleutd" to "newcastleunited",
        "westham" to "westhamunited",
        "westhamutd" to "westhamunited",
        "brighton" to "brightonandhovealbion",
        "brightonhovealbion" to "brightonandhovealbion",
        "bha" to "brightonandhovealbion",
        "palace" to "crystalpalace",
        "villa" to "astonvilla",
        "leicester" to "leicestercity",
        "leeds" to "leedsunited",
        "leedsutd" to "leedsunited",
        "sheffutd" to "sheffieldunited",
        "sheffieldutd" to "sheffieldunited",
        "sheffwed" to "sheffieldwednesday",
        "sheffieldwed" to "sheffieldwednesday",
        "ipswich" to "ipswichtown",
        "westbrom" to "westbromwichalbion",
        "westbromwich" to "westbromwichalbion",
        "wba" to "westbromwichalbion",
        "qpr" to "queensparkrangers",
        // European football
        "psg" to "parissaintgermain",
        "parissg" to "parissaintgermain",
        "inter" to "intermilan",
        "internazionale" to "intermilan",
        "milan" to "acmilan",
        "juve" to "juventus",
        "atletico" to "atleticomadrid",
        "atleticodemadrid" to "atleticomadrid",
        "atleti" to "atleticomadrid",
        "barca" to "barcelona",
        "athletic" to "athleticbilbao",
        "athleticclub" to "athleticbilbao",
        "sociedad" to "realsociedad",
        "betis" to "realbetis",
        "bayern" to "bayernmunich",
        "bayernmunchen" to "bayernmunich",
        "dortmund" to "borussiadortmund",
        "bvb" to "borussiadortmund",
        "gladbach" to "borussiamonchengladbach",
        "monchengladbach" to "borussiamonchengladbach",
        "bmg" to "borussiamonchengladbach",
        "leverkusen" to "bayerleverkusen",
        "bayer04leverkusen" to "bayerleverkusen",
        "leipzig" to "rbleipzig",
        "frankfurt" to "eintrachtfrankfurt",
        "marseille" to "olympiquemarseille",
        "olympiquedemarseille" to "olympiquemarseille",
        "om" to "olympiquemarseille",
        "lyon" to "olympiquelyonnais",
        "olympiquelyon" to "olympiquelyonnais",
        "ol" to "olympiquelyonnais",
        "sporting" to "sportingcp",
        "sportinglisbon" to "sportingcp",
        "slbenfica" to "benfica",
        "ajaxamsterdam" to "ajax",
        "psveindhoven" to "psv",
        // NBA
        "lakers" to "losangeleslakers",
        "lalakers" to "losangeleslakers",
        "clippers" to "losangelesclippers",
        "laclippers" to "losangelesclippers",
        "celtics" to "bostonceltics",
        "warriors" to "goldenstatewarriors",
        "goldenstate" to "goldenstatewarriors",
        "gsw" to "goldenstatewarriors",
        "knicks" to "newyorkknicks",
        "nyknicks" to "newyorkknicks",
        "nets" to "brooklynnets",
        "bulls" to "chicagobulls",
        "heat" to "miamiheat",
        "bucks" to "milwaukeebucks",
        "sixers" to "philadelphia76ers",
        "76ers" to "philadelphia76ers",
        "philly76ers" to "philadelphia76ers",
        "mavs" to "dallasmavericks",
        "mavericks" to "dallasmavericks",
        "nuggets" to "denvernuggets",
        "suns" to "phoenixsuns",
        "thunder" to "oklahomacitythunder",
        "okc" to "oklahomacitythunder",
        "okcthunder" to "oklahomacitythunder",
        "timberwolves" to "minnesotatimberwolves",
        "cavaliers" to "clevelandcavaliers",
        "cavs" to "clevelandcavaliers",
        "rockets" to "houstonrockets",
        "raptors" to "torontoraptors",
        "pacers" to "indianapacers",
        "hawks" to "atlantahawks",
        "magic" to "orlandomagic",
        "pistons" to "detroitpistons",
        "hornets" to "charlottehornets",
        "wizards" to "washingtonwizards",
        "grizzlies" to "memphisgrizzlies",
        "pelicans" to "neworleanspelicans",
        "kings" to "sacramentokings",
        "blazers" to "portlandtrailblazers",
        "trailblazers" to "portlandtrailblazers",
        "jazz" to "utahjazz",
    )

    fun curateMatches(
        programmes: List<SportsProgrammeCandidate>,
        sportsChannels: List<SportsChannelCandidate>,
        curatedEvents: List<CuratedEventResult>,
        preset: SportPreset,
        now: Long,
        includeLiveUnscheduledChannels: Boolean,
        upcomingOnly: Boolean,
        scheduleSnapshot: SportsScheduleSnapshot? = null,
    ): List<CuratedMatch> {
        val scheduledEntries = mutableListOf<IntermediateBroadcast>()
        val coveredChannelIds = HashSet<Int>()

        programmes.forEach { candidate ->
            if (upcomingOnly && candidate.programme.start < now) return@forEach
            val fixture = parseFixture(candidate.programme.title, candidate.programme.categories.firstOrNull())
            val searchable = buildSearchable(
                candidate.programme.title,
                candidate.programme.description,
                candidate.programme.categories.joinToString(" "),
                candidate.channelTitle,
                candidate.channelGroup,
                candidate.playlistTitle,
            )
            val isGenericSports = containsAnyKeyword(searchable, SPORTS_CHANNEL_OR_EPG_KEYWORDS) || fixture != null
            if (!isGenericSports) return@forEach
            if (!matchesPreset(searchable, hasFixture = fixture != null, preset = preset)) return@forEach

            val isLive = candidate.programme.start <= now && candidate.programme.end >= now
            coveredChannelIds.add(candidate.channelId)
            val (qualityLabel, qualityRank) = extractStreamQuality(candidate.channelTitle, candidate.channelUrl)
            val displayTitle = fixture?.displayTitle ?: cleanDisplayTitle(candidate.programme.title)
            val competition = fixture?.competitionHint
                ?: candidate.programme.categories.firstOrNull()?.takeIf { it.isNotBlank() }
                ?: candidate.channelGroup.takeIf { it.isNotBlank() }
            val startBucket = candidate.programme.start / (30 * 60 * 1000L)
            val key = if (fixture != null) {
                "fx:${fixture.normalizedKey}"
            } else {
                "pg:${normalizeToken(displayTitle)}::$startBucket"
            }

            scheduledEntries += IntermediateBroadcast(
                key = key,
                title = displayTitle,
                homeTeam = fixture?.homeTeam,
                awayTeam = fixture?.awayTeam,
                competition = competition,
                start = candidate.programme.start,
                end = candidate.programme.end,
                isLive = isLive,
                iconUrl = candidate.programme.icon,
                hasFixture = fixture != null,
                isScheduled = true,
                badge = if (isLive) MatchBadge.LIVE else MatchBadge.SCHEDULED,
                isLinearChannel = false,
                source = MatchBroadcastSource(
                    channelId = candidate.channelId,
                    channelTitle = candidate.channelTitle,
                    channelGroup = candidate.channelGroup,
                    playlistTitle = candidate.playlistTitle,
                    streamUrl = candidate.channelUrl,
                    qualityLabel = qualityLabel,
                    qualityRank = qualityRank,
                    curated = false,
                ),
            )
        }

        curatedEvents.forEach { curated ->
            if (upcomingOnly && curated.event.start < now) return@forEach
            val fixture = parseFixture(curated.event.title, curated.event.competition ?: curated.event.category)
            val searchable = buildSearchable(
                curated.event.title,
                curated.event.competition.orEmpty(),
                curated.event.category.orEmpty(),
                curated.channelTitle,
            )
            if (!matchesPreset(searchable, hasFixture = fixture != null, preset = preset)) return@forEach

            coveredChannelIds.add(curated.event.channelId)
            val (qualityLabel, qualityRank) = extractStreamQuality(curated.channelTitle, "")
            val displayTitle = fixture?.displayTitle ?: cleanDisplayTitle(curated.event.title)
            val competition = curated.event.competition
                ?: curated.event.category
                ?: fixture?.competitionHint
            val startBucket = curated.event.start / (30 * 60 * 1000L)
            val key = if (fixture != null) {
                "fx:${fixture.normalizedKey}"
            } else {
                "pg:${normalizeToken(displayTitle)}::$startBucket"
            }
            val isLive = curated.event.start <= now && curated.event.end >= now
            scheduledEntries += IntermediateBroadcast(
                key = key,
                title = displayTitle,
                homeTeam = fixture?.homeTeam,
                awayTeam = fixture?.awayTeam,
                competition = competition,
                start = curated.event.start,
                end = curated.event.end,
                isLive = isLive,
                iconUrl = null,
                hasFixture = fixture != null,
                isScheduled = true,
                badge = if (isLive) MatchBadge.LIVE else MatchBadge.SCHEDULED,
                isLinearChannel = false,
                source = MatchBroadcastSource(
                    channelId = curated.event.channelId,
                    channelTitle = curated.channelTitle,
                    channelGroup = competition.orEmpty(),
                    playlistTitle = curated.playlistTitle,
                    streamUrl = "",
                    qualityLabel = qualityLabel,
                    qualityRank = qualityRank,
                    curated = true,
                ),
            )
        }

        val scheduledFixtureKeys = scheduledEntries
            .asSequence()
            .filter { it.hasFixture }
            .map { it.key }
            .toSet()

        val scheduleStatus = scheduleSnapshot?.status
        val scheduleByFixtureKey: Map<String, List<ScheduledSportsEvent>> =
            if (scheduleStatus == ScheduleFetchStatus.AVAILABLE) {
                scheduleSnapshot.events
                    .filter { !it.homeTeam.isNullOrBlank() && !it.awayTeam.isNullOrBlank() }
                    .groupBy { canonicalFixtureKey(it.homeTeam.orEmpty(), it.awayTeam.orEmpty()) }
            } else {
                emptyMap()
            }

        val verifiedScheduleEntries = mutableListOf<IntermediateBroadcast>()
        val unscheduledChannelEntries = mutableListOf<IntermediateBroadcast>()

        sportsChannels.forEach { ch ->
            if (ch.channelId in coveredChannelIds) return@forEach
            val fixture = parseFixture(ch.channelTitle, ch.channelGroup)
            val (qualityLabel, qualityRank) = extractStreamQuality(ch.channelTitle, ch.channelUrl)
            val source = MatchBroadcastSource(
                channelId = ch.channelId,
                channelTitle = ch.channelTitle,
                channelGroup = ch.channelGroup,
                playlistTitle = ch.playlistTitle,
                streamUrl = ch.channelUrl,
                qualityLabel = qualityLabel,
                qualityRank = qualityRank,
                curated = false,
            )

            if (fixture != null) {
                val fxKey = "fx:${fixture.normalizedKey}"
                // If EPG or manual JSON import already covers this fixture, attach the PPV feed to it.
                if (fxKey in scheduledFixtureKeys) {
                    unscheduledChannelEntries += IntermediateBroadcast(
                        key = fxKey,
                        title = fixture.displayTitle,
                        homeTeam = fixture.homeTeam,
                        awayTeam = fixture.awayTeam,
                        competition = fixture.competitionHint ?: ch.channelGroup.takeIf { it.isNotBlank() },
                        start = 0L,
                        end = 0L,
                        isLive = !upcomingOnly,
                        iconUrl = ch.channelCover,
                        hasFixture = true,
                        isScheduled = false,
                        badge = if (!upcomingOnly) MatchBadge.LIVE else MatchBadge.SCHEDULED,
                        isLinearChannel = false,
                        source = source,
                    )
                    return@forEach
                }

                when (scheduleStatus) {
                    ScheduleFetchStatus.AVAILABLE -> {
                        val candidates = scheduleByFixtureKey[fixture.normalizedKey]
                            .orEmpty()
                            .filter { preset == SportPreset.ALL_SPORTS || it.sport == preset }

                        val matchedEvent = if (!upcomingOnly) {
                            candidates.firstOrNull { event ->
                                isScheduleEventLive(event, now)
                            }
                        } else {
                            candidates
                                .filter { event -> isScheduleEventUpcoming(event, now) }
                                .minByOrNull { it.startEpochMs }
                        }

                        // No active/upcoming schedule match -> eliminate stale PPV slot.
                        if (matchedEvent != null) {
                            val home = matchedEvent.homeTeam ?: fixture.homeTeam
                            val away = matchedEvent.awayTeam ?: fixture.awayTeam
                            val eventIsLive = !upcomingOnly
                            verifiedScheduleEntries += IntermediateBroadcast(
                                key = fxKey,
                                title = "$home vs $away",
                                homeTeam = home,
                                awayTeam = away,
                                competition = matchedEvent.competition,
                                start = matchedEvent.startEpochMs,
                                end = matchedEvent.endEpochMs,
                                isLive = eventIsLive,
                                iconUrl = ch.channelCover,
                                hasFixture = true,
                                isScheduled = true,
                                badge = if (eventIsLive) MatchBadge.LIVE else MatchBadge.SCHEDULED,
                                isLinearChannel = false,
                                source = source,
                            )
                        }
                    }

                    ScheduleFetchStatus.LOADING -> {
                        // Hold off unverified PPV fixtures while initial schedule fetch is in flight.
                    }

                    ScheduleFetchStatus.UNAVAILABLE, null -> {
                        if (includeLiveUnscheduledChannels && !upcomingOnly) {
                            val searchable = buildSearchable(ch.channelTitle, ch.channelGroup, ch.playlistTitle)
                            val hasPresetKeyword = if (preset == SportPreset.ALL_SPORTS) {
                                containsAnyKeyword(searchable, SPORTS_CHANNEL_OR_EPG_KEYWORDS) || true
                            } else {
                                matchesPreset(searchable, hasFixture = true, preset = preset)
                            }
                            if (hasPresetKeyword) {
                                unscheduledChannelEntries += IntermediateBroadcast(
                                    key = fxKey,
                                    title = fixture.displayTitle,
                                    homeTeam = fixture.homeTeam,
                                    awayTeam = fixture.awayTeam,
                                    competition = fixture.competitionHint ?: ch.channelGroup.takeIf { it.isNotBlank() },
                                    start = 0L,
                                    end = 0L,
                                    isLive = false,
                                    iconUrl = ch.channelCover,
                                    hasFixture = true,
                                    isScheduled = false,
                                    badge = MatchBadge.UNVERIFIED,
                                    isLinearChannel = false,
                                    source = source,
                                )
                            }
                        }
                    }
                }
            } else if (includeLiveUnscheduledChannels && !upcomingOnly) {
                // 24/7 linear sports channel (no "Team A v Team B" fixture in title).
                val searchable = buildSearchable(ch.channelTitle, ch.channelGroup, ch.playlistTitle)
                val hasPresetKeyword = if (preset == SportPreset.ALL_SPORTS) {
                    containsAnyKeyword(searchable, SPORTS_CHANNEL_OR_EPG_KEYWORDS)
                } else {
                    matchesPreset(searchable, hasFixture = false, preset = preset) &&
                        containsAnyKeyword("${ch.channelTitle} ${ch.channelGroup}", preset.keywords)
                }
                if (!hasPresetKeyword) return@forEach

                unscheduledChannelEntries += IntermediateBroadcast(
                    key = "ch:${ch.channelId}",
                    title = cleanDisplayTitle(ch.channelTitle),
                    homeTeam = null,
                    awayTeam = null,
                    competition = ch.channelGroup.takeIf { it.isNotBlank() },
                    start = 0L,
                    end = 0L,
                    isLive = false,
                    iconUrl = ch.channelCover,
                    hasFixture = false,
                    isScheduled = false,
                    badge = MatchBadge.CHANNEL,
                    isLinearChannel = true,
                    source = source,
                )
            }
        }

        val grouped = linkedMapOf<String, MutableList<IntermediateBroadcast>>()
        // Add EPG/curated and schedule-verified broadcasts first; fixture-keyed groups split if kickoffs are > 3 hours apart.
        (scheduledEntries + verifiedScheduleEntries)
            .sortedBy { it.start }
            .forEach { entry ->
                val groupKey = resolveTimeAwareGroupKey(grouped, entry)
                grouped.getOrPut(groupKey) { mutableListOf() }.add(entry)
            }
        // Attach unscheduled channels (matching EPG fixtures, offline unverified PPVs, or 24/7 linear channels).
        unscheduledChannelEntries.forEach { entry ->
            val existingMatchingKey = if (entry.hasFixture) {
                grouped.keys.firstOrNull { key ->
                    key == entry.key || key.startsWith("${entry.key}@")
                }
            } else {
                null
            }
            val groupKey = existingMatchingKey ?: entry.key
            grouped.getOrPut(groupKey) { mutableListOf() }.add(entry)
        }

        return grouped.entries.map { (groupKey, items) ->
            val primary = items.firstOrNull { it.isScheduled } ?: items.first()
            val dedupSources = items
                .map { it.source }
                .distinctBy { it.channelId }
                .sortedWith(
                    compareByDescending<MatchBroadcastSource> { it.curated }
                        .thenByDescending { it.qualityRank }
                        .thenBy { it.channelTitle.lowercase(Locale.ROOT) }
                )
            val scheduledItems = items.filter { it.isScheduled }
            val start = scheduledItems.minOfOrNull { it.start } ?: 0L
            val end = scheduledItems.maxOfOrNull { it.end } ?: 0L
            val isLinearChannel = items.all { it.isLinearChannel }
            val isLive = !isLinearChannel && scheduledItems.any { it.isLive }
            val badge = when {
                isLinearChannel -> MatchBadge.CHANNEL
                isLive -> MatchBadge.LIVE
                scheduledItems.isNotEmpty() -> MatchBadge.SCHEDULED
                else -> MatchBadge.UNVERIFIED
            }
            CuratedMatch(
                id = groupKey,
                title = primary.title,
                homeTeam = primary.homeTeam ?: items.firstNotNullOfOrNull { it.homeTeam },
                awayTeam = primary.awayTeam ?: items.firstNotNullOfOrNull { it.awayTeam },
                competition = primary.competition?.takeIf(String::isNotBlank)
                    ?: items.firstNotNullOfOrNull { it.competition?.takeIf(String::isNotBlank) },
                start = start,
                end = end,
                isLive = isLive,
                iconUrl = items.firstNotNullOfOrNull { it.iconUrl?.takeIf(String::isNotBlank) },
                sources = dedupSources,
                badge = badge,
                isLinearChannel = isLinearChannel,
            )
        }.sortedWith(
            compareBy<CuratedMatch> { it.isLinearChannel }
                .thenByDescending { it.isLive }
                .thenBy { if (it.badge == MatchBadge.UNVERIFIED) 1 else 0 }
                .thenByDescending { it.homeTeam != null && it.awayTeam != null }
                .thenBy { if (it.start > 0L) 0 else 1 }
                .thenBy { it.start }
                .thenByDescending { it.sources.size }
                .thenBy { it.title.lowercase(Locale.ROOT) }
        )
    }

    private fun isScheduleEventLive(event: ScheduledSportsEvent, now: Long): Boolean {
        if (event.status == ScheduleEventStatus.LIVE) return true
        if (event.status == ScheduleEventStatus.POST) return false
        return now >= event.startEpochMs - LIVE_LEAD_WINDOW_MS &&
            now <= event.startEpochMs + LIVE_TRAIL_WINDOW_MS
    }

    private fun isScheduleEventUpcoming(event: ScheduledSportsEvent, now: Long): Boolean =
        event.status == ScheduleEventStatus.PRE &&
            event.startEpochMs > now &&
            event.startEpochMs <= now + UPCOMING_WINDOW_MS

    private fun resolveTimeAwareGroupKey(
        grouped: Map<String, List<IntermediateBroadcast>>,
        entry: IntermediateBroadcast,
    ): String {
        if (!entry.key.startsWith("fx:") || !entry.isScheduled) return entry.key
        val threeHoursMs = 3L * 60L * 60L * 1000L
        val matchingKey = grouped.entries.firstOrNull { (key, list) ->
            (key == entry.key || key.startsWith("${entry.key}@")) &&
                list.any { existing ->
                    existing.isScheduled && kotlin.math.abs(existing.start - entry.start) <= threeHoursMs
                }
        }?.key
        if (matchingKey != null) return matchingKey
        val variant = grouped.keys.count { it == entry.key || it.startsWith("${entry.key}@") }
        return if (variant == 0) entry.key else "${entry.key}@$variant"
    }

    internal fun parseFixture(
        rawTitle: String,
        fallbackCompetition: String? = null,
    ): ParsedFixture? {
        var working = rawTitle
            .replace(BRACKET_TAG_REGEX, " ")
            .replace(QUALITY_SUFFIX_REGEX, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        var competitionHint: String? = fallbackCompetition?.takeIf { it.isNotBlank() }

        // Split up to two prefix segments such as "UK | EPL PPV 01: Arsenal vs Chelsea"
        repeat(2) {
            working = LEADING_LIVE_REGEX.replace(working, "").trim()
            working = LEADING_SLOT_REGEX.replace(working, "").trim()
            working = LEADING_TIME_REGEX.replace(working, "").trim()
            val separatorIndex = listOf(':', '|')
                .map { working.indexOf(it) }
                .filter { it > 0 }
                .minOrNull()
            if (separatorIndex != null) {
                val prefix = working.substring(0, separatorIndex).trim()
                val remainder = working.substring(separatorIndex + 1).trim()
                if (remainder.isNotBlank() && (PRIMARY_MATCHUP_REGEX.containsMatchIn(remainder) || DASH_MATCHUP_REGEX.containsMatchIn(remainder))) {
                    if (!SLOT_PREFIX_NOISE_REGEX.matches(prefix) && prefix.length in 3..40) {
                        competitionHint = prefix
                    }
                    working = remainder
                }
            }
        }

        val matchResult = PRIMARY_MATCHUP_REGEX.find(working)
            ?: DASH_MATCHUP_REGEX.find(working)?.takeIf { result ->
                val lowerLeft = result.groupValues[1].lowercase(Locale.ROOT)
                val lowerRight = result.groupValues[2].lowercase(Locale.ROOT)
                NON_MATCH_DASH_TERMS.none { term ->
                    lowerLeft.contains(term) || lowerRight.contains(term)
                }
            }
            ?: return null

        val home = cleanTeamName(matchResult.groupValues[1])
        val away = cleanTeamName(matchResult.groupValues[2])
        if (home.length < 2 || away.length < 2) return null
        if (home.equals(away, ignoreCase = true)) return null
        return ParsedFixture(
            homeTeam = home,
            awayTeam = away,
            competitionHint = competitionHint,
        )
    }

    internal fun extractStreamQuality(
        channelTitle: String,
        streamUrl: String,
    ): Pair<String?, Int> {
        val text = "$channelTitle $streamUrl".uppercase(Locale.ROOT)
        var baseLabel: String? = null
        var rank = 0
        when {
            Regex("""\b(4K|UHD|2160P?)\b""").containsMatchIn(text) -> {
                baseLabel = "4K"
                rank = 40
            }
            Regex("""\b(FHD|1080P?|FULL\s*HD)\b""").containsMatchIn(text) -> {
                baseLabel = "FHD"
                rank = 30
            }
            Regex("""\b(HD|720P?)\b""").containsMatchIn(text) -> {
                baseLabel = "HD"
                rank = 20
            }
            Regex("""\b(SD|480P?)\b""").containsMatchIn(text) -> {
                baseLabel = "SD"
                rank = 10
            }
        }
        val has60Fps = Regex("""\b60\s*FPS\b""").containsMatchIn(text)
        val has50Fps = Regex("""\b50\s*FPS\b""").containsMatchIn(text)
        if (has60Fps) {
            rank += 3
            baseLabel = listOfNotNull(baseLabel, "60fps").joinToString(" ")
        } else if (has50Fps) {
            rank += 2
            baseLabel = listOfNotNull(baseLabel, "50fps").joinToString(" ")
        }
        return baseLabel to rank
    }

    internal fun matchesPreset(
        searchableText: String,
        hasFixture: Boolean,
        preset: SportPreset,
    ): Boolean {
        if (preset == SportPreset.ALL_SPORTS) return true
        val lower = searchableText.lowercase(Locale.ROOT)
        val excluded = preset.excludeKeywords.any { lower.contains(it) }
        val explicitPositive = preset.keywords.any { lower.contains(it) }
        if (excluded) {
            // Allow if an explicit soccer/competition keyword is present unless it's unmistakably American football/NBA/etc.
            val explicitSoccer = listOf("soccer", "premier league", "champions league", "la liga", "serie a", "bundesliga", "ligue 1")
                .any { lower.contains(it) }
            return preset == SportPreset.FOOTBALL && explicitSoccer
        }
        if (explicitPositive) return true
        return preset == SportPreset.FOOTBALL && hasFixture
    }

    private fun cleanDisplayTitle(raw: String): String = raw
        .replace(Regex("""\s+"""), " ")
        .trim()

    private fun cleanTeamName(raw: String): String = raw
        .replace(LEADING_TIME_REGEX, "")
        .replace(QUALITY_SUFFIX_REGEX, " ")
        .replace(Regex("""\b\d+\s*[-:]\s*\d+\b"""), " ")
        .replace(Regex("""^[\-:|•\s]+|[\-:|•\s]+$"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private fun containsAnyKeyword(text: String, keywords: List<String>): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        return keywords.any { lower.contains(it) }
    }

    private fun buildSearchable(vararg parts: String): String =
        parts.filter { it.isNotBlank() }.joinToString(" ")

    internal fun normalizeToken(value: String): String {
        val ascii = Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(COMBINING_DIACRITICS_REGEX, "")
        return ascii
            .lowercase(Locale.ROOT)
            .replace(Regex("""^(?:fc|cf|sc|ac|as|cd|ud|fk|nk|sk|bk|afc|ssc|rcd|sv|tsv|vfb|vfl|fsv)\s+"""), "")
            .replace(Regex("""\s+(?:fc|cf|sc|afc|ssc)$"""), "")
            .replace(Regex("""[^a-z0-9]"""), "")
    }

    internal fun canonicalTeamKey(team: String): String {
        val token = normalizeToken(team)
        return TEAM_ALIASES[token] ?: token
    }

    internal fun canonicalFixtureKey(teamA: String, teamB: String): String {
        val a = canonicalTeamKey(teamA)
        val b = canonicalTeamKey(teamB)
        return if (a <= b) "$a::$b" else "$b::$a"
    }
}
