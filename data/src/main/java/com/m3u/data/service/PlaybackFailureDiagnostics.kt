package com.m3u.data.service

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import com.m3u.data.service.internal.PlaybackResilience
import com.m3u.data.telemetry.CredentialRedactor
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

enum class PlaybackFailureSource {
    DIRECT_PLAYBACK,
    CAST_PROBE,
    CAST_RELAY,
    CAST_RECEIVER,
}

enum class PlaybackFailureCategory {
    UPSTREAM_HTTP_CLIENT_ERROR,
    UPSTREAM_HTTP_SERVER_ERROR,
    UPSTREAM_HTTP_NONSTANDARD,
    NETWORK_TIMEOUT,
    CONNECTION_ABORTED,
    NETWORK_UNREACHABLE,
    UNSUPPORTED_FORMAT,
    DECODER_FAILURE,
    BEHIND_LIVE_WINDOW,
    OTHER,
}

data class ClassifiedPlaybackFailure(
    val source: PlaybackFailureSource,
    val category: PlaybackFailureCategory,
    val httpStatusCode: Int? = null,
    val playerErrorCode: Int? = null,
    val isRetryable: Boolean = false,
    val sanitizedSummary: String,
)

data class PlaybackFailureCounts(
    val directPlaybackCount: Int = 0,
    val castProbeCount: Int = 0,
    val castRelayCount: Int = 0,
    val castReceiverCount: Int = 0,
    val bySourceAndCategory: Map<Pair<PlaybackFailureSource, PlaybackFailureCategory>, Int> = emptyMap(),
) {
    val totalCastCount: Int
        get() = castProbeCount + castRelayCount + castReceiverCount
}

/**
 * Thread-safe incident counter that tracks direct playback and Cast failures separately.
 * Each recorded failure counts as exactly one incident regardless of stack-trace length.
 */
@Singleton
class PlaybackFailureCounter @Inject constructor() {
    private val bySource = ConcurrentHashMap<PlaybackFailureSource, AtomicInteger>()
    private val bySourceAndCategory =
        ConcurrentHashMap<Pair<PlaybackFailureSource, PlaybackFailureCategory>, AtomicInteger>()

    fun record(failure: ClassifiedPlaybackFailure): ClassifiedPlaybackFailure {
        bySource.computeIfAbsent(failure.source) { AtomicInteger(0) }.incrementAndGet()
        bySourceAndCategory
            .computeIfAbsent(failure.source to failure.category) { AtomicInteger(0) }
            .incrementAndGet()
        return failure
    }

    fun snapshot(): PlaybackFailureCounts = PlaybackFailureCounts(
        directPlaybackCount = bySource[PlaybackFailureSource.DIRECT_PLAYBACK]?.get() ?: 0,
        castProbeCount = bySource[PlaybackFailureSource.CAST_PROBE]?.get() ?: 0,
        castRelayCount = bySource[PlaybackFailureSource.CAST_RELAY]?.get() ?: 0,
        castReceiverCount = bySource[PlaybackFailureSource.CAST_RECEIVER]?.get() ?: 0,
        bySourceAndCategory = bySourceAndCategory.mapValues { (_, count) -> count.get() },
    )

    fun reset() {
        bySource.clear()
        bySourceAndCategory.clear()
    }
}

object PlaybackFailureClassifier {
    private val FULL_STREAM_URL_REGEX = Regex(
        """(?i)\b(?:https?|rtmps?|rtsp|udp)://[^\s"'<>)\]}]+"""
    )

    /**
     * Strips full stream URLs (scheme, host, port, path, query, fragment, and pipe-delimited Kodi
     * options) as well as IPv4 addresses, credentials, headers, and tokens from diagnostic strings.
     */
    fun redactStreamDiagnostics(raw: String): String {
        if (raw.isEmpty()) return raw
        val withoutUrls = FULL_STREAM_URL_REGEX.replace(raw, "[REDACTED_URL]")
        return CredentialRedactor.redact(withoutUrls)
    }

    fun classifyDirectPlayback(exception: PlaybackException): ClassifiedPlaybackFailure {
        val httpStatus = PlaybackResilience.extractHttpResponseCode(exception)
        return classifyThrowable(
            source = PlaybackFailureSource.DIRECT_PLAYBACK,
            throwable = exception,
            httpStatusCode = httpStatus,
            playerErrorCode = exception.errorCode,
        )
    }

    fun classifyHttpStatus(
        source: PlaybackFailureSource,
        statusCode: Int,
        detail: String? = null,
    ): ClassifiedPlaybackFailure {
        val category = when {
            statusCode < 100 || statusCode >= 600 -> PlaybackFailureCategory.UPSTREAM_HTTP_NONSTANDARD
            statusCode in 400..499 -> PlaybackFailureCategory.UPSTREAM_HTTP_CLIENT_ERROR
            statusCode in 500..599 -> PlaybackFailureCategory.UPSTREAM_HTTP_SERVER_ERROR
            else -> PlaybackFailureCategory.OTHER
        }
        val retryable = statusCode in TRANSIENT_HTTP_STATUS_CODES
        val redactedDetail = detail?.takeIf { it.isNotBlank() }?.let(::redactStreamDiagnostics)
        val summary = buildString {
            append("source=").append(source.name)
            append(" category=").append(category.name)
            append(" httpStatus=").append(statusCode)
            if (redactedDetail != null) {
                append(" detail=").append(redactedDetail)
            }
        }
        return ClassifiedPlaybackFailure(
            source = source,
            category = category,
            httpStatusCode = statusCode,
            playerErrorCode = null,
            isRetryable = retryable,
            sanitizedSummary = summary,
        )
    }

