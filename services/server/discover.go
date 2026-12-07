package main

import (
	"net/http"
	"strconv"
	"strings"
)

// 搜索与浏览：把"曲库里有什么"变成可用的入口。
//
// 搜索按相关度排序而不是简单的时间倒序：标题完全匹配 > 标题前缀 >
// 标题包含 > 歌手 > 专辑 > 流派。曲库上千首时，这个差别很明显。
// 同时返回歌手 / 专辑两类聚合，客户端可以一次把"你可能想找的"都展示出来。

type FacetArtist struct {
	Name  string `json:"name"`
	Count int    `json:"count"`
}

type FacetAlbum struct {
	Name   string `json:"name"`
	Artist string `json:"artist"`
	Count  int    `json:"count"`
	Year   int    `json:"year"`
}

func (a *App) handleLibrarySearch(w http.ResponseWriter, r *http.Request) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	if q == "" {
		writeErr(w, 400, "bad_request", "搜索词不能为空")
		return
	}
	limit := clampLimit(atoiOr(r.URL.Query().Get("limit"), 0), 40, 200)
	offset := atoiOr(r.URL.Query().Get("offset"), 0)
	if offset < 0 {
		offset = 0
	}

	var total int
	if err := a.db.QueryRowContext(r.Context(), `
		SELECT count(*) FROM tracks
		WHERE title ILIKE $1 OR artist ILIKE $1 OR album ILIKE $1 OR genre ILIKE $1`,
		"%"+q+"%").Scan(&total); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}

	rows, err := a.db.QueryContext(r.Context(), `
		SELECT `+trackSelect+`,
		       CASE
		         WHEN lower(t.title) = lower($1) THEN 0
		         WHEN t.title ILIKE $2 THEN 1
		         WHEN t.title ILIKE $3 THEN 2
		         WHEN lower(t.artist) = lower($1) THEN 3
		         WHEN t.artist ILIKE $2 THEN 4
		         WHEN t.artist ILIKE $3 THEN 5
		         WHEN t.album ILIKE $2 THEN 6
		         WHEN t.album ILIKE $3 THEN 7
		         ELSE 8
		       END AS rank
		FROM tracks t
		WHERE t.title ILIKE $3 OR t.artist ILIKE $3 OR t.album ILIKE $3 OR t.genre ILIKE $3
		ORDER BY rank, t.artist, t.album, COALESCE(NULLIF(t.track_no, 0), 9999), t.title
		LIMIT $4 OFFSET $5`,
		q, q+"%", "%"+q+"%", limit, offset)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]Track, 0, limit)
	for rows.Next() {
		var rank int
		t, err := scanTrack(rows, &rank)
		if err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		items = append(items, t)
	}

	artists := make([]FacetArtist, 0, 5)
	if ar, err := a.db.QueryContext(r.Context(), `
		SELECT artist, count(*)::int FROM tracks
		WHERE artist <> '' AND artist ILIKE $1
		GROUP BY artist
		ORDER BY (lower(artist) = lower($2)) DESC, count(*) DESC, artist
		LIMIT 5`, "%"+q+"%", q); err == nil {
		defer ar.Close()
		for ar.Next() {
			var f FacetArtist
			if err := ar.Scan(&f.Name, &f.Count); err == nil {
				artists = append(artists, f)
			}
		}
	}

	albums := make([]FacetAlbum, 0, 5)
	if al, err := a.db.QueryContext(r.Context(), `
		SELECT album, COALESCE(NULLIF(min(album_artist), ''), min(artist)) AS a,
		       count(*)::int, COALESCE(min(year), 0)
		FROM tracks
		WHERE album <> '' AND (album ILIKE $1 OR artist ILIKE $1)
		GROUP BY album
		ORDER BY (lower(album) = lower($2)) DESC, count(*) DESC, album
		LIMIT 5`, "%"+q+"%", q); err == nil {
		defer al.Close()
		for al.Next() {
			var f FacetAlbum
			if err := al.Scan(&f.Name, &f.Artist, &f.Count, &f.Year); err == nil {
				albums = append(albums, f)
			}
		}
	}

	writeJSON(w, 200, map[string]any{
		"query":   q,
		"items":   items,
		"total":   total,
		"artists": artists,
		"albums":  albums,
	})
}

// ---------------------------------------------------------------- 专辑

type Album struct {
	Name       string `json:"name"`
	Artist     string `json:"artist"`
	TrackCount int    `json:"trackCount"`
	Year       int    `json:"year"`
	DurationMS int64  `json:"durationMs"`
	CoverTrack int64  `json:"coverTrackId"`
}

