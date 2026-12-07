package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"
)

// 酷我榜单。
//
// SQMusic 只暴露搜索、详情、歌词、下载四类接口，没有榜单。
// 这里直接读酷我自己仍在提供的榜单通道（kbangserver，不需要 csrf），
// 把结果整理成与在线搜索一致的 OnlineSong，客户端就能复用同一套
// 试听、下载、收藏逻辑，不必为榜单单写一条播放分支。

type rankItem struct {
	title string
	pub   string
	items []OnlineSong
	exp   time.Time
}

var rankCache sync.Map

// rankList 给客户端做榜单切换。id 是酷我榜单编号，已验证有效。
var rankList = []map[string]string{
	{"id": "16", "name": "热歌榜"},
	{"id": "17", "name": "新歌榜"},
	{"id": "93", "name": "飙升榜"},
	{"id": "26", "name": "经典榜"},
}

func (a *App) handleOnlineRank(w http.ResponseWriter, r *http.Request) {
	bang := strings.TrimSpace(r.URL.Query().Get("bang"))
	if bang == "" {
		bang = "16"
	}
	limit := 30
	if v := atoiOr(r.URL.Query().Get("limit"), 0); v > 0 && v <= 100 {
		limit = v
	}

	if v, ok := rankCache.Load(bang); ok {
		if c, ok := v.(rankItem); ok && time.Now().Before(c.exp) {
			writeJSON(w, 200, rankPayload(c, limit))
			return
		}
	}

	c, err := a.fetchRank(r.Context(), bang, 100)
	if err != nil {
		writeErr(w, 502, "rank_unavailable", err.Error())
		return
	}
	rankCache.Store(bang, c)
	writeJSON(w, 200, rankPayload(c, limit))
}

func rankPayload(c rankItem, limit int) map[string]any {
	items := c.items
	if len(items) > limit {
		items = items[:limit]
	}
	return map[string]any{
		"name":  c.title,
		"pub":   c.pub,
		"items": items,
		"bangs": rankList,
		"total": len(c.items),
	}
}

func (a *App) fetchRank(ctx context.Context, bang string, rn int) (rankItem, error) {
	u := "http://kbangserver.kuwo.cn/ksong.s?from=pc&fmt=json&pn=0&rn=" +
		strconv.Itoa(rn) + "&type=bang&data=content&id=" + bang +
		"&show_copyright_off=0&pcmp4=1&isbang=1"

	cctx, cancel := context.WithTimeout(ctx, 12*time.Second)
	defer cancel()

	req, err := http.NewRequestWithContext(cctx, http.MethodGet, u, nil)
	if err != nil {
		return rankItem{}, err
	}
	req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")

	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return rankItem{}, fmt.Errorf("请求酷我榜单失败: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return rankItem{}, fmt.Errorf("酷我榜单返回 %d", resp.StatusCode)
	}

	raw, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if err != nil {
		return rankItem{}, fmt.Errorf("读取酷我榜单失败: %w", err)
	}

	c, err := parseRankBody(raw)
	if err != nil {
		return rankItem{}, err
	}
	// 顺手标出曲库里已有的，客户端直接显示已下载，不重复下
	a.markOwned(ctx, c.items)
	return c, nil
}

// parseRankBody 单独拆出来，方便用真实响应做回归测试。
func parseRankBody(raw []byte) (rankItem, error) {
	var root map[string]any
	if err := json.Unmarshal(raw, &root); err != nil {
		return rankItem{}, fmt.Errorf("酷我榜单格式异常: %w", err)
	}

	list, _ := root["musiclist"].([]any)
	items := make([]OnlineSong, 0, len(list))
	for _, it := range list {
		m, ok := it.(map[string]any)
		if !ok {
			continue
		}
		id := str(m, "id")
		if id == "" {
			continue
		}
		// song_duration 是秒；duration 那个字段不是时长，别用错
		sec := 0
		switch v := m["song_duration"].(type) {
		case float64:
			sec = int(v)
		case string:
			sec, _ = strconv.Atoi(v)
		}
		items = append(items, OnlineSong{
			ID: id,
			// 榜单来自酷我，音源固定 kw：后面试听、下载都由 SQMusic 的酷我插件接手
			Source:     "kw",
			Title:      str(m, "name"),
			Artist:     str(m, "artist"),
			Album:      str(m, "album"),
			DurationMs: sec * 1000,
		})
	}
	if len(items) == 0 {
		return rankItem{}, fmt.Errorf("酷我榜单没有返回歌曲")
	}

	return rankItem{
		title: str(root, "name"),
		pub:   str(root, "pub"),
		items: items,
		// 榜单每天更新，缓存半小时足够，也避免用户频繁进出把酷我打成筛子
		exp: time.Now().Add(30 * time.Minute),
	}, nil
}
