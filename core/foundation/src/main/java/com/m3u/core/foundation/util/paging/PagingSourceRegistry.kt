package com.m3u.core.foundation.util.paging

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onCompletion
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Tracks active [PagingSource] instances so they can be invalidated when their owning
 * flow or ViewModel scope is cancelled, allowing Room's invalidation observer to complete.
 */
class PagingSourceRegistry {
    private val lock = Any()
    private val activeSources: MutableSet<PagingSource<*, *>> =
        Collections.newSetFromMap(IdentityHashMap())

    fun <K : Any, V : Any> track(source: PagingSource<K, V>): PagingSource<K, V> {
        if (source.invalid) return source
        synchronized(lock) {
            if (!source.invalid) {
                activeSources.add(source)
            }
        }
        source.registerInvalidatedCallback {
            synchronized(lock) {
                activeSources.remove(source)
            }
        }
        if (source.invalid) {
            synchronized(lock) {
                activeSources.remove(source)
            }
        }
        return source
    }

    fun invalidateAll() {
        val snapshot = synchronized(lock) {
            val copy = activeSources.toList()
            activeSources.clear()
            copy
        }
        snapshot.forEach { source ->
            if (!source.invalid) {
                source.invalidate()
            }
        }
    }

    internal fun activeCount(): Int = synchronized(lock) { activeSources.size }
}

/**
 * Builds a [Pager] flow that tracks every created [PagingSource] and invalidates all active
 * sources for this flow as soon as collection completes or is cancelled.
 *
 * Callers should pass a [pagingSourceFactory] that does not capture a ViewModel or Activity.
 */
fun <K : Any, V : Any> trackedPagerFlow(
    config: PagingConfig,
    registry: PagingSourceRegistry? = null,
    pagingSourceFactory: () -> PagingSource<K, V>,
): Flow<PagingData<V>> {
    val flowRegistry = PagingSourceRegistry()
    return Pager(
        config = config,
        pagingSourceFactory = {
            val source = pagingSourceFactory()
            flowRegistry.track(source)
            registry?.track(source)
            source
        },
    )
        .flow
        .onCompletion {
            flowRegistry.invalidateAll()
        }
}
