package com.gymusic.app.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Track 与 JSON 的互转。
 *
 * 两处要用：
 *   1. 播放队列落盘（断点续播要把整条队列存下来，不只是当前这一首）
 *   2. 离线快照（曲库/收藏/历史/推荐整份存成 JSON，断网时原样读回来）
 *
 * 字段用短名，队列 100 首也就几十 KB；同时保证 online* 三个字段完整，
 * 否则重启后在线歌会被误判成本地歌，点播放直接 404。
 */
object TrackCodec {

    fun toJson(t: Track): JSONObject = JSONObject()
        .put("i", t.id)
        .put("t", t.title)
        .put("a", t.artist)
        .put("l", t.album)
        .put("f", t.format)
        .put("d", t.durationMs)
        .put("n", t.trackNo)
        .put("y", t.year)
        .put("c", t.hasCover)
        .put("os", t.onlineSource)
        .put("oi", t.onlineId)
        .put("oq", t.onlineQuality)
        .put("cu", t.coverUrl)

    fun fromJson(o: JSONObject): Track = Track(
        id = o.optLong("i"),
        title = o.optString("t"),
        artist = o.optString("a"),
        album = o.optString("l"),
        format = o.optString("f"),
        durationMs = o.optInt("d"),
        trackNo = o.optInt("n"),
        year = o.optInt("y"),
        hasCover = o.optBoolean("c"),
        onlineSource = o.optString("os"),
        onlineId = o.optString("oi"),
        onlineQuality = o.optString("oq"),
        coverUrl = o.optString("cu"),
    )

    fun encodeList(list: List<Track>): String {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        return JSONObject().put("items", arr).toString()
    }

    /** 解析失败一律返回 null，调用方据此判断"没有可用快照"。 */
    fun decodeList(text: String?): List<Track>? {
        if (text.isNullOrBlank()) return null
        val arr = runCatching { JSONObject(text).optJSONArray("items") }.getOrNull() ?: return null
        return runCatching {
            buildList {
                for (i in 0 until arr.length()) add(fromJson(arr.getJSONObject(i)))
            }
        }.getOrNull()
    }
}
