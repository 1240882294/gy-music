package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"sync"
	"time"
)

// 插件中心里的「在线搜歌 / 试听 / 下载」。
//
// 上游契约（simple_sq_music_plus 3.x）：
//   GET  /api/music/searchSong?plugName=&keyword=&pageSize=&pageIndex=
//   POST /api/music/getDownloadUrl   取播放直链（源码注释就叫「获取下载链接(播放链接)」）
//   POST /api/download/downloadSong  建下载任务
//
// 两个 POST 的 body 都是 PlugDownloadSongParam，字段照 PlugSearchMusicResult 来，
// 且 brType / brTypes 必须是枚举名（KW_FLAC_2000），写 "flac" 会被上游判成未知码率。
// brTypes 非空是硬条件——上游先看 list 再看 brType，只给 brType 会直接抛错。

// OnlineSong 是收敛后的在线搜索结果，客户端不用再解析上游那套实体。
type OnlineSong struct {
	ID         string   `json:"id"`
	Source     string   `json:"source"`
	Title      string   `json:"title"`
	Artist     string   `json:"artist"`
	Album      string   `json:"album,omitempty"`
	DurationMs int      `json:"durationMs,omitempty"`
	Cover      string   `json:"cover,omitempty"`
	Qualities  []string `json:"qualities,omitempty"`
	Quality    string   `json:"quality,omitempty"`
	// Owned 表示服务器曲库里已经有这首歌，客户端直接显示「已下载」
	Owned bool `json:"owned,omitempty"`
	// LocalID 是曲库里的 id，点已下载的歌直接播本地那份
	LocalID int64 `json:"localId,omitempty"`
}

// defaultSource 取配置里第一个启用的音源，没配就用酷我（上游默认值）。
func (a *App) defaultSource(ctx context.Context) string {
	if cfg, err := a.loadPlugin(ctx); err == nil {
		for _, s := range cfg.Sources {
			if s.Enabled && s.ID != "" {
				return s.ID
			}
		}
	}
	return "kw"
}

func (a *App) handleOnlineSearch(w http.ResponseWriter, r *http.Request) {
	q := strings.TrimSpace(r.URL.Query().Get("q"))
	if q == "" {
		writeErr(w, 400, "bad_request", "q 不能为空")
		return
	}
	source := r.URL.Query().Get("source")
	if source == "" {
		source = a.defaultSource(r.Context())
	}
	limit := 20
	if n, err := strconv.Atoi(r.URL.Query().Get("limit")); err == nil && n > 0 {
		limit = n
	}
	if limit > 50 {
		limit = 50
	}

	uv := url.Values{}
	uv.Set("plugName", source)
	uv.Set("keyword", q)
	uv.Set("pageSize", strconv.Itoa(limit))
	uv.Set("pageIndex", "1")

	raw, code, err := a.sqDo(r.Context(), http.MethodGet, "/api/music/searchSong?"+uv.Encode(), nil)
	if err != nil {
		writeErr(w, 502, "plugin_unavailable", err.Error())
		return
	}
	if code >= 400 {
		writeErr(w, 502, "plugin_error", fmt.Sprintf("SQMusic 返回 %d: %s", code, truncate(string(raw), 200)))
		return
	}

	items, total, note := parseOnlineSongs(raw, source)
	// 顺手标出"服务器里已经有"的结果，客户端据此显示已下载
	a.markOwned(r.Context(), items)
	resp := map[string]any{"items": items, "total": total, "source": source}
	if note != "" {
		resp["note"] = note
	}
	writeJSON(w, 200, resp)
}

func parseOnlineSongs(raw []byte, source string) ([]OnlineSong, int, string) {
	items := []OnlineSong{}

	var root map[string]any
	if err := json.Unmarshal(raw, &root); err != nil {
		return items, 0, "SQMusic 返回的不是 JSON"
	}
	// AjaxResult 的 code 在 body 里，HTTP 状态永远是 200，必须单独看
	if c, ok := root["code"].(float64); ok && c >= 400 {
		msg := str(root, "msg")
		if msg == "" {
			msg = "SQMusic 返回 " + strconv.Itoa(int(c))
		}
		return items, 0, msg
	}

	data, _ := root["data"].(map[string]any)
	if data == nil {
		if arr, ok := root["data"].([]any); ok {
			data = map[string]any{"records": arr}
		}
	}
	if data == nil {
		return items, 0, "SQMusic 没有返回搜索结果"
	}

	recs, _ := data["records"].([]any)
	total := num(data, "searchTotal")
	if total == 0 {
		total = len(recs)
	}
	for _, it := range recs {
		m, ok := it.(map[string]any)
		if !ok {
			continue
		}
		s := buildOnlineSong(m, source)
		if s.ID == "" {
			continue
		}
		items = append(items, s)
	}
	return items, total, ""
}