    fun classifyThrowable(
        source: PlaybackFailureSource,
        throwable: Throwable,
        httpStatusCode: Int? = null,
        playerErrorCode: Int? = null,
    ): ClassifiedPlaybackFailure {
        val causeChain = generateSequence(throwable) { it.cause }.toList()
        val resolvedHttpStatus = httpStatusCode
            ?: causeChain.filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()
                ?.responseCode

        val category = when {
            playerErrorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ->
                PlaybackFailureCategory.BEHIND_LIVE_WINDOW

            playerErrorCode != null && PlaybackResilience.isDecoderFailure(playerErrorCode) ->
                PlaybackFailureCategory.DECODER_FAILURE

            playerErrorCode in UNSUPPORTED_FORMAT_ERROR_CODES ->
                PlaybackFailureCategory.UNSUPPORTED_FORMAT

            resolvedHttpStatus != null -> when {
                resolvedHttpStatus < 100 || resolvedHttpStatus >= 600 ->
                    PlaybackFailureCategory.UPSTREAM_HTTP_NONSTANDARD

                resolvedHttpStatus in 400..499 ->
                    PlaybackFailureCategory.UPSTREAM_HTTP_CLIENT_ERROR

                resolvedHttpStatus in 500..599 ->
                    PlaybackFailureCategory.UPSTREAM_HTTP_SERVER_ERROR

                else -> PlaybackFailureCategory.OTHER
            }

            isTimeoutFailure(causeChain, playerErrorCode) ->
                PlaybackFailureCategory.NETWORK_TIMEOUT

            isAbortedConnectionFailure(causeChain) ->
                PlaybackFailureCategory.CONNECTION_ABORTED

            isUnreachableFailure(causeChain, playerErrorCode) ->
                PlaybackFailureCategory.NETWORK_UNREACHABLE

            else -> PlaybackFailureCategory.OTHER
        }

        val retryable = when {
            playerErrorCode != null -> PlaybackResilience.isTransientPlaybackError(
                errorCode = playerErrorCode,
                httpResponseCode = resolvedHttpStatus,
            )

            resolvedHttpStatus != null -> resolvedHttpStatus in TRANSIENT_HTTP_STATUS_CODES
            else -> category == PlaybackFailureCategory.NETWORK_TIMEOUT ||
                category == PlaybackFailureCategory.CONNECTION_ABORTED ||
                category == PlaybackFailureCategory.NETWORK_UNREACHABLE
        }

        val rootCause = causeChain.last()
        val redactedMessage = rootCause.message
            ?.lineSequence()
            ?.firstOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let(::redactStreamDiagnostics)

        val summary = buildString {
            append("source=").append(source.name)
            append(" category=").append(category.name)
            resolvedHttpStatus?.let { append(" httpStatus=").append(it) }
            playerErrorCode?.let {
                append(" playerError=").append(PlaybackException.getErrorCodeName(it))
            }
            append(" cause=").append(rootCause::class.java.simpleName)
            if (redactedMessage != null) {
                append(" detail=").append(redactedMessage)
            }
        }

        return ClassifiedPlaybackFailure(
            source = source,
            category = category,
            httpStatusCode = resolvedHttpStatus,
            playerErrorCode = playerErrorCode,
            isRetryable = retryable,
            sanitizedSummary = summary,
        )
    }

    private fun isTimeoutFailure(
        causeChain: List<Throwable>,
        playerErrorCode: Int?,
    ): Boolean {
        if (playerErrorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            playerErrorCode == PlaybackException.ERROR_CODE_TIMEOUT
        ) {
            return true
        }
        return causeChain.any { cause ->
            cause is SocketTimeoutException ||
                (cause is InterruptedIOException &&
                    cause.message.orEmpty().lowercase(Locale.ROOT).contains("timeout")) ||
                cause.message.orEmpty().lowercase(Locale.ROOT).let { msg ->
                    "timed out" in msg || "timeout" in msg
                }
        }
    }

    private fun isAbortedConnectionFailure(causeChain: List<Throwable>): Boolean =
        causeChain.any { cause ->
            cause is EOFException ||
                cause is SocketException ||
                cause::class.java.simpleName.equals("StreamResetException", ignoreCase = true) ||
                cause.message.orEmpty().lowercase(Locale.ROOT).let { msg ->
                    "unexpected end of stream" in msg ||
                        "connection reset" in msg ||
                        "connection abort" in msg ||
                        "broken pipe" in msg ||
                        "stream was reset" in msg ||
                        "socket closed" in msg
                }
        }

    private fun isUnreachableFailure(
        causeChain: List<Throwable>,
        playerErrorCode: Int?,
    ): Boolean {
        if (playerErrorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED) {
            return true
        }
        return causeChain.any { cause ->
            cause is UnknownHostException || cause is ConnectException
        }
    }

    private val TRANSIENT_HTTP_STATUS_CODES = setOf(
        408, 425, 429, 500, 502, 503, 504, 520, 521, 522, 523, 524,
    )

    private val UNSUPPORTED_FORMAT_ERROR_CODES = setOf(
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    )
}
