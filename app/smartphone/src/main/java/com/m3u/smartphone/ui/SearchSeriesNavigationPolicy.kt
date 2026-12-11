package com.m3u.smartphone.ui

import com.m3u.business.playlist.PlaylistNavigation

internal enum class SearchSeriesReturnState {
    IDLE,
    PENDING_SERIES_ROUTE,
    ON_SERIES_ROUTE,
}

internal data class SearchSeriesReturnTransition(
    val nextState: SearchSeriesReturnState,
    val shouldRestoreSearch: Boolean,
)

internal fun reduceSearchSeriesReturnState(
    currentState: SearchSeriesReturnState,
    currentRoute: String?,
    hasSearchQuery: Boolean,
    currentEntryId: String? = null,
    originEntryId: String? = null,
    seriesEntryId: String? = null,
): SearchSeriesReturnTransition = when (currentState) {
    SearchSeriesReturnState.IDLE -> SearchSeriesReturnTransition(
        nextState = SearchSeriesReturnState.IDLE,
        shouldRestoreSearch = false,
    )

    SearchSeriesReturnState.PENDING_SERIES_ROUTE -> {
        val arrivedAtNewSeriesEntry =
            currentRoute == PlaylistNavigation.PLAYLIST_SERIES_ROUTE &&
                (originEntryId == null || currentEntryId != originEntryId)
        if (arrivedAtNewSeriesEntry) {
            SearchSeriesReturnTransition(
                nextState = SearchSeriesReturnState.ON_SERIES_ROUTE,
                shouldRestoreSearch = false,
            )
        } else {
            SearchSeriesReturnTransition(
                nextState = SearchSeriesReturnState.PENDING_SERIES_ROUTE,
                shouldRestoreSearch = false,
            )
        }
    }

    SearchSeriesReturnState.ON_SERIES_ROUTE -> {
        val stayedOnSameSeriesEntry =
            currentRoute == PlaylistNavigation.PLAYLIST_SERIES_ROUTE &&
                (seriesEntryId == null || currentEntryId == seriesEntryId)
        if (stayedOnSameSeriesEntry) {
            SearchSeriesReturnTransition(
                nextState = SearchSeriesReturnState.ON_SERIES_ROUTE,
                shouldRestoreSearch = false,
            )
        } else {
            SearchSeriesReturnTransition(
                nextState = SearchSeriesReturnState.IDLE,
                shouldRestoreSearch = hasSearchQuery,
            )
        }
    }
}
