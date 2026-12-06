package com.gymusic.app.data

data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val format: String,
    val duration: Int,
)

data class UpdateAsset(
    val platform: String,
    val arch: String,
    val name: String,
    val url: String,
    val size: Long,
    val sha256: String,
)

data class UpdateInfo(
    val current: String,
    val latest: String,
    val hasUpdate: Boolean,
    val mandatory: Boolean,
    val notes: String,
    val assets: List<UpdateAsset>,
    val sources: List<String>,
    val error: String,
)
