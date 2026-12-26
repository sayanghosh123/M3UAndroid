package com.m3u.data.database.model

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.m3u.data.language.ResolvedChannelLanguage

@Entity(
    tableName = "channel_media_tracks",
    indices = [
        Index(value = ["channel_id"]),
        Index(value = ["updated_at"]),
    ]
)
@Immutable
data class ChannelMediaTracks(
    @PrimaryKey
    @ColumnInfo(name = "channel_url")
    val channelUrl: String,
    @ColumnInfo(name = "channel_id", defaultValue = "0")
    val channelId: Int = 0,
    @ColumnInfo(name = "audio_languages", defaultValue = "[]")
    val audioLanguages: List<String> = emptyList(),
    @ColumnInfo(name = "subtitle_languages", defaultValue = "[]")
    val subtitleLanguages: List<String> = emptyList(),
    @ColumnInfo(name = "source")
    val source: String = SOURCE_XTREAM_INFO,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = 0L,
) {
    companion object {
        const val SOURCE_XTREAM_INFO = ResolvedChannelLanguage.SOURCE_XTREAM_INFO
        const val SOURCE_PLAYBACK = ResolvedChannelLanguage.SOURCE_PLAYBACK
    }
}
