package main

import (
	"context"
	"database/sql"
	"fmt"
	"hash/fnv"
	"math"
	"net/http"
	"sort"
	"strconv"
	"strings"
	"time"
)

// 收藏、播放历史、每日推荐。
//
// 这三件事的真相都在服务端：手机、网页、桌面看到的是同一份数据，
// 换设备不会丢。推荐不引入向量模型，先用「收藏 + 最近在听」的
// 歌手/流派偏好做加权，配合按日期固定的随机扰动——
// 同一天刷新结果稳定，第二天自然换一批。

// ---------------------------------------------------------------- 结构

type FavoriteTrack struct {
	Track
	FavoritedAt time.Time `json:"favoritedAt"`
}

type HistoryTrack struct {
	Track
	PlayedAt time.Time `json:"playedAt"`
}

// scanner 让单行和多行查询共用一套字段顺序。
type scanner interface {
	Scan(dest ...any) error
}

// trackSelect 的列顺序必须与 scanTrack 一一对应。
const trackSelect = `t.id, t.title, t.artist, t.album, t.album_artist, t.genre,
	t.track_no, t.disc_no, t.year, t.format, t.size_bytes, t.duration_ms,
	(t.cover_hash <> ''), t.path`

func scanTrack(sc scanner, extra ...any) (Track, error) {
	var t Track
	dest := []any{
		&t.ID, &t.Title, &t.Artist, &t.Album, &t.AlbumArtist, &t.Genre,
		&t.TrackNo, &t.DiscNo, &t.Year, &t.Format, &t.SizeBytes, &t.DurationMS,
		&t.HasCover, &t.Path,
	}
	dest = append(dest, extra...)
	err := sc.Scan(dest...)
	return t, err
}

func clampLimit(v, def, max int) int {
	if v <= 0 {
		return def
	}
	if v > max {
		return max
	}
	return v
}

// ---------------------------------------------------------------- 收藏

func (a *App) handleFavorites(w http.ResponseWriter, r *http.Request) {
	limit := clampLimit(atoiOr(r.URL.Query().Get("limit"), 0), 500, 2000)
	user := nameOf(r)

	// 本地曲库未开放时，本地收藏也不该露出来——里面全是数据库里的文件路径信息。
	// 在线收藏走 /favorites/online，不受影响。
	if !a.canReadLibrary(r) {
		writeJSON(w, 200, map[string]any{"items": []FavoriteTrack{}, "total": 0, "libraryLocked": true})
		return
	}

	rows, err := a.db.QueryContext(r.Context(), `
		SELECT `+trackSelect+`, f.created_at
		FROM favorites f JOIN tracks t ON t.id = f.track_id
		WHERE f.user_id = $1
		ORDER BY f.created_at DESC
		LIMIT $2`, user, limit)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]FavoriteTrack, 0, 32)
	for rows.Next() {
		it := FavoriteTrack{}
		t, err := scanTrack(rows, &it.FavoritedAt)
		if err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		it.Track = t
		items = append(items, it)
	}
	writeJSON(w, 200, map[string]any{"items": items, "total": len(items)})
}

// handleFavoriteIDs 只回 id 列表：客户端进曲库时拿一次，
// 之后点亮爱心不必为每首歌单独请求。
func (a *App) handleFavoriteIDs(w http.ResponseWriter, r *http.Request) {
	if !a.canReadLibrary(r) {
		writeJSON(w, 200, map[string]any{"ids": []int64{}, "libraryLocked": true})
		return
	}
	rows, err := a.db.QueryContext(r.Context(),
		`SELECT track_id FROM favorites WHERE user_id = $1`, nameOf(r))
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	ids := make([]int64, 0, 32)
	for rows.Next() {
		var id int64
		if err := rows.Scan(&id); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		ids = append(ids, id)
	}
	writeJSON(w, 200, map[string]any{"ids": ids})
}

func (a *App) handleFavoriteSet(w http.ResponseWriter, r *http.Request, on bool) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid track id")
		return
	}
	user := nameOf(r)

	if on {
		// 曲目不存在时外键会报错，这里先确认一下，好给出准确的 404
		var exists bool
		if err := a.db.QueryRowContext(r.Context(),
			`SELECT EXISTS (SELECT 1 FROM tracks WHERE id = $1)`, id).Scan(&exists); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		if !exists {
			writeErr(w, 404, "not_found", "track not found")
			return
		}
		_, err = a.db.ExecContext(r.Context(), `
			INSERT INTO favorites (user_id, track_id) VALUES ($1, $2)
			ON CONFLICT (user_id, track_id) DO NOTHING`, user, id)
	} else {
		_, err = a.db.ExecContext(r.Context(),
			`DELETE FROM favorites WHERE user_id = $1 AND track_id = $2`, user, id)
	}
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"trackId": id, "favorited": on})
}

// ---------------------------------------------------------------- 播放历史

