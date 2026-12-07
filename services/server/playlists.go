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
	CreatedAt    time.Time `json:"createdAt"`
	UpdatedAt    time.Time `json:"updatedAt"`
}

type PlaylistTrack struct {
	Track
	Position int       `json:"position"`
	AddedAt  time.Time `json:"addedAt"`
}

func (a *App) handlePlaylists(w http.ResponseWriter, r *http.Request) {
	user := nameOf(r)
	rows, err := a.db.QueryContext(r.Context(), `
		SELECT p.id, p.name, p.description, p.created_at, p.updated_at,
		       count(pi.track_id)::int AS n,
		       COALESCE(sum(t.duration_ms), 0)::bigint AS dur,
		       COALESCE((array_agg(pi.track_id ORDER BY pi.position)
		                 FILTER (WHERE pi.track_id IS NOT NULL))[1], 0)::bigint AS cover
		FROM playlists p
		LEFT JOIN playlist_items pi ON pi.playlist_id = p.id
		LEFT JOIN tracks t ON t.id = pi.track_id
		WHERE p.user_id = $1
		GROUP BY p.id
		ORDER BY p.updated_at DESC, p.id DESC`, user)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]Playlist, 0, 8)
	for rows.Next() {
		var p Playlist
		if err := rows.Scan(&p.ID, &p.Name, &p.Description, &p.CreatedAt, &p.UpdatedAt,
			&p.TrackCount, &p.DurationMS, &p.CoverTrackID); err != nil {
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
		SELECT p.id, p.name, p.description, p.created_at, p.updated_at,
		       (SELECT count(*)::int FROM playlist_items WHERE playlist_id = p.id),
		       COALESCE((SELECT sum(t.duration_ms) FROM playlist_items pi
		                 JOIN tracks t ON t.id = pi.track_id
		                 WHERE pi.playlist_id = p.id), 0)::bigint,
		       COALESCE((SELECT track_id FROM playlist_items
		                 WHERE playlist_id = p.id ORDER BY position LIMIT 1), 0)::bigint
		FROM playlists p
		WHERE p.id = $1 AND p.user_id = $2`, id, user).
		Scan(&p.ID, &p.Name, &p.Description, &p.CreatedAt, &p.UpdatedAt,
			&p.TrackCount, &p.DurationMS, &p.CoverTrackID)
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
	writeJSON(w, 200, map[string]any{"playlist": p, "items": items, "total": len(items)})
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

	// 不存在的曲目直接跳过，不因为一首歌让整批失败
	for _, tid := range uniq {
		if _, err := a.db.ExecContext(r.Context(), `
			INSERT INTO playlist_items (playlist_id, track_id, position)
			SELECT $1, $2,
			       COALESCE((SELECT max(position) FROM playlist_items WHERE playlist_id = $1), 0) + 1
			WHERE EXISTS (SELECT 1 FROM tracks WHERE id = $2)
			ON CONFLICT (playlist_id, track_id) DO NOTHING`, id, tid); err != nil {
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
