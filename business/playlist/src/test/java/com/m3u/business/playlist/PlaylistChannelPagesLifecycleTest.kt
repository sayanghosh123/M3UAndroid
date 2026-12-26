package com.m3u.business.playlist

import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.m3u.core.foundation.util.paging.PagingSourceRegistry
import com.m3u.core.foundation.wrapper.Sort
import com.m3u.data.database.model.Channel
import com.m3u.data.repository.channel.ChannelRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import kotlin.coroutines.EmptyCoroutineContext

class PlaylistChannelPagesLifecycleTest {
    @Test
    fun `cancelling batch scope and invalidating batch registry invalidates category paging sources`() = runBlocking {
        withTimeout(TEST_TIMEOUT_MILLIS) {
            val createdSources = mutableListOf<FakeChannelPagingSource>()
            val channelRepository = fakeChannelRepository(createdSources)
            val cacheScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
            val batchRegistry = PagingSourceRegistry()
            val viewModelRegistry = PagingSourceRegistry()

            val pages = createPlaylistChannelPages(
                channelRepository = channelRepository,
                parameters = PlaylistViewModel.ChannelParameters(
                    playlistUrl = "https://example.invalid/playlist.m3u",
                    hiddenCategories = emptyList(),
                    query = "",
                    sort = Sort.UNSPECIFIED,
                    kind = null,
                    categories = listOf("News", "Sports"),
                ),
                cacheScope = cacheScope,
                batchRegistry = batchRegistry,
                viewModelRegistry = viewModelRegistry,
            )

            val newsPresenter = SilentChannelPresenter()
            val job = launch {
                pages.getValue("News").collectLatest(newsPresenter::collectFrom)
            }

            settle()
            assertEquals(1, createdSources.size)
            assertFalse(createdSources[0].invalid)

            // Simulate ChannelParameters changing: old batch scope is cancelled and invalidated.
            cacheScope.cancel()
            batchRegistry.invalidateAll()
            job.cancel()
            settle()

            assertTrue(
                "category PagingSource must invalidate when channelPages batch is replaced",
                createdSources[0].invalid,
            )
        }
    }

    @Test
    fun `viewModel registry invalidates search paging sources on clear`() = runBlocking {
        withTimeout(TEST_TIMEOUT_MILLIS) {
            val createdSources = mutableListOf<FakeChannelPagingSource>()
            val channelRepository = fakeChannelRepository(createdSources)
            val cacheScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
            val batchRegistry = PagingSourceRegistry()
            val viewModelRegistry = PagingSourceRegistry()

            val pages = createPlaylistChannelPages(
                channelRepository = channelRepository,
                parameters = PlaylistViewModel.ChannelParameters(
                    playlistUrl = "https://example.invalid/playlist.m3u",
                    hiddenCategories = emptyList(),
                    query = "test",
                    sort = Sort.UNSPECIFIED,
                    kind = null,
                    categories = listOf("__global_search__"),
                ),
                cacheScope = cacheScope,
                batchRegistry = batchRegistry,
                viewModelRegistry = viewModelRegistry,
            )

            val presenter = SilentChannelPresenter()
            val job = launch {
                pages.values.first().collectLatest(presenter::collectFrom)
            }

            settle()
            assertEquals(1, createdSources.size)
            assertFalse(createdSources[0].invalid)

            viewModelRegistry.invalidateAll()
            cacheScope.cancel()
            job.cancel()
            settle()

            assertTrue(
                "search PagingSource must invalidate on ViewModel clear",
                createdSources[0].invalid,
            )
        }
    }

    @Test
    fun `createPlaylistChannelPages flows do not capture PlaylistViewModel`() {
        val channelRepository = fakeChannelRepository(mutableListOf())
        val cacheScope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        val pages = createPlaylistChannelPages(
            channelRepository = channelRepository,
            parameters = PlaylistViewModel.ChannelParameters(
                playlistUrl = "https://example.invalid/playlist.m3u",
                hiddenCategories = emptyList(),
                query = "",
                sort = Sort.UNSPECIFIED,
                kind = null,
                categories = listOf("News"),
            ),
            cacheScope = cacheScope,
            batchRegistry = PagingSourceRegistry(),
            viewModelRegistry = PagingSourceRegistry(),
        )

        val flow = pages.getValue("News")
        val hasViewModelField = flow.javaClass.declaredFields.any { field ->
            field.type == PlaylistViewModel::class.java
        }
        assertFalse("Pager flow must not capture PlaylistViewModel", hasViewModelField)
        cacheScope.cancel()
    }

    private fun fakeChannelRepository(
        createdSources: MutableList<FakeChannelPagingSource>,
    ): ChannelRepository = Proxy.newProxyInstance(
        ChannelRepository::class.java.classLoader,
        arrayOf(ChannelRepository::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "pagingAllByPlaylistUrl", "searchByPlaylist", "search", "pagingAll", "pagingAllFavorite" -> {
                FakeChannelPagingSource().also(createdSources::add)
            }

            else -> error("Unexpected ChannelRepository call in test: ${method.name}")
        }
    } as ChannelRepository

    private suspend fun settle() = repeat(SETTLE_PASSES) { yield() }

    private class FakeChannelPagingSource : PagingSource<Int, Channel>() {
        override fun getRefreshKey(state: PagingState<Int, Channel>): Int? = null

        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Channel> =
            LoadResult.Page(
                data = listOf(
                    Channel(
                        id = 1,
                        url = "https://example.invalid/stream.m3u8",
                        category = "News",
                        title = "Sample Channel",
                        cover = null,
                        playlistUrl = "https://example.invalid/playlist.m3u",
                    )
                ),
                prevKey = null,
                nextKey = null,
            )
    }

    private class SilentChannelPresenter : PagingDataPresenter<Channel>(
        mainContext = EmptyCoroutineContext,
    ) {
        override suspend fun presentPagingDataEvent(event: PagingDataEvent<Channel>) = Unit
    }

    private companion object {
        const val TEST_TIMEOUT_MILLIS = 10_000L
        const val SETTLE_PASSES = 60
    }
}
