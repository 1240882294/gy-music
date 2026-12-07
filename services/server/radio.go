package main

import (
	"database/sql"
	"net/http"
	"strconv"
)

// 相似歌曲（电台续播）。
//
// 队列放完以后不能就这么停住——用户点了"播放全部"，期待的是继续有歌。
// 这里不引入音频特征，先用最可靠的三条线索：同歌手 > 同专辑 > 同流派。
// 近 2 小时已经听过的排在候选之外，避免电台反复回锅同一批歌。

type RadioSeed struct {
	ID     int64  `json:"id"`
	Title  string `json:"title"`
	Artist string `json:"artist"`
	Album  string `json:"album"`
	Genre  string `json:"genre"`
}

func (a *App) handleSimilar(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(r.URL.Query().Get("id"), 10, 64)
	if err != nil || id <= 0 {
		writeErr(w, 400, "bad_request", "id 不合法")
		return
	}
	limit := clampLimit(atoiOr(r.URL.Query().Get("limit"), 0), 20, 100)

	var seed RadioSeed
	seed.ID = id
	err = a.db.QueryRowContext(r.Context(),
		`SELECT title, artist, album, genre FROM tracks WHERE id = $1`, id).
		Scan(&seed.Title, &seed.Artist, &seed.Album, &seed.Genre)
	if err == sql.ErrNoRows {
		writeErr(w, 404, "not_found", "曲目不存在")
		return
	}
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}

	// 没有足够标签时（例如整库都没流派），退化为"随机但不重复"，
	// 也比队列戛然而止好。
	hasSignal := seed.Artist != "" || seed.Album != "" || seed.Genre != ""

	query := `
		SELECT ` + trackSelect + `
		FROM tracks t
		WHERE t.id <> $1
		  AND NOT EXISTS (
		    SELECT 1 FROM play_history h
		    WHERE h.user_id = $5 AND h.track_id = t.id
		      AND h.played_at > now() - interval '2 hours'
		  )
		  AND (($2 <> '' AND t.artist = $2)
		       OR ($3 <> '' AND t.album = $3)
		       OR ($4 <> '' AND t.genre = $4))
		ORDER BY (CASE WHEN t.artist = $2 THEN 3 ELSE 0 END
		        + CASE WHEN t.album = $3 THEN 2 ELSE 0 END
		        + CASE WHEN t.genre = $4 THEN 2 ELSE 0 END) DESC,
		         ((t.id * 37 + $1 * 11) % 97), t.id
		LIMIT $6`
	if !hasSignal {
		query = `
			SELECT ` + trackSelect + `
			FROM tracks t
			WHERE t.id <> $1
			  AND NOT EXISTS (
			    SELECT 1 FROM play_history h
			    WHERE h.user_id = $5 AND h.track_id = t.id
			      AND h.played_at > now() - interval '2 hours'
			  )
			ORDER BY ((t.id * 37 + $1 * 11) % 97), t.id
			LIMIT $6`
	}

	rows, err := a.db.QueryContext(r.Context(), query,
		seed.ID, seed.Artist, seed.Album, seed.Genre, nameOf(r), limit)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	defer rows.Close()

	items := make([]Track, 0, limit)
	for rows.Next() {
		t, err := scanTrack(rows)
		if err != nil {
			writeErr(w, 500, "db_error", err.Error())
			return
		}
		items = append(items, t)
	}

	// 近 2 小时全听过、或曲库只有这一首，会拿到空数组；
	// 这时按"最久没听"补一批，保证电台不会变成"放完就停"，
	// 也不会立刻把刚放过的歌原样再放一遍。
	if len(items) == 0 {
		rows2, err := a.db.QueryContext(r.Context(), `
			SELECT `+trackSelect+` FROM tracks t
			WHERE t.id <> $1
			ORDER BY (
			  SELECT max(h.played_at) FROM play_history h
			  WHERE h.user_id = $2 AND h.track_id = t.id
			) NULLS FIRST,
			((t.id * 37 + $1 * 11) % 97), t.id
			LIMIT $3`, seed.ID, nameOf(r), limit)
		if err == nil {
			defer rows2.Close()
			for rows2.Next() {
				t, err := scanTrack(rows2)
				if err != nil {
					break
				}
				items = append(items, t)
			}
		}
	}

	writeJSON(w, 200, map[string]any{
		"seed":  seed,
		"items": items,
		"total": len(items),
	})
}
