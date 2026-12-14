package com.m3u.data.language

import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.ChannelMediaTracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelLanguageMetadataTest {
    private fun channel(title: String, category: String = "Movies") = Channel(
        url = "https://example.invalid/stream/${title.hashCode()}",
        category = category,
        title = title,
        cover = null,
        playlistUrl = "https://example.invalid/playlist.m3u",
    )

    @Test
    fun `default ALL filter never hides any item`() {
        val items = listOf(
            ResolvedChannelLanguage.resolve(channel("EN - Action")),
            ResolvedChannelLanguage.resolve(channel("FR - Comedie")),
            ResolvedChannelLanguage.resolve(channel("Untitled Mystery")),
            ResolvedChannelLanguage.resolve(
                channel = channel("DE - Film"),
                cachedAudioLanguages = listOf("de"),
                cachedSubtitleLanguages = listOf("de"),
                cachedSource = ChannelMediaTracks.SOURCE_PLAYBACK,
            ),
        )

        items.forEach { resolved ->
            assertTrue(
                resolved.shouldInclude(
                    preferredLanguage = "en",
                    mode = ChannelLanguageFilterMode.ALL,
                    includeUntagged = false,
                )
            )
        }
    }

    @Test
    fun `verified cached tracks override conflicting title hints`() {
        val resolved = ResolvedChannelLanguage.resolve(
            channel = channel("FR - World Cinema"),
            cachedAudioLanguages = listOf("fr"),
            cachedSubtitleLanguages = listOf("en", "es"),
            cachedSource = ChannelMediaTracks.SOURCE_PLAYBACK,
        )

        assertTrue(resolved.isVerified)
        assertEquals(LanguageMetadataSource.VERIFIED_PLAYBACK, resolved.source)
        assertEquals(listOf("fr"), resolved.audioLanguages)
        assertEquals(listOf("en", "es"), resolved.subtitleLanguages)
        assertTrue(
            resolved.shouldInclude(
                preferredLanguage = "en",
                mode = ChannelLanguageFilterMode.PREFERRED_AUDIO_OR_SUBS,
                includeUntagged = false,
            )
        )
        assertFalse(
            resolved.shouldInclude(
                preferredLanguage = "en",
                mode = ChannelLanguageFilterMode.PREFERRED_AUDIO_ONLY,
                includeUntagged = false,
            )
        )
        assertTrue(
            resolved.shouldInclude(
                preferredLanguage = "en",
                mode = ChannelLanguageFilterMode.PREFERRED_SUBS_ONLY,
                includeUntagged = false,
            )
        )
    }

    @Test
    fun `verified multi-track non-matching languages do not falsely match preferred`() {
        val resolved = ResolvedChannelLanguage.resolve(
            channel = channel("European Drama"),
            cachedAudioLanguages = listOf("fr", "de"),
            cachedSubtitleLanguages = listOf("it", "es"),
            cachedSource = ChannelMediaTracks.SOURCE_XTREAM_INFO,
        )

        assertFalse(resolved.isMultiAudio)
        assertFalse(resolved.isMultiSub)
        assertEquals(
            LanguageMatchStatus.NON_MATCH,
            resolved.evaluateMatch("en", ChannelLanguageFilterMode.PREFERRED_AUDIO_OR_SUBS),
        )
        assertFalse(
            resolved.shouldInclude(
                preferredLanguage = "en",
                mode = ChannelLanguageFilterMode.PREFERRED_AUDIO_OR_SUBS,
                includeUntagged = true,
            )
        )
        // But it DOES match when user's preferred language is Spanish or French
        assertTrue(
            resolved.shouldInclude(
                preferredLanguage = "es",
                mode = ChannelLanguageFilterMode.PREFERRED_SUBS_ONLY,
                includeUntagged = false,
            )
        )
        assertTrue(
            resolved.shouldInclude(
                preferredLanguage = "fr",
                mode = ChannelLanguageFilterMode.PREFERRED_AUDIO_ONLY,
                includeUntagged = false,
            )
        )
    }

    @Test
    fun `includeUntagged toggle controls untagged visibility while keeping non-matches excluded`() {
        val untagged = ResolvedChannelLanguage.resolve(channel("Mystery Film"))
        val nonMatch = ResolvedChannelLanguage.resolve(channel("FR - Comedie"))
        val match = ResolvedChannelLanguage.resolve(channel("EN - Thriller"))

        assertEquals(
            LanguageMatchStatus.UNTAGGED,
            untagged.evaluateMatch("en", ChannelLanguageFilterMode.PREFERRED_AUDIO_OR_SUBS),
        )
        assertFalse(
            untagged.shouldInclude(
                preferredLanguage = "en",
                mode = ChannelLanguageFilterMode.PREFERRED_AUDIO_OR_SUBS,
                includeUntagged = false,
            )
        )
        assertTrue(
            untagged.shouldInclude(
                preferredLanguage = "en",
                mode = ChannelLanguageFilterMode.PREFERRED_AUDIO_OR_SUBS,
                includeUntagged = true,
            )
        )
        assertFalse(
            nonMatch.shouldInclude(
                preferredLanguage = "en",
                mode = ChannelLanguageFilterMode.PREFERRED_AUDIO_OR_SUBS,
                includeUntagged = true,
            )
        )
        assertTrue(
            match.shouldInclude(
                preferredLanguage = "en",
                mode = ChannelLanguageFilterMode.PREFERRED_AUDIO_OR_SUBS,
                includeUntagged = false,
            )
        )
    }

    @Test
    fun `works for any user-preferred language such as Hindi or Japanese`() {
        val hindiMovie = ResolvedChannelLanguage.resolve(channel("HI | Action Classic"))
        val animeWithHindiSub = ResolvedChannelLanguage.resolve(
            channel("JP - Mecha Show [HI-SUB]")
        )

        assertTrue(
            hindiMovie.shouldInclude("hi", ChannelLanguageFilterMode.PREFERRED_AUDIO_ONLY, false)
        )
        assertFalse(
            hindiMovie.shouldInclude("en", ChannelLanguageFilterMode.PREFERRED_AUDIO_OR_SUBS, false)
        )
        assertTrue(
            animeWithHindiSub.shouldInclude("hi", ChannelLanguageFilterMode.PREFERRED_SUBS_ONLY, false)
        )
        assertTrue(
            animeWithHindiSub.shouldInclude("ja", ChannelLanguageFilterMode.PREFERRED_AUDIO_ONLY, false)
        )
    }
}
