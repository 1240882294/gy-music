package main

import (
	"context"
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

// 在线音乐的三件小事：歌词、是否已入库、下完自动扫描。
//
// 分开一个文件是因为它们都服务于同一个场景——用户在搜索页看到一首网络歌，
// 试听/下载之后希望它像本地歌一样好用：有词、能搜到、不会重复下。

// ---------------------------------------------------------------- 歌词

type lyricCacheItem struct {
	lines []LyricLine
	hint  string
	exp   time.Time
}

var onlineLyricCache sync.Map // "source|id|title" -> lyricCacheItem

// handleOnlineLyric 把上游歌词转成与本地一致的 LyricLine 结构。
//
// 只调一次 queryLyric 命中率不够：搜索结果里的 id 有时不是歌词接口认的那个，
// 少数音源干脆没词。所以按三步走——原 id → 同名重搜 → 换音源，
// 任一命中就返回，全都不行才把卡在哪一步写进 hint。
func (a *App) handleOnlineLyric(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	source := strings.TrimSpace(q.Get("source"))
	id := strings.TrimSpace(q.Get("id"))
	title := strings.TrimSpace(q.Get("title"))
	artist := strings.TrimSpace(q.Get("artist"))
	if id == "" && title == "" {
		writeErr(w, 400, "bad_request", "id 与 title 至少给一个")
		return
	}
	if source == "" {
		source = a.defaultSource(r.Context())
	} else if list := a.enabledSources(r.Context()); len(list) > 0 && !contains(list, source) {
		// 上游搜索结果里的 plugName 有时是显示名，不是插件 id。
		// 直接拿去查会 500，先归一成默认音源，后面还有换源兜底。
		source = a.defaultSource(r.Context())
	}

	key := source + "|" + id + "|" + title
	if v, ok := onlineLyricCache.Load(key); ok {
		if c, ok := v.(lyricCacheItem); ok && time.Now().Before(c.exp) {
			writeJSON(w, 200, Lyrics{Source: "online", Lines: c.lines, Hint: c.hint})
			return
		}
	}

	ctx, cancel := context.WithTimeout(r.Context(), 15*time.Second)
	defer cancel()

	lines, hint, used := a.resolveOnlineLyric(ctx, source, id, title, artist)
	// 取到的歌词基本不变，缓存久一点；没取到的只存半小时，
	// 免得用户改了音源配置还要等六小时才生效
	ttl := 6 * time.Hour
	if len(lines) == 0 {
		ttl = 30 * time.Minute
	}
	onlineLyricCache.Store(key, lyricCacheItem{lines: lines, hint: hint, exp: time.Now().Add(ttl)})
	writeJSON(w, 200, Lyrics{Source: used, Lines: lines, Hint: hint})
}

// resolveOnlineLyric 三步取词，返回歌词、失败原因、实际用到的音源。
func (a *App) resolveOnlineLyric(ctx context.Context, source, id, title, artist string) ([]LyricLine, string, string) {
	var firstErr string

	if id != "" {
		text, err := a.fetchOnlineLyric(ctx, source, id)
		if ls := lyricLinesOf(text); len(ls) > 0 {
			return ls, "", source
		}
		if err != nil {
			firstErr = err.Error()
		}
	}

	// 第二步：用歌名+歌手在当前音源重新搜一次。
	// 搜索结果里的 id 与歌词接口要的 id 并不总是同一个，重搜能捞回大部分。
	if title != "" {
		if sid := a.searchSongID(ctx, source, title, artist); sid != "" && sid != id {
			if text, err := a.fetchOnlineLyric(ctx, source, sid); err == nil {
				if ls := lyricLinesOf(text); len(ls) > 0 {
					return ls, "", source
				}
			}
		}
	}

	// 第三步：换音源。只试已启用的，最多三个，避免一首歌把接口拖到超时。
	if title != "" {
		tried := 0
		for _, s := range a.enabledSources(ctx) {
			if s == source || tried >= 3 {
				continue
			}
			tried++
			sid := a.searchSongID(ctx, s, title, artist)
			if sid == "" {
				continue
			}
			text, err := a.fetchOnlineLyric(ctx, s, sid)
			if err != nil {
				continue
			}
			if ls := lyricLinesOf(text); len(ls) > 0 {
				return ls, "", s
			}
		}
	}

	if firstErr != "" {
		return nil, "歌词接口报错：" + firstErr, source
	}
	return nil, "音源没有返回这首歌的歌词", source
}

// fetchOnlineLyric 两个入口都试。
//
// 顺序很重要：先 SongInfoById。酷我这类音源的 /api/music/getLyric 在上游已经被
// 标成 @Deprecated，注释写着"在歌曲详情中已经拥有"——歌词实际只在歌曲详情的
// musicLyric 字段里。之前只打 getLyric，所以这类音源永远拿不到词。
func (a *App) fetchOnlineLyric(ctx context.Context, source, id string) (string, error) {
	if s := a.lyricFromSongInfo(ctx, source, id); strings.TrimSpace(s) != "" {
		return s, nil
	}

	raw, code, err := a.sqDo(ctx, http.MethodPost, "/api/music/getLyric", map[string]any{
		"id":       id,
		"plugName": source,
	})
	if err != nil {
		return "", err
	}
	if code >= 400 {
		return "", fmt.Errorf("SQMusic 返回 %d", code)
	}
	return extractLyricText(raw), nil
}

// lyricFromSongInfo 从歌曲详情里取词。这也是 songQuality 用过的同一个接口，
// 一次请求同时解决"有没有词"和"用什么码率"两件事。
func (a *App) lyricFromSongInfo(ctx context.Context, source, id string) string {
	uv := url.Values{}
	uv.Set("plugName", source)
	uv.Set("id", id)
	raw, code, err := a.sqDo(ctx, http.MethodGet, "/api/music/SongInfoById?"+uv.Encode(), nil)
	if err != nil || code >= 400 {
		return ""
	}
	var root map[string]any
	if json.Unmarshal(raw, &root) != nil {
		return ""
	}
	data, _ := root["data"].(map[string]any)
	if data == nil {
		return ""
	}
	// musicLyric 是上游字段名；lyric / lrc 是少数音源的别名
	return str(data, "musicLyric", "lyric", "lrc")
}

// searchSongID 用歌名+歌手在指定音源找一首的 id。
func (a *App) searchSongID(ctx context.Context, source, title, artist string) string {
	kw := strings.TrimSpace(title + " " + firstArtistName(artist))
	if kw == "" {
		return ""
	}
	uv := url.Values{}
	uv.Set("plugName", source)
	uv.Set("keyword", kw)
	uv.Set("pageSize", "5")
	uv.Set("pageIndex", "1")
	raw, code, err := a.sqDo(ctx, http.MethodGet, "/api/music/searchSong?"+uv.Encode(), nil)
	if err != nil || code >= 400 {
		return ""
	}
	items, _, _ := parseOnlineSongs(raw, source)
	if len(items) == 0 {
		return ""
	}
	return items[0].ID
}

// enabledSources 取配置里启用的音源，顺序与插件页一致。
func (a *App) enabledSources(ctx context.Context) []string {
	cfg, err := a.loadPlugin(ctx)
	if err != nil {
		return nil
	}
	out := make([]string, 0, len(cfg.Sources))
	for _, s := range cfg.Sources {
		if s.Enabled && s.ID != "" {
			out = append(out, s.ID)
		}
	}
	return out
}

// lyricLinesOf 把 LRC 文本转成带时间轴的歌词行；纯文本也能按行显示。
func lyricLinesOf(text string) []LyricLine {
	if strings.TrimSpace(text) == "" {
		return nil
	}
	lines := parseLRC(decodeLyricText([]byte(text)))
	if len(lines) > 0 {
		return lines
	}
	for _, ln := range strings.Split(text, "\n") {
		if s := strings.TrimSpace(ln); s != "" {
			lines = append(lines, LyricLine{TimeMS: -1, Text: s})
		}
	}
	return lines
}

// extractLyricText 兼容 data 为字符串、对象、以及 lrc 字段嵌套几种写法。
func extractLyricText(raw []byte) string {
	var root map[string]any
	if err := json.Unmarshal(raw, &root); err != nil {
		return ""
	}
	if c, ok := root["code"].(float64); ok && c >= 400 {
		return ""
	}
	switch data := root["data"].(type) {
	case string:
		return data
	case map[string]any:
		if s := str(data, "lyric", "lrc", "text", "content"); s != "" {
			return s
		}
		if inner, ok := data["data"].(string); ok {
			return inner
		}
	}
	return ""
}

// ---------------------------------------------------------------- 是否已入库

// markOwned 给搜索结果打上"服务器曲库里已经有这首"的标记。
//
// 用户从搜索页点下载，最常见的情况其实是这首歌早就下过了，只是搜不到
// （曲库没扫）。这时应该直接告诉他"已下载"并让他播本地那份，
// 而不是再往下载器里塞一个重复任务。
func (a *App) markOwned(ctx context.Context, items []OnlineSong) {
	if len(items) == 0 || a.db == nil {
		return
	}
	rows, err := a.db.QueryContext(ctx, `SELECT id, title, artist FROM tracks`)
	if err != nil {
		return
	}
	defer rows.Close()

	byTitle := map[string][]int64{}
	artistOf := map[int64]string{}
	for rows.Next() {
		var id int64
		var title, artist string
		if err := rows.Scan(&id, &title, &artist); err != nil {
			continue
		}
		k := normName(title)
		if k == "" {
			continue
		}
		byTitle[k] = append(byTitle[k], id)
		artistOf[id] = normName(firstArtistName(artist))
	}

	for i := range items {
		k := normName(items[i].Title)
		if k == "" || items[i].Owned {
			continue
		}
		ids := byTitle[k]
		if len(ids) == 0 {
			continue
		}
		want := normName(firstArtistName(items[i].Artist))
		var hit int64
		for _, id := range ids {
			// 歌手也对得上，或者库里这首歌名只有一条（歌名足够独特）
			if want == "" || artistOf[id] == want {
				hit = id
				break
			}
		}
		if hit == 0 && len(ids) == 1 {
			hit = ids[0]
		}
		if hit > 0 {
			items[i].Owned = true
			items[i].LocalID = hit
		}
	}
}

// firstArtistName 取"周杰伦 / 方文山"里的第一个。
func firstArtistName(s string) string {
	for _, sep := range []string{"/", "&", ",", "、"} {
		if i := strings.Index(s, sep); i > 0 {
			s = s[:i]
			break
		}
	}
	return strings.TrimSpace(s)
}

// ---------------------------------------------------------------- 下载后自动扫描

// watchOnlineDownload 盯着一条下载任务，成功后自动触发曲库扫描。
//
// 之前下载是"交给 SQMusic 就完事了"，文件落盘后没人通知扫描器，
// 手机端搜不到，用户以为下载失败。这里用一个短生命周期的轮询把
// 「下载器完成 → 扫描入库」这条链接上，用户不用再去插件页点刷新。
// watchSlots 限制同时盯着的任务数：一次下十首也只会开 8 个轮询，
// 后面的跳过（下一次下载或手动刷新曲库一样能扫到），避免把上游打成靶子。
var watchSlots = make(chan struct{}, 8)

func (a *App) watchOnlineDownload(title, artist string) {
	if strings.TrimSpace(title) == "" {
		return
	}
	select {
	case watchSlots <- struct{}{}:
	default:
		return
	}
	wantTitle := normName(title)
	wantArtist := normName(firstArtistName(artist))

	go func() {
		defer func() { <-watchSlots }()
		deadline := time.Now().Add(15 * time.Minute)
		for time.Now().Before(deadline) {
			time.Sleep(8 * time.Second)
			ctx, cancel := context.WithTimeout(context.Background(), 25*time.Second)
			raw, code, err := a.sqDo(ctx, http.MethodPost, "/api/task/list", map[string]any{
				"pageSize": 50, "pageIndex": 1,
			})
			cancel()
			if err != nil || code >= 400 {
				continue
			}
			tasks, _, _ := parseSQTasks(raw)
			for _, t := range tasks {
				if normName(t.Title) != wantTitle {
					continue
				}
				// 歌手对不上先跳过，同名不同人的情况很常见
				if wantArtist != "" && normName(firstArtistName(t.Artist)) != wantArtist {
					continue
				}
				if t.Failed {
					return
				}
				if t.OK {
					a.startScan()
					return
				}
			}
		}
	}()
}

// startScan 起一次后台扫描。已在扫就直接返回，不去打扰正在跑的那次。
func (a *App) startScan() bool {
	if a.scan == nil || a.scan.Running() {
		return false
	}
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Minute)
		defer cancel()
		n, err := a.scan.Run(ctx)
		if err != nil {
			log.Printf("scan failed: %v", err)
			return
		}
		log.Printf("scan done: %d tracks", n)
		// 曲目变了，歌词索引也跟着失效，下次取词时重建
		if a.lyr != nil {
			a.lyr.Reset()
		}
	}()
	return true
}

func contains(list []string, v string) bool {
	for _, s := range list {
		if s == v {
			return true
		}
	}
	return false
}
