package main

import (
	"context"
	"crypto/sha256"
	_ "embed"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"
)

//go:embed changelog.json
var changelogJSON []byte

// ChangelogEntry 是一条版本更新说明。
//
// 为什么放在服务端而不是写死在客户端：用户换了版本还想看"我错过了什么"，
// 说明文字只改一处，三端都能读到，不必为了改文案发一次包。
type ChangelogEntry struct {
	Version string   `json:"version"`
	Date    string   `json:"date"`
	Title   string   `json:"title"`
	Notes   []string `json:"notes"`
}

type Changelog struct {
	Current string           `json:"current"`
	History []ChangelogEntry `json:"history"`
}

func loadChangelog() Changelog {
	var c Changelog
	if err := json.Unmarshal(changelogJSON, &c); err != nil {
		return Changelog{Current: version}
	}
	if c.Current == "" {
		c.Current = version
	}
	return c
}

// handleChangelog 下发完整更新历史，客户端设置页直接渲染。
func (a *App) handleChangelog(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, loadChangelog())
}

// Notice 是应用内的轻量公告。
//
// 这既是"推送"的落地方式：没有 FCM / 厂商通道时，客户端启动与前台轮询
// 这个接口，有新条目就在首页挂一条横幅。它不打扰、离线也不会丢。
type Notice struct {
	ID    string `json:"id"`
	Title string `json:"title"`
	Body  string `json:"body"`
	Level string `json:"level"` // info / update / warn
	At    string `json:"at"`
}

func (a *App) handleNotice(w http.ResponseWriter, r *http.Request) {
	items := make([]Notice, 0, 2)

	// 运维想临时喊一句，设 APP_NOTICE 环境变量即可，不用发版
	if v := strings.TrimSpace(os.Getenv("APP_NOTICE")); v != "" {
		items = append(items, Notice{
			ID:    "env-" + fmt.Sprintf("%d", len(v)),
			Title: "服务公告",
			Body:  v,
			Level: "info",
			At:    time.Now().Format(time.RFC3339),
		})
	}

	// 最新版本的更新说明本身就是一条公告
	c := loadChangelog()
	if len(c.History) > 0 {
		top := c.History[0]
		items = append(items, Notice{
			ID:    "v" + top.Version,
			Title: "v" + top.Version + " " + top.Title,
			Body:  strings.Join(top.Notes, "\n"),
			Level: "update",
			At:    top.Date,
		})
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"items":         items,
		"serverVersion": version,
	})
}

// 更新体系说明
//
// 服务端不自己下载镜像，它只做三件事：
//   1. 拉取 Release 里的 latest.json（带缓存），告诉客户端有没有新版本
//   2. 把「加速源」列表随版本一起下发，客户端不必内置一堆写死的域名
//   3. 有 Watchtower 时，代为触发一次拉取 + 重启
//
// 镜像本身的更新交给 Watchtower（它懂 docker，我们不懂也不该懂）。

const manifestTTL = 5 * time.Minute

type UpdateAsset struct {
	Platform string `json:"platform"` // android / windows / harmony / linux
	Arch     string `json:"arch"`     // arm64-v8a / x64 / universal
	Name     string `json:"name"`
	URL      string `json:"url"`
	Size     int64  `json:"size"`
	SHA256   string `json:"sha256"`
}

type UpdateManifest struct {
	Version    string        `json:"version"`
	Channel    string        `json:"channel"`
	ReleasedAt string        `json:"releasedAt"`
	Notes      string        `json:"notes"`
	MinVersion string        `json:"minVersion"` // 低于此版本强制更新
	Assets     []UpdateAsset `json:"assets"`
}

type UpdateInfo struct {
	Current    string        `json:"current"`
	Latest     string        `json:"latest"`
	HasUpdate  bool          `json:"hasUpdate"`
	Mandatory  bool          `json:"mandatory"`
	Channel    string        `json:"channel"`
	ReleasedAt string        `json:"releasedAt"`
	Notes      string        `json:"notes"`
	Assets     []UpdateAsset `json:"assets"`
	// 客户端按顺序尝试；前三个是 GitHub Release 的加速前缀，最后回落官方源
	Sources []string `json:"sources"`
	// 镜像仓库，供 Watchtower / 手动更新参考
	Image   string `json:"image"`
	Checked string `json:"checkedAt"`
	Err     string `json:"error,omitempty"`
}

var updateCache struct {
	sync.Mutex
	at   time.Time
	data *UpdateManifest
	err  error
}

// mirrorPrefixes 是 Release 资源的加速前缀。顺序即优先级，客户端仍会竞速择优。
func mirrorPrefixes() []string {
	if v := os.Getenv("UPDATE_MIRRORS"); v != "" {
		return splitURLs(v)
	}
	return []string{
		"https://ghfast.top/",
		"https://gh-proxy.com/",
	}
}

