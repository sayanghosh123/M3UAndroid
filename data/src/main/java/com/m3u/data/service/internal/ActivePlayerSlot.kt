package com.m3u.data.service.internal

import kotlinx.coroutines.flow.MutableStateFlow

internal class ActivePlayerSlot<P : Any, L : Any, E : Any>(
    private val playerFlow: MutableStateFlow<P?>,
    private val removeListener: (P, L) -> Unit,
    private val stopPlayer: (P) -> Unit,
    private val releasePlayer: (P) -> Unit,
    private val releaseExtractor: (E) -> Unit,
) {
    private val lock = Any()
    private var activeListener: L? = null
    private var activeGeneration: Long? = null
    private var activeExtractor: E? = null

    fun prepare(
        generation: Long,
        runIfCurrent: (Long, () -> Unit) -> Boolean,
        createListener: (Long) -> L,
        createPlayer: (L) -> P,
        extractor: E,
        onPrepared: (P) -> Unit,
    ): P? {
        var result: P? = null
        var extractorAccepted = false
        try {
            runIfCurrent(generation) {
                synchronized(lock) {
                    if (playerFlow.value != null && activeGeneration != generation) {
                        releaseActiveLocked()
                    }
                    val preparedPlayer = playerFlow.value ?: run {
                        val listener = createListener(generation)
                        createPlayer(listener).also { createdPlayer ->
                            activeListener = listener
                            activeGeneration = generation
                            playerFlow.value = createdPlayer
                        }
                    }
                    if (activeGeneration == generation) {
                        val previousExtractor = activeExtractor
                        activeExtractor = extractor
                        extractorAccepted = true
                        if (previousExtractor != null && previousExtractor !== extractor) {
                            runCatching { releaseExtractor(previousExtractor) }
                        }
                        onPrepared(preparedPlayer)
                        result = preparedPlayer
                    }
                }
            }
        } finally {
            if (!extractorAccepted) {
                runCatching { releaseExtractor(extractor) }
            }
        }
        return result
    }

    fun releaseActive() {
        synchronized(lock) {
            releaseActiveLocked()
        }
    }

    fun playerForGeneration(generation: Long): P? = synchronized(lock) {
        playerFlow.value.takeIf { activeGeneration == generation }
    }

    private fun releaseActiveLocked() {
        val currentPlayer = playerFlow.value
        val currentListener = activeListener
        val currentExtractor = activeExtractor
        activeListener = null
        activeGeneration = null
        activeExtractor = null
        playerFlow.value = null

        var firstError: Throwable? = null
        if (currentPlayer != null) {
            if (currentListener != null) {
                runCatching { removeListener(currentPlayer, currentListener) }
                    .onFailure { if (firstError == null) firstError = it }
            }
            runCatching { stopPlayer(currentPlayer) }
                .onFailure { if (firstError == null) firstError = it }
            runCatching { releasePlayer(currentPlayer) }
                .onFailure { if (firstError == null) firstError = it }
        }
        if (currentExtractor != null) {
            runCatching { releaseExtractor(currentExtractor) }
                .onFailure { if (firstError == null) firstError = it }
        }
        firstError?.let { throw it }
    }
}
