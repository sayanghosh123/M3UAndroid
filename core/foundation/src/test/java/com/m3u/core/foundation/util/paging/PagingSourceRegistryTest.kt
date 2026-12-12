package com.m3u.core.foundation.util.paging

import androidx.paging.PagingConfig
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.PagingSource
import androidx.paging.PagingState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

class PagingSourceRegistryTest {
    @Test
    fun `track removes source automatically when invalidated externally`() {
        val registry = PagingSourceRegistry()
        val source = FakePagingSource(listOf("a"))

        registry.track(source)
        assertEquals(1, registry.activeCount())

        source.invalidate()
        assertEquals(0, registry.activeCount())
    }

    @Test
    fun `invalidateAll invalidates every active source and clears registry`() {
        val registry = PagingSourceRegistry()
        val first = FakePagingSource(listOf("a"))
        val second = FakePagingSource(listOf("b"))

        registry.track(first)
        registry.track(second)
        assertEquals(2, registry.activeCount())

        registry.invalidateAll()

        assertTrue(first.invalid)
        assertTrue(second.invalid)
        assertEquals(0, registry.activeCount())
    }

    @Test
    fun `trackedPagerFlow invalidates previous source when flatMapLatest switches and on cancellation`() = runBlocking {
        withTimeout(TEST_TIMEOUT_MILLIS) {
            val registry = PagingSourceRegistry()
            val created = mutableListOf<FakePagingSource>()
            val queryFlow = MutableStateFlow("first")
            val presenter = SilentPresenter()

            val collection = launch {
                queryFlow.flatMapLatest { query ->
                    trackedPagerFlow(
                        config = PagingConfig(pageSize = 10, enablePlaceholders = false),
                        registry = registry,
                        pagingSourceFactory = {
                            FakePagingSource(listOf(query)).also(created::add)
                        },
                    )
                }.collectLatest(presenter::collectFrom)
            }

            settle()
            assertEquals(1, created.size)
            assertFalse(created[0].invalid)

            queryFlow.value = "second"
            settle()
            assertTrue("previous query's PagingSource should be invalidated on switch", created[0].invalid)
            assertEquals(2, created.size)
            assertFalse(created[1].invalid)

            collection.cancel()
            settle()
            assertTrue("active PagingSource should be invalidated on flow cancellation", created[1].invalid)
            assertEquals(0, registry.activeCount())
        }
    }

    private suspend fun settle() = repeat(SETTLE_PASSES) { yield() }

    private class FakePagingSource(
        private val items: List<String>,
    ) : PagingSource<Int, String>() {
        override fun getRefreshKey(state: PagingState<Int, String>): Int? = null

        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, String> =
            LoadResult.Page(data = items, prevKey = null, nextKey = null)
    }

    private class SilentPresenter : PagingDataPresenter<String>(
        mainContext = EmptyCoroutineContext,
    ) {
        override suspend fun presentPagingDataEvent(event: PagingDataEvent<String>) = Unit
    }

    private companion object {
        const val TEST_TIMEOUT_MILLIS = 10_000L
        const val SETTLE_PASSES = 60
    }
}
