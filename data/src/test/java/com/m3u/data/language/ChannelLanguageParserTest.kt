package com.m3u.data.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelLanguageParserTest {
    @Test
    fun `normalizer handles ISO-639-1, ISO-639-2, BCP-47, and full names`() {
        assertEquals("en", LanguageCodeNormalizer.normalize("en"))
        assertEquals("en", LanguageCodeNormalizer.normalize("ENG"))
        assertEquals("en", LanguageCodeNormalizer.normalize("en-US"))
        assertEquals("en", LanguageCodeNormalizer.normalize("English"))
        assertEquals("fr", LanguageCodeNormalizer.normalize("fre"))
        assertEquals("fr", LanguageCodeNormalizer.normalize("fra"))
        assertEquals("de", LanguageCodeNormalizer.normalize("ger"))
        assertEquals("de", LanguageCodeNormalizer.normalize("deu"))
        assertEquals("es", LanguageCodeNormalizer.normalize("spa"))
        assertEquals("hi", LanguageCodeNormalizer.normalize("hin"))
        assertEquals("hi", LanguageCodeNormalizer.normalize("Hindi"))
        assertEquals("pt", LanguageCodeNormalizer.normalize("pt_BR"))
        assertEquals("zh", LanguageCodeNormalizer.normalize("zho"))
        assertEquals("zh", LanguageCodeNormalizer.normalize("chi"))
        assertEquals("zh", LanguageCodeNormalizer.normalize("zh-Hans"))
        assertEquals("ja", LanguageCodeNormalizer.normalize("jpn"))
        assertEquals("ko", LanguageCodeNormalizer.normalize("kor"))
        assertEquals("ar", LanguageCodeNormalizer.normalize("ara"))
    }

    @Test
    fun `normalizer ignores undetermined and invalid tokens`() {
        assertNull(LanguageCodeNormalizer.normalize(null))
        assertNull(LanguageCodeNormalizer.normalize(""))
        assertNull(LanguageCodeNormalizer.normalize("und"))
        assertNull(LanguageCodeNormalizer.normalize("unk"))
        assertNull(LanguageCodeNormalizer.normalize("zxx"))
        assertNull(LanguageCodeNormalizer.normalize("mul"))
        assertNull(LanguageCodeNormalizer.normalize("unknown"))
    }

    @Test
    fun `parses prefix and bracketed audio language tags`() {
        val enPrefix = ChannelLanguageParser.parse(title = "EN - Space Odyssey", category = "Movies")
        assertEquals(setOf("en"), enPrefix.audioLanguages)
        assertTrue(enPrefix.subtitleLanguages.isEmpty())

        val ukPipe = ChannelLanguageParser.parse(title = "UK | Premier Sports", category = "Live")
        assertEquals(setOf("en"), ukPipe.audioLanguages)

        val frBracket = ChannelLanguageParser.parse(title = "[FR] Cinema Classique", category = "VOD")
        assertEquals(setOf("fr"), frBracket.audioLanguages)

        val hiCategory = ChannelLanguageParser.parse(title = "Action Hero", category = "HI | Bollywood")
        assertEquals(setOf("hi"), hiCategory.audioLanguages)
    }

    @Test
    fun `parses subtitle and multi-language tags`() {
        val enSub = ChannelLanguageParser.parse(
            title = "FR - Les Miserables [EN-SUB]",
            category = "Drama",
        )
        assertEquals(setOf("fr"), enSub.audioLanguages)
        assertEquals(setOf("en"), enSub.subtitleLanguages)
        assertFalse(enSub.isMultiAudio)
        assertFalse(enSub.isMultiSub)

        val multiSub = ChannelLanguageParser.parse(
            title = "JP - Samurai Chronicle (MULTI-SUB)",
            category = "Anime",
        )
        assertEquals(setOf("ja"), multiSub.audioLanguages)
        assertTrue(multiSub.isMultiSub)

        val multiAudio = ChannelLanguageParser.parse(
            title = "Blockbuster 4K [MULTI]",
            category = "Movies",
        )
        assertTrue(multiAudio.isMultiAudio)

        val subPrefix = ChannelLanguageParser.parse(
            title = "Korean Thriller [SUB-ES]",
            category = "Series",
        )
        assertEquals(setOf("ko"), subPrefix.audioLanguages)
        assertEquals(setOf("es"), subPrefix.subtitleLanguages)
    }

    @Test
    fun `avoids false positives on ordinary movie titles`() {
        val titles = listOf(
            "It Happened One Night",
            "No Country for Old Men",
            "A New Hope",
            "The Usual Suspects",
            "De Niro Retrospective",
            "In the Mood for Love",
            "He Said Hi Yesterday",
        )
        titles.forEach { title ->
            val hint = ChannelLanguageParser.parse(title = title, category = "Top Movies")
            assertFalse("Expected untagged for '$title', got $hint", hint.hasAnySignal)
        }
    }
}