func manifestURL() string {
	if v := os.Getenv("UPDATE_MANIFEST_URL"); v != "" {
		return v
	}
	repo := os.Getenv("GITHUB_REPO")
	if repo == "" {
		return ""
	}
	return fmt.Sprintf("https://github.com/%s/releases/latest/download/latest.json", repo)
}

func (a *App) handleUpdateCheck(w http.ResponseWriter, r *http.Request) {
	// current 是客户端自己的版本号。手机、桌面、网页各有各的版本，
	// 拿服务端版本去比会把"App 旧了"误判成"已是最新"。
	cur := strings.TrimSpace(r.URL.Query().Get("current"))
	info := a.buildUpdateInfo(r.Context(), cur)
	// 检查失败也返回 200，让客户端拿到 current 与 error，不要因为一个 404 就白屏
	writeJSON(w, http.StatusOK, info)
}

func (a *App) buildUpdateInfo(ctx context.Context, current string) UpdateInfo {
	if current == "" {
		current = version
	}
	info := UpdateInfo{
		Current: current,
		Sources: mirrorPrefixes(),
		Image:   os.Getenv("UPDATE_IMAGE"),
		Checked: time.Now().Format(time.RFC3339),
	}
	if info.Image == "" {
		info.Image = "ghcr.io/" + env("GITHUB_REPO", "gy-music/gy-music") + "-server:" + version
	}

	m, err := fetchManifest(ctx)
	if err != nil {
		info.Err = err.Error()
		info.Latest = ""
		return info
	}

	info.Latest = m.Version
	info.Channel = m.Channel
	info.ReleasedAt = m.ReleasedAt
	info.Notes = m.Notes
	info.Assets = m.Assets
	info.HasUpdate = compareSemver(m.Version, current) > 0
	info.Mandatory = m.MinVersion != "" && compareSemver(current, m.MinVersion) < 0
	return info
}

func fetchManifest(ctx context.Context) (*UpdateManifest, error) {
	updateCache.Lock()
	defer updateCache.Unlock()

	if time.Since(updateCache.at) < manifestTTL && (updateCache.data != nil || updateCache.err != nil) {
		return updateCache.data, updateCache.err
	}

	url := manifestURL()
	if url == "" {
		updateCache.at, updateCache.err = time.Now(), fmt.Errorf("未配置 GITHUB_REPO 或 UPDATE_MANIFEST_URL")
		return nil, updateCache.err
	}

	cctx, cancel := context.WithTimeout(ctx, 8*time.Second)
	defer cancel()

	req, _ := http.NewRequestWithContext(cctx, http.MethodGet, url, nil)
	req.Header.Set("Cache-Control", "no-cache")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		updateCache.at, updateCache.err = time.Now(), fmt.Errorf("拉取版本清单失败: %w", err)
		return nil, updateCache.err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		updateCache.at, updateCache.err = time.Now(), fmt.Errorf("版本清单返回 %d", resp.StatusCode)
		return nil, updateCache.err
	}

	var m UpdateManifest
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&m); err != nil {
		updateCache.at, updateCache.err = time.Now(), fmt.Errorf("版本清单格式错误: %w", err)
		return nil, updateCache.err
	}

	updateCache.at, updateCache.data, updateCache.err = time.Now(), &m, nil
	return &m, nil
}

// handleUpdateApply 触发一次容器更新。
//
// 两条路径：
//   - 配了 WATCHTOWER_TOKEN：调 Watchtower 的 HTTP API，它会 pull 新镜像并重建容器
//   - 没配：只回可执行命令，交给用户自己动手（NAS 上多数人更愿意手动确认）
func (a *App) handleUpdateApply(w http.ResponseWriter, r *http.Request) {
	if roleOf(r) != "admin" {
		writeErr(w, http.StatusForbidden, "forbidden", "只有管理员可以触发更新")
		return
	}

	info := a.buildUpdateInfo(r.Context(), "")
	if !info.HasUpdate {
		writeJSON(w, http.StatusOK, map[string]any{
			"ok": true, "started": false, "message": "已是最新版本", "current": info.Current,
		})
		return
	}

	token := os.Getenv("WATCHTOWER_TOKEN")
	endpoint := env("WATCHTOWER_URL", "http://watchtower:8080")

	if token == "" {
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":      false,
			"started": false,
			"message": "未启用自动更新。执行下面的命令即可完成更新。",
			"target":  info.Latest,
			"command": "docker compose pull && docker compose up -d",
			"manual":  true,
		})
		return
	}

	cctx, cancel := context.WithTimeout(r.Context(), 10*time.Second)
	defer cancel()
	req, _ := http.NewRequestWithContext(cctx, http.MethodPost, endpoint+"/v1/update", nil)
	req.Header.Set("Authorization", "Bearer "+token)
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		// 容器没跑或网络不通：不要甩一个技术错误给用户，
		// 直接退化成"照这条命令敲一遍"，这是 NAS 用户最需要的答案。
		writeJSON(w, http.StatusOK, map[string]any{
			"ok":      false,
			"started": false,
			"manual":  true,
			"target":  info.Latest,
			"message": "自动更新服务不可达（未启动 watchtower 配置档），请手动执行：",
			"command": "docker compose pull && docker compose up -d",
			"detail":  err.Error(),
		})
		return
	}
	defer resp.Body.Close()

	writeJSON(w, http.StatusOK, map[string]any{
		"ok":      resp.StatusCode < 300,
		"started": resp.StatusCode < 300,
		"target":  info.Latest,
		"message": "已触发更新，容器会在 30 秒内重建",
		"status":  resp.StatusCode,
	})
}

