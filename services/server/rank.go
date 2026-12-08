package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

// 榜单：酷我 / QQ 音乐 / 酷狗，三家都是公开接口，不需要登录。
//
// SQMusic 只暴露搜索、详情、歌词、下载四类接口，没有榜单，也没有
// 「猜你喜欢」这类个性推荐（那要有账号 cookie，上游没给这条路）。
// 榜单本身各家都有匿名可读的通道，直接读回来整理成与在线搜索一致的
// OnlineSong，客户端就能复用同一套试听、下载、收藏逻辑。
//
// 榜单不是每次都回源：拉一次存进 rank_cache，一周内所有请求都用这份。
// 理由很实际——榜单一天也就动几名，为了几行名次把人家打成筛子不值当，
// 而且离线/外网抖的时候，旧榜单也比空白页有用。

// rankTTL 榜单有效期。用户要的是「每周更新一次」，加上手动刷新兜底。
const rankTTL = 7 * 24 * time.Hour

// rankBoard 是客户端做榜单切换用的一项。
// ID 是全局唯一的「平台:平台内编号」，同一个 bang 在库里对应一份快照。
type rankBoard struct {
	ID       string `json:"id"`
	Name     string `json:"name"`
	Platform string `json:"platform"`
	BID      string `json:"bid"`
}

// 三家各取四个代表性榜单。编号都实测过，改动前先跑一遍 fetchRank。
var rankBoards = []rankBoard{
	{ID: "kw:16", Name: "酷我 热歌", Platform: "kw", BID: "16"},
	{ID: "kw:17", Name: "酷我 新歌", Platform: "kw", BID: "17"},
	{ID: "kw:93", Name: "酷我 飙升", Platform: "kw", BID: "93"},
	{ID: "kw:26", Name: "酷我 经典", Platform: "kw", BID: "26"},

	{ID: "qq:26", Name: "QQ 热歌", Platform: "qq", BID: "26"},
	{ID: "qq:27", Name: "QQ 新歌", Platform: "qq", BID: "27"},
	{ID: "qq:62", Name: "QQ 飙升", Platform: "qq", BID: "62"},
	{ID: "qq:60", Name: "QQ 抖音热歌", Platform: "qq", BID: "60"},

	{ID: "kg:8888", Name: "酷狗 TOP500", Platform: "kg", BID: "8888"},
	{ID: "kg:6666", Name: "酷狗 飙升", Platform: "kg", BID: "6666"},
	{ID: "kg:74534", Name: "酷狗 新歌", Platform: "kg", BID: "74534"},
	{ID: "kg:82831", Name: "酷狗 网络热歌", Platform: "kg", BID: "82831"},
}

// rankSnapshot 是一份完整的榜单快照，也是落库的单位。
type rankSnapshot struct {
	Bang      string       `json:"bang"`
	Name      string       `json:"name"`
	Pub       string       `json:"pub"`
	Items     []OnlineSong `json:"items"`
	FetchedAt time.Time    `json:"fetchedAt"`
}

// normalizeBang 兼容老客户端：0.10.1 及以前只传 "16" 这种裸编号，按酷我处理。
func normalizeBang(bang string) string {
	bang = strings.TrimSpace(bang)
	if bang == "" {
		return rankBoards[0].ID
	}
	if !strings.Contains(bang, ":") {
		return "kw:" + bang
	}
	return bang
}

func rankBoardByID(bang string) (rankBoard, bool) {
	bang = normalizeBang(bang)
	for _, b := range rankBoards {
		if b.ID == bang {
			return b, true
		}
	}
	return rankBoards[0], false
}

