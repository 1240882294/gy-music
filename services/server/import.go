package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
)

// 外部歌单导入。
//
// 用户从 QQ 音乐/酷狗/酷我/网易云复制一条分享链接进来，服务端负责把它变成
// 一个真正的歌单：解析出曲目元数据（歌名、歌手、专辑、时长、封面），按
// (source, song_id) 存进 playlist_online_items。播放时客户端拿这对键去
// SQMusic 要流，和榜单的机制完全一致，不需要另外一条播放链路。
//
// 为什么在服务端解析而不是客户端：
//  1. 分享页有 UA/Referer/Cookie 要求，浏览器里直接请求会被 CORS 挡死；
//  2. 解析规则改动时不用发三个端的包；
//  3. 歌单本来就要传到服务器，"本地建一份、服务器建一份"必然对不上。

const (
	srcQQ      = "qq"
	srcKugou   = "kg"
	srcKuwo    = "kw"
	srcNetease = "wy"
)

var importPlatformName = map[string]string{
	srcQQ:      "QQ 音乐",
	srcKugou:   "酷狗音乐",
	srcKuwo:    "酷我音乐",
	srcNetease: "网易云音乐",
}

// ExtTrack 是导入时的一条曲目。字段名与 online_favorites 对齐，
// 客户端可以直接套用现有的在线歌结构。
type ExtTrack struct {
	Source     string `json:"source"`
	SongID     string `json:"songId"`
	Title      string `json:"title"`
	Artist     string `json:"artist"`
	Album      string `json:"album"`
	Cover      string `json:"cover"`
	DurationMs int64  `json:"durationMs"`
	Quality    string `json:"quality,omitempty"`
}

type ExtPlaylist struct {
	Platform     string     `json:"platform"`
	PlatformName string     `json:"platformName"`
	PlaylistID   string     `json:"playlistId"`
	Name         string     `json:"name"`
	Cover        string     `json:"cover"`
	Count        int        `json:"count"`
	Tracks       []ExtTrack `json:"tracks"`
	Warning      string     `json:"warning,omitempty"`
	// 原始分享链接，只入库不外发
	RawURL string `json:"-"`
}

var (
	// 中文标点一并排除：分享文案里链接后面常直接跟"，快来听"，
	// 只靠 TrimRight 裁不掉（中间夹着"快来听"），必须从匹配阶段就断开。
	importURLRe = regexp.MustCompile(`https?://[^\s"'<>()（）【】，。、；：！？…·]+`)
	// 分享文案里的链接常常紧跟中文标点或省略号，先切干净再匹配
	importTailTrim = "，。、；：！？）》】…·,.;:!?)>]"

	// 抓取分享页 / 短链的客户端：目标是用户粘贴的地址，必须按 SSRF 处理。
	// 内网、回环、云元数据一律不放行；跳转目标也逐跳校验。
	importClient = newGuardedClient(12 * time.Second)

	importCacheMu sync.Mutex
	importCache   = map[string]cachedImport{}
)

// 允许「跟一次跳转」的域名。分享短链只会落在这些平台，
// 白名单之外的一律不发起请求——这是 SSRF 的第一道闸。
var importAllowedHosts = []string{
	// QQ 音乐
	"y.qq.com", "c6.y.qq.com", "i2.y.qq.com", "url.cn", "t.cn", "qq.com",
	// 酷狗
	"kugou.com", "m.kugou.com", "t1.kugou.com", "kugou.fm",
	// 酷我
	"kuwo.cn", "m.kuwo.cn", "www.kuwo.cn",
	// 网易云
	"163.com", "music.163.com", "y.music.163.com", "163cn.tv", "126.net",
}

func importHostAllowed(link string) bool {
	u, err := url.Parse(strings.TrimSpace(link))
	if err != nil {
		return false
	}
	if u.Scheme != "http" && u.Scheme != "https" {
		return false
	}
	h := normHost(u.Hostname())
	if h == "" {
		return false
	}
	for _, allowed := range importAllowedHosts {
		if h == allowed || strings.HasSuffix(h, "."+allowed) {
			return true
		}
	}
	return false
}

type cachedImport struct {
	at time.Time
	pl ExtPlaylist
}

