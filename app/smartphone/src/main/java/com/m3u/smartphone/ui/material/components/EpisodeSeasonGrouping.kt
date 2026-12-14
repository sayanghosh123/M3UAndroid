package com.m3u.smartphone.ui.material.components

import androidx.compose.runtime.Immutable
import com.m3u.data.parser.xtream.XtreamEpisodeInfo

@Immutable
internal sealed interface EpisodeSeasonLabel {
    data class Numbered(val seasonNumber: Int) : EpisodeSeasonLabel
    data object Specials : EpisodeSeasonLabel
    data class Custom(val label: String) : EpisodeSeasonLabel
    data object Other : EpisodeSeasonLabel
}

@Immutable
internal data class EpisodeSeasonGroup(
    val key: String,
    val label: EpisodeSeasonLabel,
    val episodes: List<XtreamEpisodeInfo>,
)

private data class SeasonSortKey(
    val bucket: Int,
    val number: Int,
    val text: String,
) : Comparable<SeasonSortKey> {
    override fun compareTo(other: SeasonSortKey): Int {
        if (bucket != other.bucket) return bucket.compareTo(other.bucket)
        if (number != other.number) return number.compareTo(other.number)
        return text.compareTo(other.text)
    }
}

private data class ParsedSeasonDescriptor(
    val key: String,
    val label: EpisodeSeasonLabel,
    val sortKey: SeasonSortKey,
)

private val SEASON_KEY_NUMBER_REGEX =
    Regex("""^(?:season\s*|s)?0*(\d+)$""", RegexOption.IGNORE_CASE)

private val TITLE_SEASON_FALLBACK_REGEX =
    Regex("""(?:^|[^A-Za-z0-9])S(\d+)(?:[\s._\-]*E\d+|(?=$|[^A-Za-z0-9]))""", RegexOption.IGNORE_CASE)

private const val UNKNOWN_SEASON_KEY = "__unknown__"

internal fun groupEpisodesBySeason(
    episodes: List<XtreamEpisodeInfo>,
): List<EpisodeSeasonGroup> {
    if (episodes.isEmpty()) return emptyList()

    val grouped = linkedMapOf<String, MutableList<XtreamEpisodeInfo>>()
    val labels = mutableMapOf<String, EpisodeSeasonLabel>()
    val sortKeys = mutableMapOf<String, SeasonSortKey>()

    for (episode in episodes) {
        val parsed = parseSeasonDescriptor(episode)
        grouped.getOrPut(parsed.key) { mutableListOf() }.add(episode)
        labels.putIfAbsent(parsed.key, parsed.label)
        sortKeys.putIfAbsent(parsed.key, parsed.sortKey)
    }

    return grouped.entries
        .sortedWith(compareBy { sortKeys.getValue(it.key) })
        .map { (key, seasonEpisodes) ->
            EpisodeSeasonGroup(
                key = key,
                label = labels.getValue(key),
                episodes = seasonEpisodes.toList(),
            )
        }
}

internal fun resolveSelectedSeasonKey(
    groups: List<EpisodeSeasonGroup>,
    selectedKey: String?,
): String? {
    if (groups.isEmpty()) return null
    if (selectedKey != null && groups.any { it.key == selectedKey }) {
        return selectedKey
    }
    return groups.first().key
}

internal fun formatEpisodeSeasonLabel(
    label: EpisodeSeasonLabel,
    numberedLabel: (Int) -> String,
    specialsLabel: String,
    otherLabel: String,
): String = when (label) {
    is EpisodeSeasonLabel.Numbered -> numberedLabel(label.seasonNumber)
    EpisodeSeasonLabel.Specials -> specialsLabel
    is EpisodeSeasonLabel.Custom -> label.label
    EpisodeSeasonLabel.Other -> otherLabel
}

private fun parseSeasonDescriptor(episode: XtreamEpisodeInfo): ParsedSeasonDescriptor {
    val rawSeason = episode.season?.trim()?.takeIf { it.isNotEmpty() }
        ?: extractSeasonFromTitle(episode.title)

    if (rawSeason == null) {
        return ParsedSeasonDescriptor(
            key = UNKNOWN_SEASON_KEY,
            label = EpisodeSeasonLabel.Other,
            sortKey = SeasonSortKey(bucket = 3, number = 0, text = ""),
        )
    }

    if (rawSeason.equals("specials", ignoreCase = true) || rawSeason.equals("special", ignoreCase = true)) {
        return ParsedSeasonDescriptor(
            key = "0",
            label = EpisodeSeasonLabel.Specials,
            sortKey = SeasonSortKey(bucket = 1, number = 0, text = ""),
        )
    }

    val numericMatch = SEASON_KEY_NUMBER_REGEX.matchEntire(rawSeason)
    val seasonNumber = numericMatch?.groupValues?.get(1)?.toIntOrNull()
    if (seasonNumber != null) {
        return if (seasonNumber == 0) {
            ParsedSeasonDescriptor(
                key = "0",
                label = EpisodeSeasonLabel.Specials,
                sortKey = SeasonSortKey(bucket = 1, number = 0, text = ""),
            )
        } else {
            ParsedSeasonDescriptor(
                key = seasonNumber.toString(),
                label = EpisodeSeasonLabel.Numbered(seasonNumber),
                sortKey = SeasonSortKey(bucket = 0, number = seasonNumber, text = ""),
            )
        }
    }

    val normalizedCustomKey = rawSeason.lowercase()
    return ParsedSeasonDescriptor(
        key = "custom:$normalizedCustomKey",
        label = EpisodeSeasonLabel.Custom(rawSeason),
        sortKey = SeasonSortKey(bucket = 2, number = 0, text = normalizedCustomKey),
    )
}

private fun extractSeasonFromTitle(title: String?): String? {
    val match = title?.let { TITLE_SEASON_FALLBACK_REGEX.find(it) } ?: return null
    val rawNumber = match.groupValues[1]
    return rawNumber.toIntOrNull()?.toString() ?: rawNumber
}