func (a *App) handleOnlineRank(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	b, ok := rankBoardByID(q.Get("bang"))
	if !ok {
		b = rankBoards[0]
	}
	limit := 30
	if v := atoiOr(q.Get("limit"), 0); v > 0 && v <= 100 {
		limit = v
	}
	// refresh=1：用户点了「立即刷新」，忽略缓存立刻回源
	force := q.Get("refresh") == "1"

	snap, warn, err := a.rankSnapshot(r.Context(), b, force)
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
		"platform":  b.Platform,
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
func (a *App) rankSnapshot(ctx context.Context, b rankBoard, force bool) (rankSnapshot, string, error) {
	var cached rankSnapshot
	hasCache := false
	if a.db != nil {
		if s, ok := a.loadRank(ctx, b.ID); ok {
			cached, hasCache = s, true
		}
	}
	if !force && hasCache && time.Since(cached.FetchedAt) < rankTTL {
		return cached, "", nil
	}

	fctx, cancel := context.WithTimeout(ctx, 25*time.Second)
	defer cancel()
	fresh, err := a.fetchRank(fctx, b, 100)
	if err != nil {
		if hasCache {
			log.Printf("rank %s 刷新失败，继续用 %s 的快照: %v", b.ID, cached.FetchedAt.Format("2006-01-02"), err)
			return cached, "这次没连上" + platformLabel(b.Platform) + "，先显示 " +
				cached.FetchedAt.Format("01-02") + " 的榜单：" + err.Error(), nil
		}
		return rankSnapshot{}, "", err
	}

	// 回源成功后顺手补封面。补完再落库，后面一整周都不用再查。
	// 封顶 8 秒：客户端读超时 15 秒，得给 setAVMetadata 之类留余量；
	// 补不上就留空，列表照样能用，不能让首页等它。
	cctx, ccancel := context.WithTimeout(context.WithoutCancel(ctx), 8*time.Second)
	a.fillRankCovers(cctx, fresh.Items)
	ccancel()

	a.saveRank(context.WithoutCancel(ctx), fresh)
	return fresh, "", nil
}

// fillRankCovers 给榜单条目补封面。
//
// 酷我/酷狗的榜单接口本身不带封面（酷我只给了 albumid，且拼不出可用的
// CDN 地址，试过 img1.kuwo.cn/star/albumcover/<id>.jpg 这类规则全是 404），
// 所以只能借 SQMusic 的搜索接口按「歌名 + 歌手」回查一次。
//
// 只补前 30 条——客户端最多也就展示 30 条；并发 4，总时长由调用方的
// ctx 封顶。补到的结果随快照一起落库，一周内不再回查。
func (a *App) fillRankCovers(ctx context.Context, items []OnlineSong) {
	n := len(items)
	if n > 30 {
		n = 30
	}
	sem := make(chan struct{}, 6)
	var wg sync.WaitGroup

	for i := 0; i < n; i++ {
		if strings.TrimSpace(items[i].Cover) != "" {
			continue
		}
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			select {
			case sem <- struct{}{}:
				defer func() { <-sem }()
			case <-ctx.Done():
				return
			}
			if ctx.Err() != nil {
				return
			}
			list := a.searchCandidates(ctx, "kw", items[i].Title, items[i].Artist, 2)
			for _, c := range list {
				if strings.TrimSpace(c.Cover) == "" {
					continue
				}
				if !sameSong(c.Title, items[i].Title) {
					continue
				}
				items[i].Cover = c.Cover
				return
			}
		}(i)
	}
	wg.Wait()
}

// sameSong 松比对：榜单标题常带「(Live)」「(电视剧xx片尾曲)」这类后缀，
// 搜索回来的标题也可能加料。去掉括号内容、标点和空白后互相包含，就算同一首。
func sameSong(a, b string) bool {
	x, y := normSongKey(a), normSongKey(b)
	if x == "" || y == "" {
		return false
	}
	if x == y {
		return true
	}
	return strings.Contains(x, y) || strings.Contains(y, x)
}

func normSongKey(s string) string {
	var b strings.Builder
	depth := 0
	for _, r := range strings.ToLower(s) {
		switch {
		case r == '(' || r == '（' || r == '[' || r == '【':
			depth++
		case r == ')' || r == '）' || r == ']' || r == '】':
			if depth > 0 {
				depth--
			}
		case depth > 0:
			// 括号里的内容直接丢
		case r == ' ' || r == '-' || r == '_' || r == '·' || r == ',' || r == '，':
			// 分隔符也丢
		default:
			b.WriteRune(r)
		}
	}
	return b.String()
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
// 检查很便宜（只有十几行数据库查询），真正的回源一周才发生一次。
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
	// 十几个榜单串行拉，一家卡住会拖很久。限并发 3 路：
	// 对上游客气一点，也别让启动后的第一次补空拖到十分钟。
	sem := make(chan struct{}, 3)
	var wg sync.WaitGroup

	for _, b := range rankBoards {
		if ctx.Err() != nil {
			break
		}
		if s, ok := a.loadRank(ctx, b.ID); ok && time.Since(s.FetchedAt) < rankTTL {
			continue
		}
		sem <- struct{}{}
		wg.Add(1)
		go func(b rankBoard) {
			defer wg.Done()
			defer func() { <-sem }()
			fctx, cancel := context.WithTimeout(ctx, 25*time.Second)
			s, err := a.fetchRank(fctx, b, 100)
			cancel()
			if err != nil {
				log.Printf("rank %s 拉取失败: %v", b.Name, err)
				return
			}
			a.saveRank(context.WithoutCancel(ctx), s)
			log.Printf("rank %s 已更新: %s · %d 首", b.Name, s.Pub, len(s.Items))
		}(b)
	}
	wg.Wait()
}

