package com.m3u.smartphone.ui

import com.m3u.business.playlist.PlaylistNavigation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSeriesNavigationPolicyTest {
    @Test
    fun `back from search-opened series route restores search when query is intact`() {
        val pending = SearchSeriesReturnState.PENDING_SERIES_ROUTE

        val arrived = reduceSearchSeriesReturnState(
            currentState = pending,
            currentRoute = PlaylistNavigation.PLAYLIST_SERIES_ROUTE,
            hasSearchQuery = true,
        )
        assertEquals(SearchSeriesReturnState.ON_SERIES_ROUTE, arrived.nextState)
        assertFalse(arrived.shouldRestoreSearch)

        val returned = reduceSearchSeriesReturnState(
            currentState = arrived.nextState,
            currentRoute = "Foryou",
            hasSearchQuery = true,
        )
        assertEquals(SearchSeriesReturnState.IDLE, returned.nextState)
        assertTrue(returned.shouldRestoreSearch)
    }

    @Test
    fun `back from search-opened series route works from any starting tab and respects empty query`() {
        val returnedFromFavorite = reduceSearchSeriesReturnState(
            currentState = SearchSeriesReturnState.ON_SERIES_ROUTE,
            currentRoute = "Favorite",
            hasSearchQuery = true,
        )
        assertEquals(SearchSeriesReturnState.IDLE, returnedFromFavorite.nextState)
        assertTrue(returnedFromFavorite.shouldRestoreSearch)

        val returnedWithBlankQuery = reduceSearchSeriesReturnState(
            currentState = SearchSeriesReturnState.ON_SERIES_ROUTE,
            currentRoute = "Foryou",
            hasSearchQuery = false,
        )
        assertEquals(SearchSeriesReturnState.IDLE, returnedWithBlankQuery.nextState)
        assertFalse(returnedWithBlankQuery.shouldRestoreSearch)
    }

    @Test
    fun `normal playlist browsing never triggers search restoration on back`() {
        val arrived = reduceSearchSeriesReturnState(
            currentState = SearchSeriesReturnState.IDLE,
            currentRoute = PlaylistNavigation.PLAYLIST_ROUTE,
            hasSearchQuery = true,
        )
        assertEquals(SearchSeriesReturnState.IDLE, arrived.nextState)
        assertFalse(arrived.shouldRestoreSearch)

        val returned = reduceSearchSeriesReturnState(
            currentState = arrived.nextState,
            currentRoute = "Foryou",
            hasSearchQuery = true,
        )
        assertEquals(SearchSeriesReturnState.IDLE, returned.nextState)
        assertFalse(returned.shouldRestoreSearch)
    }

    @Test
    fun `pending state waits until series route is actually reached`() {
        val beforeNav = reduceSearchSeriesReturnState(
            currentState = SearchSeriesReturnState.PENDING_SERIES_ROUTE,
            currentRoute = "Foryou",
            hasSearchQuery = true,
        )
        assertEquals(SearchSeriesReturnState.PENDING_SERIES_ROUTE, beforeNav.nextState)
        assertFalse(beforeNav.shouldRestoreSearch)
    }

    @Test
    fun `reopening search while already on series route tracks distinct back-stack entry`() {
        val stillOnOrigin = reduceSearchSeriesReturnState(
            currentState = SearchSeriesReturnState.PENDING_SERIES_ROUTE,
            currentRoute = PlaylistNavigation.PLAYLIST_SERIES_ROUTE,
            hasSearchQuery = true,
            currentEntryId = "entry-1",
            originEntryId = "entry-1",
        )
        assertEquals(SearchSeriesReturnState.PENDING_SERIES_ROUTE, stillOnOrigin.nextState)
        assertFalse(stillOnOrigin.shouldRestoreSearch)

        val arrivedAtSecondSeries = reduceSearchSeriesReturnState(
            currentState = stillOnOrigin.nextState,
            currentRoute = PlaylistNavigation.PLAYLIST_SERIES_ROUTE,
            hasSearchQuery = true,
            currentEntryId = "entry-2",
            originEntryId = "entry-1",
        )
        assertEquals(SearchSeriesReturnState.ON_SERIES_ROUTE, arrivedAtSecondSeries.nextState)
        assertFalse(arrivedAtSecondSeries.shouldRestoreSearch)

        // Configuration recreation keeps the same entry ID and does not spuriously expand search.
        val afterConfigChange = reduceSearchSeriesReturnState(
            currentState = arrivedAtSecondSeries.nextState,
            currentRoute = PlaylistNavigation.PLAYLIST_SERIES_ROUTE,
            hasSearchQuery = true,
            currentEntryId = "entry-2",
            seriesEntryId = "entry-2",
        )
        assertEquals(SearchSeriesReturnState.ON_SERIES_ROUTE, afterConfigChange.nextState)
        assertFalse(afterConfigChange.shouldRestoreSearch)

        // Pressing back pops entry-2 back to entry-1 and restores search.
        val returnedToFirstSeries = reduceSearchSeriesReturnState(
            currentState = afterConfigChange.nextState,
            currentRoute = PlaylistNavigation.PLAYLIST_SERIES_ROUTE,
            hasSearchQuery = true,
            currentEntryId = "entry-1",
            seriesEntryId = "entry-2",
        )
        assertEquals(SearchSeriesReturnState.IDLE, returnedToFirstSeries.nextState)
        assertTrue(returnedToFirstSeries.shouldRestoreSearch)
    }
}
