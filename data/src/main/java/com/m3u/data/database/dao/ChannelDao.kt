package com.m3u.data.database.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.m3u.data.database.model.AdjacentChannels
import com.m3u.data.database.model.Channel
import com.m3u.data.database.model.ChannelMetadataBase
import com.m3u.data.database.model.ExtensionChannelMetadataOverlay
import com.m3u.data.database.model.Playlist
import com.m3u.data.database.model.SportsChannelCandidate
import kotlinx.coroutines.flow.Flow

@Dao
interface ChannelDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrReplaceAllRaw(vararg channels: Channel): List<Long>

    @Transaction
    suspend fun insertOrReplace(channel: Channel): Long {
        val id = insertOrReplaceAllRaw(channel).single()
        synchronizeMetadataBases(listOf(channel))
        return id
    }

    @Transaction
    suspend fun insertOrReplaceAll(vararg channels: Channel) {
        insertOrReplaceAllRaw(*channels)
        synchronizeMetadataBases(channels.asList())
    }

    @Transaction
    suspend fun insertOrReplaceAllAndReturnIds(vararg channels: Channel): List<Long> {
        val ids = insertOrReplaceAllRaw(*channels)
        synchronizeMetadataBases(channels.asList())
        return ids
    }

    @Upsert
    suspend fun upsertMetadataBases(vararg bases: ChannelMetadataBase)

    @Upsert
    suspend fun upsertMetadataOverlays(vararg overlays: ExtensionChannelMetadataOverlay)

    @Query(
        """
        SELECT * FROM channel_metadata_bases
        WHERE playlist_url = :playlistUrl
        """
    )
    suspend fun getMetadataBases(playlistUrl: String): List<ChannelMetadataBase>

    @Query(
        """
        SELECT * FROM extension_channel_metadata_overlays
        WHERE playlist_url = :playlistUrl AND extension_id = :extensionId
        """
    )
    suspend fun getMetadataOverlays(
        playlistUrl: String,
        extensionId: String,
    ): List<ExtensionChannelMetadataOverlay>

    @Query(
        """
        SELECT * FROM extension_channel_metadata_overlays
        WHERE extension_id = :extensionId
        """
    )
    suspend fun getMetadataOverlays(
        extensionId: String,
    ): List<ExtensionChannelMetadataOverlay>

    @Query(
        """
        DELETE FROM extension_channel_metadata_overlays
        WHERE playlist_url = :playlistUrl AND extension_id = :extensionId
        """
    )
    suspend fun deleteMetadataOverlays(
        playlistUrl: String,
        extensionId: String,
    ): Int

    @Query(
        """
        DELETE FROM extension_channel_metadata_overlays
        WHERE extension_id = :extensionId
        """
    )
    suspend fun deleteMetadataOverlays(extensionId: String): Int

    @Query(
        """
        UPDATE streams
        SET title = COALESCE(
                (
                    SELECT overlay.title
                    FROM extension_channel_metadata_overlays AS overlay
                    WHERE overlay.playlist_url = :playlistUrl
                    AND overlay.channel_reference = :channelReference
                    AND overlay.title IS NOT NULL
                    ORDER BY overlay.extension_id ASC
                    LIMIT 1
                ),
                (
                    SELECT base.title
                    FROM channel_metadata_bases AS base
                    WHERE base.playlist_url = :playlistUrl
                    AND base.channel_reference = :channelReference
                ),
                title
            ),
            `group` = COALESCE(
                (
                    SELECT overlay.category
                    FROM extension_channel_metadata_overlays AS overlay
                    WHERE overlay.playlist_url = :playlistUrl
                    AND overlay.channel_reference = :channelReference
                    AND overlay.category IS NOT NULL
                    ORDER BY overlay.extension_id ASC
                    LIMIT 1
                ),
                (
                    SELECT base.category
                    FROM channel_metadata_bases AS base
                    WHERE base.playlist_url = :playlistUrl
                    AND base.channel_reference = :channelReference
                ),
                `group`
            )
        WHERE playlist_url = :playlistUrl
        AND relation_id = :channelReference
        """
    )
    suspend fun recomputeEffectiveMetadata(
        playlistUrl: String,
        channelReference: String,
    ): Int

    @Query(
        """
        DELETE FROM channel_metadata_bases AS base
        WHERE base.playlist_url = :playlistUrl
        AND base.channel_reference NOT IN (
            SELECT streams.relation_id
            FROM streams
            WHERE streams.playlist_url = :playlistUrl
            AND streams.relation_id IS NOT NULL
        )
        """
    )
    suspend fun deleteOrphanedMetadata(playlistUrl: String): Int

    @Transaction
    suspend fun synchronizeMetadataBases(channels: List<Channel>) {
        val bases = channels
            .asSequence()
            .mapNotNull { channel ->
                val reference = channel.relationId?.takeIf(String::isNotBlank)
                    ?: return@mapNotNull null
                ChannelMetadataBase(
                    playlistUrl = channel.playlistUrl,
                    channelReference = reference,
                    title = channel.title,
                    category = channel.category,
                )
            }
            .associateBy { base -> base.playlistUrl to base.channelReference }
            .values
            .toTypedArray()
        if (bases.isEmpty()) return
        upsertMetadataBases(*bases)
        bases.forEach { base ->
            recomputeEffectiveMetadata(base.playlistUrl, base.channelReference)
        }
    }

    @Query("SELECT DISTINCT kind FROM streams WHERE playlist_url = :playlistUrl")
    fun observeDistinctKindsByPlaylistUrl(playlistUrl: String): Flow<List<Int>>

    // Use @RawQuery so sports keyword filtering runs in SQLite (bounded by LIMIT)
    // without triggering Room KSP's ANTLR SQLiteParser backtracking on many OR LIKE clauses.
    @RawQuery(observedEntities = [Channel::class, Playlist::class])
    fun observeSportsChannelCandidatesRaw(
        query: SupportSQLiteQuery,
    ): Flow<List<SportsChannelCandidate>>

    fun observeSportsChannelCandidates(
        limit: Int = SportsChannelQueryBuilder.DEFAULT_SPORTS_CHANNEL_CANDIDATE_LIMIT,
    ): Flow<List<SportsChannelCandidate>> =
        observeSportsChannelCandidatesRaw(SportsChannelQueryBuilder.buildQuery(limit))

    @Query(
        """
            SELECT DISTINCT `group`
            FROM streams
            WHERE playlist_url = :playlistUrl
            AND title LIKE '%'||:query||'%'
            AND (:kind IS NULL OR kind = :kind)
        """
    )
    suspend fun getCategoriesByPlaylistUrl(
        playlistUrl: String,
        query: String,
        kind: Int? = null
    ): List<String>

    @Query(
        """
            SELECT DISTINCT `group`
            FROM streams
            WHERE playlist_url = :playlistUrl
            AND title LIKE '%'||:query||'%'
            AND (:kind IS NULL OR kind = :kind)
        """
    )
    fun observeCategoriesByPlaylistUrl(
        playlistUrl: String,
        query: String,
        kind: Int? = null
    ): Flow<List<String>>

    @Delete
    suspend fun delete(channel: Channel)

    @Query("DELETE FROM streams WHERE url = :url")
    suspend fun deleteByUrl(url: String)

    @Query("DELETE FROM streams WHERE playlist_url = :playlistUrl")
    suspend fun deleteByPlaylistUrl(playlistUrl: String)

    @Query("DELETE FROM streams WHERE playlist_url = :playlistUrl AND (favourite = 0 AND hidden = 0)")
    suspend fun deleteByPlaylistUrlIgnoreFavOrHidden(playlistUrl: String)

    @Query("SELECT relation_id FROM streams WHERE relation_id IS NOT NULL AND playlist_url IN (:playlistUrls) AND (favourite = 1 OR hidden = 1)")
    suspend fun getFavOrHiddenRelationIdsByPlaylistUrl(vararg playlistUrls: String): List<String>

    @Query("SELECT url FROM streams WHERE relation_id IS NULL AND playlist_url IN (:playlistUrls) AND (favourite = 1 OR hidden = 1)")
    suspend fun getFavOrHiddenUrlsByPlaylistUrlNotContainsRelationId(vararg playlistUrls: String): List<String>

    @Query("SELECT * FROM streams WHERE seen != 0 ORDER BY seen DESC LIMIT 1")
    suspend fun getPlayedRecently(): Channel?

    @Query("SELECT * FROM streams WHERE seen != 0 ORDER BY seen DESC LIMIT 1")
    fun observePlayedRecently(): Flow<Channel?>

    @Query("SELECT * FROM streams WHERE id = :id")
    suspend fun get(id: Int): Channel?

    @Query(
        """
        SELECT * FROM streams
        WHERE hidden = 0
        AND playlist_url NOT IN (:seriesPlaylistUrls)
        ORDER BY RANDOM()
        LIMIT 1
    """
    )
    suspend fun randomIgnoreSeriesAndHidden(vararg seriesPlaylistUrls: String): Channel?

    @Query(
        """
        SELECT * FROM streams
        WHERE favourite = 1
        AND playlist_url NOT IN (:seriesPlaylistUrls)
        ORDER BY RANDOM()
        LIMIT 1
    """
    )
    suspend fun randomIgnoreSeriesInFavorite(vararg seriesPlaylistUrls: String): Channel?

    @Query("SELECT * FROM streams WHERE url = :url AND playlist_url = :playlistUrl")
    suspend fun getByPlaylistUrlAndUrl(playlistUrl: String, url: String): Channel?

    @Query("SELECT * FROM streams WHERE title = :title AND playlist_url = :playlistUrl")
    suspend fun getByPlaylistUrlAndTitle(playlistUrl: String, title: String): Channel?

    @Query("SELECT * FROM streams WHERE playlist_url = :playlistUrl")
    suspend fun getByPlaylistUrl(playlistUrl: String): List<Channel>

    @Query(
        """
        SELECT stream.url AS url,
            COALESCE(base.category, stream.`group`) AS `group`,
            COALESCE(base.title, stream.title) AS title,
            stream.cover AS cover,
            stream.playlist_url AS playlist_url,
            stream.license_type AS license_type,
            stream.license_key AS license_key,
            stream.id AS id,
            stream.favourite AS favourite,
            stream.hidden AS hidden,
            stream.seen AS seen,
            stream.relation_id AS relation_id,
            stream.kind AS kind
        FROM streams AS stream
        LEFT JOIN channel_metadata_bases AS base
            ON base.playlist_url = stream.playlist_url
            AND base.channel_reference = stream.relation_id
        """
    )
    suspend fun getAllWithSourceMetadata(): List<Channel>

    @Query("SELECT * FROM streams WHERE playlist_url = :playlistUrl AND relation_id = :relationId")
    suspend fun getByPlaylistUrlAndRelationId(playlistUrl: String, relationId: String): Channel?

    @Query("SELECT * FROM streams WHERE relation_id IN (:relationIds) AND hidden = 0")
    suspend fun getByRelationIds(relationIds: List<String>): List<Channel>

    @Query("SELECT * FROM streams WHERE id = :id")
    fun observeById(id: Int): Flow<Channel?>

    @Query("SELECT * FROM streams WHERE playlist_url = :playlistUrl")
    fun observeAllByPlaylistUrl(playlistUrl: String): Flow<List<Channel>>

    @Query("SELECT DISTINCT relation_id FROM streams WHERE playlist_url = :playlistUrl AND relation_id IS NOT NULL")
    fun observeRelationIdsByPlaylistUrl(playlistUrl: String): Flow<List<String>>

    @Query("SELECT * FROM streams WHERE hidden = 0")
    fun observeAllUnhidden(): Flow<List<Channel>>

    @Query("SELECT * FROM streams WHERE favourite = 1")
    fun observeAllFavorite(): Flow<List<Channel>>

    @Query("SELECT * FROM streams WHERE hidden = 1")
    fun observeAllHidden(): Flow<List<Channel>>

    @Query(
        """
            SELECT * FROM streams 
            WHERE playlist_url = :url
            AND title LIKE '%'||:query||'%'
            AND `group` = :category
            AND (:kind IS NULL OR kind = :kind)
        """
    )
    fun pagingAllByPlaylistUrl(
        url: String,
        category: String,
        query: String,
        kind: Int? = null
    ): PagingSource<Int, Channel>

    @Query(
        """
            SELECT * FROM streams 
            WHERE playlist_url = :url
            AND title LIKE '%'||:query||'%'
            AND `group` = :category
            AND (:kind IS NULL OR kind = :kind)
            ORDER BY title ASC
        """
    )
    fun pagingAllByPlaylistUrlAsc(
        url: String,
        category: String,
        query: String,
        kind: Int? = null
    ): PagingSource<Int, Channel>

    @Query(
        """
            SELECT * FROM streams 
            WHERE playlist_url = :url
            AND title LIKE '%'||:query||'%'
            AND `group` = :category
            AND (:kind IS NULL OR kind = :kind)
            ORDER BY title DESC
        """
    )
    fun pagingAllByPlaylistUrlDesc(
        url: String,
        category: String,
        query: String,
        kind: Int? = null
    ): PagingSource<Int, Channel>

    @Query(
        """
            SELECT * FROM streams 
            WHERE playlist_url = :url
            AND title LIKE '%'||:query||'%'
            AND `group` = :category
            AND (:kind IS NULL OR kind = :kind)
            ORDER BY seen DESC
        """
    )
    fun pagingAllByPlaylistUrlRecently(
        url: String,
        category: String,
        query: String,
        kind: Int? = null
    ): PagingSource<Int, Channel>

    @Query(
        """
            SELECT * FROM streams 
            WHERE playlist_url = :url
            AND title LIKE '%'||:query||'%'
            AND (:kind IS NULL OR kind = :kind)
        """
    )
    fun pagingAllByPlaylistUrlMixed(
        url: String,
        query: String,
        kind: Int? = null
    ): PagingSource<Int, Channel>

    @Query("SELECT COUNT(playlist_url) FROM streams WHERE playlist_url = :playlistUrl")
    fun observeCountByPlaylistUrl(playlistUrl: String): Flow<Int>

    @Query("SELECT COUNT(playlist_url) FROM streams WHERE playlist_url = :playlistUrl")
    suspend fun getCountByPlaylistUrl(playlistUrl: String): Int

    @Query("SELECT * FROM streams WHERE favourite = 1 AND seen + :limit < :current ORDER BY seen")
    fun observeAllUnseenFavorites(
        limit: Long,
        current: Long
    ): Flow<List<Channel>>

    @Query("UPDATE streams SET favourite = :target WHERE id = :id")
    suspend fun favouriteOrUnfavourite(id: Int, target: Boolean)

    @Query(
        """
        SELECT * FROM streams
        WHERE relation_id = :identifier COLLATE NOCASE
           OR title = :identifier COLLATE NOCASE
        ORDER BY CASE WHEN relation_id = :identifier COLLATE NOCASE THEN 0 ELSE 1 END
        LIMIT 1
        """
    )
    suspend fun findByRelationIdOrTitle(identifier: String): Channel?

    @Query("UPDATE streams SET favourite = 1 WHERE id IN (:ids)")
    suspend fun favouriteAll(ids: List<Int>)

    @Query("UPDATE streams SET hidden = :target WHERE id = :id")
    suspend fun hide(id: Int, target: Boolean)

    @Query("UPDATE streams SET seen = :target WHERE id = :id")
    suspend fun updateSeen(id: Int, target: Long)

    @Query(
        """
            WITH TargetChannel AS (
                SELECT *
                FROM streams
                WHERE id = :channelId
                AND playlist_url = :playlistUrl
                AND `group` = :category
            )
            SELECT
                (SELECT id FROM streams
                 WHERE playlist_url = :playlistUrl
                   AND `group` = :category
                   AND title < (SELECT title FROM TargetChannel)
                   ORDER BY title DESC LIMIT 1) AS next_id,
                (SELECT id FROM streams
                 WHERE playlist_url = :playlistUrl
                   AND `group` = :category
                   AND title > (SELECT title FROM TargetChannel)
                   ORDER BY title ASC LIMIT 1) AS prev_id
        """
    )
    fun observeAdjacentChannels(
        channelId: Int,
        playlistUrl: String,
        category: String,
    ): Flow<AdjacentChannels>


    @Query(
        """
            SELECT * FROM streams
            WHERE hidden = 0
            AND LOWER(title) LIKE '%' || LOWER(:escapedQuery) || '%' ESCAPE '\'
            ORDER BY
                CASE
                    WHEN LOWER(title) = LOWER(:rawQuery) THEN 0
                    WHEN LOWER(title) LIKE LOWER(:escapedQuery) || '%' ESCAPE '\' THEN 1
                    WHEN LOWER(title) LIKE '% ' || LOWER(:escapedQuery) || '%' ESCAPE '\' THEN 2
                    ELSE 3
                END,
                favourite DESC,
                seen DESC,
                title COLLATE NOCASE ASC
        """
    )
    fun query(
        rawQuery: String,
        escapedQuery: String
    ): PagingSource<Int, Channel>

    @Query(
        """
            SELECT * FROM streams
            WHERE playlist_url = :playlistUrl
            AND hidden = 0
            AND `group` NOT IN (:hiddenCategories)
            AND (:kind IS NULL OR kind = :kind)
            AND LOWER(title) LIKE '%' || LOWER(:escapedQuery) || '%' ESCAPE '\'
            ORDER BY
                CASE
                    WHEN LOWER(title) = LOWER(:rawQuery) THEN 0
                    WHEN LOWER(title) LIKE LOWER(:escapedQuery) || '%' ESCAPE '\' THEN 1
                    WHEN LOWER(title) LIKE '% ' || LOWER(:escapedQuery) || '%' ESCAPE '\' THEN 2
                    ELSE 3
                END,
                favourite DESC,
                seen DESC,
                title COLLATE NOCASE ASC
        """
    )
    fun queryByPlaylist(
        playlistUrl: String,
        rawQuery: String,
        escapedQuery: String,
        hiddenCategories: List<String>,
        kind: Int? = null
    ): PagingSource<Int, Channel>

    @Query(
        """
            SELECT * FROM streams WHERE 1
            AND favourite = 1
        """
    )
    fun pagingAllFavorite(): PagingSource<Int, Channel>
    @Query(
        """
            SELECT * FROM streams WHERE 1
            AND favourite = 1
            ORDER BY title ASC
            
        """
    )
    fun pagingAllFavoriteAsc(): PagingSource<Int, Channel>
    @Query(
        """
            SELECT * FROM streams WHERE 1
            AND favourite = 1
            ORDER BY title DESC
        """
    )
    fun pagingAllFavoriteDesc(): PagingSource<Int, Channel>
    @Query(
        """
            SELECT * FROM streams WHERE 1
            AND favourite = 1
            ORDER BY seen DESC
        """
    )
    fun pagingAllFavoriteRecently(): PagingSource<Int, Channel>
    @Query(
        """
            SELECT * FROM streams WHERE 1
            AND title LIKE '%'||:query||'%'
        """
    )
    fun pagingAll(query: String): PagingSource<Int, Channel>
}