// ---------------------------------------------------------------- 抓取

func platformLabel(p string) string {
	switch p {
	case "qq":
		return "QQ 音乐"
	case "kg":
		return "酷狗"
	default:
		return "酷我"
	}
}

func (a *App) fetchRank(ctx context.Context, b rankBoard, rn int) (rankSnapshot, error) {
	var (
		s   rankSnapshot
		err error
	)
	switch b.Platform {
	case "qq":
		s, err = fetchQQRank(ctx, b, rn)
	case "kg":
		s, err = fetchKGRank(ctx, b, rn)
	default:
		s, err = fetchKWRank(ctx, b, rn)
	}
	if err != nil {
		return rankSnapshot{}, err
	}
	s.Bang = b.ID
	// 统一用配置里的名字（「酷我 热歌」「QQ 抖音热歌」），
	// 免得同一个榜在不同平台叫法不一样，界面上看着像两个东西。
	s.Name = b.Name
	if s.Pub == "" {
		s.Pub = time.Now().Format("2006-01-02")
	}
	// QQ 的部分榜单按周发布（2026_49），直接显示数字串没人看得懂
	if y, w, ok := splitWeekPeriod(s.Pub); ok {
		s.Pub = y + " 第" + w + "周"
	}
	s.FetchedAt = time.Now()
	return s, nil
}

// splitWeekPeriod 认 "2026_49" 这种「年_周」的发布周期。
func splitWeekPeriod(p string) (string, string, bool) {
	i := strings.Index(p, "_")
	if i <= 0 || i == len(p)-1 {
		return "", "", false
	}
	y, w := p[:i], p[i+1:]
	for _, c := range y + w {
		if c < '0' || c > '9' {
			return "", "", false
		}
	}
	return y, w, true
}

// ---------------------------------------------------------------- 酷我