func (a *App) handleReportPlay(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid track id")
		return
	}
	var in struct {
		PositionMS int `json:"positionMs"`
	}
	_ = decode(r, &in)

	// 30 秒内同一首歌的重复上报直接忽略（拖动进度、暂停再播都会触发）。
	// 用 SQL 判重而不是在内存里记，多实例部署也不会重复。
	res, err := a.db.ExecContext(r.Context(), `
		INSERT INTO play_history (user_id, track_id, position_ms)
		SELECT $1, $2, $3
		WHERE EXISTS (SELECT 1 FROM tracks WHERE id = $2)
		  AND NOT EXISTS (
			SELECT 1 FROM play_history
			WHERE user_id = $1 AND track_id = $2 AND played_at > now() - interval '30 seconds'
		  )`, nameOf(r), id, in.PositionMS)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	n, _ := res.RowsAffected()
	writeJSON(w, 202, map[string]any{"recorded": n > 0})
}

func (a *App) handleHistory(w http.ResponseWriter, r *http.Request) {
	limit := clampLimit(atoiOr(r.URL.Query().Get("limit"), 0), 50, 500)

	// 同上：本地播放历史来自曲库，普通用户无权限时只给在线历史。
	if !a.canReadLibrary(r) {
		writeJSON(w, 200, map[string]any{"items": []HistoryTrack{}, "total": 0, "libraryLocked": true})
		return
	}

	// DISTINCT ON 先按歌曲去重保留最近一次，再按时间倒序——
	// 否则单曲循环一晚上，历史里就只剩这一首。
	rows, err := a.db.QueryContext(r.Context(), `
		SELECT * FROM (
			SELECT DISTINCT ON (h.track_id) `+trackSelect+`, h.played_at
			FROM play_history h JOIN tracks t ON t.id = h.track_id
			WHERE h.user_id = $1
			ORDER BY h.track_id, h.played_at DESC
		) s
		ORDER BY s.played_at DESC
		LIMIT $2`, nameOf(r), limit)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]HistoryTrack, 0, 32)
	for rows.Next() {
		it := HistoryTrack{}
		t, err := scanTrack(rows, &it.PlayedAt)
		if err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		it.Track = t
		items = append(items, it)
	}
	writeJSON(w, 200, map[string]any{"items": items, "total": len(items)})
}

// ---------------------------------------------------------------- 每日推荐

// preference 是从收藏与历史里归纳出来的口味权重。
type preference struct {
	artists      map[string]float64
	genres       map[string]float64
	albums       map[string]float64
	recent       map[int64]time.Time
	favCount     int
	historyCount int
}

func (a *App) loadPreference(ctx context.Context, user string) (preference, error) {
	p := preference{
		artists: map[string]float64{},
		genres:  map[string]float64{},
		albums:  map[string]float64{},
		recent:  map[int64]time.Time{},
	}

	add := func(dst map[string]float64, key string, w float64) {
		key = strings.ToLower(strings.TrimSpace(key))
		if key == "" {
			return
		}
		dst[key] += w
	}

	// 收藏权重 2，历史权重 1；都只看最近 90 天，口味会随时间漂移。
	for _, spec := range []struct {
		sql string
		w   float64
	}{
		{`SELECT t.artist, count(*) FROM favorites f JOIN tracks t ON t.id = f.track_id
		  WHERE f.user_id = $1 GROUP BY 1`, 2},
		{`SELECT t.artist, count(*) FROM play_history h JOIN tracks t ON t.id = h.track_id
		  WHERE h.user_id = $1 AND h.played_at > now() - interval '90 days' GROUP BY 1`, 1},
	} {
		if err := collectWeights(ctx, a.db, spec.sql, user, spec.w, func(k string, w float64) {
			add(p.artists, k, w)
		}); err != nil {
			return p, err
		}
	}

	for _, spec := range []struct {
		sql string
		w   float64
	}{
		{`SELECT t.genre, count(*) FROM favorites f JOIN tracks t ON t.id = f.track_id
		  WHERE f.user_id = $1 GROUP BY 1`, 2},
		{`SELECT t.genre, count(*) FROM play_history h JOIN tracks t ON t.id = h.track_id
		  WHERE h.user_id = $1 AND h.played_at > now() - interval '90 days' GROUP BY 1`, 1},
	} {
		if err := collectWeights(ctx, a.db, spec.sql, user, spec.w, func(k string, w float64) {
			add(p.genres, k, w)
		}); err != nil {
			return p, err
		}
	}

	if err := collectWeights(ctx, a.db,
		`SELECT t.album, count(*) FROM favorites f JOIN tracks t ON t.id = f.track_id
		 WHERE f.user_id = $1 GROUP BY 1`, user, 1, func(k string, w float64) {
			add(p.albums, k, w)
		}); err != nil {
		return p, err
	}

	if err := a.db.QueryRowContext(ctx,
		`SELECT count(*) FROM favorites WHERE user_id = $1`, user).Scan(&p.favCount); err != nil {
		return p, err
	}
	if err := a.db.QueryRowContext(ctx,
		`SELECT count(*) FROM play_history WHERE user_id = $1 AND played_at > now() - interval '90 days'`,
		user).Scan(&p.historyCount); err != nil {
		return p, err
	}

	rows, err := a.db.QueryContext(ctx, `
		SELECT track_id, max(played_at) FROM play_history
		WHERE user_id = $1 AND played_at > now() - interval '7 days'
		GROUP BY track_id`, user)
	if err != nil {
		return p, err
	}
	defer rows.Close()
	for rows.Next() {
		var id int64
		var ts time.Time
		if err := rows.Scan(&id, &ts); err != nil {
			return p, err
		}
		p.recent[id] = ts
	}
	return p, rows.Err()
}

