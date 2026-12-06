package main

import (
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"time"
)

// ---------------------------------------------------------------- settings

func (a *App) getSetting(ctx context.Context, key string, v any) (bool, error) {
	var raw []byte
	err := a.db.QueryRowContext(ctx, `SELECT value FROM settings WHERE key = $1`, key).Scan(&raw)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil
	}
	if err != nil {
		return false, err
	}
	return true, json.Unmarshal(raw, v)
}

func (a *App) putSetting(ctx context.Context, key string, v any) error {
	raw, err := json.Marshal(v)
	if err != nil {
		return err
	}
	_, err = a.db.ExecContext(ctx, `
		INSERT INTO settings (key, value, updated_at) VALUES ($1, $2, now())
		ON CONFLICT (key) DO UPDATE SET value = EXCLUDED.value, updated_at = now()
	`, key, raw)
	return err
}

// ---------------------------------------------------------------- plugins

type Source struct {
	ID      string `json:"id"`      // sqmusic 的 plugName
	Label   string `json:"label"`   // 中文名
	Enabled bool   `json:"enabled"`
}

type PluginConfig struct {
	ID         string    `json:"id"`
	Name       string    `json:"name"`
	BaseURL    string    `json:"baseUrl"`
	Username   string    `json:"username,omitempty"`
	Password   string    `json:"password,omitempty"`
	Enabled    bool      `json:"enabled"`
	Sources    []Source  `json:"sources"`
	LastTestAt time.Time `json:"lastTestAt,omitempty"`
	LastTestOK bool      `json:"lastTestOk"`
	LastError  string    `json:"lastError,omitempty"`
}

// 默认音源列表，与 SQMusic 插件的 plugName 对应。
// 若上游改名，在管理后台"高级"里改，不要改代码。
var defaultSources = []Source{
	{ID: "kw", Label: "酷我音乐", Enabled: true},
	{ID: "wy", Label: "网易云音乐"},
	{ID: "qq", Label: "QQ 音乐"},
	{ID: "qqvip", Label: "QQ 音乐 VIP"},
	{ID: "kg", Label: "酷狗音乐"},
	{ID: "mg", Label: "咪咕音乐"},
	{ID: "apple", Label: "Apple Music"},
	{ID: "tidal", Label: "Tidal"},
}

func defaultPlugin() PluginConfig {
	return PluginConfig{
		ID:      "sqmusic",
		Name:    "SQMusic",
		BaseURL: "",
		Enabled: false,
		Sources: defaultSources,
	}
}

func (a *App) loadPlugin(ctx context.Context) (PluginConfig, error) {
	p := defaultPlugin()
	found, err := a.getSetting(ctx, "plugin:sqmusic", &p)
	if err != nil {
		return p, err
	}
	if !found {
		return p, nil
	}
	if len(p.Sources) == 0 {
		p.Sources = defaultSources
	}
	return p, nil
}

func (a *App) savePlugin(ctx context.Context, p PluginConfig) error {
	return a.putSetting(ctx, "plugin:sqmusic", p)
}

// ---------------------------------------------------------------- tracks

type Track struct {
	ID          int64  `json:"id"`
	Title       string `json:"title"`
	Artist      string `json:"artist"`
	Album       string `json:"album"`
	AlbumArtist string `json:"albumArtist,omitempty"`
	Genre       string `json:"genre,omitempty"`
	TrackNo     int    `json:"trackNo,omitempty"`
	DiscNo      int    `json:"discNo,omitempty"`
	Year        int    `json:"year,omitempty"`
	Format      string `json:"format"`
	SizeBytes   int64  `json:"sizeBytes"`
	DurationMS  int    `json:"durationMs"`
	// 有内嵌封面。客户端据此决定要不要请求 /cover/{id}，
	// 否则每一行都会打一次必然 404 的请求。
	HasCover bool   `json:"hasCover"`
	Path     string `json:"path,omitempty"`
}

type Stats struct {
	Tracks    int            `json:"tracks"`
	Artists   int            `json:"artists"`
	Albums    int            `json:"albums"`
	TotalSize int64          `json:"totalSizeBytes"`
	ByFormat  map[string]int `json:"byFormat"`
	LastScan  time.Time      `json:"lastScanAt,omitempty"`
	Scanning  bool           `json:"scanning"`
}

func (a *App) libraryStats(ctx context.Context) (Stats, error) {
	s := Stats{ByFormat: map[string]int{}}
	if err := a.db.QueryRowContext(ctx, `
		SELECT count(*), count(DISTINCT NULLIF(artist,'')), count(DISTINCT NULLIF(album,'')), COALESCE(sum(size_bytes),0)
		FROM tracks`).Scan(&s.Tracks, &s.Artists, &s.Albums, &s.TotalSize); err != nil {
		return s, err
	}
	rows, err := a.db.QueryContext(ctx, `SELECT format, count(*) FROM tracks GROUP BY format`)
	if err != nil {
		return s, err
	}
	defer rows.Close()
	for rows.Next() {
		var f string
		var n int
		if err := rows.Scan(&f, &n); err != nil {
			return s, err
		}
		s.ByFormat[f] = n
	}
	s.Scanning = a.scan.Running()
	s.LastScan = a.scan.LastRun()
	return s, nil
}

func (a *App) listTracks(ctx context.Context, q string, limit, offset int) ([]Track, int, error) {
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	where := ""
	args := []any{}
	if q != "" {
		where = `WHERE title ILIKE $1 OR artist ILIKE $1 OR album ILIKE $1`
		args = append(args, "%"+q+"%")
	}
	var total int
	if err := a.db.QueryRowContext(ctx, `SELECT count(*) FROM tracks `+where, args...).Scan(&total); err != nil {
		return nil, 0, err
	}
	args = append(args, limit, offset)
	rows, err := a.db.QueryContext(ctx, fmt.Sprintf(`
		SELECT id, title, artist, album, album_artist, genre, track_no, disc_no, year,
		       format, size_bytes, duration_ms, cover_hash <> '', path
		FROM tracks %s
		ORDER BY artist, album, COALESCE(NULLIF(track_no,0), 9999), title
		LIMIT $%d OFFSET $%d`,
		where, len(args)-1, len(args)), args...)
	if err != nil {
		return nil, 0, err
	}
	defer rows.Close()
	var out []Track
	for rows.Next() {
		var t Track
		if err := rows.Scan(&t.ID, &t.Title, &t.Artist, &t.Album, &t.AlbumArtist, &t.Genre,
			&t.TrackNo, &t.DiscNo, &t.Year, &t.Format, &t.SizeBytes, &t.DurationMS,
			&t.HasCover, &t.Path); err != nil {
			return nil, 0, err
		}
		out = append(out, t)
	}
	return out, total, rows.Err()
}

func (a *App) trackPath(ctx context.Context, id int64) (string, string, error) {
	var path, format string
	err := a.db.QueryRowContext(ctx, `SELECT path, format FROM tracks WHERE id = $1`, id).Scan(&path, &format)
	return path, format, err
}
