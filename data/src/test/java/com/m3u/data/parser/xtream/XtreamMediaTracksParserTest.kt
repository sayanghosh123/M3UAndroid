package com.m3u.data.parser.xtream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XtreamMediaTracksParserTest {
    @Test
    fun `parses get_vod_info with object audio and array subtitles`() {
        val payload = """
            {
              "info": {
                "name": "Synthetic Movie",
                "unknown_provider_field": 12345,
                "audio": {
                  "codec_name": "aac",
                  "tags": {
                    "language": "eng"
                  }
                },
                "subtitles": [
                  { "tags": { "language": "eng" } },
                  { "tags": { "language": "spa" } },
                  { "tags": { "language": "und" } }
                ]
              }
            }
        """.trimIndent()

        val result = XtreamMediaTracksParser.parseVodInfo(payload)
        assertEquals(listOf("en"), result.audioLanguages)
        assertEquals(listOf("en", "es"), result.subtitleLanguages)
    }

    @Test
    fun `parses get_vod_info with array audio and ignores unknown keys`() {
        val payload = """
            {
              "info": {
                "audio": [
                  { "tags": { "language": "fre" } },
                  { "tags": { "language": "eng" } },
                  { "language": "und" }
                ]
              }
            }
        """.trimIndent()

        val result = XtreamMediaTracksParser.parseVodInfo(payload)
        assertEquals(listOf("en", "fr"), result.audioLanguages)
        assertEquals(emptyList<String>(), result.subtitleLanguages)
    }

    @Test
    fun `parses get_series_info from episodes and top-level info`() {
        val payload = """
            {
              "info": {
                "name": "Synthetic Series",
                "language": "Japanese"
              },
              "episodes": {
                "1": [
                  {
                    "id": "101",
                    "info": {
                      "audio": { "tags": { "language": "jpn" } },
                      "subtitles": [
                        { "tags": { "language": "eng" } }
                      ]
                    }
                  },
                  {
                    "id": "102",
                    "info": {
                      "audio": { "tags": { "language": "jpn" } },
                      "subtitles": [
                        { "tags": { "language": "eng" } },
                        { "tags": { "language": "fra" } }
                      ]
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val result = XtreamMediaTracksParser.parseSeriesInfo(payload)
        assertEquals(listOf("ja"), result.audioLanguages)
        assertEquals(listOf("en", "fr"), result.subtitleLanguages)
    }

    @Test
    fun `returns empty tracks safely on malformed or empty payloads`() {
        assertTrue(XtreamMediaTracksParser.parseVodInfo("").isEmpty)
        assertTrue(XtreamMediaTracksParser.parseVodInfo("{not valid json").isEmpty)
        assertTrue(XtreamMediaTracksParser.parseVodInfo("""{"info":{}}""").isEmpty)
        assertTrue(XtreamMediaTracksParser.parseSeriesInfo("""{"episodes":{}}""").isEmpty)
    }
}
