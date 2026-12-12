@file:Suppress("unused")
package com.m3u.data.parser.xtream

import androidx.compose.runtime.Immutable
import dev.oxyroid.parser.xtream.XtreamChannelInfo as ParserXtreamChannelInfo

typealias XtreamChannelInfo = ParserXtreamChannelInfo

@Immutable
data class XtreamEpisodeInfo(
    val containerExtension: String?,
    val episodeNum: String?,
    val id: String?,
    val title: String?,
    val season: String? = null,
)

private val EPISODE_TITLE_SEASON_REGEX =
    Regex("""(?:^|[^A-Za-z0-9])S(\d+)(?:[\s._\-]*E\d+|(?=$|[^A-Za-z0-9]))""", RegexOption.IGNORE_CASE)

internal fun resolveXtreamEpisodeSeason(
    explicitSeason: String? = null,
    seasonKey: String? = null,
    title: String? = null,
): String? {
    explicitSeason?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    seasonKey?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    val match = title?.let { EPISODE_TITLE_SEASON_REGEX.find(it) } ?: return null
    val rawNumber = match.groupValues[1]
    return rawNumber.toIntOrNull()?.toString() ?: rawNumber
}

internal fun ParserXtreamChannelInfo.Episode.toXtreamEpisodeInfo(
    seasonKey: String? = null,
): XtreamEpisodeInfo = XtreamEpisodeInfo(
    containerExtension = containerExtension,
    episodeNum = episodeNum,
    id = id,
    title = title,
    season = resolveXtreamEpisodeSeason(
        seasonKey = seasonKey,
        title = title,
    ),
)

internal fun XtreamChannelInfo.toXtreamEpisodeInfoList(): List<XtreamEpisodeInfo> =
    episodes.flatMap { (seasonKey, seasonEpisodes) ->
        seasonEpisodes.map { episode ->
            episode.toXtreamEpisodeInfo(seasonKey = seasonKey)
        }
    }
