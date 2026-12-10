package main

import (
	"context"
	"database/sql"
	"errors"
	"net/http"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

// 歌单：用户自己组织的曲目集合。
//
// 只做「列表 + 加歌 + 排序」这几件核心的事，没有搞协作/公开歌单——
// 自托管场景里，多数时候就是一个人按场景分几个列表（通勤、深夜、健身）。
// 排序用显式的 position，而不是按加歌时间：用户手动调过顺序后要能留住。

type Playlist struct {
	ID           int64     `json:"id"`
	Name         string    `json:"name"`
	Description  string    `json:"description"`
	TrackCount   int       `json:"trackCount"`
	DurationMS   int64     `json:"durationMs"`
	CoverTrackID int64     `json:"coverTrackId"`
	// Origin 非空表示这是从外部平台导入的歌单（qq/kg/kw/wy）
	Origin      string    `json:"origin,omitempty"`
	Cover       string    `json:"cover,omitempty"`
	OnlineCount int       `json:"onlineCount"`
	CreatedAt   time.Time `json:"createdAt"`
	UpdatedAt   time.Time `json:"updatedAt"`
}

type PlaylistTrack struct {
	Track
	Position int       `json:"position"`
	AddedAt  time.Time `json:"addedAt"`
}

func (a *App) handlePlaylists(w http.ResponseWriter, r *http.Request) {
	user := nameOf(r)
	rows, err := a.db.QueryContext(r.Context(), `
		SELECT p.id, p.name, p.description, p.origin, p.cover, p.created_at, p.updated_at,
		       (SELECT count(*) FROM playlist_items       WHERE playlist_id = p.id) +
		       (SELECT count(*) FROM playlist_online_items WHERE playlist_id = p.id) AS n,
		       COALESCE((SELECT sum(t.duration_ms) FROM playlist_items pi
		                 JOIN tracks t ON t.id = pi.track_id
		                 WHERE pi.playlist_id = p.id), 0) +
		       COALESCE((SELECT sum(duration_ms) FROM playlist_online_items
		                 WHERE playlist_id = p.id), 0) AS dur,
		       COALESCE((SELECT track_id FROM playlist_items
		                 WHERE playlist_id = p.id ORDER BY position LIMIT 1), 0) AS cover,
		       (SELECT count(*) FROM playlist_online_items WHERE playlist_id = p.id) AS online_n
		FROM playlists p
		WHERE p.user_id = $1
		ORDER BY p.updated_at DESC, p.id DESC`, user)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]Playlist, 0, 8)
	for rows.Next() {
		var p Playlist
		if err := rows.Scan(&p.ID, &p.Name, &p.Description, &p.Origin, &p.Cover,
			&p.CreatedAt, &p.UpdatedAt, &p.TrackCount, &p.DurationMS, &p.CoverTrackID,
			&p.OnlineCount); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		items = append(items, p)
	}
	writeJSON(w, 200, map[string]any{"items": items, "total": len(items)})
}

func (a *App) createPlaylist(ctx context.Context, user, name, desc string) (Playlist, error) {
	var p Playlist
	err := a.db.QueryRowContext(ctx, `
		INSERT INTO playlists (user_id, name, description)
		VALUES ($1, $2, $3)
		RETURNING id, name, description, created_at, updated_at`,
		user, name, desc).Scan(&p.ID, &p.Name, &p.Description, &p.CreatedAt, &p.UpdatedAt)
	return p, err
}