func (a *App) handleImportPreview(w http.ResponseWriter, r *http.Request) {
	var in struct {
		URL string `json:"url"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	pl, err := a.resolveExtPlaylist(r.Context(), in.URL)
	if err != nil {
		writeErr(w, 502, "import_failed", err.Error())
		return
	}
	// 预览最多给 200 首，剩下的只报数量——一次塞 800 条 JSON 对手机没好处
	out := pl
	if len(out.Tracks) > 200 {
		out.Tracks = out.Tracks[:200]
	}
	writeJSON(w, 200, out)
}

func (a *App) handleImportPlaylist(w http.ResponseWriter, r *http.Request) {
	var in struct {
		URL  string `json:"url"`
		Name string `json:"name"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	pl, err := a.resolveExtPlaylist(r.Context(), in.URL)
	if err != nil {
		writeErr(w, 502, "import_failed", err.Error())
		return
	}
	if len(pl.Tracks) == 0 {
		writeErr(w, 422, "empty_playlist", "这个歌单里没有解析到歌曲，可能是私密歌单或链接已失效")
		return
	}

	name := strings.TrimSpace(in.Name)
	if name == "" {
		name = strings.TrimSpace(pl.Name)
	}
	if name == "" {
		name = importPlatformName[pl.Platform] + "歌单"
	}
	// 歌单名上限 40 字，超了截断而不是报错——导入失败比名字短一点糟糕得多
	if rs := []rune(name); len(rs) > 40 {
		name = string(rs[:40])
	}
	name = a.uniquePlaylistName(r.Context(), nameOf(r), name)

	p, err := a.createExtPlaylist(r.Context(), nameOf(r), name, pl)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 201, map[string]any{
		"playlist": p,
		"imported": len(pl.Tracks),
		"platform": pl.Platform,
		"warning":  pl.Warning,
	})
}

// uniquePlaylistName 处理"同名歌单已存在"：加个 (2)、(3)，不要因为重名让导入失败。
func (a *App) uniquePlaylistName(ctx context.Context, user, base string) string {
	name := base
	for i := 2; i <= 30; i++ {
		var exists bool
		err := a.db.QueryRowContext(ctx,
			`SELECT EXISTS (SELECT 1 FROM playlists WHERE user_id = $1 AND lower(name) = lower($2))`,
			user, name).Scan(&exists)
		if err != nil || !exists {
			return name
		}
		name = fmt.Sprintf("%s (%d)", base, i)
	}
	return base + " (导入)"
}

func (a *App) createExtPlaylist(ctx context.Context, user, name string, pl ExtPlaylist) (Playlist, error) {
	var p Playlist
	tx, err := a.db.BeginTx(ctx, nil)
	if err != nil {
		return p, err
	}
	defer tx.Rollback()

	err = tx.QueryRowContext(ctx, `
		INSERT INTO playlists (user_id, name, description, origin, source_url, cover)
		VALUES ($1, $2, $3, $4, $5, $6)
		RETURNING id, name, description, origin, cover, created_at, updated_at`,
		user, name,
		"从"+importPlatformName[pl.Platform]+"导入 · "+strconv.Itoa(len(pl.Tracks))+" 首",
		pl.Platform, pl.SourceURL(), pl.Cover).
		Scan(&p.ID, &p.Name, &p.Description, &p.Origin, &p.Cover, &p.CreatedAt, &p.UpdatedAt)
	if err != nil {
		return p, err
	}

	for i, t := range pl.Tracks {
		if t.Source == "" || t.SongID == "" || t.Title == "" {
			continue
		}
		if _, err := tx.ExecContext(ctx, `
			INSERT INTO playlist_online_items
				(playlist_id, source, song_id, title, artist, album, cover, duration_ms, quality, position)
			VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10)
			ON CONFLICT (playlist_id, source, song_id) DO NOTHING`,
			p.ID, t.Source, t.SongID, t.Title, t.Artist, t.Album, t.Cover, t.DurationMs, t.Quality, i); err != nil {
			return p, err
		}
	}
	if err := tx.Commit(); err != nil {
		return p, err
	}

	p.TrackCount = len(pl.Tracks)
	for _, t := range pl.Tracks {
		p.DurationMS += t.DurationMs
	}
	p.OnlineCount = len(pl.Tracks)
	return p, nil
}

// SourceURL 只是给 createExtPlaylist 用的占位，实际地址在调用前已塞进 ExtPlaylist。
func (p ExtPlaylist) SourceURL() string { return p.RawURL }

// ---------------------------------------------------------------- 解析

