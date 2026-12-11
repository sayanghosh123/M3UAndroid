package com.m3u.smartphone.ui.business.playlist.components

import com.m3u.core.foundation.architecture.preferences.VodPlaylistViewMode

internal enum class ChannelItemPresentation {
    POSTER,
    DESCRIPTIVE_LIST,
    STANDARD_ROW,
}

internal fun shouldShowVodViewModeToggle(
    isVodOrSeriesPlaylist: Boolean,
): Boolean = isVodOrSeriesPlaylist

internal fun resolveChannelItemPresentation(
    isVodOrSeriesPlaylist: Boolean,
    viewMode: VodPlaylistViewMode,
    noPictureMode: Boolean,
): ChannelItemPresentation = when {
    !isVodOrSeriesPlaylist -> ChannelItemPresentation.STANDARD_ROW
    viewMode == VodPlaylistViewMode.LIST -> ChannelItemPresentation.DESCRIPTIVE_LIST
    noPictureMode -> ChannelItemPresentation.STANDARD_ROW
    else -> ChannelItemPresentation.POSTER
}

internal fun resolveGalleryColumnCount(
    isVodOrSeriesPlaylist: Boolean,
    viewMode: VodPlaylistViewMode,
    rowCount: Int,
    noPictureMode: Boolean,
): Int {
    val safeRowCount = rowCount.coerceAtLeast(1)
    return when {
        isVodOrSeriesPlaylist && viewMode == VodPlaylistViewMode.LIST -> 1
        noPictureMode -> safeRowCount
        isVodOrSeriesPlaylist -> safeRowCount + 2
        else -> safeRowCount
    }
}

internal fun shouldShowDescriptiveListThumbnail(
    noPictureMode: Boolean,
    cover: Any?,
): Boolean {
    if (noPictureMode) return false
    return when (cover) {
        null -> false
        is String -> cover.isNotBlank()
        else -> true
    }
}

internal fun resolveDescriptiveListSupportingText(
    category: String,
    recentlyText: String?,
    programmeText: String?,
): String? {
    val parts = buildList {
        category.trim().takeIf { it.isNotEmpty() }?.let(::add)
        when {
            !recentlyText.isNullOrBlank() -> add(recentlyText.trim())
            !programmeText.isNullOrBlank() -> add(programmeText.trim())
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(separator = " · ")
}