internal object SportsChannelQueryBuilder {
    const val DEFAULT_SPORTS_CHANNEL_CANDIDATE_LIMIT = 500

    private val SPORTS_GROUP_OR_TITLE_KEYWORDS = listOf(
        "sport",
        "football",
        "soccer",
        "futebol",
        "futbol",
        "calcio",
        "epl",
        "premier league",
        "champions league",
        "ucl",
        "uefa",
        "laliga",
        "la liga",
        "serie a",
        "bundesliga",
        "ligue 1",
        "mls",
        "fa cup",
        "carabao",
        "basketball",
        "nba",
        "wnba",
        "euroleague",
        "nfl",
        "nhl",
        "mlb",
        "rugby",
        "golf",
        "cricket",
        "ipl",
        "tennis",
        "atp",
        "wta",
        "wimbledon",
        "ufc",
        "mma",
        "boxing",
        "wwe",
        "aew",
        "formula 1",
        "f1",
        "motogp",
        "nascar",
        "bein",
        "dazn",
        "espn",
        "tsn",
        "ppv",
    )

    private val SPORTS_FIXTURE_TITLE_KEYWORDS = listOf(
        " vs ",
        " v ",
    )

    data class SqlQuerySpec(
        val sql: String,
        val bindArgs: List<Any>,
    )