func (a *App) resolveExtPlaylist(ctx context.Context, raw string) (ExtPlaylist, error) {
	link := extractShareURL(raw)
	if link == "" {
		return ExtPlaylist{}, errors.New("没有找到链接，请把整段分享文案粘进来")
	}

	platform, id := detectExtPlatform(link)
	if platform == "" {
		// 短链（163cn.tv、kugou.fm、url.cn…）：跟一次跳转再判断。
		//
		// 这里以前对任意 URL 直接 GET：普通账号贴一个 http://127.0.0.1:8080/
		// 或者云主机的 169.254.169.254，服务器就会替他去访问——标准 SSRF。
		// 现在两道闸：域名必须在平台白名单里，且解析出的地址不能是内网。
		if !importHostAllowed(link) {
			return ExtPlaylist{}, errors.New("暂不认识这个链接，目前支持 QQ 音乐、酷狗、酷我、网易云的歌单分享")
		}
		if err := checkOutboundURL(ctx, link); err != nil {
			return ExtPlaylist{}, err
		}
		if final, ok := expandShortURL(ctx, link); ok {
			platform, id = detectExtPlatform(final)
			if platform != "" {
				link = final
			}
		}
	}
	if platform == "" && isQQShareHost(link) {
		// 有些 QQ 分享页不发 302，改用脚本跳转或直接内嵌数据。
		// 顺着页面把歌单 ID 抠出来，别让用户对着「不认识」发愣。
		if qid, ok := qqPlaylistIDFromPage(ctx, link); ok {
			platform, id = srcQQ, qid
		}
	}
	if platform == "" {
		if hint := platformHint(link); hint != "" {
			return ExtPlaylist{}, fmt.Errorf(
				"这是%s的链接，但没解析出歌单 ID。请在 App 里用「分享 → 复制链接」，或把整段分享文案直接粘进来", hint)
		}
		return ExtPlaylist{}, errors.New("暂不认识这个链接，目前支持 QQ 音乐、酷狗、酷我、网易云的歌单分享")
	}

	key := platform + ":" + id
	importCacheMu.Lock()
	if c, ok := importCache[key]; ok && time.Since(c.at) < 10*time.Minute {
		importCacheMu.Unlock()
		return c.pl, nil
	}
	importCacheMu.Unlock()

	var (
		pl  ExtPlaylist
		err error
	)
	switch platform {
	case srcQQ:
		pl, err = fetchQQPlaylist(ctx, id)
	case srcKugou:
		pl, err = fetchKugouPlaylist(ctx, id)
	case srcKuwo:
		pl, err = fetchKuwoPlaylist(ctx, id)
	case srcNetease:
		pl, err = fetchNeteasePlaylist(ctx, id)
	}
	if err != nil {
		return ExtPlaylist{}, err
	}
	pl.Platform = platform
	pl.PlatformName = importPlatformName[platform]
	pl.PlaylistID = id
	pl.RawURL = link
	pl.Count = len(pl.Tracks)
	if pl.Name == "" {
		pl.Name = pl.PlatformName + "歌单"
	}

	importCacheMu.Lock()
	// 顺手清掉过期项，避免这个进程一直跑下去缓存无限长
	for k, v := range importCache {
		if time.Since(v.at) > 30*time.Minute {
			delete(importCache, k)
		}
	}
	importCache[key] = cachedImport{at: time.Now(), pl: pl}
	importCacheMu.Unlock()
	return pl, nil
}

func extractShareURL(raw string) string {
	m := importURLRe.FindString(strings.TrimSpace(raw))
	if m == "" {
		return ""
	}
	return strings.TrimRight(m, importTailTrim)
}

func detectExtPlatform(link string) (platform, id string) {
	u := strings.ToLower(link)
	patterns := []struct {
		src string
		re  *regexp.Regexp
	}{
		// QQ 音乐：网页歌单 / 手机分享 taoge.html
		{srcQQ, regexp.MustCompile(`y\.qq\.com/(?:n/ryqq|n/yqq)/playlist/(\d+)`)},
		{srcQQ, regexp.MustCompile(`y\.qq\.com/.*taoge\.html\?.*?\bid=(\d+)`)},
		{srcQQ, regexp.MustCompile(`y\.qq\.com/share/playlist/(\w+)`)},
		// QQ 音乐：手机端「分享 → 复制链接」的短链解析后落在这里。
		// c6.y.qq.com/base/fcgi-bin/u?__=xxx 会 302 到
		// i2.y.qq.com/n3/other/pages/details/playlist.html?...&id=123，
		// 这条路径既不是 /n/ryqq/playlist/ 也不是 taoge.html，早先所有规则都不命中，
		// 用户看到的就是「暂不认识这个链接」。
		{srcQQ, regexp.MustCompile(`y\.qq\.com/.*?details/playlist\.html\?.*?\bid=(\d+)`)},
		{srcQQ, regexp.MustCompile(`y\.qq\.com/.*?[?&]disstid=(\d+)`)},
		{srcQQ, regexp.MustCompile(`y\.qq\.com/.*?[?&]dirid=(\d+)`)},
		// 酷狗：新版分享（m.kugou.com/songlist/gcid_xxx/）。
		// 这类歌单是 UGC 集合，没有数字 specialid，ID 就是 gcid_ 加一串 base36。
		{srcKugou, regexp.MustCompile(`kugou\.com/songlist/(gcid_[0-9a-z]+)`)},
		// 酷狗：网页 special / 手机 plist
		{srcKugou, regexp.MustCompile(`kugou\.com/yy/special/single/(\d+)`)},
		{srcKugou, regexp.MustCompile(`kugou\.com/plist/list/(\d+)`)},
		{srcKugou, regexp.MustCompile(`kugou\.com/share/special/single/(\d+)`)},
		// 酷我：网页 playlist_detail / 手机 newh5/playlist
		{srcKuwo, regexp.MustCompile(`kuwo\.cn/playlist_detail/(\d+)`)},
		{srcKuwo, regexp.MustCompile(`kuwo\.cn/.*?playlist/(\d+)`)},
		// 网易云：music.163.com/playlist?id= 与 music.163.com/#/playlist?id= 两种都常见
		{srcNetease, regexp.MustCompile(`music\.163\.com/.*?playlist\?.*?\bid=(\d+)`)},
		{srcNetease, regexp.MustCompile(`music\.163\.com/playlist/(\d+)`)},
	}
	for _, p := range patterns {
		if m := p.re.FindStringSubmatch(u); len(m) == 2 {
			return p.src, m[1]
		}
	}
	return "", ""
}

