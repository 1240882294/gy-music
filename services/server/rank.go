package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net/http"
	"strconv"
	"strings"
	"time"
)

// 酷我榜单。
//
// SQMusic 只暴露搜索、详情、歌词、下载四类接口，没有榜单。
// 这里直接读酷我自己仍在提供的榜单通道（kbangserver，不需要 csrf），
// 把结果整理成与在线搜索一致的 OnlineSong，客户端就能复用同一套
// 试听、下载、收藏逻辑，不必为榜单单写一条播放分支。
//
// 榜单不是每次都回源：拉一次存进 rank_cache，一周内所有请求都用这份。
// 理由很实际——榜单一天也就动几名，为了几行名次把酷我打成筛子不值当，
// 而且离线/外网抖的时候，旧榜单也比空白页有用。

// rankTTL 榜单有效期。用户要的是「每周更新一次」，加上手动刷新兜底。
const rankTTL = 7 * 24 * time.Hour

// rankBoard 是客户端做榜单切换用的一项。id 是酷我榜单编号，已验证有效。
type rankBoard struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

var rankBoards = []rankBoard{
	{ID: "16", Name: "热歌榜"},
	{ID: "17", Name: "新歌榜"},
	{ID: "93", Name: "飙升榜"},
	{ID: "26", Name: "经典榜"},
}

// rankSnapshot 是一份完整的榜单快照，也是落库的单位。
type rankSnapshot struct {
	Bang      string       `json:"bang"`
	Name      string       `json:"name"`
	Pub       string       `json:"pub"`
	Items     []OnlineSong `json:"items"`
	FetchedAt time.Time    `json:"fetchedAt"`
}

func rankBoardByID(bang string) (rankBoard, bool) {
	for _, b := range rankBoards {
		if b.ID == bang {
			return b, true
		}
	}
	return rankBoards[0], false
}

func (a *App) handleOnlineRank(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	bang := strings.TrimSpace(q.Get("bang"))
	if _, ok := rankBoardByID(bang); !ok {
		bang = rankBoards[0].ID
	}
	limit := 30
	if v := atoiOr(q.Get("limit"), 0); v > 0 && v <= 100 {
		limit = v
	}
	// refresh=1：用户点了「立即刷新」，忽略缓存立刻回源
	force := q.Get("refresh") == "1"

	snap, warn, err := a.rankSnapshot(r.Context(), bang, force)
	if err != nil {
		writeErr(w, 502, "rank_unavailable", err.Error())
		return
	}

	items := snap.Items
	if len(items) > limit {
		items = items[:limit]
	}
	// 顺手标出曲库里已有的，客户端直接显示已下载，不用重复下
	a.markOwned(r.Context(), items)

	payload := map[string]any{
		"name":      snap.Name,
		"pub":       snap.Pub,
		"items":     items,
		"bangs":     rankBoards,
		"total":     len(snap.Items),
		"updatedAt": snap.FetchedAt.Format(time.RFC3339),
		"nextAt":    snap.FetchedAt.Add(rankTTL).Format(time.RFC3339),
		"refreshed": force,
	}
	if !force && time.Now().After(snap.FetchedAt.Add(rankTTL)) {
		payload["stale"] = true
	}
	// 回源失败但手里有旧快照：照样给数据，把原因带出去让界面说清楚
	if warn != "" {
		payload["warning"] = warn
	}
	writeJSON(w, 200, payload)
}

// rankSnapshot 取一份榜单：缓存优先，过期或强制才回源。
//
// 回源失败时如果手里有旧快照，宁可给旧的也不给 502 ——
// 榜单是「看看别人在听什么」，不是交易数据，陈旧一点远比空白好。
func (a *App) rankSnapshot(ctx context.Context, bang string, force bool) (rankSnapshot, string, error) {
	var cached rankSnapshot
	hasCache := false
	if a.db != nil {
		if s, ok := a.loadRank(ctx, bang); ok {
			cached, hasCache = s, true
		}
	}
	if !force && hasCache && time.Since(cached.FetchedAt) < rankTTL {
		return cached, "", nil
	}

	fctx, cancel := context.WithTimeout(ctx, 25*time.Second)
	defer cancel()
	fresh, err := a.fetchRank(fctx, bang, 100)
	if err != nil {
		if hasCache {
			log.Printf("rank %s 刷新失败，继续用 %s 的快照: %v", bang, cached.FetchedAt.Format("2006-01-02"), err)
			return cached, "这次没连上酷我，先显示 " + cached.FetchedAt.Format("01-02") + " 的榜单：" + err.Error(), nil
		}
		return rankSnapshot{}, "", err
	}
	a.saveRank(context.WithoutCancel(ctx), fresh)
	return fresh, "", nil
}