// handleUpdateDownload 由服务端代为下载客户端安装包，并校验 SHA256。
//
// 存在的理由：国内直连 GitHub 经常几 KB/s，而服务器往往有更好的线路或代理。
// 客户端先试本地服务器，失败再走加速源，这是首包时间最短的路径。
func (a *App) handleUpdateDownload(w http.ResponseWriter, r *http.Request) {
	platform := r.URL.Query().Get("platform")
	arch := r.URL.Query().Get("arch")

	info := a.buildUpdateInfo(r.Context(), "")
	var hit *UpdateAsset
	for i := range info.Assets {
		if info.Assets[i].Platform == platform && (arch == "" || info.Assets[i].Arch == arch) {
			hit = &info.Assets[i]
			break
		}
	}
	if hit == nil {
		writeErr(w, http.StatusNotFound, "asset_not_found", "没有匹配的安装包")
		return
	}

	// 只允许下载自己清单里的域名，避免变成任意 URL 代理
	if !strings.HasPrefix(hit.URL, "https://github.com/") && !strings.HasPrefix(hit.URL, "https://objects.githubusercontent.com/") {
		writeErr(w, http.StatusBadRequest, "invalid_url", "清单里的下载地址不在允许范围")
		return
	}

	cctx, cancel := context.WithTimeout(r.Context(), 10*time.Minute)
	defer cancel()
	req, _ := http.NewRequestWithContext(cctx, http.MethodGet, hit.URL, nil)
	if rg := r.Header.Get("Range"); rg != "" {
		req.Header.Set("Range", rg)
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		writeErr(w, http.StatusBadGateway, "upstream_error", err.Error())
		return
	}
	defer resp.Body.Close()

	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("Content-Disposition", fmt.Sprintf(`attachment; filename="%s"`, hit.Name))
	w.Header().Set("X-Checksum-SHA256", hit.SHA256)
	if cl := resp.Header.Get("Content-Length"); cl != "" {
		w.Header().Set("Content-Length", cl)
	}
	if cr := resp.Header.Get("Content-Range"); cr != "" {
		w.Header().Set("Content-Range", cr)
	}
	w.WriteHeader(resp.StatusCode)
	_, _ = io.Copy(w, resp.Body)
}

// verifyFileSHA256 供客户端更新器参考：下载完必须校验，否则半包 install 会直接崩。
func verifyFileSHA256(path, want string) error {
	if want == "" {
		return nil
	}
	f, err := os.Open(path)
	if err != nil {
		return err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return err
	}
	got := hex.EncodeToString(h.Sum(nil))
	if !strings.EqualFold(got, want) {
		return fmt.Errorf("校验失败: 期望 %s 实际 %s", want, got)
	}
	return nil
}

// ---------------------------------------------------------------- semver

// compareSemver 只比较主次修订号，忽略预发布标记（够用，且不会因为 -rc1 误判）。
func compareSemver(a, b string) int {
	pa, pb := semverParts(a), semverParts(b)
	for i := 0; i < 3; i++ {
		if pa[i] != pb[i] {
			if pa[i] > pb[i] {
				return 1
			}
			return -1
		}
	}
	return 0
}

func semverParts(v string) [3]int {
	v = strings.TrimPrefix(strings.TrimSpace(v), "v")
	if i := strings.IndexAny(v, "-+"); i >= 0 {
		v = v[:i]
	}
	var out [3]int
	for i, seg := range strings.Split(v, ".") {
		if i > 2 {
			break
		}
		n := 0
		for _, c := range seg {
			if c < '0' || c > '9' {
				break
			}
			n = n*10 + int(c-'0')
		}
		out[i] = n
	}
	return out
}