func (a *App) handleAlbums(w http.ResponseWriter, r *http.Request) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	limit := clampLimit(atoiOr(r.URL.Query().Get("limit"), 0), 60, 300)
	offset := atoiOr(r.URL.Query().Get("offset"), 0)
	if offset < 0 {
		offset = 0
	}

	where := "WHERE album <> ''"
	args := []any{}
	if q != "" {
		where += " AND (album ILIKE $1 OR artist ILIKE $1 OR album_artist ILIKE $1)"
		args = append(args, "%"+q+"%")
	}

	var total int
	if err := a.db.QueryRowContext(r.Context(),
		`SELECT count(*) FROM (SELECT 1 FROM tracks `+where+` GROUP BY album) s`, args...).
		Scan(&total); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}

	// 排序字段只从白名单里取，不拼接用户输入
	order := "ORDER BY max(updated_at) DESC, album"
	switch r.URL.Query().Get("sort") {
	case "name":
		order = "ORDER BY album"
	case "count":
		order = "ORDER BY count(*) DESC, album"
	}

	args = append(args, limit, offset)
	rows, err := a.db.QueryContext(r.Context(), `
		SELECT album,
		       COALESCE(NULLIF(min(album_artist), ''), min(artist)) AS artist,
		       count(*)::int,
		       COALESCE(min(year), 0),
		       COALESCE(sum(duration_ms), 0)::bigint,
		       COALESCE(min(id), 0)::bigint
		FROM tracks `+where+`
		GROUP BY album
		`+order+`
		LIMIT $`+strconv.Itoa(len(args)-1)+` OFFSET $`+strconv.Itoa(len(args)), args...)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]Album, 0, limit)
	for rows.Next() {
		var al Album
		if err := rows.Scan(&al.Name, &al.Artist, &al.TrackCount, &al.Year, &al.DurationMS, &al.CoverTrack); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		items = append(items, al)
	}
	writeJSON(w, 200, map[string]any{"items": items, "total": total})
}

func (a *App) handleAlbumTracks(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimSpace(r.URL.Query().Get("album"))
	if name == "" {
		writeErr(w, 400, "bad_request", "album 不能为空")
		return
	}
	artist := strings.TrimSpace(r.URL.Query().Get("artist"))
	rows, err := a.db.QueryContext(r.Context(), `
		SELECT `+trackSelect+` FROM tracks t
		WHERE t.album = $1 AND ($2 = '' OR t.artist = $2)
		ORDER BY COALESCE(NULLIF(t.disc_no, 0), 1), COALESCE(NULLIF(t.track_no, 0), 9999), t.title`,
		name, artist)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]Track, 0, 16)
	for rows.Next() {
		t, err := scanTrack(rows)
		if err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		items = append(items, t)
	}
	writeJSON(w, 200, map[string]any{"album": name, "items": items, "total": len(items)})
}

// ---------------------------------------------------------------- 歌手

type Artist struct {
	Name       string `json:"name"`
	TrackCount int    `json:"trackCount"`
	AlbumCount int    `json:"albumCount"`
	CoverTrack int64  `json:"coverTrackId"`
}

func (a *App) handleArtists(w http.ResponseWriter, r *http.Request) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	limit := clampLimit(atoiOr(r.URL.Query().Get("limit"), 0), 60, 300)
	offset := atoiOr(r.URL.Query().Get("offset"), 0)
	if offset < 0 {
		offset = 0
	}

	where := "WHERE artist <> ''"
	args := []any{}
	if q != "" {
		where += " AND artist ILIKE $1"
		args = append(args, "%"+q+"%")
	}

	var total int
	if err := a.db.QueryRowContext(r.Context(),
		`SELECT count(DISTINCT artist) FROM tracks `+where, args...).Scan(&total); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}

	order := "ORDER BY count(*) DESC, artist"
	switch r.URL.Query().Get("sort") {
	case "name":
		order = "ORDER BY artist"
	}

	args = append(args, limit, offset)
	rows, err := a.db.QueryContext(r.Context(), `
		SELECT artist, count(*)::int, count(DISTINCT NULLIF(album, ''))::int,
		       COALESCE(min(id), 0)::bigint
		FROM tracks `+where+`
		GROUP BY artist
		`+order+`
		LIMIT $`+strconv.Itoa(len(args)-1)+` OFFSET $`+strconv.Itoa(len(args)), args...)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]Artist, 0, limit)
	for rows.Next() {
		var ar Artist
		if err := rows.Scan(&ar.Name, &ar.TrackCount, &ar.AlbumCount, &ar.CoverTrack); err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		items = append(items, ar)
	}
	writeJSON(w, 200, map[string]any{"items": items, "total": total})
}

func (a *App) handleArtistTracks(w http.ResponseWriter, r *http.Request) {
	name := strings.TrimSpace(r.URL.Query().Get("artist"))
	if name == "" {
		writeErr(w, 400, "bad_request", "artist 不能为空")
		return
	}
	rows, err := a.db.QueryContext(r.Context(), `
		SELECT `+trackSelect+` FROM tracks t
		WHERE t.artist = $1
		ORDER BY t.album, COALESCE(NULLIF(t.disc_no, 0), 1),
		         COALESCE(NULLIF(t.track_no, 0), 9999), t.title`, name)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]Track, 0, 32)
	for rows.Next() {
		t, err := scanTrack(rows)
		if err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		items = append(items, t)
	}
	writeJSON(w, 200, map[string]any{"artist": name, "items": items, "total": len(items)})
}