// ---------------------------------------------------------------- 短链兜底

func isQQShareHost(link string) bool {
	// 以前是 strings.Contains(link, "y.qq.com")，http://evil.com/?y.qq.com
	// 也能过——而这个函数的调用方会真的去 GET 那个地址。按主机名精确判断。
	u, err := url.Parse(strings.TrimSpace(link))
	if err != nil {
		return false
	}
	h := normHost(u.Hostname())
	return h == "y.qq.com" || strings.HasSuffix(h, ".y.qq.com")
}

// platformHint 认出域名但认不出歌单 ID 时，用来把错误说得具体一点。
func platformHint(link string) string {
	u := strings.ToLower(link)
	switch {
	case strings.Contains(u, "y.qq.com") || strings.Contains(u, "qq.com"):
		return importPlatformName[srcQQ]
	case strings.Contains(u, "kugou.com"):
		return importPlatformName[srcKugou]
	case strings.Contains(u, "kuwo.cn"):
		return importPlatformName[srcKuwo]
	case strings.Contains(u, "163.com") || strings.Contains(u, "126.net"):
		return importPlatformName[srcNetease]
	}
	return ""
}

// 从分享页里抠歌单 ID 的三种常见形态：
//  1. 页面里带跳转地址 …/playlist.html?...&id=5172926506
//  2. 内嵌 JSON 的 disstid / dirId 字段
//
// 都限定 5 位以上，避免把版本号、时间戳当成歌单 ID。
var qqPageIDRes = []*regexp.Regexp{
	regexp.MustCompile(`playlist\.html\?[^"'\s<>]*?\bid=(\d{5,})`),
	regexp.MustCompile(`"disstid"\s*:\s*"?(\d{5,})`),
	regexp.MustCompile(`"dirId"\s*:\s*"?(\d{5,})`),
	regexp.MustCompile(`"dissid"\s*:\s*"?(\d{5,})`),
}