func (a *App) handleCreatePlaylist(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Name        string `json:"name"`
		Description string `json:"description"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	name := strings.TrimSpace(in.Name)
	if name == "" {
		writeErr(w, 400, "bad_request", "歌单名不能为空")
		return
	}
	if utf8.RuneCountInString(name) > 40 {
		writeErr(w, 400, "bad_request", "歌单名最多 40 个字")
		return
	}
	user := nameOf(r)

	var exists bool
	if err := a.db.QueryRowContext(r.Context(), `
		SELECT EXISTS (SELECT 1 FROM playlists WHERE user_id = $1 AND lower(name) = lower($2))`,
		user, name).Scan(&exists); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	if exists {
		writeErr(w, 409, "duplicated", "已经有同名歌单了")
		return
	}

	p, err := a.createPlaylist(r.Context(), user, name, strings.TrimSpace(in.Description))
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 201, p)
}

// ownedPlaylist 取歌单并校验归属；不存在与不属于当前用户都返回同样的 404，
// 不泄露"这个 id 存在但不是你的"。
func (a *App) ownedPlaylist(ctx context.Context, user string, id int64) (Playlist, error) {
	var p Playlist
	err := a.db.QueryRowContext(ctx, `
		SELECT p.id, p.name, p.description, p.origin, p.cover, p.created_at, p.updated_at,
		       (SELECT count(*) FROM playlist_items        WHERE playlist_id = p.id) +
		       (SELECT count(*) FROM playlist_online_items WHERE playlist_id = p.id),
		       COALESCE((SELECT sum(t.duration_ms) FROM playlist_items pi
		                 JOIN tracks t ON t.id = pi.track_id
		                 WHERE pi.playlist_id = p.id), 0) +
		       COALESCE((SELECT sum(duration_ms) FROM playlist_online_items
		                 WHERE playlist_id = p.id), 0),
		       COALESCE((SELECT track_id FROM playlist_items
		                 WHERE playlist_id = p.id ORDER BY position LIMIT 1), 0),
		       (SELECT count(*) FROM playlist_online_items WHERE playlist_id = p.id)
		FROM playlists p
		WHERE p.id = $1 AND p.user_id = $2`, id, user).
		Scan(&p.ID, &p.Name, &p.Description, &p.Origin, &p.Cover, &p.CreatedAt, &p.UpdatedAt,
			&p.TrackCount, &p.DurationMS, &p.CoverTrackID, &p.OnlineCount)
	if errors.Is(err, sql.ErrNoRows) {
		return p, errPlaylistNotFound
	}
	return p, err
}

var errPlaylistNotFound = errors.New("playlist not found")

func (a *App) handlePlaylistDetail(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid playlist id")
		return
	}
	p, err := a.ownedPlaylist(r.Context(), nameOf(r), id)
	if errors.Is(err, errPlaylistNotFound) {
		writeErr(w, 404, "not_found", "歌单不存在")
		return
	}
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}

	rows, err := a.db.QueryContext(r.Context(), `
		SELECT `+trackSelect+`, pi.position, pi.added_at
		FROM playlist_items pi JOIN tracks t ON t.id = pi.track_id
		WHERE pi.playlist_id = $1
		ORDER BY pi.position, pi.added_at`, id)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]PlaylistTrack, 0, p.TrackCount)
	for rows.Next() {
		it := PlaylistTrack{}
		t, err := scanTrack(rows, &it.Position, &it.AddedAt)
		if err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		it.Track = t
		items = append(items, it)
	}
	// 普通用户没有本地曲库权限时，歌单里的本地曲目一并不下发：
	// 只保留在线条目，否则等于绕过开关看了一遍曲库。
	if !a.canReadLibrary(r) {
		items = []PlaylistTrack{}
	}

	onlineItems := make([]PlaylistOnlineItem, 0, p.OnlineCount)
	orows, err := a.db.QueryContext(r.Context(), `
		SELECT source, song_id, title, artist, album, cover, duration_ms, quality, position
		FROM playlist_online_items
		WHERE playlist_id = $1
		ORDER BY position, added_at`, id)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer orows.Close()
	for orows.Next() {
		var it PlaylistOnlineItem
		if err := orows.Scan(&it.Source, &it.SongID, &it.Title, &it.Artist, &it.Album,
			&it.Cover, &it.DurationMs, &it.Quality, &it.Position); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		onlineItems = append(onlineItems, it)
	}

	writeJSON(w, 200, map[string]any{
		"playlist": p,
		"items":    items,
		// 在线曲目单独一组：客户端播放时走 plugins/sqmusic/stream，和本地歌两条链路
		"onlineItems": onlineItems,
		"total":       len(items) + len(onlineItems),
	})
}

func (a *App) handleUpdatePlaylist(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid playlist id")
		return
	}
	var in struct {
		Name        *string `json:"name"`
		Description *string `json:"description"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	user := nameOf(r)
	p, err := a.ownedPlaylist(r.Context(), user, id)
	if errors.Is(err, errPlaylistNotFound) {
		writeErr(w, 404, "not_found", "歌单不存在")
		return
	}
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}

	if in.Name != nil {
		name := strings.TrimSpace(*in.Name)
		if name == "" {
			writeErr(w, 400, "bad_request", "歌单名不能为空")
			return
		}
		if utf8.RuneCountInString(name) > 40 {
			writeErr(w, 400, "bad_request", "歌单名最多 40 个字")
			return
		}
		var dup bool
		if err := a.db.QueryRowContext(r.Context(), `
			SELECT EXISTS (SELECT 1 FROM playlists
			               WHERE user_id = $1 AND lower(name) = lower($2) AND id <> $3)`,
			user, name, id).Scan(&dup); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		if dup {
			writeErr(w, 409, "duplicated", "已经有同名歌单了")
			return
		}
		p.Name = name
	}
	if in.Description != nil {
		p.Description = strings.TrimSpace(*in.Description)
	}

	if _, err := a.db.ExecContext(r.Context(), `
		UPDATE playlists SET name = $1, description = $2, updated_at = now()
		WHERE id = $3 AND user_id = $4`, p.Name, p.Description, id, user); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	p.UpdatedAt = time.Now()
	writeJSON(w, 200, p)
}

