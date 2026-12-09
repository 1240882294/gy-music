package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

// 在线歌的封面补全。
//
// 上游搜索结果里的 pic 常常是空的：酷我这类音源对部分版权歌只给词和码率，
// 不带专辑图；客户端拿到空串就只能退回首字色块，播放页看着像加载失败。
// 所以客户端在没有封面时回头问服务端一次，服务端按三步去捞：
//
//	1. 歌曲详情（SongInfoById）——最准，id 就是这首歌
//	2. 当前音源同名重搜——搜索结果里的 id 与详情接口认的不总是同一个
//	3. 换已启用的其他音源搜——跨源封面同曲基本一致
//
// 拿到的是图片直链，客户端自己加载；找不到就返回空串，客户端继续用占位。

type coverCacheItem struct {
	cover string // 空串表示确认没有，缓存时间短一些
	via   string
	exp   time.Time
}

var onlineCoverCache sync.Map // "source|id|title" -> coverCacheItem

const (
	coverCacheHitTTL  = 6 * time.Hour
	coverCacheMissTTL = 30 * time.Minute
)

// handleOnlineCover 返回一首在线歌的封面直链。
//
// 找不到不算错误：返回 200 + 空 cover，客户端据此保持占位，
// 不用为一个装饰性资源弹报错。
func (a *App) handleOnlineCover(w http.ResponseWriter, r *http.Request) {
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
		// 搜索结果里的 plugName 有时是显示名，直接拿去问会 500
		source = a.defaultSource(r.Context())
	}

	key := source + "|" + id + "|" + normName(title)
	if v, ok := onlineCoverCache.Load(key); ok {
		if c, ok := v.(coverCacheItem); ok && time.Now().Before(c.exp) {
			writeJSON(w, 200, map[string]any{"cover": c.cover, "source": c.via})
			return
		}
	}

	ctx, cancel := context.WithTimeout(r.Context(), 12*time.Second)
	defer cancel()

	cover, via := a.resolveOnlineCover(ctx, source, id, title, artist)
	ttl := coverCacheHitTTL
	if cover == "" {
		ttl = coverCacheMissTTL
	}
	onlineCoverCache.Store(key, coverCacheItem{cover: cover, via: via, exp: time.Now().Add(ttl)})
	writeJSON(w, 200, map[string]any{"cover": cover, "source": via})
}

// resolveOnlineCover 三步兜底，返回封面地址与实际命中的音源。
func (a *App) resolveOnlineCover(ctx context.Context, source, id, title, artist string) (string, string) {
	// 第一步：歌曲详情。一次请求就能确定是不是这首歌
	if id != "" {
		if c := a.songInfoCover(ctx, source, id); c != "" {
			return c, source
		}
	}

	// 第二步：当前音源同名重搜
	if title != "" {
		if c := a.searchCover(ctx, source, title, artist); c != "" {
			return c, source
		}
	}

	// 第三步：换源。只试已启用的，最多三个，别把接口拖到超时
	if title != "" {
		tried := 0
		for _, s := range a.enabledSources(ctx) {
			if s == source || tried >= 3 {
				continue
			}
			tried++
			if c := a.searchCover(ctx, s, title, artist); c != "" {
				return c, s
			}
		}
	}
	return "", source
}

// songInfoCover 从歌曲详情里取专辑图。
func (a *App) songInfoCover(ctx context.Context, source, id string) string {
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
	return coverOfMap(data)
}

// coverOfMap 取一个实体里的图片地址，各家字段名不一样，挨个试。
func coverOfMap(m map[string]any) string {
	for _, k := range []string{"pic", "cover", "albumPic", "picUrl", "img", "image", "albumCover"} {
		if s := strings.TrimSpace(str(m, k)); s != "" {
			return s
		}
	}
	return ""
}

// searchCover 按歌名+歌手搜一遍，挑最像的那条的商品图。
func (a *App) searchCover(ctx context.Context, source, title, artist string) string {
	kw := strings.TrimSpace(title + " " + firstArtistName(artist))
	if kw == "" {
		return ""
	}
	uv := url.Values{}
	uv.Set("plugName", source)
	uv.Set("keyword", kw)
	uv.Set("pageSize", "10")
	uv.Set("pageIndex", "1")
	raw, code, err := a.sqDo(ctx, http.MethodGet, "/api/music/searchSong?"+uv.Encode(), nil)
	if err != nil || code >= 400 {
		return ""
	}
	items, _, _ := parseOnlineSongs(raw, source)
	return bestCoverMatch(items, title, artist)
}

// bestCoverMatch 在搜索结果里挑封面：歌名归一后必须一致，
// 歌手对得上优先，其次才是第一条有图的。同名不同人的坑太常见，
// 宁可让播放页留占位，也不能贴一张别的歌的专辑图。
func bestCoverMatch(items []OnlineSong, title, artist string) string {
	wantTitle := normName(title)
	wantArtist := normName(firstArtistName(artist))
	if wantTitle == "" {
		return ""
	}
	fallback := ""
	for _, it := range items {
		if normName(it.Title) != wantTitle {
			continue
		}
		c := strings.TrimSpace(it.Cover)
		if c == "" {
			continue
		}
		if wantArtist == "" || normName(firstArtistName(it.Artist)) == wantArtist {
			return c
		}
		if fallback == "" {
			fallback = c
		}
	}
	return fallback
}
