package com.m3u.data.cast

import com.m3u.data.api.OkhttpClient
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.Playlist
import com.m3u.data.database.model.isSeries
import com.m3u.data.database.model.isVod
import com.m3u.data.repository.provider.SubscriptionProviderRepository
import com.m3u.data.service.PlaybackFailureClassifier
import com.m3u.data.service.PlaybackFailureCounter
import com.m3u.data.service.PlaybackFailureSource
import com.m3u.data.service.internal.PlaybackResilience
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolves a [Channel] + [Playlist] into a Chromecast-ready [CastMediaPlan]:
 * 1. Cleans pipe-delimited Kodi headers and resolves provider sources when needed.
 * 2. Converts live MPEG-TS (`.ts` / `?output=ts`) URLs to HLS (`.m3u8`) endpoints when casting.
 * 3. Probes HTTP redirect chains and custom headers; if redirects or custom `User-Agent`/headers
 *    would block the Cast receiver, registers the stream on [CastHttpRelayServer].
 */
@Singleton
class CastStreamResolver internal constructor(
    baseOkHttpClient: OkHttpClient,
    private val relayServer: CastHttpRelayServer,
    private val subscriptionProviderRepository: SubscriptionProviderRepository?,
    private val fallbackUserAgent: String = PlaybackResilience.DEFAULT_USER_AGENT,
    private val failureCounter: PlaybackFailureCounter = PlaybackFailureCounter(),
    probeTimeoutSeconds: Long = 8L,
) {
    @Inject
    constructor(
        @OkhttpClient(false) okHttpClient: OkHttpClient,
        relayServer: CastHttpRelayServer,
        subscriptionProviderRepository: SubscriptionProviderRepository,
        failureCounter: PlaybackFailureCounter,
    ) : this(
        baseOkHttpClient = okHttpClient,
        relayServer = relayServer,
        subscriptionProviderRepository = subscriptionProviderRepository,
        fallbackUserAgent = PlaybackResilience.DEFAULT_USER_AGENT,
        failureCounter = failureCounter,
    )

    private val timber = Timber.tag("CastStreamResolver")

    private val probeClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(probeTimeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(probeTimeoutSeconds, TimeUnit.SECONDS)
        .build()

    private data class ProbeResult(
        val finalUrl: String,
        val contentType: String?,
        val statusCode: Int,
        val redirectCount: Int,
    )

    private data class ProbeAttempt(
        val result: ProbeResult? = null,
        val error: Throwable? = null,
    )

    suspend fun resolveForCast(
        channel: Channel,
        playlist: Playlist?,
    ): Result<CastMediaPlan> = withContext(Dispatchers.IO) {
        val isLive = playlist?.let { !it.isVod && !it.isSeries } ?: true
        val providerSource = if (channel.url == Channel.URL_DYNAMIC) {
            runCatching { subscriptionProviderRepository?.resolvePlayback(channel.id) }.getOrNull()
        } else {
            null
        }
        val rawUrl = providerSource?.url
            ?: channel.url.takeUnless { it == Channel.URL_DYNAMIC }
            ?: return@withContext Result.failure(IllegalArgumentException("Unsupported dynamic stream URL"))

        val kodi = PlaybackResilience.parseKodiUrl(rawUrl)
        val cleanUrl = kodi.cleanUrl
        if (!cleanUrl.startsWith("http://", ignoreCase = true) &&
            !cleanUrl.startsWith("https://", ignoreCase = true)
        ) {
            return@withContext Result.failure(IllegalArgumentException("Non-HTTP stream URL"))
        }

        val resolvedHeaders = PlaybackResilience.resolvePlaybackHeaders(
            kodi = kodi,
            playlistUserAgent = playlist?.userAgent,
            providerHeaders = providerSource?.headers.orEmpty(),
            fallbackUserAgent = fallbackUserAgent,
        )
        val requiresHeaderRelay = CastStreamAdapter.hasCustomRelayHeaders(
            headers = resolvedHeaders.headers,
            playlistUserAgent = playlist?.userAgent,
            kodiUserAgent = kodi.userAgent,
            fallbackUserAgent = fallbackUserAgent,
        )

        val hlsCandidate = CastStreamAdapter.adaptUrlForHlsIfLive(cleanUrl, isLive = isLive)
        var targetUrl = hlsCandidate
        var probeAttempt = probeStream(hlsCandidate, resolvedHeaders.headers)
        var probe = probeAttempt.result

        // If the server explicitly rejected the adapted .m3u8 URL (e.g. non-Xtream .ts-only link
        // or nonstandard status like 999), fall back cleanly to the original URL.
        val shouldTryOriginalUrl = hlsCandidate != cleanUrl && probe != null && (
            probe.statusCode in FALLBACK_ON_STATUS_CODES || probe.statusCode !in 100..599
        )
        if (shouldTryOriginalUrl) {
            timber.d("Adapted HLS URL returned HTTP ${probe.statusCode}; falling back to original URL")
            val fallbackAttempt = probeStream(cleanUrl, resolvedHeaders.headers)
            val fallbackProbe = fallbackAttempt.result
            if (fallbackProbe != null && fallbackProbe.statusCode in 200..299) {
                targetUrl = cleanUrl
                probeAttempt = fallbackAttempt
                probe = fallbackProbe
            } else if (fallbackProbe == null && fallbackAttempt.error == null) {
                targetUrl = cleanUrl
                probeAttempt = fallbackAttempt
                probe = null
            } else {
                probeAttempt = fallbackAttempt
                probe = fallbackProbe ?: probe
            }
        }

        recordProbeFailureIfNeeded(probeAttempt)

        val resolvedFinalUrl = probe?.finalUrl ?: targetUrl
        val contentType = CastStreamAdapter.inferCastContentType(
            url = resolvedFinalUrl,
            isLive = isLive,
            serverContentType = probe?.contentType,
        )
        val isHls = contentType.equals(CastStreamAdapter.MIME_HLS, ignoreCase = true)

        val shouldRelay = requiresHeaderRelay || (probe?.redirectCount ?: 0) > 0
        val castUrl: String
        val proxied: Boolean

        if (shouldRelay) {
            val relayUrl = relayServer.registerStream(
                upstreamUrl = targetUrl,
                headers = resolvedHeaders.headers,
                isHls = isHls,
            )
            if (relayUrl != null) {
                castUrl = relayUrl
                proxied = true
            } else {
                castUrl = resolvedFinalUrl
                proxied = false
            }
        } else {
            castUrl = resolvedFinalUrl
            proxied = false
        }

        Result.success(
            CastMediaPlan(
                castUrl = castUrl,
                contentType = contentType,
                isLive = isLive,
                title = channel.title,
                subtitle = playlist?.title?.takeIf { it.isNotBlank() },
                coverUrl = channel.cover?.takeIf {
                    it.startsWith("http://", ignoreCase = true) ||
                        it.startsWith("https://", ignoreCase = true)
                },
                proxiedViaLocalRelay = proxied,
            )
        )
    }

    private fun probeStream(url: String, headers: Map<String, String>): ProbeAttempt {
        val headAttempt = executeProbe(url, headers, useRangeGet = false)
        val headResult = headAttempt.result
        if (headResult != null && headResult.statusCode !in HEAD_FALLBACK_STATUS_CODES) {
            return headAttempt
        }
        val getAttempt = executeProbe(url, headers, useRangeGet = true)
        return when {
            getAttempt.result != null -> getAttempt
            getAttempt.error != null -> getAttempt
            else -> headAttempt
        }
    }

    private fun executeProbe(
        url: String,
        headers: Map<String, String>,
        useRangeGet: Boolean,
    ): ProbeAttempt {
        val builder = Request.Builder().url(url)
        headers.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) {
                builder.header(key, value)
            }
        }
        if (useRangeGet) {
            builder.header("Range", "bytes=0-0").get()
        } else {
            builder.head()
        }
        return try {
            probeClient.newCall(builder.build()).execute().use { response ->
                ProbeAttempt(
                    result = ProbeResult(
                        finalUrl = response.request.url.toString(),
                        contentType = response.header("Content-Type"),
                        statusCode = response.code,
                        redirectCount = countRedirects(response),
                    )
                )
            }
        } catch (error: Exception) {
            ProbeAttempt(error = error)
        }
    }

    private fun recordProbeFailureIfNeeded(attempt: ProbeAttempt) {
        val error = attempt.error
        if (error != null) {
            val classified = failureCounter.record(
                PlaybackFailureClassifier.classifyThrowable(
                    source = PlaybackFailureSource.CAST_PROBE,
                    throwable = error,
                )
            )
            timber.w("Cast probe failed: %s", classified.sanitizedSummary)
            return
        }
        val statusCode = attempt.result?.statusCode ?: return
        if (statusCode !in 200..299) {
            val classified = failureCounter.record(
                PlaybackFailureClassifier.classifyHttpStatus(
                    source = PlaybackFailureSource.CAST_PROBE,
                    statusCode = statusCode,
                )
            )
            timber.w("Cast probe received non-2xx upstream status: %s", classified.sanitizedSummary)
        }
    }

    private fun countRedirects(response: Response): Int {
        var count = 0
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }

    private companion object {
        private val FALLBACK_ON_STATUS_CODES = setOf(400, 404, 410, 415)
        private val HEAD_FALLBACK_STATUS_CODES = setOf(403, 405, 501)
    }
}