// qqPlaylistIDFromPage 只在 detectExtPlatform + 302 都失败时调用。
// 有些 QQ 分享页回 200、靠 JS 跳转，Location 里什么都没有，只能翻正文。
func qqPlaylistIDFromPage(ctx context.Context, link string) (string, bool) {
	cctx, cancel := context.WithTimeout(ctx, 8*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(cctx, http.MethodGet, link, nil)
	if err != nil {
		return "", false
	}
	req.Header.Set("User-Agent", mobileUA)
	req.Header.Set("Accept-Language", "zh-CN,zh;q=0.9")
	resp, err := importClient.Do(req)
	if err != nil {
		return "", false
	}
	defer resp.Body.Close()
	// 先看最终地址：跟随跳转后 URL 里通常就带着 id
	if resp.Request != nil && resp.Request.URL != nil {
		if p, id := detectExtPlatform(resp.Request.URL.String()); p == srcQQ && id != "" {
			return id, true
		}
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return "", false
	}
	html := string(body)
	for _, re := range qqPageIDRes {
		if m := re.FindStringSubmatch(html); len(m) == 2 {
			return m[1], true
		}
	}
	return "", false
}

func expandShortURL(ctx context.Context, link string) (string, bool) {
	// 双保险：调用方已经查过白名单，这里再查一次，
	// 免得以后新增调用点忘了带闸。
	if !importHostAllowed(link) {
		return "", false
	}
	if err := checkOutboundURL(ctx, link); err != nil {
		return "", false
	}
	cctx, cancel := context.WithTimeout(ctx, 6*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(cctx, http.MethodGet, link, nil)
	if err != nil {
		return "", false
	}
	req.Header.Set("User-Agent", mobileUA)
	resp, err := importClient.Do(req)
	if err != nil {
		return "", false
	}
	defer resp.Body.Close()
	_, _ = io.CopyN(io.Discard, resp.Body, 1<<16)
	if resp.Request != nil && resp.Request.URL != nil {
		return resp.Request.URL.String(), true
	}
	return "", false
}

const mobileUA = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 " +
	"(KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"

func getJSON(ctx context.Context, platform, link string, headers map[string]string, out any) error {
	cctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(cctx, http.MethodGet, link, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", mobileUA)
	req.Header.Set("Accept", "application/json, text/plain, */*")
	req.Header.Set("Accept-Language", "zh-CN,zh;q=0.9")
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	resp, err := importClient.Do(req)
	if err != nil {
		return fmt.Errorf("%s 接口不可达：%w", importPlatformName[platform], err)
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if err != nil {
		return err
	}
	if resp.StatusCode >= 400 {
		return fmt.Errorf("%s 返回 %d，链接可能已失效或歌单是私密的", importPlatformName[platform], resp.StatusCode)
	}
	if err := json.Unmarshal(body, out); err != nil {
		return fmt.Errorf("%s 返回的内容不是可解析的歌单（%v）", importPlatformName[platform], err)
	}
	return nil
}

func splitSinger(s string) string {
	return strings.TrimSpace(strings.ReplaceAll(s, "/", " / "))
}

// flexID 兼容"同一个字段有时是数字、有时是字符串、偶尔是空串"的上游。
// 酷我的 musiclist[].id 就是这种，直接用 json.Number 会在空串上整段解析失败。
type flexID string

func (f *flexID) UnmarshalJSON(b []byte) error {
	s := strings.TrimSpace(string(b))
	if s == "null" {
		*f = ""
		return nil
	}
	s = strings.Trim(s, `"`)
	if s == "" {
		*f = ""
		return nil
	}
	*f = flexID(s)
	return nil
}

// flexInt64 同上，专治 duration 这种"数字/字符串混着来"的字段。
// 解析不出来就当 0：一首歌没时长不影响导入，整单失败才算事故。
type flexInt64 int64

func (f *flexInt64) UnmarshalJSON(b []byte) error {
	s := strings.Trim(strings.TrimSpace(string(b)), `"`)
	if s == "" || s == "null" {
		*f = 0
		return nil
	}
	v, err := strconv.ParseInt(s, 10, 64)
	if err != nil {
		*f = 0
		return nil
	}
	*f = flexInt64(v)
	return nil
}

// ---------------------------------------------------------------- QQ 音乐

type qqDissResp struct {
	Req1 struct {
		Code int `json:"code"`
		Data struct {
			Dirinfo struct {
				Title   string `json:"title"`
				Picurl  string `json:"picurl"`
				Songnum int    `json:"songnum"`
			} `json:"dirinfo"`
			Songlist []struct {
				Mid      string `json:"mid"`
				Name     string `json:"name"`
				Title    string `json:"title"`
				Interval int    `json:"interval"`
				Singer   []struct {
					Name string `json:"name"`
				} `json:"singer"`
				Album struct {
					Name string `json:"name"`
					Mid  string `json:"mid"`
				} `json:"album"`
			} `json:"songlist"`
		} `json:"data"`
	} `json:"req_1"`
}

// fetchQQPlaylist 走 musicu.fcg 的 uniform_get_Dissinfo。
//
// 老的 fcg_ucc_getcdinfo 接口现在回 "check privacy error"（要登录态），
// 新版这个接口对公开歌单免登录可用，字段也更整：mid + interval + album.mid 都在。
func fetchQQPlaylist(ctx context.Context, id string) (ExtPlaylist, error) {
	body := fmt.Sprintf(`{"comm":{"ct":24,"cv":0},"req_1":{"module":"music.srfDissInfo.aiDissInfo",`+
		`"method":"uniform_get_Dissinfo","param":{"disstid":%s,"enc_host_uin":"","tag":1,`+
		`"userinfo":1,"song_begin":0,"song_num":1000}}}`, id)

	cctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(cctx, http.MethodPost,
		"https://u.y.qq.com/cgi-bin/musicu.fcg", strings.NewReader(body))
	if err != nil {
		return ExtPlaylist{}, err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Referer", "https://y.qq.com/")
	req.Header.Set("User-Agent", mobileUA)
	resp, err := importClient.Do(req)
	if err != nil {
		return ExtPlaylist{}, fmt.Errorf("QQ 音乐接口不可达：%w", err)
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if err != nil {
		return ExtPlaylist{}, err
	}
	var r qqDissResp
	if err := json.Unmarshal(raw, &r); err != nil {
		return ExtPlaylist{}, errors.New("QQ 音乐返回的内容不是可解析的歌单")
	}
	if len(r.Req1.Data.Songlist) == 0 {
		return ExtPlaylist{}, errors.New("QQ 音乐没有返回这个歌单，可能是私密歌单或链接已过期")
	}

	pl := ExtPlaylist{
		Name:  strings.TrimSpace(r.Req1.Data.Dirinfo.Title),
		Cover: strings.TrimSpace(r.Req1.Data.Dirinfo.Picurl),
	}
	for _, s := range r.Req1.Data.Songlist {
		mid := strings.TrimSpace(s.Mid)
		title := strings.TrimSpace(s.Name)
		if title == "" {
			title = strings.TrimSpace(s.Title)
		}
		if mid == "" || title == "" {
			continue
		}
		names := make([]string, 0, len(s.Singer))
		for _, a := range s.Singer {
			if n := strings.TrimSpace(a.Name); n != "" {
				names = append(names, n)
			}
		}
		cover := ""
		if s.Album.Mid != "" {
			cover = "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + s.Album.Mid + ".jpg"
		}
		pl.Tracks = append(pl.Tracks, ExtTrack{
			Source:     srcQQ,
			SongID:     mid,
			Title:      title,
			Artist:     strings.Join(names, " / "),
			Album:      strings.TrimSpace(s.Album.Name),
			Cover:      cover,
			DurationMs: int64(s.Interval) * 1000,
		})
	}
	if len(pl.Tracks) == 0 {
		pl.Warning = "只拿到了歌单信息，曲目列表为空（该歌单可能需要在客户端登录后导出）"
	}
	return pl, nil
}

// ---------------------------------------------------------------- 酷狗

type kgPlaylistResp struct {
	Status int `json:"status"`
	Data   struct {
		Info []struct {
			Hash       string `json:"hash"`
			Filename   string `json:"filename"`
			Songname   string `json:"songname"`
			Singername string `json:"singername"`
			AlbumName  string `json:"album_name"`
			AlbumID    string `json:"album_id"`
			Duration   int64  `json:"duration"`
		} `json:"info"`
	} `json:"data"`
}

func fetchKugouPlaylist(ctx context.Context, id string) (ExtPlaylist, error) {
	if strings.HasPrefix(id, "gcid_") {
		return fetchKugouGcidPlaylist(ctx, id)
	}
	link := "http://mobilecdn.kugou.com/api/v3/special/song?specialid=" + url.QueryEscape(id) +
		"&page=1&pagesize=500&version=8000&plat=0&area_code=1"
	var r kgPlaylistResp
	if err := getJSON(ctx, srcKugou, link, map[string]string{
		"Referer": "https://www.kugou.com/",
	}, &r); err != nil {
		return ExtPlaylist{}, err
	}
	if len(r.Data.Info) == 0 {
		return ExtPlaylist{}, errors.New("酷狗没有返回曲目，可能是私密歌单、付费歌单或链接已失效")
	}
	name, cover := fetchKugouMeta(ctx, id)
	if name == "" {
		name = "酷狗歌单 " + id
	}
	pl := ExtPlaylist{Name: name, Cover: cover}
	for _, s := range r.Data.Info {
		title, artist := strings.TrimSpace(s.Songname), strings.TrimSpace(s.Singername)
		if title == "" && s.Filename != "" {
			// filename 形如 "歌手 - 歌名"
			if i := strings.Index(s.Filename, " - "); i > 0 {
				artist, title = s.Filename[:i], s.Filename[i+3:]
			} else {
				title = s.Filename
			}
		}
		if s.Hash == "" || title == "" {
			continue
		}
		pl.Tracks = append(pl.Tracks, ExtTrack{
			Source:     srcKugou,
			SongID:     s.Hash,
			Title:      title,
			Artist:     artist,
			Album:      strings.TrimSpace(s.AlbumName),
			DurationMs: s.Duration * 1000,
		})
	}
	return pl, nil
}

// 酷狗新版分享页（m.kugou.com/songlist/gcid_xxx/）把整个歌单塞在
// <script>window.$output = {...}</script> 里，比旧 special 接口还全：
// 名字、封面、曲目、多码率 hash 一次给齐，不用再额外请求。
//
// 这类歌单是 UGC 集合，specialid 恒为 0，只能靠 gcid 定位。
type kgGcidPage struct {
	Info struct {
		ListInfo struct {
			Name string `json:"name"`
			Pic  string `json:"pic"`
		} `json:"listinfo"`
		Songs []struct {
			Hash    string `json:"hash"`
			Name    string `json:"name"` // 形如 "歌手 - 歌名"
			Remark  string `json:"remark"`
			Timelen int64  `json:"timelen"`
			Cover   string `json:"cover"`
			Album   struct {
				Name string `json:"name"`
			} `json:"albuminfo"`
			Singers []struct {
				Name string `json:"name"`
			} `json:"singerinfo"`
		} `json:"songs"`
	} `json:"info"`
}

func fetchKugouGcidPlaylist(ctx context.Context, id string) (ExtPlaylist, error) {
	cctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(cctx, http.MethodGet,
		"https://m.kugou.com/songlist/"+id+"/", nil)
	if err != nil {
		return ExtPlaylist{}, err
	}
	req.Header.Set("User-Agent", mobileUA)
	req.Header.Set("Accept-Language", "zh-CN,zh;q=0.9")
	resp, err := importClient.Do(req)
	if err != nil {
		return ExtPlaylist{}, fmt.Errorf("打开酷狗分享页失败：%v", err)
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	if err != nil {
		return ExtPlaylist{}, err
	}
	raw, ok := extractJSONObject(string(body), "window.$output")
	if !ok {
		return ExtPlaylist{}, errors.New("酷狗分享页里没有歌单数据，可能是私密歌单或链接已失效")
	}
	var page kgGcidPage
	if err := json.Unmarshal([]byte(raw), &page); err != nil {
		return ExtPlaylist{}, errors.New("酷狗歌单数据解析失败，稍后再试试")
	}

	name := strings.TrimSpace(page.Info.ListInfo.Name)
	if name == "" {
		name = "酷狗歌单 " + id
	}
	pl := ExtPlaylist{Name: name, Cover: kgCoverURL(page.Info.ListInfo.Pic)}
	for _, s := range page.Info.Songs {
		hash := strings.TrimSpace(s.Hash)
		if hash == "" {
			continue
		}
		title, artist := splitKugouName(s.Name)
		if artist == "" {
			var names []string
			for _, a := range s.Singers {
				if n := strings.TrimSpace(a.Name); n != "" {
					names = append(names, n)
				}
			}
			artist = strings.Join(names, " / ")
		}
		if title == "" {
			title = strings.TrimSpace(s.Remark)
		}
		if title == "" {
			continue
		}
		cover := kgCoverURL(s.Cover)
		if cover == "" {
			cover = pl.Cover
		}
		pl.Tracks = append(pl.Tracks, ExtTrack{
			Source:     srcKugou,
			SongID:     hash,
			Title:      title,
			Artist:     artist,
			Album:      strings.TrimSpace(s.Album.Name),
			Cover:      cover,
			DurationMs: s.Timelen,
		})
	}
	if len(pl.Tracks) == 0 {
		return ExtPlaylist{}, errors.New("酷狗没有返回曲目，可能是私密歌单、付费歌单或链接已失效")
	}
	return pl, nil
}

// splitKugouName 拆 "歌手 - 歌名"。只切第一处，避免歌名里本来就有 " - "。
func splitKugouName(s string) (title, artist string) {
	s = strings.TrimSpace(s)
	if s == "" {
		return "", ""
	}
	if i := strings.Index(s, " - "); i > 0 {
		return strings.TrimSpace(s[i+3:]), strings.TrimSpace(s[:i])
	}
	return s, ""
}

// kgCoverURL 把酷狗封面里的 {size} 占位换成实际尺寸，并统一走 https
// （安卓 9 以后默认禁明文，http 封面会被客户端直接丢掉）。
func kgCoverURL(s string) string {
	s = strings.TrimSpace(s)
	if s == "" {
		return ""
	}
	for _, size := range []string{"{size}", "{Size}", "{SIZE}"} {
		s = strings.ReplaceAll(s, size, "480")
	}
	if strings.HasPrefix(s, "http://") {
		s = "https://" + s[len("http://"):]
	}
	return s
}

// extractJSONObject 从 html 里 anchor 出现位置之后，抠出第一个完整的 JSON 对象。
// 页面的 $output 里含歌名、简介，可能出现引号与花括号，所以要按字符串状态配平，
// 不能简单地找最后一个 "}"。
func extractJSONObject(html, anchor string) (string, bool) {
	i := strings.Index(html, anchor)
	if i < 0 {
		return "", false
	}
	start := strings.IndexByte(html[i:], '{')
	if start < 0 {
		return "", false
	}
	start += i
	depth := 0
	inStr, esc := false, false
	for j := start; j < len(html); j++ {
		c := html[j]
		if inStr {
			if esc {
				esc = false
				continue
			}
			switch c {
			case '\\':
				esc = true
			case '"':
				inStr = false
			}
			continue
		}
		switch c {
		case '"':
			inStr = true
		case '{':
			depth++
		case '}':
			depth--
			if depth == 0 {
				return html[start : j+1], true
			}
		}
	}
	return "", false
}

var (
	htmlTitleRe = regexp.MustCompile(`(?is)<title>(.*?)</title>`)
	htmlOGImgRe = regexp.MustCompile(`(?is)property=["']og:image["']\s+content=["']([^"']+)["']`)
)

// fetchKugouMeta 从分享页抓标题和封面。
//
// 酷狗的歌单接口只给曲目，不给歌单本身的名字；页面 title 带后缀
// 「_精选集_乐库频道_酷狗网」，截掉就是用户看到的名字。
func fetchKugouMeta(ctx context.Context, id string) (string, string) {
	cctx, cancel := context.WithTimeout(ctx, 6*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(cctx, http.MethodGet,
		"https://www.kugou.com/yy/special/single/"+id+".html", nil)
	if err != nil {
		return "", ""
	}
	req.Header.Set("User-Agent", mobileUA)
	resp, err := importClient.Do(req)
	if err != nil {
		return "", ""
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 512<<10))
	if err != nil {
		return "", ""
	}
	html := string(body)
	name := ""
	if m := htmlTitleRe.FindStringSubmatch(html); len(m) == 2 {
		name = htmlUnescape(m[1])
		for _, cut := range []string{"_精选集_乐库频道_酷狗网", "_精选集_酷狗网", "-酷狗音乐"} {
			if i := strings.Index(name, cut); i > 0 {
				name = name[:i]
				break
			}
		}
	}
	cover := ""
	if m := htmlOGImgRe.FindStringSubmatch(html); len(m) == 2 {
		cover = m[1]
	}
	return strings.TrimSpace(name), strings.TrimSpace(cover)
}

func htmlUnescape(s string) string {
	r := strings.NewReplacer("&amp;", "&", "&lt;", "<", "&gt;", ">",
		"&quot;", `"`, "&#39;", "'", "&nbsp;", " ")
	return r.Replace(s)
}

// ---------------------------------------------------------------- 酷我
type kwPlaylistResp struct {
	Result string `json:"result"`
	Title  string `json:"title"`
	Pic    string `json:"pic"`
	Total  int    `json:"total"`
	List   []struct {
		ID       flexID    `json:"id"`
		Name     string    `json:"name"`
		Artist   string    `json:"artist"`
		Album    string    `json:"album"`
		Duration flexInt64 `json:"duration"`
	} `json:"musiclist"`
}

// fetchKuwoPlaylist 走 nplserver 的 getlistinfo。
//
// www.kuwo.cn/api/www 那套接口现在要 csrf + 反爬签名，缺一个就回
// "The request is illegal!"。nplserver 是给车机/旧客户端用的老接口，
// 公开歌单免登录、一次能给上千首，正好适合导入。
func fetchKuwoPlaylist(ctx context.Context, id string) (ExtPlaylist, error) {
	link := "http://nplserver.kuwo.cn/pl.svc?op=getlistinfo&pid=" + url.QueryEscape(id) +
		"&pn=0&rn=1000&encode=utf8&keyset=pl2012&identity=kuwo&pcmp4=1&vipver=1"
	var r kwPlaylistResp
	if err := getJSON(ctx, srcKuwo, link, map[string]string{
		"Referer": "https://www.kuwo.cn/",
	}, &r); err != nil {
		return ExtPlaylist{}, err
	}
	if len(r.List) == 0 {
		return ExtPlaylist{}, errors.New("酷我没有返回曲目，可能是私密歌单或链接已失效")
	}
	pl := ExtPlaylist{Name: strings.TrimSpace(r.Title), Cover: strings.TrimSpace(r.Pic)}
	if r.Total > len(r.List) {
		pl.Warning = fmt.Sprintf("歌单共 %d 首，本次解析到 %d 首", r.Total, len(r.List))
	}
	for _, s := range r.List {
		sid := strings.TrimSpace(string(s.ID))
		if sid == "" || strings.TrimSpace(s.Name) == "" {
			continue
		}
		pl.Tracks = append(pl.Tracks, ExtTrack{
			Source:     srcKuwo,
			SongID:     sid,
			Title:      strings.TrimSpace(s.Name),
			Artist:     splitSinger(s.Artist),
			Album:      strings.TrimSpace(s.Album),
			DurationMs: int64(s.Duration) * 1000,
		})
	}
	return pl, nil
}

// ---------------------------------------------------------------- 网易云

type wyPlaylistResp struct {
	Code     int `json:"code"`
	Playlist struct {
		Name        string `json:"name"`
		CoverImgURL string `json:"coverImgUrl"`
		Tracks      []struct {
			ID   int64  `json:"id"`
			Name string `json:"name"`
			Dt   int64  `json:"dt"`
			Ar   []struct {
				Name string `json:"name"`
			} `json:"ar"`
			Al struct {
				Name   string `json:"name"`
				PicURL string `json:"picUrl"`
			} `json:"al"`
		} `json:"tracks"`
	} `json:"playlist"`
}

func fetchNeteasePlaylist(ctx context.Context, id string) (ExtPlaylist, error) {
	link := "https://music.163.com/api/v6/playlist/detail?id=" + url.QueryEscape(id) + "&n=1000"
	var r wyPlaylistResp
	if err := getJSON(ctx, srcNetease, link, map[string]string{
		"Referer": "https://music.163.com/",
	}, &r); err != nil {
		return ExtPlaylist{}, err
	}
	if len(r.Playlist.Tracks) == 0 {
		return ExtPlaylist{}, errors.New("网易云没有返回曲目，可能是私密歌单或链接已失效")
	}
	pl := ExtPlaylist{Name: strings.TrimSpace(r.Playlist.Name), Cover: r.Playlist.CoverImgURL}
	for _, s := range r.Playlist.Tracks {
		if s.ID == 0 || strings.TrimSpace(s.Name) == "" {
			continue
		}
		names := make([]string, 0, len(s.Ar))
		for _, a := range s.Ar {
			if n := strings.TrimSpace(a.Name); n != "" {
				names = append(names, n)
			}
		}
		pl.Tracks = append(pl.Tracks, ExtTrack{
			Source:     srcNetease,
			SongID:     strconv.FormatInt(s.ID, 10),
			Title:      strings.TrimSpace(s.Name),
			Artist:     strings.Join(names, " / "),
			Album:      strings.TrimSpace(s.Al.Name),
			Cover:      strings.TrimSpace(s.Al.PicURL),
			DurationMs: s.Dt,
		})
	}
	return pl, nil
}