    fun buildSpec(limit: Int = DEFAULT_SPORTS_CHANNEL_CANDIDATE_LIMIT): SqlQuerySpec {
        require(limit > 0) { "limit must be positive" }
        val predicates = mutableListOf<String>()
        val bindArgs = mutableListOf<Any>()

        SPORTS_GROUP_OR_TITLE_KEYWORDS.forEach { keyword ->
            val pattern = "%$keyword%"
            predicates += "LOWER(s.`group`) LIKE ?"
            bindArgs += pattern
            predicates += "LOWER(s.title) LIKE ?"
            bindArgs += pattern
        }
        SPORTS_FIXTURE_TITLE_KEYWORDS.forEach { keyword ->
            predicates += "LOWER(s.title) LIKE ?"
            bindArgs += "%$keyword%"
        }

        // Order fixture-like titles first so live match feeds stay ahead of the LIMIT cap.
        val fixtureOrderClauses = SPORTS_FIXTURE_TITLE_KEYWORDS.map { keyword ->
            bindArgs += "%$keyword%"
            "LOWER(s.title) LIKE ?"
        }.joinToString(" OR ")

        bindArgs += limit

        val sql = buildString {
            appendLine("SELECT s.id AS channel_id,")
            appendLine("       s.title AS channel_title,")
            appendLine("       s.`group` AS channel_group,")
            appendLine("       s.url AS channel_url,")
            appendLine("       s.cover AS channel_cover,")
            appendLine("       s.relation_id AS relation_id,")
            appendLine("       pl.title AS playlist_title,")
            appendLine("       s.playlist_url AS playlist_url")
            appendLine("FROM streams AS s")
            appendLine("JOIN playlists AS pl ON pl.url = s.playlist_url")
            appendLine("WHERE s.hidden = 0")
            appendLine("  AND s.kind = 0")
            append("  AND (")
            append(predicates.joinToString(" OR "))
            appendLine(")")
            appendLine("ORDER BY CASE WHEN $fixtureOrderClauses THEN 0 ELSE 1 END,")
            appendLine("         s.`group` ASC,")
            appendLine("         s.title ASC")
            append("LIMIT ?")
        }

        return SqlQuerySpec(sql = sql, bindArgs = bindArgs)
    }

    fun buildQuery(limit: Int = DEFAULT_SPORTS_CHANNEL_CANDIDATE_LIMIT): SimpleSQLiteQuery {
        val spec = buildSpec(limit)
        return SimpleSQLiteQuery(spec.sql, spec.bindArgs.toTypedArray())
    }
}
