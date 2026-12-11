package com.m3u.business.playlist

import android.net.Uri
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.DataSource
import com.m3u.data.database.model.StreamKind
import com.m3u.data.parser.xtream.XtreamInput

const val PLAYLIST_ROUTE_PATH = "playlist_route"
const val PLAYLIST_SERIES_ROUTE_PATH = "playlist_series_route"

object PlaylistNavigation {
    const val TYPE_URL = "url"
    const val TYPE_CHANNEL_ID = "channel_id"
    const val INVALID_CHANNEL_ID = -1

    const val PLAYLIST_ROUTE =
        "$PLAYLIST_ROUTE_PATH/{$TYPE_URL}"

    const val PLAYLIST_SERIES_ROUTE =
        "$PLAYLIST_SERIES_ROUTE_PATH/{$TYPE_CHANNEL_ID}"

    internal fun createPlaylistRoute(url: String): String {
        return "$PLAYLIST_ROUTE_PATH/$url"
    }

    fun createSeriesRoute(channelId: Int): String {
        return "$PLAYLIST_SERIES_ROUTE_PATH/$channelId"
    }
}

fun Channel.shouldOpenSeriesEpisodes(): Boolean {
    val xtreamType = XtreamInput.decodeFromPlaylistUrlOrNull(playlistUrl)?.type
    val isXtreamSeriesPlaylist = xtreamType.equals(DataSource.Xtream.TYPE_SERIES, ignoreCase = true)
    if (!isXtreamSeriesPlaylist) return false
    return kind == StreamKind.SERIES || kind == StreamKind.LIVE
}

fun NavController.navigateToPlaylist(
    playlistUrl: String,
    navOptions: NavOptions? = null,
) {
    val encodedUrl = Uri.encode(playlistUrl)
    val route = PlaylistNavigation.createPlaylistRoute(encodedUrl)
    this.navigate(route, navOptions)
}

fun NavController.navigateToPlaylistSeries(
    channelId: Int,
    navOptions: NavOptions? = null,
) {
    val route = PlaylistNavigation.createSeriesRoute(channelId)
    this.navigate(route, navOptions)
}