func buildOnlineSong(m map[string]any, source string) OnlineSong {
	s := OnlineSong{
		ID:     str(m, "id"),
		Source: firstNonEmpty(str(m, "plugName"), source),
		Title:  str(m, "name", "songName"),
		Album:  str(m, "albumName"),
		Cover:  str(m, "pic", "cover"),
	}
	s.Artist = joinArtistNames(m["artistName"])
	if s.Title == "" {
		s.Title = "未知曲目"
	}
	if d, err := strconv.ParseInt(str(m, "duration"), 10, 64); err == nil && d > 0 {
		s.DurationMs = int(d)
	}
	s.Qualities = stringList(m["brTypes"])
	s.Quality = pickQuality(s.Qualities)
	return s
}

// joinArtistNames 兼容 ["a","b"] 与 [{"name":"a"}] 两种写法。
func joinArtistNames(v any) string {
	switch t := v.(type) {
	case string:
		return strings.TrimSpace(t)
	case []any:
		parts := make([]string, 0, len(t))
		for _, x := range t {
			switch p := x.(type) {
			case string:
				if s := strings.TrimSpace(p); s != "" {
					parts = append(parts, s)
				}
			case map[string]any:
				if s := str(p, "name", "artistName"); s != "" {
					parts = append(parts, s)
				}
			}
		}
		return strings.Join(parts, " / ")
	}
	return ""
}

func stringList(v any) []string {
	arr, ok := v.([]any)
	if !ok {
		if s, ok := v.(string); ok && s != "" {
			return []string{s}
		}
		return nil
	}
	out := make([]string, 0, len(arr))
	for _, x := range arr {
		switch t := x.(type) {
		case string:
			if s := strings.TrimSpace(t); s != "" {
				out = append(out, s)
			}
		case map[string]any:
			// 枚举被序列化成 {name:...} 时兜底
			if s := str(t, "name"); s != "" {
				out = append(out, s)
			}
		}
	}
	return out
}

// pickQuality 选码率最高的那个：枚举名末尾的数字就是码率（KW_FLAC_2000 / QQ_MP3_320）。
func pickQuality(qs []string) string {
	best, bestScore := "", -1
	for _, q := range qs {
		score := qualityScore(q)
		if score > bestScore {
			best, bestScore = q, score
		}
	}
	return best
}

func qualityScore(q string) int {
	i := strings.LastIndex(q, "_")
	if i < 0 || i == len(q)-1 {
		return 0
	}
	n, err := strconv.Atoi(q[i+1:])
	if err != nil {
		return 0
	}
	return n
}

// ---------------------------------------------------------------- 下载

