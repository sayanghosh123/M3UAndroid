package com.m3u.data.repository.tracks

import com.m3u.data.api.OkhttpClient
import com.m3u.data.database.dao.ChannelMediaTracksDao
import com.m3u.data.database.dao.PlaylistDao
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.ChannelMediaTracks
import com.m3u.data.database.model.DataSource
import com.m3u.data.database.model.StreamKind
import com.m3u.data.language.LanguageCodeNormalizer
import com.m3u.data.parser.xtream.XtreamInput
import com.m3u.data.parser.xtream.XtreamMediaTracksParser
import com.m3u.data.parser.xtream.XtreamParser
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject

internal class ChannelMediaTracksRepositoryImpl @Inject constructor(
    private val channelMediaTracksDao: ChannelMediaTracksDao,
    private val playlistDao: PlaylistDao,
    @OkhttpClient(true) okHttpClient: OkHttpClient,
) : ChannelMediaTracksRepository {
    private val timber = Timber.tag("ChannelMediaTracksRepo")

    private val probeClient: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(PROBE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val probeSemaphore = Semaphore(MAX_CONCURRENT_PROBES)
    private val attemptedUrlsInSession = ConcurrentHashMap.newKeySet<String>()

    override fun observeAll(): Flow<Map<String, ChannelMediaTracks>> =
        channelMediaTracksDao.observeAll()
            .map { rows -> rows.associateBy(ChannelMediaTracks::channelUrl) }
            .catch { emit(emptyMap()) }

    override suspend fun getByChannelUrl(channelUrl: String): ChannelMediaTracks? =
        channelMediaTracksDao.getByChannelUrl(channelUrl)

    override suspend fun recordPlaybackTracks(
        channelUrl: String,
        channelId: Int,
        audioLanguages: Collection<String>,
        subtitleLanguages: Collection<String>,
    ) {
        if (channelUrl.isBlank()) return
        val normalizedAudio = LanguageCodeNormalizer.normalizeAll(audioLanguages)
        val normalizedSubs = LanguageCodeNormalizer.normalizeAll(subtitleLanguages)
        if (normalizedAudio.isEmpty() && normalizedSubs.isEmpty()) return

        val existing = channelMediaTracksDao.getByChannelUrl(channelUrl)
        val mergedAudio = if (normalizedAudio.isNotEmpty()) {
            normalizedAudio
        } else {
            existing?.audioLanguages.orEmpty()
        }
        val mergedSubs = if (normalizedSubs.isNotEmpty()) {
            normalizedSubs
        } else {
            existing?.subtitleLanguages.orEmpty()
        }

        channelMediaTracksDao.upsert(
            ChannelMediaTracks(
                channelUrl = channelUrl,
                channelId = channelId,
                audioLanguages = mergedAudio,
                subtitleLanguages = mergedSubs,
                source = ChannelMediaTracks.SOURCE_PLAYBACK,
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    override suspend fun probeXtreamChannels(
        channels: List<Channel>,
        maxCount: Int,
    ) {
        if (channels.isEmpty() || maxCount <= 0) return

        val candidates = channels
            .asSequence()
            .filter { it.kind == StreamKind.MOVIE || it.kind == StreamKind.SERIES }
            .filter { it.url.isNotBlank() && it.url != Channel.URL_DYNAMIC }
            .distinctBy(Channel::url)
            .take(maxCount)
            .toList()
        if (candidates.isEmpty()) return

        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val cachedByUrl = channelMediaTracksDao
                .getByChannelUrls(candidates.map(Channel::url))
                .associateBy(ChannelMediaTracks::channelUrl)

            val playlistsByUrl = candidates
                .map(Channel::playlistUrl)
                .distinct()
                .mapNotNull { url -> playlistDao.get(url)?.let { url to it } }
                .toMap()

            val toProbe = candidates.filter { channel ->
                val playlist = playlistsByUrl[channel.playlistUrl]
                if (playlist == null || playlist.source != DataSource.Xtream) {
                    return@filter false
                }
                val existing = cachedByUrl[channel.url]
                if (existing != null && !isExpiredXtreamEntry(existing, now)) {
                    return@filter false
                }
                attemptedUrlsInSession.add(channel.url)
            }
            if (toProbe.isEmpty()) return@withContext

            coroutineScope {
                toProbe.forEach { channel ->
                    launch {
                        probeSemaphore.withPermit {
                            probeSingleChannel(channel)
                        }
                    }
                }
            }
        }
    }

    private suspend fun probeSingleChannel(channel: Channel) {
        try {
            val input = XtreamInput.decodeFromPlaylistUrl(channel.playlistUrl)
            val streamId = resolveXtreamNumericId(channel) ?: return
            val isSeries = channel.kind == StreamKind.SERIES
            val url = if (isSeries) {
                XtreamParser.createInfoUrl(
                    basicUrl = input.basicUrl,
                    username = input.username,
                    password = input.password,
                    "action" to "get_series_info",
                    XtreamParser.GET_SERIES_INFO_PARAM_ID to streamId,
                )
            } else {
                XtreamParser.createInfoUrl(
                    basicUrl = input.basicUrl,
                    username = input.username,
                    password = input.password,
                    "action" to "get_vod_info",
                    "vod_id" to streamId,
                )
            }

            val request = Request.Builder().url(url).get().build()
            val body = probeClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return
                response.body.string().orEmpty()
            }
            if (body.isBlank()) return

            val discovered = if (isSeries) {
                XtreamMediaTracksParser.parseSeriesInfo(body)
            } else {
                XtreamMediaTracksParser.parseVodInfo(body)
            }
            if (discovered.isEmpty) return

            // Never downgrade a PLAYBACK-verified entry with XTREAM_INFO.
            val current = channelMediaTracksDao.getByChannelUrl(channel.url)
            if (current?.source == ChannelMediaTracks.SOURCE_PLAYBACK) return

            channelMediaTracksDao.upsert(
                ChannelMediaTracks(
                    channelUrl = channel.url,
                    channelId = channel.id,
                    audioLanguages = discovered.audioLanguages,
                    subtitleLanguages = discovered.subtitleLanguages,
                    source = ChannelMediaTracks.SOURCE_XTREAM_INFO,
                    updatedAt = System.currentTimeMillis(),
                )
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            timber.d("Xtream track probe skipped for channel=%d (%s)", channel.id, error.javaClass.simpleName)
        }
    }

    private fun isExpiredXtreamEntry(entry: ChannelMediaTracks, nowMillis: Long): Boolean {
        if (entry.source == ChannelMediaTracks.SOURCE_PLAYBACK) return false
        return nowMillis - entry.updatedAt > XTREAM_CACHE_TTL_MILLIS
    }

    private fun resolveXtreamNumericId(channel: Channel): Int? {
        channel.relationId?.trim()?.toIntOrNull()?.let { return it }
        return runCatching {
            val lastSegment = Url(channel.url).rawSegments.lastOrNull().orEmpty()
            lastSegment.substringBefore('.').toIntOrNull()
        }.getOrNull()
    }

    private companion object {
        const val MAX_CONCURRENT_PROBES = 2
        const val PROBE_TIMEOUT_SECONDS = 5L
        const val PROBE_CALL_TIMEOUT_SECONDS = 8L
        val XTREAM_CACHE_TTL_MILLIS = TimeUnit.DAYS.toMillis(7)
    }
}