func (a *App) loadRank(ctx context.Context, bang string) (rankSnapshot, bool) {
	var raw []byte
	var at time.Time
	err := a.db.QueryRowContext(ctx,
		`SELECT payload, fetched_at FROM rank_cache WHERE bang = $1`, bang).Scan(&raw, &at)
	if err != nil {
		return rankSnapshot{}, false
	}
	var s rankSnapshot
	if json.Unmarshal(raw, &s) != nil || len(s.Items) == 0 {
		return rankSnapshot{}, false
	}
	s.Bang = bang
	s.FetchedAt = at
	return s, true
}

func (a *App) saveRank(ctx context.Context, s rankSnapshot) {
	if a.db == nil || len(s.Items) == 0 {
		return
	}
	raw, err := json.Marshal(s)
	if err != nil {
		return
	}
	_, err = a.db.ExecContext(ctx, `
		INSERT INTO rank_cache (bang, payload, fetched_at) VALUES ($1, $2, $3)
		ON CONFLICT (bang) DO UPDATE SET payload = $2, fetched_at = $3`,
		s.Bang, raw, s.FetchedAt)
	if err != nil {
		log.Printf("save rank %s: %v", s.Bang, err)
	}
}

// rankScheduler 每周维护一次榜单：启动时补空，之后每半小时检查谁过期了。
// 检查很便宜（只有 4 行数据库查询），真正的回源一周才发生一次。
func (a *App) rankScheduler(ctx context.Context) {
	// 稍等一下，让首次扫描先把 CPU 让给曲库
	select {
	case <-ctx.Done():
		return
	case <-time.After(20 * time.Second):
	}
	a.refreshDueRanks(ctx)

	t := time.NewTicker(30 * time.Minute)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
			a.refreshDueRanks(ctx)
		}
	}
}

func (a *App) refreshDueRanks(ctx context.Context) {
	for _, b := range rankBoards {
		if ctx.Err() != nil {
			return
		}
		if s, ok := a.loadRank(ctx, b.ID); ok && time.Since(s.FetchedAt) < rankTTL {
			continue
		}
		fctx, cancel := context.WithTimeout(ctx, 25*time.Second)
		s, err := a.fetchRank(fctx, b.ID, 100)
		cancel()
		if err != nil {
			log.Printf("rank %s 拉取失败: %v", b.Name, err)
			continue
		}
		a.saveRank(context.WithoutCancel(ctx), s)
		log.Printf("rank %s 已更新: %s · %d 首", b.Name, s.Pub, len(s.Items))
	}
}

func (a *App) fetchRank(ctx context.Context, bang string, rn int) (rankSnapshot, error) {
	u := "http://kbangserver.kuwo.cn/ksong.s?from=pc&fmt=json&pn=0&rn=" +
		strconv.Itoa(rn) + "&type=bang&data=content&id=" + bang +
		"&show_copyright_off=0&pcmp4=1&isbang=1"

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return rankSnapshot{}, err
	}
	req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")

	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return rankSnapshot{}, fmt.Errorf("请求酷我榜单失败: %w", err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return rankSnapshot{}, fmt.Errorf("酷我榜单返回 %d", resp.StatusCode)
	}

	raw, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if err != nil {
		return rankSnapshot{}, fmt.Errorf("读取酷我榜单失败: %w", err)
	}

	s, err := parseRankBody(raw)
	if err != nil {
		return rankSnapshot{}, err
	}
	s.Bang = bang
	s.FetchedAt = time.Now()
	return s, nil
}

// parseRankBody 单独拆出来，方便用真实响应做回归测试。
func parseRankBody(raw []byte) (rankSnapshot, error) {
	var root map[string]any
	if err := json.Unmarshal(raw, &root); err != nil {
		return rankSnapshot{}, fmt.Errorf("酷我榜单格式异常: %w", err)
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
		return rankSnapshot{}, fmt.Errorf("酷我榜单没有返回歌曲")
	}

	return rankSnapshot{
		Name:  str(root, "name"),
		Pub:   str(root, "pub"),
		Items: items,
	}, nil
}