func fetchKWRank(ctx context.Context, b rankBoard, rn int) (rankSnapshot, error) {
	u := "http://kbangserver.kuwo.cn/ksong.s?from=pc&fmt=json&pn=0&rn=" +
		strconv.Itoa(rn) + "&type=bang&data=content&id=" + b.BID +
		"&show_copyright_off=0&pcmp4=1&isbang=1"

	raw, err := httpGet(ctx, u)
	if err != nil {
		return rankSnapshot{}, fmt.Errorf("请求酷我榜单失败: %w", err)
	}
	return parseRankBody(raw)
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

// ---------------------------------------------------------------- QQ 音乐

// QQ 的榜单走 musicu.fcg：一个 POST/GET 的 JSON 网关，不需要登录态。
// comm 那几个字段看着像凑数，少一个就返回 500001，别删。
func fetchQQRank(ctx context.Context, b rankBoard, rn int) (rankSnapshot, error) {
	topID, _ := strconv.Atoi(b.BID)
	payload := map[string]any{
		"comm": map[string]any{
			"ct": 24, "cv": 0, "format": "json",
			"inCharset": "utf8", "outCharset": "utf-8",
			"notice": 0, "platform": "yqq.json", "needNewCode": 0, "uin": 0,
		},
		"req": map[string]any{
			"module": "musicToplist.ToplistInfoServer",
			"method": "GetDetail",
			"param": map[string]any{
				"topId": topID, "offset": 0, "num": rn, "period": "",
			},
		},
	}
	body, err := json.Marshal(payload)
	if err != nil {
		return rankSnapshot{}, err
	}
	u := "https://u.y.qq.com/cgi-bin/musicu.fcg?data=" + url.QueryEscape(string(body))

	raw, err := httpGetWith(ctx, u, map[string]string{
		"Referer": "https://y.qq.com/",
	})
	if err != nil {
		return rankSnapshot{}, fmt.Errorf("请求 QQ 音乐榜单失败: %w", err)
	}
	return parseQQRankBody(raw)
}

func parseQQRankBody(raw []byte) (rankSnapshot, error) {
	var root map[string]any
	if err := json.Unmarshal(raw, &root); err != nil {
		return rankSnapshot{}, fmt.Errorf("QQ 榜单格式异常: %w", err)
	}
	if c, ok := root["code"].(float64); ok && c != 0 {
		return rankSnapshot{}, fmt.Errorf("QQ 榜单返回 code=%v", c)
	}

	// 结构：{"req":{"code":0,"data":{"data":{"title":..,"period":..,"song":[...]}}}}
	req, _ := root["req"].(map[string]any)
	data, _ := req["data"].(map[string]any)
	detail, _ := data["data"].(map[string]any)
	if detail == nil {
		return rankSnapshot{}, fmt.Errorf("QQ 榜单没有返回内容")
	}
	songs, _ := detail["song"].([]any)

	items := make([]OnlineSong, 0, len(songs))
	for _, it := range songs {
		m, ok := it.(map[string]any)
		if !ok {
			continue
		}
		id := ""
		switch v := m["songId"].(type) {
		case float64:
			id = strconv.FormatInt(int64(v), 10)
		case string:
			id = v
		}
		title := str(m, "title")
		if id == "" || title == "" {
			continue
		}
		items = append(items, OnlineSong{
			ID:      id,
			Source:  "qq",
			Title:   title,
			Artist:  str(m, "singerName"),
			Cover:   str(m, "cover"),
			Album:   str(m, "albumName"),
			Quality: "",
		})
	}
	if len(items) == 0 {
		return rankSnapshot{}, fmt.Errorf("QQ 榜单没有返回歌曲")
	}

	name := str(detail, "title")
	if name == "" {
		name = "QQ 榜单"
	}
	return rankSnapshot{
		Name:  name,
		Pub:   str(detail, "period", "updateTime"),
		Items: items,
	}, nil
}

// ---------------------------------------------------------------- 酷狗

func fetchKGRank(ctx context.Context, b rankBoard, rn int) (rankSnapshot, error) {
	u := "http://mobilecdn.kugou.com/api/v3/rank/song?rankid=" + b.BID +
		"&page=1&pagesize=" + strconv.Itoa(rn) + "&version=9108"

	raw, err := httpGet(ctx, u)
	if err != nil {
		return rankSnapshot{}, fmt.Errorf("请求酷狗榜单失败: %w", err)
	}
	return parseKGRankBody(raw)
}

func parseKGRankBody(raw []byte) (rankSnapshot, error) {
	var root map[string]any
	if err := json.Unmarshal(raw, &root); err != nil {
		return rankSnapshot{}, fmt.Errorf("酷狗榜单格式异常: %w", err)
	}
	data, _ := root["data"].(map[string]any)
	info, _ := data["info"].([]any)
	if len(info) == 0 {
		return rankSnapshot{}, fmt.Errorf("酷狗榜单没有返回歌曲")
	}

	items := make([]OnlineSong, 0, len(info))
	pub := ""
	for _, it := range info {
		m, ok := it.(map[string]any)
		if !ok {
			continue
		}
		hash := str(m, "hash")
		title := str(m, "songname")
		if hash == "" || title == "" {
			continue
		}
		if pub == "" {
			if d := str(m, "rank_id_publish_date"); len(d) >= 10 {
				pub = d[:10]
			}
		}
		sec := 0
		switch v := m["duration"].(type) {
		case float64:
			sec = int(v)
		case string:
			sec, _ = strconv.Atoi(v)
		}
		items = append(items, OnlineSong{
			// 酷狗插件认 hash；album_id 拼在后面是常见写法，这里只留 hash，
			// 播不了还有 playableURL 的「按歌名重搜」兜底。
			ID:         hash,
			Source:     "kg",
			Title:      title,
			Artist:     kgArtists(m["authors"]),
			Album:      str(m, "album_name"),
			DurationMs: sec * 1000,
		})
	}
	if len(items) == 0 {
		return rankSnapshot{}, fmt.Errorf("酷狗榜单没有返回歌曲")
	}
	return rankSnapshot{Pub: pub, Items: items}, nil
}

func kgArtists(v any) string {
	arr, ok := v.([]any)
	if !ok {
		return ""
	}
	parts := make([]string, 0, len(arr))
	for _, x := range arr {
		if m, ok := x.(map[string]any); ok {
			if s := str(m, "author_name"); s != "" {
				parts = append(parts, s)
			}
		}
	}
	return strings.Join(parts, " / ")
}

// ---------------------------------------------------------------- HTTP 小工具

func httpGet(ctx context.Context, u string) ([]byte, error) {
	return httpGetWith(ctx, u, nil)
}

func httpGetWith(ctx context.Context, u string, headers map[string]string) ([]byte, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, u, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return nil, err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("返回 %d", resp.StatusCode)
	}
	return io.ReadAll(io.LimitReader(resp.Body, 4<<20))
}
