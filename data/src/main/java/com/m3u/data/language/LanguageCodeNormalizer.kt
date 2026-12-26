package com.m3u.data.language

import java.util.Locale

/**
 * Normalizes ISO 639-1, ISO 639-2/B/T, BCP-47 tags, and common language names
 * into canonical lowercase 2-letter ISO 639-1 codes (e.g., "en", "es", "fr").
 */
object LanguageCodeNormalizer {
    private val ignoredValues: Set<String> = setOf(
        "",
        "und",
        "unk",
        "unknown",
        "zxx",
        "mul",
        "qaa",
        "none",
        "null",
        "n/a",
        "na",
    )

    private val aliasToIso1: Map<String, String> = mapOf(
        // English
        "en" to "en",
        "eng" to "en",
        "english" to "en",
        // Spanish
        "es" to "es",
        "spa" to "es",
        "esp" to "es",
        "spanish" to "es",
        "espanol" to "es",
        "español" to "es",
        "castellano" to "es",
        "latino" to "es",
        "latam" to "es",
        // French
        "fr" to "fr",
        "fra" to "fr",
        "fre" to "fr",
        "french" to "fr",
        "francais" to "fr",
        "français" to "fr",
        // German
        "de" to "de",
        "deu" to "de",
        "ger" to "de",
        "german" to "de",
        "deutsch" to "de",
        // Hindi
        "hi" to "hi",
        "hin" to "hi",
        "hindi" to "hi",
        // Arabic
        "ar" to "ar",
        "ara" to "ar",
        "arabic" to "ar",
        // Italian
        "it" to "it",
        "ita" to "it",
        "italian" to "it",
        "italiano" to "it",
        // Portuguese
        "pt" to "pt",
        "por" to "pt",
        "portuguese" to "pt",
        "portugues" to "pt",
        "português" to "pt",
        // Japanese
        "ja" to "ja",
        "jpn" to "ja",
        "jp" to "ja",
        "japanese" to "ja",
        // Korean
        "ko" to "ko",
        "kor" to "ko",
        "kr" to "ko",
        "korean" to "ko",
        // Chinese
        "zh" to "zh",
        "zho" to "zh",
        "chi" to "zh",
        "chinese" to "zh",
        "mandarin" to "zh",
        "cantonese" to "zh",
        // Russian
        "ru" to "ru",
        "rus" to "ru",
        "russian" to "ru",
        // Turkish
        "tr" to "tr",
        "tur" to "tr",
        "turkish" to "tr",
        "turkce" to "tr",
        "türkçe" to "tr",
        // Dutch
        "nl" to "nl",
        "nld" to "nl",
        "dut" to "nl",
        "dutch" to "nl",
        "nederlands" to "nl",
        // Polish
        "pl" to "pl",
        "pol" to "pl",
        "polish" to "pl",
        "polski" to "pl",
        // Tamil
        "ta" to "ta",
        "tam" to "ta",
        "tamil" to "ta",
        // Telugu
        "te" to "te",
        "tel" to "te",
        "telugu" to "te",
        // Additional common stream languages
        "ml" to "ml",
        "mal" to "ml",
        "malayalam" to "ml",
        "kn" to "kn",
        "kan" to "kn",
        "kannada" to "kn",
        "mr" to "mr",
        "mar" to "mr",
        "marathi" to "mr",
        "pa" to "pa",
        "pan" to "pa",
        "punjabi" to "pa",
        "bn" to "bn",
        "ben" to "bn",
        "bengali" to "bn",
        "ur" to "ur",
        "urd" to "ur",
        "urdu" to "ur",
        "sv" to "sv",
        "swe" to "sv",
        "swedish" to "sv",
        "no" to "no",
        "nor" to "no",
        "nob" to "no",
        "nno" to "no",
        "norwegian" to "no",
        "da" to "da",
        "dan" to "da",
        "danish" to "da",
        "fi" to "fi",
        "fin" to "fi",
        "finnish" to "fi",
        "cs" to "cs",
        "ces" to "cs",
        "cze" to "cs",
        "czech" to "cs",
        "el" to "el",
        "ell" to "el",
        "gre" to "el",
        "greek" to "el",
        "he" to "he",
        "heb" to "he",
        "iw" to "he",
        "hebrew" to "he",
        "hu" to "hu",
        "hun" to "hu",
        "hungarian" to "hu",
        "ro" to "ro",
        "ron" to "ro",
        "rum" to "ro",
        "romanian" to "ro",
        "uk" to "uk",
        "ukr" to "uk",
        "ukrainian" to "uk",
        "th" to "th",
        "tha" to "th",
        "thai" to "th",
        "vi" to "vi",
        "vie" to "vi",
        "vietnamese" to "vi",
        "id" to "id",
        "ind" to "id",
        "indonesian" to "id",
        "ms" to "ms",
        "msa" to "ms",
        "may" to "ms",
        "malay" to "ms",
        "fa" to "fa",
        "fas" to "fa",
        "per" to "fa",
        "persian" to "fa",
        "farsi" to "fa",
        "tl" to "tl",
        "tgl" to "tl",
        "fil" to "tl",
        "tagalog" to "tl",
        "filipino" to "tl",
        "bg" to "bg",
        "bul" to "bg",
        "bulgarian" to "bg",
        "hr" to "hr",
        "hrv" to "hr",
        "croatian" to "hr",
        "sr" to "sr",
        "srp" to "sr",
        "serbian" to "sr",
        "sk" to "sk",
        "slk" to "sk",
        "slo" to "sk",
        "slovak" to "sk",
        "sl" to "sl",
        "slv" to "sl",
        "slovenian" to "sl",
        "sq" to "sq",
        "sqi" to "sq",
        "alb" to "sq",
        "albanian" to "sq",
        "ca" to "ca",
        "cat" to "ca",
        "catalan" to "ca",
    )

    fun normalize(raw: String?): String? {
        val cleaned = raw
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?: return null
        if (cleaned in ignoredValues) return null

        aliasToIso1[cleaned]?.let { return it }

        // Handle BCP-47 tags like "en-US", "pt_BR", "zh-Hans-CN", "eng-US"
        val primary = cleaned
            .substringBefore('-')
            .substringBefore('_')
            .substringBefore(' ')
        if (primary in ignoredValues) return null
        return aliasToIso1[primary]
    }

    fun normalizeAll(rawValues: Collection<String?>): List<String> = rawValues
        .mapNotNull(::normalize)
        .distinct()
        .sorted()

    fun displayCode(code: String): String =
        (normalize(code) ?: code.trim()).uppercase(Locale.ROOT)
}