func collectWeights(ctx context.Context, db *sql.DB, q, user string, w float64, fn func(string, float64)) error {
	rows, err := db.QueryContext(ctx, q, user)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var k string
		var n int
		if err := rows.Scan(&k, &n); err != nil {
			return err
		}
		fn(k, float64(n)*w)
	}
	return rows.Err()
}

// candidateTracks 取候选池。上限是有意为之：推荐不需要全库精确排序，
// 几千首足够覆盖口味，也避免每次刷新都扫几十万行。
func (a *App) candidateTracks(ctx context.Context, limit int) ([]Track, error) {
	rows, err := a.db.QueryContext(ctx, `
		SELECT `+trackSelect+` FROM tracks t
		ORDER BY t.updated_at DESC
		LIMIT $1`, limit)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	out := make([]Track, 0, limit)
	for rows.Next() {
		t, err := scanTrack(rows)
		if err != nil {
			return nil, err
		}
		out = append(out, t)
	}
	return out, rows.Err()
}

// jitter 给每首歌一个 0~1.5 的确定性扰动：seed 相同（同一天、同一用户）
// 顺序就相同，换一天整体换一批，但不至于把最匹配的歌挤下去。
func jitter(seed string, id int64) float64 {
	h := fnv.New64a()
	_, _ = h.Write([]byte(seed))
	_, _ = h.Write([]byte(strconv.FormatInt(id, 10)))
	return float64(h.Sum64()%1000) / 1000 * 1.5
}

// rankTracks 是纯函数：不碰数据库，方便单测。
func rankTracks(cands []Track, p preference, seed string, now time.Time, limit int) []Track {
	type scored struct {
		t     Track
		score float64
	}
	list := make([]scored, 0, len(cands))

	for _, t := range cands {
		s := 1.0
		s += 3.5 * math.Log1p(p.artists[strings.ToLower(strings.TrimSpace(t.Artist))])
		s += 1.5 * math.Log1p(p.genres[strings.ToLower(strings.TrimSpace(t.Genre))])
		s += 0.8 * math.Log1p(p.albums[strings.ToLower(strings.TrimSpace(t.Album))])

		if ts, ok := p.recent[t.ID]; ok {
			switch age := now.Sub(ts); {
			case age < 6*time.Hour:
				s -= 100 // 刚听过，本轮直接沉底
			case age < 72*time.Hour:
				s -= 2.5
			}
		}
		s += jitter(seed, t.ID)
		list = append(list, scored{t: t, score: s})
	}

	sort.SliceStable(list, func(i, j int) bool {
		if list[i].score != list[j].score {
			return list[i].score > list[j].score
		}
		return list[i].t.ID < list[j].t.ID
	})

	if limit > 0 && len(list) > limit {
		list = list[:limit]
	}
	out := make([]Track, 0, len(list))
	for _, s := range list {
		out = append(out, s.t)
	}
	return out
}

func (a *App) handleDaily(w http.ResponseWriter, r *http.Request) {
	limit := clampLimit(atoiOr(r.URL.Query().Get("limit"), 0), 30, 100)
	refresh := atoiOr(r.URL.Query().Get("refresh"), 0)
	user := nameOf(r)

	p, err := a.loadPreference(r.Context(), user)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	cands, err := a.candidateTracks(r.Context(), 8000)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}

	now := time.Now()
	date := now.Format("2006-01-02")

	// refresh>0 是「换一批」：换 salt 让抖动重排，并把一天内听过的先剔出去。
	seed := date + "|" + user
	if refresh > 0 {
		seed = fmt.Sprintf("%s|r%d", seed, refresh)
		fresh := make([]Track, 0, len(cands))
		for _, t := range cands {
			if ts, ok := p.recent[t.ID]; ok && now.Sub(ts) < 24*time.Hour {
				continue
			}
			fresh = append(fresh, t)
		}
		// 曲库太小时不能因为剔除而变空，退回全量。
		if len(fresh) >= limit {
			cands = fresh
		}
	}

	items := rankTracks(cands, p, seed, now, limit)

	writeJSON(w, 200, map[string]any{
		"date":    date,
		"items":   items,
		"total":   len(items),
		"refresh": refresh,
		"basedOn": map[string]int{
			"favorites": p.favCount,
			"history":   p.historyCount,
		},
	})
}

func atoiOr(s string, def int) int {
	n, err := strconv.Atoi(s)
	if err != nil {
		return def
	}
	return n
}
