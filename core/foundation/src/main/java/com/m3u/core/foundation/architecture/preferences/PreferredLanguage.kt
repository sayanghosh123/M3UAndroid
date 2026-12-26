package com.m3u.core.foundation.architecture.preferences

import androidx.compose.runtime.Immutable
import java.util.Locale

@Immutable
data class LanguageOption(
    val code: String,
    val displayName: String,
    val nativeName: String,
)

object PreferredLanguage {
    const val DEFAULT_CODE = "en"

    val SUPPORTED: List<LanguageOption> = listOf(
        LanguageOption("en", "English", "English"),
        LanguageOption("es", "Spanish", "Español"),
        LanguageOption("fr", "French", "Français"),
        LanguageOption("de", "German", "Deutsch"),
        LanguageOption("hi", "Hindi", "हिन्दी"),
        LanguageOption("ar", "Arabic", "العربية"),
        LanguageOption("it", "Italian", "Italiano"),
        LanguageOption("pt", "Portuguese", "Português"),
        LanguageOption("ja", "Japanese", "日本語"),
        LanguageOption("ko", "Korean", "한국어"),
        LanguageOption("zh", "Chinese", "中文"),
        LanguageOption("ru", "Russian", "Русский"),
        LanguageOption("tr", "Turkish", "Türkçe"),
        LanguageOption("nl", "Dutch", "Nederlands"),
        LanguageOption("pl", "Polish", "Polski"),
        LanguageOption("ta", "Tamil", "தமிழ்"),
        LanguageOption("te", "Telugu", "తెలుగు"),
    )

    private val supportedByCode: Map<String, LanguageOption> =
        SUPPORTED.associateBy(LanguageOption::code)

    fun defaultCode(): String {
        val deviceLanguage = Locale.getDefault().language
            .lowercase(Locale.ROOT)
            .substringBefore('-')
            .substringBefore('_')
        return if (deviceLanguage in supportedByCode) deviceLanguage else DEFAULT_CODE
    }

    fun normalize(code: String?): String {
        val normalized = code
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.substringBefore('-')
            ?.substringBefore('_')
            .orEmpty()
        return if (normalized in supportedByCode) normalized else DEFAULT_CODE
    }

    fun optionFor(code: String?): LanguageOption =
        supportedByCode[normalize(code)] ?: SUPPORTED.first()
}
