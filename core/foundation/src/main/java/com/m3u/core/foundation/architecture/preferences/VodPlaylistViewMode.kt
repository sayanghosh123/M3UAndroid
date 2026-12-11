package com.m3u.core.foundation.architecture.preferences

enum class VodPlaylistViewMode(val storageValue: String) {
    POSTERS("posters"),
    LIST("list"),
    ;

    companion object {
        fun fromStorageValue(value: String?): VodPlaylistViewMode =
            entries.firstOrNull { it.storageValue == value } ?: POSTERS
    }
}