func (a *App) handleOnlineDownload(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Source    string   `json:"source"`
		ID        string   `json:"id"`
		Title     string   `json:"title"`
		Artist    string   `json:"artist"`
		Album     string   `json:"album"`
		Quality   string   `json:"quality"`
		Qualities []string `json:"qualities"`
		// Pref 是设置里的音质偏好：auto / standard / high / lossless
		Pref string `json:"pref"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	if in.Source == "" || in.ID == "" {
		writeErr(w, 400, "bad_request", "source 与 id 必填")
		return
	}
	if in.Quality == "" && in.Pref != "" && in.Pref != "auto" {
		in.Quality = qualityPrefRate(in.Pref, in.Qualities, in.Source)
	}
	if in.Quality == "" {
		in.Quality = pickQuality(in.Qualities)
	}
	if in.Quality == "" {
		// 搜索结果偶尔不带码率列表（不同音源字段不一致），
		// 直接问一次歌曲详情再选，比甩一句"没有可用码率"有用。
		in.Quality = a.songQuality(r.Context(), in.Source, in.ID)
	}
	if in.Quality == "" {
		writeErr(w, 400, "no_quality", "这首歌没有可用码率，先在 SQMusic 里确认音源正常")
		return
	}

	body := map[string]any{
		"id":         in.ID,
		"plugName":   in.Source,
		"name":       in.Title,
		"brType":     in.Quality,
		"brTypes":    brTypesOf(in.Quality, in.Qualities),
		"artistName": splitArtists(in.Artist),
		"albumName":  in.Album,
	}
	raw, code, err := a.sqDo(r.Context(), http.MethodPost, "/api/download/downloadSong", body)
	if err != nil {
		writeErr(w, 502, "downloader_unavailable", err.Error())
		return
	}
	if code >= 400 {
		writeErr(w, 502, "download_rejected", truncate(string(raw), 300))
		return
	}
	// 上游受理失败也是 HTTP 200，错误藏在 body.code / msg 里
	var res map[string]any
	if json.Unmarshal(raw, &res) == nil {
		if c, ok := res["code"].(float64); ok && c >= 400 {
			msg := str(res, "msg")
			if msg == "" {
				msg = "SQMusic 拒绝了这次下载"
			}
			writeErr(w, 502, "download_rejected", msg)
			return
		}
	}
	// 下游下载器是异步的：等它落盘后自动扫描一次，手机端才搜得到新歌
	a.watchOnlineDownload(in.Title, in.Artist)

	writeJSON(w, 202, map[string]any{
		"accepted": true,
		"quality":  in.Quality,
		"title":    in.Title,
	})
}

func brTypesOf(quality string, list []string) []string {
	if len(list) == 0 {
		return []string{quality}
	}
	return list
}

func splitArtists(s string) []string {
	if s == "" {
		return nil
	}
	parts := strings.FieldsFunc(s, func(r rune) bool { return r == '/' || r == '&' || r == ',' })
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		if t := strings.TrimSpace(p); t != "" {
			out = append(out, t)
		}
	}
	if len(out) == 0 {
		return []string{s}
	}
	return out
}

// ---------------------------------------------------------------- 试听直链

// 直链缓存 60 秒：拖动进度条一次会打好几个 Range 请求，
// 每个都回源问一次直链太重，而上游直链一般有十几分钟有效期。
var playURLCache sync.Map // key -> cachedURL{url, exp}

type cachedURL struct {
	url string
	exp time.Time
}

// onlinePlayURL 向上游要一次可播放直链。
func (a *App) onlinePlayURL(ctx context.Context, source, id, quality string) (string, error) {
	if source == "" || id == "" {
		return "", fmt.Errorf("source 与 id 必填")
	}
	if quality == "" {
		return "", fmt.Errorf("缺少码率参数")
	}
	key := source + "|" + id + "|" + quality
	if v, ok := playURLCache.Load(key); ok {
		if c, ok := v.(cachedURL); ok && time.Now().Before(c.exp) {
			return c.url, nil
		}
	}

	body := map[string]any{
		"id":       id,
		"plugName": source,
		"brType":   quality,
		"brTypes":  []string{quality},
	}
	raw, code, err := a.sqDo(ctx, http.MethodPost, "/api/music/getDownloadUrl", body)
	if err != nil {
		return "", err
	}
	if code >= 400 {
		return "", fmt.Errorf("SQMusic 返回 %d: %s", code, truncate(string(raw), 200))
	}

	var res map[string]any
	if err := json.Unmarshal(raw, &res); err != nil {
		return "", fmt.Errorf("直链响应无法解析: %w", err)
	}
	if c, ok := res["code"].(float64); ok && c >= 400 {
		msg := str(res, "msg")
		if msg == "" {
			msg = "上游拒绝返回播放地址"
		}
		return "", fmt.Errorf("%s", msg)
	}

	switch data := res["data"].(type) {
	case map[string]any:
		if u := str(data, "url", "playUrl", "downloadUrl"); u != "" {
			playURLCache.Store(key, cachedURL{url: u, exp: time.Now().Add(60 * time.Second)})
			return u, nil
		}
		if msg := str(data, "errorMsg"); msg != "" {
			return "", fmt.Errorf("%s", msg)
		}
	case string:
		if data != "" {
			playURLCache.Store(key, cachedURL{url: data, exp: time.Now().Add(60 * time.Second)})
			return data, nil
		}
	}
	return "", fmt.Errorf("上游没有给出播放地址（这首歌可能需要会员，或该音源不支持直链）")
}

func (a *App) handleOnlineStream(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	target, err := a.playableURL(r.Context(),
		q.Get("source"), q.Get("id"), q.Get("quality"), q.Get("pref"),
		q.Get("title"), q.Get("artist"))
	if err != nil {
		writeErr(w, 502, "stream_unavailable", err.Error())
		return
	}
	a.proxyMedia(w, r, target)
}

// playableURL 拿到一条真能播的直链，带四级兜底。
//
// 榜单只给「歌名 + 酷我 rid」，没有码率枚举；搜索结果自带码率，直接能播。
// 所以同一首在线歌可能有四种失败点，逐个试：
//  1. 客户端/搜索带来的码率        —— 最常见，一次请求就成
//  2. 用户在设置里选的音质偏好     —— 只在能映射到具体枚举时用
//  3. 歌曲详情里的最高码率         —— 榜单条目走这一步
//  4. 用歌名+歌手重搜一个可用 id   —— 上游各音源 id 体系不一致时兜底
//
// 全都不行才报错，并把最后一次的真实原因带出去，别让用户只看到"播放失败"。
func (a *App) playableURL(ctx context.Context, source, id, quality, pref, title, artist string) (string, error) {
	if source == "" {
		source = a.defaultSource(ctx)
	}
	var lastErr error
	try := func(src, sid, q string) (string, bool) {
		if sid == "" || q == "" {
			return "", false
		}
		u, err := a.onlinePlayURL(ctx, src, sid, q)
		if err != nil {
			lastErr = err
			return "", false
		}
		return u, u != ""
	}

	// 用户在设置里选的音质优先。
	//
	// 以前是「先试客户端带来的 quality」，可搜索结果的 quality 是这首歌的**最高档**
	// （很多是 FLAC/320k），于是设置里选了「标准」也永远被它顶掉，听起来就是
	// 「开关没用」。榜单条目不带码率、走的是下面那条 pref 分支，所以同一个开关
	// 在搜索和热歌里表现还不一致。现在统一：有偏好就按偏好要，偏好这档拿不到
	// 再退回客户端给的码率。
	if pref != "" && pref != "auto" {
		if q := qualityPrefRate(pref, nil, source); q != "" && q != quality {
			if u, ok := try(source, id, q); ok {
				return u, nil
			}
		}
	}

	if u, ok := try(source, id, quality); ok {
		return u, nil
	}

	// 榜单可能来自没启用的音源（QQ / 酷狗），那种 id 上游也不认。
	// 这时候一路试下去每个请求都注定失败，只会让用户干等好几秒；
	// 直接按歌名+歌手去启用的音源找同一首，通常一次就中。
	if title != "" && !contains(a.enabledSources(ctx), source) {
		src := a.defaultSource(ctx)
		for _, cand := range a.searchCandidates(ctx, src, title, artist, 3) {
			for _, q := range candidateQualities(cand, pref, a.songQuality(ctx, cand.Source, cand.ID)) {
				if u, ok := try(cand.Source, cand.ID, q); ok {
					return u, nil
				}
			}
		}
		// 没找到就继续走下面的常规流程，万一上游其实认这个 id
	}

	// 偏好这档在上面已经试过了。
	//
	// 只有「自动」才补上游详情里的最高码率；用户在设置里选了具体档位时
	// 不主动往上跳——选了标准却回源到无损，正是这个开关「看起来没用」的
	// 最后一个漏洞。
	if pref == "" || pref == "auto" {
		if q := a.songQuality(ctx, source, id); q != "" && q != quality {
			if u, ok := try(source, id, q); ok {
				return u, nil
			}
		}
	}

	// 换 id：榜单的 rid 与音源内部的 id 并不总是同一个
	if strings.TrimSpace(title) != "" {
		for _, cand := range a.searchCandidates(ctx, source, title, artist, 3) {
			for _, q := range candidateQualities(cand, pref, a.songQuality(ctx, cand.Source, cand.ID)) {
				if u, ok := try(cand.Source, cand.ID, q); ok {
					return u, nil
				}
			}
		}
	}

	// id 本身可能是对的，只是没人告诉过我们码率。
	// 常见枚举名就那三个，挨个试一遍，比让用户看着"播放失败"强。
	for _, q := range ladderFor(source, pref) {
		if u, ok := try(source, id, q); ok {
			return u, nil
		}
	}

	// 换源：QQ / 酷狗的榜单条目用的是别家的 id 体系，本音源认不出来，
	// 但只要歌名和歌手在，酷我那边大概率也有同一首。
	// 每条只用 1 个候选、不加码率阶梯，控制在几个请求内。
	if strings.TrimSpace(title) != "" {
		for _, src := range a.otherSources(ctx, source) {
			for _, cand := range a.searchCandidates(ctx, src, title, artist, 1) {
				for _, q := range candidateQualities(cand, pref, "") {
					if u, ok := try(cand.Source, cand.ID, q); ok {
						return u, nil
					}
				}
			}
		}
	}

	if lastErr != nil {
		return "", lastErr
	}
	return "", fmt.Errorf("这首歌暂时没有可播放的地址")
}

// qualityPrefRate 把设置里的「标准/高品质/无损」映射成音源的码率枚举名。
//
// 枚举名形如 KW_FLAC_2000 / KW_MP3_320，末尾数字是码率，所以有候选列表时
// 直接按数字挑最接近的；没有候选（榜单条目）时按音源给一个默认值，
// 万一上游不认，playableURL 还有后面的兜底。
func qualityPrefRate(pref string, qualities []string, source string) string {
	if pref == "" || pref == "auto" {
		return pickQuality(qualities)
	}
	want := 0
	switch pref {
	case "standard":
		want = 128
	case "high":
		want = 320
	case "lossless":
		want = 2000
	}
	if want == 0 {
		return pickQuality(qualities)
	}

	best, bestGap := "", 1<<30
	for _, q := range qualities {
		s := qualityScore(q)
		if s == 0 {
			continue
		}
		if pref == "lossless" && !strings.Contains(strings.ToUpper(q), "FLAC") &&
			!strings.Contains(strings.ToUpper(q), "APE") {
			continue
		}
		if pref != "lossless" && strings.Contains(strings.ToUpper(q), "FLAC") {
			continue
		}
		gap := s - want
		if gap < 0 {
			gap = -gap
		}
		if gap < bestGap {
			best, bestGap = q, gap
		}
	}
	if best != "" {
		return best
	}

	switch pref {
	case "lossless":
		return source + "_FLAC_2000"
	case "high":
		return source + "_MP3_320"
	default:
		return source + "_MP3_128"
	}
}

// candidateQualities 把一首搜索结果可能可用的码率排成候选：
// 用户偏好在前，其次上游给的最佳码率，最后是常见枚举名兜底。
func candidateQualities(c OnlineSong, pref, fromDetail string) []string {
	out := []string{qualityPrefRate(pref, c.Qualities, c.Source), pickQuality(c.Qualities), fromDetail}
	out = append(out, ladderFor(c.Source, pref)...)
	seen := map[string]bool{}
	uniq := make([]string, 0, len(out))
	for _, q := range out {
		if q == "" || seen[q] {
			continue
		}
		seen[q] = true
		uniq = append(uniq, q)
	}
	return uniq
}

// qualityLadder 是各音源通用的码率枚举。上游插件命名基本遵循
// <PLUG>_<KIND>_<RATE>，不认的会直接报错，调用方逐条往下试即可。
func qualityLadder(source string) []string {
	return []string{source + "_FLAC_2000", source + "_MP3_320", source + "_MP3_128"}
}

// ladderFor 按用户偏好重排码率阶梯：偏好那档先试，拿不到先往下退，
// 真的都没有才往上兜底。
//
// 只按固定顺序试的话，选了「标准」也会先摸一遍无损，命中了就是
// 「设置选标准、实际放无损」——正是用户反复反馈的那个现象。
func ladderFor(source, pref string) []string {
	lossless := source + "_FLAC_2000"
	high := source + "_MP3_320"
	standard := source + "_MP3_128"
	switch pref {
	case "lossless":
		return []string{lossless, high, standard}
	case "high":
		return []string{high, standard, lossless}
	case "standard":
		return []string{standard, high, lossless}
	default:
		return qualityLadder(source)
	}
}

// otherSources 是换源兜底要试的其它音源：取配置里启用的、排除当前这个，
// 最多两个（再多就是拿用户的时间换成功率了）。
// 一个都没启用时退回酷我——它一直是上游默认值，也是实测最稳的。
func (a *App) otherSources(ctx context.Context, exclude string) []string {
	out := make([]string, 0, 3)
	for _, s := range a.enabledSources(ctx) {
		if s != exclude {
			out = append(out, s)
		}
	}
	if len(out) == 0 && exclude != "kw" {
		out = append(out, "kw")
	}
	if len(out) > 2 {
		out = out[:2]
	}
	return out
}

// searchCandidates 用歌名+歌手在当前音源找几首，给换 id 兜底用。
func (a *App) searchCandidates(ctx context.Context, source, title, artist string, n int) []OnlineSong {
	kw := strings.TrimSpace(title + " " + firstArtistName(artist))
	if kw == "" {
		return nil
	}
	uv := url.Values{}
	uv.Set("plugName", source)
	uv.Set("keyword", kw)
	uv.Set("pageSize", strconv.Itoa(n))
	uv.Set("pageIndex", "1")
	raw, code, err := a.sqDo(ctx, http.MethodGet, "/api/music/searchSong?"+uv.Encode(), nil)
	if err != nil || code >= 400 {
		return nil
	}
	items, _, _ := parseOnlineSongs(raw, source)
	if len(items) > n {
		items = items[:n]
	}
	return items
}

// mediaClient 专门给代理用：没有整体超时（要一直传），只限制握手和响应头。
var mediaClient = &http.Client{
	Transport: &http.Transport{
		Proxy:                 http.ProxyFromEnvironment,
		ResponseHeaderTimeout: 20 * time.Second,
		IdleConnTimeout:       90 * time.Second,
		MaxIdleConnsPerHost:   8,
	},
}

// proxyMedia 把上游音频透传给播放器，支持 Range，边收边发。
//
// 为什么不让客户端直连上游：直链带防盗链（UA/Referer 校验）且多是 http，
// 安卓端直接用会被 403；走服务端中转后，鉴权、跨域、混合内容三个问题一起没了。
func (a *App) proxyMedia(w http.ResponseWriter, r *http.Request, target string) {
	u, err := url.Parse(target)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") {
		writeErr(w, 502, "bad_stream_url", "上游返回的播放地址不合法")
		return
	}

	req, err := http.NewRequestWithContext(r.Context(), http.MethodGet, target, nil)
	if err != nil {
		writeErr(w, 502, "bad_stream_url", err.Error())
		return
	}
	// 部分音源按 UA/Referer 校验，伪装成普通浏览器最稳
	req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
	req.Header.Set("Referer", u.Scheme+"://"+u.Host+"/")
	if rg := r.Header.Get("Range"); rg != "" {
		req.Header.Set("Range", rg)
	}

	resp, err := mediaClient.Do(req)
	if err != nil {
		writeErr(w, 502, "upstream_unreachable", err.Error())
		return
	}
	defer resp.Body.Close()

	if resp.StatusCode >= 400 {
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 512))
		writeErr(w, 502, "upstream_error",
			fmt.Sprintf("音源返回 %d: %s", resp.StatusCode, truncate(string(body), 200)))
		return
	}

	for _, h := range []string{
		"Content-Type", "Content-Length", "Content-Range",
		"Accept-Ranges", "Content-Disposition", "Last-Modified", "ETag",
	} {
		if v := resp.Header.Get(h); v != "" {
			w.Header().Set(h, v)
		}
	}
	if w.Header().Get("Content-Type") == "" {
		w.Header().Set("Content-Type", "audio/mpeg")
	}
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(resp.StatusCode)

	flusher, _ := w.(http.Flusher)
	buf := make([]byte, 32<<10)
	for {
		n, rerr := resp.Body.Read(buf)
		if n > 0 {
			if _, werr := w.Write(buf[:n]); werr != nil {
				return
			}
			if flusher != nil {
				flusher.Flush()
			}
		}
		if rerr != nil {
			return
		}
	}
}

func firstNonEmpty(vals ...string) string {
	for _, v := range vals {
		if s := strings.TrimSpace(v); s != "" {
			return s
		}
	}
	return ""
}

// songQuality 从上游歌曲详情里取可用码率，挑最高的一个枚举名。
// 只在搜索结果没带码率时兜底用，正常情况下不会走到这里。
func (a *App) songQuality(ctx context.Context, source, id string) string {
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
	if q := pickQuality(stringList(data["brTypes"])); q != "" {
		return q
	}
	// 有些音源把码率放在 bits / qualities 里
	for _, k := range []string{"bits", "qualities", "brType"} {
		if q := pickQuality(stringList(data[k])); q != "" {
			return q
		}
	}
	return ""
}
