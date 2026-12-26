package com.m3u.data.language

import java.util.Locale

data class ChannelLanguageHints(
    val audioLanguages: Set<String> = emptySet(),
    val subtitleLanguages: Set<String> = emptySet(),
    val isMultiAudio: Boolean = false,
    val isMultiSub: Boolean = false,
) {
    val hasAnySignal: Boolean
        get() = audioLanguages.isNotEmpty() ||
            subtitleLanguages.isNotEmpty() ||
            isMultiAudio ||
            isMultiSub
}

/**
 * Pure, platform-neutral parser that infers audio and subtitle language hints
 * from IPTV channel titles and categories (e.g., "EN - Action Movie",
 * "[ENG] Sci-Fi (MULTI-SUB)", "FR | Films 4K", "HINDI MOVIES").
 *
 * Short 2-letter codes are only recognized in structural tag positions
 * (brackets/parentheses, leading/trailing delimited tags, or paired with
 * SUB/DUB/AUDIO) to avoid false positives on ordinary words like "It", "In",
 * "Or", or "De".
 */
object ChannelLanguageParser {
    // Structural tag map (2-letter codes + IPTV country/region tags).
    // Note: in IPTV playlists, "UK" almost universally means United Kingdom (English).
    private val structuralTagToIso1: Map<String, String> = mapOf(
        "en" to "en",
        "eng" to "en",
        "uk" to "en",
        "us" to "en",
        "usa" to "en",
        "au" to "en",
        "aus" to "en",
        "nz" to "en",
        "ie" to "en",
        "ca" to "en",
        "es" to "es",
        "spa" to "es",
        "esp" to "es",
        "mx" to "es",
        "lat" to "es",
        "latam" to "es",
        "latino" to "es",
        "fr" to "fr",
        "fra" to "fr",
        "fre" to "fr",
        "qc" to "fr",
        "de" to "de",
        "deu" to "de",
        "ger" to "de",
        "it" to "it",
        "ita" to "it",
        "pt" to "pt",
        "por" to "pt",
        "br" to "pt",
        "bra" to "pt",
        "ar" to "ar",
        "ara" to "ar",
        "tr" to "tr",
        "tur" to "tr",
        "pl" to "pl",
        "pol" to "pl",
        "ru" to "ru",
        "rus" to "ru",
        "nl" to "nl",
        "nld" to "nl",
        "dut" to "nl",
        "hi" to "hi",
        "hin" to "hi",
        "in" to "hi",
        "ta" to "ta",
        "tam" to "ta",
        "te" to "te",
        "tel" to "te",
        "ja" to "ja",
        "jp" to "ja",
        "jpn" to "ja",
        "ko" to "ko",
        "kr" to "ko",
        "kor" to "ko",
        "zh" to "zh",
        "cn" to "zh",
        "chi" to "zh",
        "zho" to "zh",
        "sv" to "sv",
        "se" to "sv",
        "no" to "no",
        "da" to "da",
        "dk" to "da",
        "fi" to "fi",
        "gr" to "el",
        "el" to "el",
        "ro" to "ro",
        "hu" to "hu",
        "cz" to "cs",
        "cs" to "cs",
        "he" to "he",
        "il" to "he",
        "bg" to "bg",
        "hr" to "hr",
        "sr" to "sr",
        "sq" to "sq",
        "al" to "sq",
        "ua" to "uk",
        "fa" to "fa",
        "ir" to "fa",
        "ur" to "ur",
        "pk" to "ur",
        "bn" to "bn",
        "ml" to "ml",
        "kn" to "kn",
        "mr" to "mr",
        "pa" to "pa",
        "th" to "th",
        "vi" to "vi",
        "vn" to "vi",
        "id" to "id",
        "ph" to "tl",
    )

