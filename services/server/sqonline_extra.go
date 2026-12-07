package main

import (
	"context"
	"encoding/json"
	"fmt"
	"log"
	"net/http"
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
	exp   time.Time
}

var onlineLyricCache sync.Map // "source|id" -> lyricCacheItem

// handleOnlineLyric 把上游歌词转成与本地一致的 LyricLine 结构。
//
// 客户端播放页只认 {timeMs,text}，不管是本地 .lrc 还是网络歌词，
// 界面代码不用分叉，这是当初设计 Lyrics 时就定下的形状。
func (a *App) handleOnlineLyric(w http.ResponseWriter, r *http.Request) {
	source := strings.TrimSpace(r.URL.Query().Get("source"))
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	if id == "" {
		writeErr(w, 400, "bad_request", "id 不能为空")
		return
	}
	if source == "" {
		source = a.defaultSource(r.Context())
	}

	key := source + "|" + id
	if v, ok := onlineLyricCache.Load(key); ok {
		if c, ok := v.(lyricCacheItem); ok && time.Now().Before(c.exp) {
			writeJSON(w, 200, Lyrics{Source: "online", Lines: c.lines})
			return
		}
	}

	raw, code, err := a.sqDo(r.Context(), http.MethodPost, "/api/music/getLyric", map[string]any{
		"id":       id,
		"plugName": source,
	})
	if err != nil {
		writeErr(w, 502, "plugin_unavailable", err.Error())
		return
	}
	if code >= 400 {
		writeErr(w, 502, "plugin_error", fmt.Sprintf("SQMusic 返回 %d", code))
		return
	}

	text := extractLyricText(raw)
	lines := parseLRC(decodeLyricText([]byte(text)))
	if len(lines) == 0 && strings.TrimSpace(text) != "" {
		// 上游偶尔返回纯文本（没有时间轴），照样能按行滚
		for _, ln := range strings.Split(text, "\n") {
			if s := strings.TrimSpace(ln); s != "" {
				lines = append(lines, LyricLine{TimeMS: -1, Text: s})
			}
		}
	}

	// 歌词基本不变，缓存 6 小时；空的也缓存，避免反复回源问一首没词的歌
	onlineLyricCache.Store(key, lyricCacheItem{lines: lines, exp: time.Now().Add(6 * time.Hour)})
	writeJSON(w, 200, Lyrics{Source: "online", Lines: lines})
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
