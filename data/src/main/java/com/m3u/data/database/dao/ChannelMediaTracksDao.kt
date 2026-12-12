package com.m3u.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.m3u.data.database.model.ChannelMediaTracks
import kotlinx.coroutines.flow.Flow

@Dao
interface ChannelMediaTracksDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tracks: ChannelMediaTracks)

    @Query("SELECT * FROM channel_media_tracks WHERE channel_url = :channelUrl LIMIT 1")
    suspend fun getByChannelUrl(channelUrl: String): ChannelMediaTracks?

    @Query("SELECT * FROM channel_media_tracks WHERE channel_url IN (:channelUrls)")
    suspend fun getByChannelUrls(channelUrls: List<String>): List<ChannelMediaTracks>

    @Query("SELECT * FROM channel_media_tracks")
    fun observeAll(): Flow<List<ChannelMediaTracks>>

    @Query("SELECT * FROM channel_media_tracks WHERE channel_url IN (:channelUrls)")
    fun observeByChannelUrls(channelUrls: List<String>): Flow<List<ChannelMediaTracks>>
}