    // Unambiguous full words / 3-letter codes safe to match anywhere as standalone tokens.
    private val standaloneWordToIso1: Map<String, String> = mapOf(
        "eng" to "en",
        "english" to "en",
        "spa" to "es",
        "esp" to "es",
        "spanish" to "es",
        "espanol" to "es",
        "español" to "es",
        "castellano" to "es",
        "latino" to "es",
        "latam" to "es",
        "fra" to "fr",
        "fre" to "fr",
        "french" to "fr",
        "francais" to "fr",
        "français" to "fr",
        "deu" to "de",
        "ger" to "de",
        "german" to "de",
        "deutsch" to "de",
        "ita" to "it",
        "italian" to "it",
        "italiano" to "it",
        "por" to "pt",
        "portuguese" to "pt",
        "portugues" to "pt",
        "português" to "pt",
        "ara" to "ar",
        "arabic" to "ar",
        "tur" to "tr",
        "turkish" to "tr",
        "turkce" to "tr",
        "türkçe" to "tr",
        "pol" to "pl",
        "polish" to "pl",
        "polski" to "pl",
        "rus" to "ru",
        "russian" to "ru",
        "nld" to "nl",
        "dut" to "nl",
        "dutch" to "nl",
        "nederlands" to "nl",
        "hin" to "hi",
        "hindi" to "hi",
        "tam" to "ta",
        "tamil" to "ta",
        "tel" to "te",
        "telugu" to "te",
        "jpn" to "ja",
        "japanese" to "ja",
        "kor" to "ko",
        "korean" to "ko",
        "chi" to "zh",
        "zho" to "zh",
        "chinese" to "zh",
        "mandarin" to "zh",
        "cantonese" to "zh",
        "malayalam" to "ml",
        "kannada" to "kn",
        "marathi" to "mr",
        "punjabi" to "pa",
        "bengali" to "bn",
        "urdu" to "ur",
        "swedish" to "sv",
        "norwegian" to "no",
        "danish" to "da",
        "finnish" to "fi",
        "greek" to "el",
        "romanian" to "ro",
        "hungarian" to "hu",
        "czech" to "cs",
        "hebrew" to "he",
        "ukrainian" to "uk",
        "persian" to "fa",
        "farsi" to "fa",
        "thai" to "th",
        "vietnamese" to "vi",
        "indonesian" to "id",
        "tagalog" to "tl",
        "filipino" to "tl",
        "albanian" to "sq",
        "bulgarian" to "bg",
        "croatian" to "hr",
        "serbian" to "sr",
    )

    private val multiSubRegex = Regex(
        """(?i)(?:^|[\s\[\(\|\-:/•])multi[\s\-_]?subs?(?:$|[\s\]\)\|\-:/•])"""
    )
    private val multiAudioRegex = Regex(
        """(?i)(?:^|[\s\[\(\|\-:/•])(?:multi(?:[\s\-_]?audio|[\s\-_]?lang)?|dual[\s\-_]?audio)(?:$|[\s\]\)\|\-:/•])"""
    )

    // Matches explicit subtitle combos like "EN-SUB", "ENG SUBS", "SUB-EN", "SUBS: EN", "VOSTFR", "SUBESP"
    private val langBeforeSubRegex = Regex(
        """(?i)(?:^|[\s\[\(\|\-:/•])([a-z]{2,12})[\s\-_]?subs?(?:titled)?(?:$|[\s\]\)\|\-:/•])"""
    )
    private val subBeforeLangRegex = Regex(
        """(?i)(?:^|[\s\[\(\|\-:/•])subs?(?:titled)?[\s\-_:]+([a-z]{2,12})(?:$|[\s\]\)\|\-:/•])"""
    )
    private val vostRegex = Regex(
        """(?i)(?:^|[\s\[\(\|\-:/•])vost([a-z]{2,3})(?:$|[\s\]\)\|\-:/•])"""
    )
    private val subCompoundRegex = Regex(
        """(?i)(?:^|[\s\[\(\|\-:/•])sub(en|eng|es|esp|fr|fra|de|ger|it|ita|pt|por|ar|ara|tr|pl|ru|nl|hi|ta|te)(?:$|[\s\]\)\|\-:/•])"""
    )

    // Matches explicit audio/dub combos like "EN-DUB", "FR AUDIO", "HINDI DUBBED"
    private val langBeforeAudioRegex = Regex(
        """(?i)(?:^|[\s\[\(\|\-:/•])([a-z]{2,12})[\s\-_]+(?:audio|dub(?:bed)?)(?:$|[\s\]\)\|\-:/•])"""
    )

    // Bracketed or parenthesized blocks: [EN], [ENG], (FR), [US/UK], [EN-SUB]
    private val bracketedRegex = Regex("""[\[\(]([^\]\)]{1,32})[\]\)]""")

    // Leading prefix tags before separator: "EN - ...", "UK | ...", "US/UK: ...", "FR - ..."
    private val leadingPrefixRegex = Regex(
        """^\s*([A-Za-z]{2,10}(?:\s*/\s*[A-Za-z]{2,10})*)\s*[-–—|:•]\s*"""
    )

    // Trailing suffix tags after separator: "Movies - FR", "Series | EN"
    private val trailingSuffixRegex = Regex(
        """\s*[-–—|:•]\s*([A-Za-z]{2,10}(?:\s*/\s*[A-Za-z]{2,10})*)\s*$"""
    )

    // Standalone word tokens (letters including accented Latin)
    private val wordTokenRegex = Regex("""[\p{L}]+""")

    // Slash-separated tag groups like "US/UK" or "EN/FR"
    private val slashSplitter = Regex("""[\s/,+&]+""")

