package com.m3u.data.language

import androidx.compose.runtime.Immutable
import com.m3u.data.database.model.Channel

enum class ChannelLanguageFilterMode {
    ALL,
    PREFERRED_AUDIO_OR_SUBS,
    PREFERRED_AUDIO_ONLY,
    PREFERRED_SUBS_ONLY,
}

enum class LanguageMatchStatus {
    MATCH,
    NON_MATCH,
    UNTAGGED,
}

enum class LanguageMetadataSource {
    VERIFIED_PLAYBACK,
    VERIFIED_XTREAM,
    INFERRED_TITLE_CATEGORY,
    NONE,
}

@Immutable
data class ResolvedChannelLanguage(
    val audioLanguages: List<String> = emptyList(),
    val subtitleLanguages: List<String> = emptyList(),
    val isMultiAudio: Boolean = false,
    val isMultiSub: Boolean = false,
    val source: LanguageMetadataSource = LanguageMetadataSource.NONE,
) {
    val isVerified: Boolean
        get() = source == LanguageMetadataSource.VERIFIED_PLAYBACK ||
            source == LanguageMetadataSource.VERIFIED_XTREAM

    val hasAnyInfo: Boolean
        get() = audioLanguages.isNotEmpty() ||
            subtitleLanguages.isNotEmpty() ||
            isMultiAudio ||
            isMultiSub

    fun evaluateMatch(
        preferredLanguage: String,
        mode: ChannelLanguageFilterMode,
    ): LanguageMatchStatus {
        if (mode == ChannelLanguageFilterMode.ALL) {
            return LanguageMatchStatus.MATCH
        }
        val target = LanguageCodeNormalizer.normalize(preferredLanguage) ?: "en"
        val hasPreferredAudio = target in audioLanguages || isMultiAudio
        val hasPreferredSub = target in subtitleLanguages || isMultiSub
        val hasAnyAudio = audioLanguages.isNotEmpty() || isMultiAudio
        val hasAnySub = subtitleLanguages.isNotEmpty() || isMultiSub

        return when (mode) {
            ChannelLanguageFilterMode.ALL -> LanguageMatchStatus.MATCH
            ChannelLanguageFilterMode.PREFERRED_AUDIO_OR_SUBS -> when {
                hasPreferredAudio || hasPreferredSub -> LanguageMatchStatus.MATCH
                hasAnyAudio || hasAnySub -> LanguageMatchStatus.NON_MATCH
                else -> LanguageMatchStatus.UNTAGGED
            }

            ChannelLanguageFilterMode.PREFERRED_AUDIO_ONLY -> when {
                hasPreferredAudio -> LanguageMatchStatus.MATCH
                hasAnyAudio -> LanguageMatchStatus.NON_MATCH
                else -> LanguageMatchStatus.UNTAGGED
            }

            ChannelLanguageFilterMode.PREFERRED_SUBS_ONLY -> when {
                hasPreferredSub -> LanguageMatchStatus.MATCH
                hasAnySub -> LanguageMatchStatus.NON_MATCH
                else -> LanguageMatchStatus.UNTAGGED
            }
        }
    }

    fun shouldInclude(
        preferredLanguage: String,
        mode: ChannelLanguageFilterMode,
        includeUntagged: Boolean,
    ): Boolean {
        if (mode == ChannelLanguageFilterMode.ALL) return true
        return when (evaluateMatch(preferredLanguage, mode)) {
            LanguageMatchStatus.MATCH -> true
            LanguageMatchStatus.UNTAGGED -> includeUntagged
            LanguageMatchStatus.NON_MATCH -> false
        }
    }

    companion object {
        fun resolve(
            channel: Channel,
            cachedAudioLanguages: List<String> = emptyList(),
            cachedSubtitleLanguages: List<String> = emptyList(),
            cachedSource: String? = null,
        ): ResolvedChannelLanguage = resolve(
            title = channel.title,
            category = channel.category,
            cachedAudioLanguages = cachedAudioLanguages,
            cachedSubtitleLanguages = cachedSubtitleLanguages,
            cachedSource = cachedSource,
        )

        fun resolve(
            title: String,
            category: String,
            cachedAudioLanguages: List<String> = emptyList(),
            cachedSubtitleLanguages: List<String> = emptyList(),
            cachedSource: String? = null,
        ): ResolvedChannelLanguage {
            val normalizedAudio = LanguageCodeNormalizer.normalizeAll(cachedAudioLanguages)
            val normalizedSubs = LanguageCodeNormalizer.normalizeAll(cachedSubtitleLanguages)
            val hasCachedTracks = normalizedAudio.isNotEmpty() || normalizedSubs.isNotEmpty()
            val hints = ChannelLanguageParser.parse(title = title, category = category)

            if (hasCachedTracks) {
                val resolvedSource = if (cachedSource == SOURCE_PLAYBACK) {
                    LanguageMetadataSource.VERIFIED_PLAYBACK
                } else {
                    LanguageMetadataSource.VERIFIED_XTREAM
                }
                return ResolvedChannelLanguage(
                    audioLanguages = normalizedAudio,
                    subtitleLanguages = normalizedSubs,
                    isMultiAudio = false,
                    isMultiSub = false,
                    source = resolvedSource,
                )
            }

            if (hints.hasAnySignal) {
                return ResolvedChannelLanguage(
                    audioLanguages = hints.audioLanguages.sorted(),
                    subtitleLanguages = hints.subtitleLanguages.sorted(),
                    isMultiAudio = hints.isMultiAudio,
                    isMultiSub = hints.isMultiSub,
                    source = LanguageMetadataSource.INFERRED_TITLE_CATEGORY,
                )
            }

            return ResolvedChannelLanguage()
        }

        const val SOURCE_PLAYBACK = "PLAYBACK"
        const val SOURCE_XTREAM_INFO = "XTREAM_INFO"
    }
}