// ---------------------------------------------------------------- 聆听报告

type RankItem struct {
	Name       string `json:"name"`
	Sub        string `json:"sub,omitempty"`
	Count      int    `json:"count"`
	TrackID    int64  `json:"trackId,omitempty"`
	DurationMS int64  `json:"durationMs,omitempty"`
}

type DayCount struct {
	Date  string `json:"date"`
	Count int    `json:"count"`
}

type ListeningStats struct {
	TotalMS    int64      `json:"totalMs"`
	Plays      int        `json:"plays"`
	Days       int        `json:"days"`
	Tracks     int        `json:"tracks"`
	Artists    int        `json:"artists"`
	Albums     int        `json:"albums"`
	Favorites  int        `json:"favorites"`
	TopTracks  []RankItem `json:"topTracks"`
	TopArtists []RankItem `json:"topArtists"`
	TopGenres  []RankItem `json:"topGenres"`
	Heatmap    []DayCount `json:"heatmap"`
	// 历史记的是"起播"，时长按曲目完整长度估算，界面上要说明这一点。
	Estimated bool `json:"estimated"`
}

func (a *App) handleListeningStats(w http.ResponseWriter, r *http.Request) {
	user := nameOf(r)
	ctx := r.Context()
	s := ListeningStats{
		TopTracks:  []RankItem{},
		TopArtists: []RankItem{},
		TopGenres:  []RankItem{},
		Heatmap:    []DayCount{},
		Estimated:  true,
	}

	if err := a.db.QueryRowContext(ctx, `
		SELECT COALESCE(sum(t.duration_ms), 0)::bigint, count(*)::int,
		       count(DISTINCT (h.played_at AT TIME ZONE 'Asia/Shanghai')::date)::int,
		       count(DISTINCT h.track_id)::int,
		       count(DISTINCT NULLIF(t.artist, ''))::int,
		       count(DISTINCT NULLIF(t.album, ''))::int
		FROM play_history h JOIN tracks t ON t.id = h.track_id
		WHERE h.user_id = $1`, user).
		Scan(&s.TotalMS, &s.Plays, &s.Days, &s.Tracks, &s.Artists, &s.Albums); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	if err := a.db.QueryRowContext(ctx,
		`SELECT count(*)::int FROM favorites WHERE user_id = $1`, user).Scan(&s.Favorites); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}

	rows, err := a.db.QueryContext(ctx, `
		SELECT t.id, t.title, t.artist, count(*)::int, COALESCE(sum(t.duration_ms), 0)::bigint
		FROM play_history h JOIN tracks t ON t.id = h.track_id
		WHERE h.user_id = $1
		GROUP BY t.id, t.title, t.artist
		ORDER BY count(*) DESC, max(h.played_at) DESC
		LIMIT 10`, user)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	for rows.Next() {
		var it RankItem
		var id int64
		if err := rows.Scan(&id, &it.Name, &it.Sub, &it.Count, &it.DurationMS); err != nil {
			rows.Close()
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		it.TrackID = id
		s.TopTracks = append(s.TopTracks, it)
	}
	rows.Close()

	if rows, err = a.db.QueryContext(ctx, `
		SELECT t.artist, count(*)::int FROM play_history h JOIN tracks t ON t.id = h.track_id
		WHERE h.user_id = $1 AND t.artist <> ''
		GROUP BY t.artist ORDER BY count(*) DESC, t.artist LIMIT 10`, user); err == nil {
		for rows.Next() {
			var it RankItem
			if err := rows.Scan(&it.Name, &it.Count); err == nil {
				s.TopArtists = append(s.TopArtists, it)
			}
		}
		rows.Close()
	}

	if rows, err = a.db.QueryContext(ctx, `
		SELECT t.genre, count(*)::int FROM play_history h JOIN tracks t ON t.id = h.track_id
		WHERE h.user_id = $1 AND t.genre <> ''
		GROUP BY t.genre ORDER BY count(*) DESC, t.genre LIMIT 8`, user); err == nil {
		for rows.Next() {
			var it RankItem
			if err := rows.Scan(&it.Name, &it.Count); err == nil {
				s.TopGenres = append(s.TopGenres, it)
			}
		}
		rows.Close()
	}

	if rows, err = a.db.QueryContext(ctx, `
		SELECT to_char(h.played_at AT TIME ZONE 'Asia/Shanghai', 'YYYY-MM-DD') AS d,
		       count(*)::int
		FROM play_history h
		WHERE h.user_id = $1 AND h.played_at > now() - interval '182 days'
		GROUP BY d ORDER BY d`, user); err == nil {
		for rows.Next() {
			var d DayCount
			if err := rows.Scan(&d.Date, &d.Count); err == nil {
				s.Heatmap = append(s.Heatmap, d)
			}
		}
		rows.Close()
	}

	writeJSON(w, 200, s)
}