    fun parse(title: String, category: String): ChannelLanguageHints {
        val audio = linkedSetOf<String>()
        val subs = linkedSetOf<String>()
        var isMultiAudio = false
        var isMultiSub = false

        val inputs = listOf(title, category)
        for (raw in inputs) {
            if (raw.isBlank()) continue

            if (multiSubRegex.containsMatchIn(raw)) {
                isMultiSub = true
            }
            if (multiAudioRegex.containsMatchIn(raw)) {
                isMultiAudio = true
            }

            // 1. Explicit subtitle patterns (also collect ranges so we don't misread "EN-SUB" as audio)
            val subMatchedSpans = mutableListOf<IntRange>()

            langBeforeSubRegex.findAll(raw).forEach { match ->
                val token = match.groupValues[1].lowercase(Locale.ROOT)
                if (token == "multi") {
                    isMultiSub = true
                    subMatchedSpans += match.range
                } else {
                    resolveStructuralTag(token)?.let { lang ->
                        subs += lang
                        subMatchedSpans += match.range
                    }
                }
            }
            subBeforeLangRegex.findAll(raw).forEach { match ->
                val token = match.groupValues[1].lowercase(Locale.ROOT)
                resolveStructuralTag(token)?.let { lang ->
                    subs += lang
                    subMatchedSpans += match.range
                }
            }
            vostRegex.findAll(raw).forEach { match ->
                val token = match.groupValues[1].lowercase(Locale.ROOT)
                resolveStructuralTag(token)?.let { lang ->
                    subs += lang
                    subMatchedSpans += match.range
                }
            }
            subCompoundRegex.findAll(raw).forEach { match ->
                val token = match.groupValues[1].lowercase(Locale.ROOT)
                resolveStructuralTag(token)?.let { lang ->
                    subs += lang
                    subMatchedSpans += match.range
                }
            }

            // 2. Explicit audio / dub patterns
            langBeforeAudioRegex.findAll(raw).forEach { match ->
                val token = match.groupValues[1].lowercase(Locale.ROOT)
                if (token == "multi" || token == "dual") {
                    isMultiAudio = true
                } else {
                    resolveStructuralTag(token)?.let { lang ->
                        audio += lang
                    }
                }
            }

            // 3. Bracketed / parenthesized tags: [EN], [ENG], (FR), [US/UK], [MULTI]
            bracketedRegex.findAll(raw).forEach { match ->
                val inner = match.groupValues[1].trim()
                if (inner.isEmpty()) return@forEach
                val lowerInner = inner.lowercase(Locale.ROOT)
                if (lowerInner.contains("sub") || lowerInner.startsWith("vost")) {
                    return@forEach
                }
                if (lowerInner == "multi" || lowerInner == "multi-audio" || lowerInner == "dual audio") {
                    isMultiAudio = true
                    return@forEach
                }
                val tokens = inner.split(slashSplitter).filter { it.isNotBlank() }
                if (tokens.size <= 3) {
                    tokens.forEach { token ->
                        resolveStructuralTag(token)?.let { lang -> audio += lang }
                    }
                }
            }

            // 4. Leading prefix tag ("EN - ...", "UK | ...", "US/UK: ...")
            leadingPrefixRegex.find(raw)?.let { match ->
                if (!overlapsAny(match.range, subMatchedSpans)) {
                    val prefix = match.groupValues[1]
                    prefix.split(slashSplitter).forEach { token ->
                        resolveStructuralTag(token)?.let { lang -> audio += lang }
                    }
                }
            }

            // 5. Trailing suffix tag ("Movies - FR", "Series | EN")
            trailingSuffixRegex.find(raw)?.let { match ->
                if (!overlapsAny(match.range, subMatchedSpans)) {
                    val suffix = match.groupValues[1]
                    suffix.split(slashSplitter).forEach { token ->
                        resolveStructuralTag(token)?.let { lang -> audio += lang }
                    }
                }
            }

            // 6. Unambiguous standalone language words / 3-letter codes anywhere in title or category
            wordTokenRegex.findAll(raw).forEach { match ->
                if (overlapsAny(match.range, subMatchedSpans)) return@forEach
                val word = match.value.lowercase(Locale.ROOT)
                standaloneWordToIso1[word]?.let { lang -> audio += lang }
            }
        }

        return ChannelLanguageHints(
            audioLanguages = audio,
            subtitleLanguages = subs,
            isMultiAudio = isMultiAudio,
            isMultiSub = isMultiSub,
        )
    }

    private fun resolveStructuralTag(token: String): String? {
        val cleaned = token.trim().lowercase(Locale.ROOT)
        if (cleaned.isEmpty()) return null
        return structuralTagToIso1[cleaned] ?: standaloneWordToIso1[cleaned]
    }

    private fun overlapsAny(range: IntRange, spans: List<IntRange>): Boolean =
        spans.any { span -> range.first <= span.last && span.first <= range.last }
}