func (a *App) handleDeletePlaylist(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid playlist id")
		return
	}
	res, err := a.db.ExecContext(r.Context(),
		`DELETE FROM playlists WHERE id = $1 AND user_id = $2`, id, nameOf(r))
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	if n, _ := res.RowsAffected(); n == 0 {
		writeErr(w, 404, "not_found", "歌单不存在")
		return
	}
	writeJSON(w, 200, map[string]any{"deleted": true, "id": id})
}

func (a *App) handlePlaylistAdd(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid playlist id")
		return
	}
	var in struct {
		TrackID  int64   `json:"trackId"`
		TrackIDs []int64 `json:"trackIds"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	ids := in.TrackIDs
	if in.TrackID > 0 {
		ids = append(ids, in.TrackID)
	}
	// 去重，保持传入顺序：批量"加入歌单"时用户看到的顺序就是列表里的顺序
	uniq := dedupeIDs(ids)
	if len(uniq) == 0 {
		writeErr(w, 400, "bad_request", "trackId 必填")
		return
	}

	user := nameOf(r)
	if _, err := a.ownedPlaylist(r.Context(), user, id); err != nil {
		if errors.Is(err, errPlaylistNotFound) {
			writeErr(w, 404, "not_found", "歌单不存在")
		} else {
			writeErr(w, 500, "db_error", err.Error())
		}
		return
	}

	// 新歌默认插到歌单最前面：position 取「当前最小值 - 批量数量」。
	// 基线只能在循环外算一次；放进循环里每插一首 min 都会变小，批量顺序会反过来。
	// 批量内保持传入顺序：第一首拿到最小的 position，排在最顶部。
	// 三端（鸿蒙 / 安卓 / Windows）都走这个接口，改这里即可同时生效。
	var basePos int
	if err := a.db.QueryRowContext(r.Context(),
		`SELECT COALESCE(min(position), 0) FROM playlist_items WHERE playlist_id = $1`, id).
		Scan(&basePos); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	// 不存在的曲目直接跳过，不因为一首歌让整批失败
	for i, tid := range uniq {
		if _, err := a.db.ExecContext(r.Context(), `
			INSERT INTO playlist_items (playlist_id, track_id, position)
			SELECT $1, $2, $3
			WHERE EXISTS (SELECT 1 FROM tracks WHERE id = $2)
			ON CONFLICT (playlist_id, track_id) DO NOTHING`, id, tid, basePos-len(uniq)+i); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
	}
	_, _ = a.db.ExecContext(r.Context(), `UPDATE playlists SET updated_at = now() WHERE id = $1`, id)

	p, err := a.ownedPlaylist(r.Context(), user, id)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 200, p)
}

func (a *App) handlePlaylistRemove(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid playlist id")
		return
	}
	tid, err := strconv.ParseInt(params(r)["trackId"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid track id")
		return
	}
	res, err := a.db.ExecContext(r.Context(), `
		DELETE FROM playlist_items pi
		USING playlists p
		WHERE p.id = pi.playlist_id AND p.user_id = $1
		  AND pi.playlist_id = $2 AND pi.track_id = $3`, nameOf(r), id, tid)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	if n, _ := res.RowsAffected(); n == 0 {
		// 歌单不存在或歌不在里面，对用户来说都是"没删掉"
		writeErr(w, 404, "not_found", "歌单里没有这首歌")
		return
	}
	_, _ = a.db.ExecContext(r.Context(), `UPDATE playlists SET updated_at = now() WHERE id = $1`, id)
	writeJSON(w, 200, map[string]any{"removed": true, "trackId": tid})
}

func (a *App) handlePlaylistOrder(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid playlist id")
		return
	}
	var in struct {
		TrackIDs []int64 `json:"trackIds"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	user := nameOf(r)
	if _, err := a.ownedPlaylist(r.Context(), user, id); err != nil {
		if errors.Is(err, errPlaylistNotFound) {
			writeErr(w, 404, "not_found", "歌单不存在")
		} else {
			writeErr(w, 500, "db_error", err.Error())
		}
		return
	}

	tx, err := a.db.BeginTx(r.Context(), nil)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer tx.Rollback()
	for i, tid := range in.TrackIDs {
		if _, err := tx.ExecContext(r.Context(),
			`UPDATE playlist_items SET position = $1 WHERE playlist_id = $2 AND track_id = $3`,
			i, id, tid); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
	}
	if _, err := tx.ExecContext(r.Context(),
		`UPDATE playlists SET updated_at = now() WHERE id = $1`, id); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	if err := tx.Commit(); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "count": len(in.TrackIDs)})
}

