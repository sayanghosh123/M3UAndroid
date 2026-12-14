package com.m3u.data.parser.xtream

import com.m3u.data.language.LanguageCodeNormalizer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class XtreamDiscoveredTracks(
    val audioLanguages: List<String> = emptyList(),
    val subtitleLanguages: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = audioLanguages.isEmpty() && subtitleLanguages.isEmpty()
}

/**
 * Parses audio and subtitle language metadata from Xtream `get_vod_info` and
 * `get_series_info` JSON payloads. Uses lenient, unknown-key-tolerant parsing
 * because Xtream servers vary widely in whether `audio`/`subtitles` are objects,
 * arrays, strings, or omitted altogether.
 */
object XtreamMediaTracksParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val listSplitter = Regex("""[,;/|+]+""")

    fun parseVodInfo(rawJson: String): XtreamDiscoveredTracks {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() as? JsonObject
            ?: return XtreamDiscoveredTracks()
        val audio = linkedSetOf<String>()
        val subs = linkedSetOf<String>()

        (root["info"] as? JsonObject)?.let { info ->
            extractFromInfoObject(info, audio, subs)
        }
        (root["movie_data"] as? JsonObject)?.let { movieData ->
            extractFromInfoObject(movieData, audio, subs)
        }

        return XtreamDiscoveredTracks(
            audioLanguages = LanguageCodeNormalizer.normalizeAll(audio),
            subtitleLanguages = LanguageCodeNormalizer.normalizeAll(subs),
        )
    }

    fun parseSeriesInfo(rawJson: String): XtreamDiscoveredTracks {
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() as? JsonObject
            ?: return XtreamDiscoveredTracks()
        val audio = linkedSetOf<String>()
        val subs = linkedSetOf<String>()

        (root["info"] as? JsonObject)?.let { info ->
            extractFromInfoObject(info, audio, subs)
        }

        // Inspect up to the first 2 episodes for ffprobe audio/subtitle track metadata.
        val episodesElement = root["episodes"]
        val sampleEpisodes = collectSampleEpisodes(episodesElement, limit = 2)
        sampleEpisodes.forEach { episode ->
            (episode["info"] as? JsonObject)?.let { epInfo ->
                extractFromInfoObject(epInfo, audio, subs)
            }
        }

        return XtreamDiscoveredTracks(
            audioLanguages = LanguageCodeNormalizer.normalizeAll(audio),
            subtitleLanguages = LanguageCodeNormalizer.normalizeAll(subs),
        )
    }

    private fun collectSampleEpisodes(
        episodesElement: JsonElement?,
        limit: Int,
    ): List<JsonObject> {
        val result = mutableListOf<JsonObject>()
        when (episodesElement) {
            is JsonObject -> {
                for (seasonValue in episodesElement.values) {
                    val seasonArray = seasonValue as? JsonArray ?: continue
                    for (entry in seasonArray) {
                        val obj = entry as? JsonObject ?: continue
                        result += obj
                        if (result.size >= limit) return result
                    }
                }
            }

            is JsonArray -> {
                for (entry in episodesElement) {
                    val obj = entry as? JsonObject ?: continue
                    result += obj
                    if (result.size >= limit) return result
                }
            }

            else -> Unit
        }
        return result
    }

    private fun extractFromInfoObject(
        info: JsonObject,
        audio: MutableSet<String>,
        subs: MutableSet<String>,
    ) {
        extractLanguagesFromStreamElement(info["audio"], audio)
        extractLanguagesFromStreamElement(info["audio_tracks"], audio)
        extractLanguagesFromStreamElement(info["subtitles"], subs)
        extractLanguagesFromStreamElement(info["subtitle"], subs)
        extractLanguagesFromStreamElement(info["subtitle_tracks"], subs)

        // Fallback top-level `language` field on `info` (e.g. "English" or "English, Spanish")
        extractRawLanguageStrings(info["language"], audio)
    }

    private fun extractLanguagesFromStreamElement(
        element: JsonElement?,
        target: MutableSet<String>,
    ) {
        when (element) {
            is JsonObject -> {
                extractRawLanguageStrings(element["language"], target)
                extractRawLanguageStrings(element["lang"], target)
                (element["tags"] as? JsonObject)?.let { tags ->
                    extractRawLanguageStrings(tags["language"], target)
                    extractRawLanguageStrings(tags["lang"], target)
                    extractRawLanguageStrings(tags["LANGUAGE"], target)
                }
            }

            is JsonArray -> {
                element.forEach { item ->
                    extractLanguagesFromStreamElement(item, target)
                }
            }

            is JsonPrimitive -> {
                extractRawLanguageStrings(element, target)
            }

            null -> Unit
        }
    }

    private fun extractRawLanguageStrings(
        element: JsonElement?,
        target: MutableSet<String>,
    ) {
        val text = (element as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (text.isEmpty()) return
        text.split(listSplitter).forEach { part ->
            val trimmed = part.trim()
            if (trimmed.isNotEmpty()) {
                target += trimmed
            }
        }
    }
}
