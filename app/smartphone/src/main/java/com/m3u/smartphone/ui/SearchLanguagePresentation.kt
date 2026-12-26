package com.m3u.smartphone.ui

import androidx.compose.runtime.Immutable
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.ChannelMediaTracks
import com.m3u.data.language.ChannelLanguageFilterMode
import com.m3u.data.language.LanguageCodeNormalizer
import com.m3u.data.language.ResolvedChannelLanguage

@Immutable
data class SearchLanguageFilterState(
    val preferredLanguage: String,
    val mode: ChannelLanguageFilterMode = ChannelLanguageFilterMode.ALL,
    val includeUntagged: Boolean = false,
)

@Immutable
data class LanguageBadgeDisplay(
    val label: String,
    val verified: Boolean,
)

internal fun resolveChannelLanguage(
    channel: Channel,
    tracksByUrl: Map<String, ChannelMediaTracks>,
): ResolvedChannelLanguage {
    val cached = tracksByUrl[channel.url]
    return ResolvedChannelLanguage.resolve(
        channel = channel,
        cachedAudioLanguages = cached?.audioLanguages.orEmpty(),
        cachedSubtitleLanguages = cached?.subtitleLanguages.orEmpty(),
        cachedSource = cached?.source,
    )
}

internal fun formatLanguageBadge(
    resolved: ResolvedChannelLanguage,
    audioTemplate: (String) -> String,
    subsTemplate: (String) -> String,
    tagTemplate: (String) -> String,
    multiLabel: String,
    separator: String,
): LanguageBadgeDisplay? {
    if (!resolved.hasAnyInfo) return null
    val parts = buildList {
        if (resolved.isVerified) {
            if (resolved.audioLanguages.isNotEmpty()) {
                val codes = resolved.audioLanguages.joinToString(", ") {
                    LanguageCodeNormalizer.displayCode(it)
                }
                add(audioTemplate(codes))
            }
            if (resolved.subtitleLanguages.isNotEmpty()) {
                val codes = resolved.subtitleLanguages.joinToString(", ") {
                    LanguageCodeNormalizer.displayCode(it)
                }
                add(subsTemplate(codes))
            }
        } else {
            when {
                resolved.audioLanguages.isNotEmpty() -> {
                    val codes = resolved.audioLanguages.joinToString(", ") {
                        LanguageCodeNormalizer.displayCode(it)
                    }
                    add(tagTemplate(codes))
                }

                resolved.isMultiAudio -> {
                    add(tagTemplate(multiLabel))
                }
            }
            when {
                resolved.subtitleLanguages.isNotEmpty() -> {
                    val codes = resolved.subtitleLanguages.joinToString(", ") {
                        LanguageCodeNormalizer.displayCode(it)
                    }
                    add(subsTemplate(codes))
                }

                resolved.isMultiSub -> {
                    add(subsTemplate(multiLabel))
                }
            }
        }
    }
    if (parts.isEmpty()) return null
    return LanguageBadgeDisplay(
        label = parts.joinToString(separator),
        verified = resolved.isVerified,
    )
}