// dedupeIDs 去掉非正数与重复项，并保留首次出现的顺序。
func dedupeIDs(ids []int64) []int64 {
	seen := make(map[int64]bool, len(ids))
	out := make([]int64, 0, len(ids))
	for _, v := range ids {
		if v > 0 && !seen[v] {
			seen[v] = true
			out = append(out, v)
		}
	}
	return out
}

// ---------------------------------------------------------------- 在线曲目

// PlaylistOnlineItem 是歌单里的一条流媒体曲目。
// 键与 online_favorites 一致：source + song_id，播放时直接喂给 SQMusic。
type PlaylistOnlineItem struct {
	Source     string `json:"source"`
	SongID     string `json:"songId"`
	Title      string `json:"title"`
	Artist     string `json:"artist"`
	Album      string `json:"album"`
	Cover      string `json:"cover"`
	DurationMs int64  `json:"durationMs"`
	Quality    string `json:"quality,omitempty"`
	Position   int    `json:"position"`
}

// handlePlaylistAddOnline 把一首在线歌加进歌单。
// 客户端在"在线搜索/榜单"里长按加歌单时用这条，不必先下载入库。
func (a *App) handlePlaylistAddOnline(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid playlist id")
		return
	}
	var in PlaylistOnlineItem
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	in.Source = strings.TrimSpace(in.Source)
	in.SongID = strings.TrimSpace(in.SongID)
	if in.Source == "" || in.SongID == "" {
		writeErr(w, 400, "bad_request", "source 与 songId 必填")
		return
	}
	if in.Title == "" {
		in.Title = "未知曲目"
	}

	user := nameOf(r)
	if _, err := a.ownedPlaylist(r.Context(), user, id); err != nil {
		if errors.Is(err, errPlaylistNotFound) {
			writeErr(w, 404, "not_found", "歌单不存在")
		} else {
			writeErr(w, 500, "db_error", err.Error())
		}
		return
	}

	if _, err := a.db.ExecContext(r.Context(), `
		INSERT INTO playlist_online_items
			(playlist_id, source, song_id, title, artist, album, cover, duration_ms, quality, position)
		VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,
		        COALESCE((SELECT min(position) FROM playlist_online_items WHERE playlist_id = $1), 0) - 1)
		ON CONFLICT (playlist_id, source, song_id) DO NOTHING`,
		id, in.Source, in.SongID, in.Title, in.Artist, in.Album, in.Cover, in.DurationMs, in.Quality); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	_, _ = a.db.ExecContext(r.Context(), `UPDATE playlists SET updated_at = now() WHERE id = $1`, id)

	p, err := a.ownedPlaylist(r.Context(), user, id)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 200, p)
}

func (a *App) handlePlaylistRemoveOnline(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid playlist id")
		return
	}
	songID := strings.TrimSpace(params(r)["songId"])
	source := strings.TrimSpace(r.URL.Query().Get("source"))
	if songID == "" || source == "" {
		writeErr(w, 400, "bad_request", "songId 与 source 必填")
		return
	}
	res, err := a.db.ExecContext(r.Context(), `
		DELETE FROM playlist_online_items poi
		USING playlists p
		WHERE p.id = poi.playlist_id AND p.user_id = $1
		  AND poi.playlist_id = $2 AND poi.source = $3 AND poi.song_id = $4`,
		nameOf(r), id, source, songID)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	if n, _ := res.RowsAffected(); n == 0 {
		writeErr(w, 404, "not_found", "歌单里没有这首歌")
		return
	}
	_, _ = a.db.ExecContext(r.Context(), `UPDATE playlists SET updated_at = now() WHERE id = $1`, id)
	writeJSON(w, 200, map[string]any{"removed": true, "songId": songID})
}
