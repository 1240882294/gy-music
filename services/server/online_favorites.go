package main

import (
	"net/http"
	"strconv"
	"strings"
)

// fillFromQuery 用查询串补上正文里缺的字段。
//
// 客户端正常情况下发 JSON 正文；个别鸿蒙版本发带中文的正文会断连接，
// 那边会退回「字段全放查询串、正文为空」的写法，所以这里两种都要能收。
// 只补缺的，不覆盖正文里已经给了的值。
func fillFromQuery(r *http.Request, in *onlineFav) {
	q := r.URL.Query()
	if in.Source == "" {
		in.Source = q.Get("source")
	}
	if in.SongID == "" {
		in.SongID = q.Get("songId")
	}
	if in.Title == "" {
		in.Title = q.Get("title")
	}
	if in.Artist == "" {
		in.Artist = q.Get("artist")
	}
	if in.Album == "" {
		in.Album = q.Get("album")
	}
	if in.Cover == "" {
		in.Cover = q.Get("cover")
	}
	if in.Quality == "" {
		in.Quality = q.Get("quality")
	}
	if in.DurationMs == 0 {
		if n, err := strconv.ParseInt(q.Get("durationMs"), 10, 64); err == nil {
			in.DurationMs = n
		}
	}
}

// 网络歌曲收藏。
//
// favorites 表是 (user_id, track_id) 并 JOIN tracks，网络歌没有 tracks 记录
// （id 是客户端按 "source:id" 算的哈希），塞进去只会 JOIN 不到、列表里消失。
// 所以单独一张表，键用 source + song_id，元数据一起存：
// 列表接口不必回源，上游下架了也还能看到自己收藏过什么。

type onlineFav struct {
	Source     string `json:"source"`
	SongID     string `json:"songId"`
	Title      string `json:"title"`
	Artist     string `json:"artist"`
	Album      string `json:"album"`
	Cover      string `json:"cover"`
	DurationMs int64  `json:"durationMs"`
	Quality    string `json:"quality"`
	CreatedAt  string `json:"createdAt,omitempty"`
}

func (a *App) handleOnlineFavList(w http.ResponseWriter, r *http.Request) {
	limit := clampLimit(atoiOr(r.URL.Query().Get("limit"), 0), 500, 2000)
	rows, err := a.db.QueryContext(r.Context(), `
		SELECT source, song_id, title, artist, album, cover, duration_ms, quality,
		       to_char(created_at, 'YYYY-MM-DD"T"HH24:MI:SSOF')
		FROM online_favorites
		WHERE user_id = $1
		ORDER BY created_at DESC
		LIMIT $2`, nameOf(r), limit)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]onlineFav, 0, 32)
	for rows.Next() {
		var f onlineFav
		if err := rows.Scan(&f.Source, &f.SongID, &f.Title, &f.Artist, &f.Album,
			&f.Cover, &f.DurationMs, &f.Quality, &f.CreatedAt); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		items = append(items, f)
	}
	writeJSON(w, 200, map[string]any{"items": items, "total": len(items)})
}

func (a *App) handleOnlineFavAdd(w http.ResponseWriter, r *http.Request) {
	var in onlineFav
	// 正文为空不算错：鸿蒙个别版本发带中文的 POST 正文时会断连接，
	// 客户端会把字段挪到查询串里再发一次（正文留空），这里两种都认。
	if r.ContentLength > 0 {
		if err := decode(r, &in); err != nil {
			writeErr(w, 400, "bad_request", err.Error())
			return
		}
	}
	fillFromQuery(r, &in)
	in.Source = strings.TrimSpace(in.Source)
	in.SongID = strings.TrimSpace(in.SongID)
	if in.Source == "" || in.SongID == "" {
		writeErr(w, 400, "bad_request", "source 与 songId 必填")
		return
	}
	if in.Title == "" {
		in.Title = "未知曲目"
	}

	_, err := a.db.ExecContext(r.Context(), `
		INSERT INTO online_favorites
			(user_id, source, song_id, title, artist, album, cover, duration_ms, quality)
		VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9)
		ON CONFLICT (user_id, source, song_id) DO UPDATE SET
			title = EXCLUDED.title,
			artist = EXCLUDED.artist,
			album = EXCLUDED.album,
			cover = EXCLUDED.cover,
			duration_ms = EXCLUDED.duration_ms,
			quality = EXCLUDED.quality,
			created_at = now()`,
		nameOf(r), in.Source, in.SongID, in.Title, in.Artist, in.Album,
		in.Cover, in.DurationMs, in.Quality)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"source": in.Source, "songId": in.SongID, "favorited": true})
}

// 用 POST /favorites/online/remove 而不是 DELETE /favorites/online：
// 后者会和已有的 DELETE /favorites/{id} 抢同一段路径，{id} 会被当成 "online"。
func (a *App) handleOnlineFavDel(w http.ResponseWriter, r *http.Request) {
	var in onlineFav
	// 同 add：正文为空时字段可能在查询串里
	if r.ContentLength > 0 {
		if err := decode(r, &in); err != nil {
			writeErr(w, 400, "bad_request", err.Error())
			return
		}
	}
	fillFromQuery(r, &in)
	source := strings.TrimSpace(in.Source)
	id := strings.TrimSpace(in.SongID)
	if source == "" || id == "" {
		writeErr(w, 400, "bad_request", "source 与 id 必填")
		return
	}
	if _, err := a.db.ExecContext(r.Context(),
		`DELETE FROM online_favorites WHERE user_id = $1 AND source = $2 AND song_id = $3`,
		nameOf(r), source, id); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"source": source, "songId": id, "favorited": false})
}
