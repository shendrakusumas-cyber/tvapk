package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "channels",
    indices = [
        Index("category"),
        Index("sourceId"),
        Index("isFavorite"),
        Index("lastWatchedAt"),
        Index("name")
    ]
)
data class ChannelEntity(
    @PrimaryKey val streamUrl: String,
    val name: String,
    val logoUrl: String?,
    val category: String,
    val sourceId: Long,
    val quality: String?,
    val channelNumber: Int = 0,
    val isFavorite: Boolean = false,
    val lastWatchedAt: Long = 0L
)

@Entity(tableName = "playlist_sources")
data class PlaylistSourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    val categoryLabel: String,
    val isBuiltIn: Boolean = false,
    val isEnabled: Boolean = true,
    val lastUpdatedAt: Long = 0L,
    val channelCount: Int = 0
)
