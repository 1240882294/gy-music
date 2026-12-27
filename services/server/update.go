package main

import (
	"context"
	"crypto/sha256"
	_ "embed"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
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
	// ByPlatform 是给某一端单独写的说明。
	//
	// 三端版本各自独立之后，同一个版本号对不同端意味着不同的事：
	// 0.10.78 在电脑端是"红心修复"，在安卓端是"回退后的稳定版"。
	// 只发一端的版本，别端用户不该读到一段跟自己无关的功能说明。
	ByPlatform map[string]string `json:"byPlatform,omitempty"`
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

// changelogOf 取某一版的更新说明与日期，供按端下发时用。
//
// 更新说明是共享的（changelog.json 一份），但三端版本号是各自前进的：
// 安卓要升到 0.10.78 就该看到 78 的说明，而不是 changelog 顶部那段
// 电脑端 0.10.79 的歌词说明。
func changelogOf(v, platform string) (string, string) {
	v = strings.TrimPrefix(strings.TrimSpace(v), "v")
	c := loadChangelog()
	for _, h := range c.History {
		if strings.TrimPrefix(strings.TrimSpace(h.Version), "v") != v {
			continue
		}
		if platform != "" {
			if s := strings.TrimSpace(h.ByPlatform[platform]); s != "" {
				return s, h.Date
			}
		}
		if len(h.Notes) == 0 {
			return h.Title, h.Date
		}
		return strings.Join(h.Notes, "\n"), h.Date
	}
	return "", ""
}

// builtinAssetFor 按 Release 的命名约定拼出某端某个版本的安装包信息。
//
// 远端清单常常只写了发版那一端的资产（latest.json 里只有 windows 一条），
// 别的端不能用"没有资产"来判定"没有新版"，得有办法补出地址。
func builtinAssetFor(platform, ver string) UpdateAsset {
	ver = strings.TrimPrefix(strings.TrimSpace(ver), "v")
	repo := strings.TrimSpace(os.Getenv("GITHUB_REPO"))
	if repo == "" {
		repo = "1240882294/gy-music"
	}
	as := UpdateAsset{Platform: platform}
	switch platform {
	case "android":
		as.Arch, as.Name = "arm64-v8a", fmt.Sprintf("gy-music-%s.apk", ver)
	case "windows":
		as.Arch, as.Name = "x64", fmt.Sprintf("GY-Music_%s_x64-setup.exe", ver)
	case "harmony":
		as.Arch, as.Name = "universal", fmt.Sprintf("gy-music-%s-harmony-unsigned.hap", ver)
	default:
		return UpdateAsset{}
	}
	as.URL = fmt.Sprintf("https://github.com/%s/releases/download/v%s/%s", repo, ver, as.Name)
	return as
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
	// Warning 是"能用但降级了"的提示，例如外网不可达、已改用内置清单。
	// 它必须与 error 分开：error 一出客户端就整块显示"检查失败"，而这里
	// 版本号是准的、下载按钮是可点的，只是说明来源不同。
	Warning string `json:"warning,omitempty"`
	// Err 只在真的拿不到任何版本信息时才有值（连内置清单都没有，几乎不会发生）
	Err string `json:"error,omitempty"`
}

var updateCache struct {
	sync.Mutex
	at   time.Time
	data *UpdateManifest
	warn string
	err  error
}

// ------------------------------------------------------------ 本地安装包

// LocalAPK 是本地找到的一个安装包。
type LocalAPK struct {
	Path    string
	Version string
	Size    int64
	SHA256  string // 首次需要时才算，之后按 路径+mtime 缓存
}

var apkCache struct {
	sync.Mutex
	byKey map[string]LocalAPK
}

// apkDirs 是找安装包的目录，按优先级排列。
//
// /app/dist 是镜像里自带的那一份（CI 把 APK 打进镜像），/data/updates 是
// 留给人手动丢包的挂载点。两者都有时取版本更高的那个。
func apkDirs() []string {
	if v := strings.TrimSpace(os.Getenv("UPDATE_APK_DIR")); v != "" {
		return []string{v}
	}
	return []string{"/data/updates", "/app/dist"}
}

var apkVerRe = regexp.MustCompile(`(\d+\.\d+\.\d+)`)

// platformLatest 记录各端当前对外提供的版本。
//
// 三端早就各自独立前进了（安卓 0.10.78、鸿蒙 0.10.77、电脑端 0.10.79），
// 但 Release 里的 latest.json 只有一个全局 version。拿它去和客户端版本比，
// 版本号偏低的那一端会被无限提示"有新版本"，可它那一版根本没为这一端发布过。
// 所以判断一律按"这一端自己的包"来，外网清单拉不到时就用这张表兜底。
var platformLatest = map[string]string{
	"android": "0.10.83",
	"harmony": "0.10.84",
	"windows": "0.10.86",
}

// platformAsset 取清单里属于该平台的安装包，没有就返回 nil。
func platformAsset(m *UpdateManifest, platform string) *UpdateAsset {
	if m == nil {
		return nil
	}
	return platformAssetIn(m.Assets, platform)
}

func platformAssetIn(assets []UpdateAsset, platform string) *UpdateAsset {
	for i := range assets {
		if assets[i].Platform == platform {
			return &assets[i]
		}
	}
	return nil
}

// androidAsset 在资产列表里找安卓那一项（返回指针，便于就地补全大小/校验值）。
func androidAsset(assets []UpdateAsset) *UpdateAsset {
	for i := range assets {
		if assets[i].Platform == "android" {
			return &assets[i]
		}
	}
	return nil
}

// versionOfAsset 从包名（或地址）里解析版本号，形如 gy-music-0.10.78.apk。
func versionOfAsset(a *UpdateAsset) string {
	if a == nil {
		return ""
	}
	if v := apkVerRe.FindString(a.Name); v != "" {
		return v
	}
	return apkVerRe.FindString(a.URL)
}

// localAPK 找出本地与 want 版本匹配（或版本最高）的安装包。
func localAPK(want string) (LocalAPK, bool) {
	best := LocalAPK{}
	found := false
	for _, dir := range apkDirs() {
		entries, err := os.ReadDir(dir)
		if err != nil {
			continue
		}
		for _, e := range entries {
			if e.IsDir() || !strings.HasSuffix(strings.ToLower(e.Name()), ".apk") {
				continue
			}
			path := dir + "/" + e.Name()
			st, err := e.Info()
			if err != nil {
				continue
			}
			ver := strings.TrimPrefix(apkVerRe.FindString(e.Name()), "v")
			if ver == "" {
				ver = strings.TrimPrefix(version, "v")
			}
			// 指定版本时必须严格匹配，否则会把旧包当成新包推给用户
			if want != "" && ver != strings.TrimPrefix(want, "v") {
				continue
			}
			cur := LocalAPK{Path: path, Version: ver, Size: st.Size()}
			if !found || compareSemver(cur.Version, best.Version) > 0 {
				best, found = cur, true
			}
		}
	}
	if !found {
		return LocalAPK{}, false
	}

	// 校验值只算一次：13MB 算一遍约 30ms，但不该每次检查更新都算
	key := fmt.Sprintf("%s:%d", best.Path, best.Size)
	apkCache.Lock()
	defer apkCache.Unlock()
	if apkCache.byKey == nil {
		apkCache.byKey = map[string]LocalAPK{}
	}
	if hit, ok := apkCache.byKey[key]; ok {
		return hit, true
	}
	if sum, err := fileSHA256(best.Path); err == nil {
		best.SHA256 = sum
	}
	apkCache.byKey[key] = best
	return best, true
}

func fileSHA256(path string) (string, error) {
	f, err := os.Open(path)
	if err != nil {
		return "", err
	}
	defer f.Close()
	h := sha256.New()
	if _, err := io.Copy(h, f); err != nil {
		return "", err
	}
	return hex.EncodeToString(h.Sum(nil)), nil
}

// ------------------------------------------------------------ 后台预取安装包

// 为什么需要这段：CI 的 server 镜像和 android 包是并行构建的，镜像里
// COPY dist/ 的那份往往是几版前的旧包，于是 localAPK 永远不命中，
// 客户端只能走「服务端实时代理 GitHub」——服务器到 objects.githubusercontent.com
// 经常只有几十 KB/s，13MB 要下十几分钟，手机上看起来就是卡在 0%。
//
// 现在换成：清单里一出现新版本，服务端就自己先在后台把包装到本机
// （优先走 ghfast 这类加速前缀）。装好之后 localAPK 命中，
// 所有设备都从自家服务器直取，几十 MB/s，也不再依赖手机到 GitHub 的线路。

var prefetchMu sync.Mutex
var prefetching = map[string]bool{}

// prefetchDir 找一个能写的目录放安装包。
// /data/updates 是挂载点（重建容器不丢），/app/dist 是镜像内目录（重启丢，但可用）。
func prefetchDir() string {
	if v := strings.TrimSpace(os.Getenv("UPDATE_APK_DIR")); v != "" {
		return v
	}
	for _, d := range []string{"/data/updates", "/app/dist"} {
		if err := os.MkdirAll(d, 0o755); err != nil {
			continue
		}
		probe := filepath.Join(d, ".write-test")
		f, err := os.OpenFile(probe, os.O_CREATE|os.O_WRONLY, 0o644)
		if err != nil {
			continue
		}
		f.Close()
		os.Remove(probe)
		return d
	}
	return ""
}

// mirrorCandidates 把「加速前缀 + 原始地址」和原始地址排成一列，加速源在前。
func mirrorCandidates(raw string) []string {
	out := make([]string, 0, len(mirrorPrefixes())+1)
	for _, m := range mirrorPrefixes() {
		out = append(out, strings.TrimRight(m, "/")+"/"+raw)
	}
	return append(out, raw)
}

// fetchToFile 单连接把 url 整个写到 path。失败会删掉半截文件。
func fetchToFile(url, path string, want int64) error {
	cctx, cancel := context.WithTimeout(context.Background(), 20*time.Minute)
	defer cancel()
	req, err := http.NewRequestWithContext(cctx, http.MethodGet, url, nil)
	if err != nil {
		return err
	}
	req.Header.Set("User-Agent", "gy-music-updater/1.0")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK && resp.StatusCode != http.StatusPartialContent {
		return fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	f, err := os.Create(path)
	if err != nil {
		return err
	}
	n, err := io.Copy(f, resp.Body)
	cerr := f.Close()
	if err != nil {
		os.Remove(path)
		return err
	}
	if cerr != nil {
		os.Remove(path)
		return cerr
	}
	if want > 0 && n != want {
		os.Remove(path)
		return fmt.Errorf("长度不符：期望 %d 实际 %d", want, n)
	}
	return nil
}

// prefetchAPK 在后台把指定版本的安装包拉到本机。失败只是少一次缓存，不影响任何请求。
func (a *App) prefetchAPK(ver, rawURL, sum string, size int64) {
	ver = strings.TrimPrefix(strings.TrimSpace(ver), "v")
	if ver == "" || rawURL == "" || !strings.HasPrefix(rawURL, "http") {
		return
	}
	// 只缓存 APK：以前电脑端更新走代理时也会进这里，把 2MB 的 Windows exe
	// 存成了 gy-music-<ver>.apk，之后安卓本地包命中会把 exe 当 APK 发出去。
	// 目录只认 .apk，不是 apk 直接跳过。
	cleanURL := strings.SplitN(strings.ToLower(rawURL), "?", 2)[0]
	if !strings.HasSuffix(cleanURL, ".apk") {
		return
	}
	if apk, ok := localAPK(ver); ok && (size <= 0 || apk.Size == size) {
		return
	}

	prefetchMu.Lock()
	if prefetching[ver] {
		prefetchMu.Unlock()
		return
	}
	prefetching[ver] = true
	prefetchMu.Unlock()
	defer func() {
		prefetchMu.Lock()
		delete(prefetching, ver)
		prefetchMu.Unlock()
	}()

	dir := prefetchDir()
	if dir == "" {
		log.Printf("预取安装包跳过：没有可写目录")
		return
	}
	dest := filepath.Join(dir, "gy-music-"+ver+".apk")
	if st, err := os.Stat(dest); err == nil && st.Size() > 0 && (size <= 0 || st.Size() == size) {
		return
	}
	part := dest + ".part"
	start := time.Now()
	for _, u := range mirrorCandidates(rawURL) {
		if err := fetchToFile(u, part, size); err != nil {
			log.Printf("预取安装包失败（%s）：%v", u, err)
			continue
		}
		if sum != "" {
			got, err := fileSHA256(part)
			if err != nil || !strings.EqualFold(got, sum) {
				os.Remove(part)
				log.Printf("预取安装包校验不符（%s）：期望 %s", u, sum)
				continue
			}
		}
		if err := os.Rename(part, dest); err != nil {
			os.Remove(part)
			log.Printf("预取安装包落盘失败：%v", err)
			continue
		}
		log.Printf("安装包已缓存：%s（%d 字节，耗时 %s）", dest, size, time.Since(start).Round(time.Second))
		return
	}
	os.Remove(part)
}

// maybePrefetch 从清单里挑安卓包，后台预取。已是本机包就不动。
func (a *App) maybePrefetch(m *UpdateManifest) {
	for i := range m.Assets {
		as := &m.Assets[i]
		if as.Platform != "android" {
			continue
		}
		if strings.HasPrefix(as.URL, "/") || as.URL == "" {
			return
		}
		// 版本号取这个包自己的，不能拿清单全局版本——三端版本已经不同了，
		// 用错版本会把 0.10.78 的包存成 0.10.79，之后就会被当成新版发出去。
		v := versionOfAsset(as)
		if v == "" {
			v = m.Version
		}
		go a.prefetchAPK(v, as.URL, as.SHA256, as.Size)
		return
	}
}

// handleUpdateApk 把本地安装包直接吐给客户端。
// http.ServeFile 自带 Range，客户端的分片下载能原样用上。
func (a *App) handleUpdateApk(w http.ResponseWriter, r *http.Request) {
	want := strings.TrimSpace(r.URL.Query().Get("version"))
	apk, ok := localAPK(want)
	if !ok {
		writeErr(w, http.StatusNotFound, "apk_not_found", "本机没有对应版本的安装包")
		return
	}
	if apk.SHA256 != "" {
		w.Header().Set("X-Checksum-SHA256", apk.SHA256)
	}
	w.Header().Set("Content-Type", "application/vnd.android.package-archive")
	http.ServeFile(w, r, apk.Path)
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
	// platform 决定"拿哪一端的包来比"，以前只用来挑下载地址，
	// 结果三端版本一分裂就互相误报。
	platform := strings.TrimSpace(r.URL.Query().Get("platform"))
	info := a.buildUpdateInfoFor(r.Context(), cur, platform)
	// 检查失败也返回 200，让客户端拿到 current 与 error，不要因为一个 404 就白屏
	writeJSON(w, http.StatusOK, info)
}

// buildUpdateInfo 兼容不带平台的调用：按清单全局版本判断。
func (a *App) buildUpdateInfo(ctx context.Context, current string) UpdateInfo {
	return a.buildUpdateInfoFor(ctx, current, "")
}

// buildUpdateInfoFor 按平台给出更新判断。
//
// 判断依据从"清单全局 version"改成"该平台自己那个包的版本"：
// 没有这一端的包，说明这一端这轮没有发版，就不提示——而不是把别的端
// 先进去的版本号硬塞给它。
func (a *App) buildUpdateInfoFor(ctx context.Context, current, platform string) UpdateInfo {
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

	m, warn, err := fetchManifest(ctx)
	if err != nil {
		info.Err = err.Error()
		info.Latest = ""
		return info
	}
	info.Warning = warn

	info.Latest = m.Version
	info.Channel = m.Channel
	info.ReleasedAt = m.ReleasedAt
	info.Notes = m.Notes
	// 复制一份：下面会按端裁剪资产，直接改 m.Assets 会把缓存里的清单也改了
	info.Assets = append([]UpdateAsset(nil), m.Assets...)
	info.HasUpdate = compareSemver(m.Version, current) > 0
	info.Mandatory = m.MinVersion != "" && compareSemver(current, m.MinVersion) < 0

	if platform != "" {
		// 这一端该升到哪一版：以 platformLatest 这张表为准。
		//
		// 表里写的就是"这一端当前对外提供的版本"（安卓 0.10.83、鸿蒙 0.10.84、电脑端 0.10.86）。
		// Release 的 latest.json 只有一个全局 version，
		// 还常常只写了发版那一端的资产，拿它去比，手机 0.10.76 会被直接报成
		// 0.10.79——而 79 从没为安卓打过包，用户看到 0 B、点下载报网络错误。
		//
		// 以前这里依赖清单里必须有这一端的资产，否则判成"这轮没发版"，
		// 于是 76 又永远升不到 78。改成查表之后两种情况都对了。
		want := platformLatest[platform]
		// 版本表只是兜底：若清单里已经有这一端更新的安装包（发版了但服务器镜像
		// 没跟着升），以清单里这一端资产的版本为准，避免旧服务器把用户卡在旧版。
		// 只取同一 platform 的资产，不会把别的端的版本号串过来。
		if as := platformAsset(m, platform); as != nil {
			if av := versionOfAsset(as); av != "" && (want == "" || compareSemver(av, want) > 0) {
				want = av
			}
		}
		if want == "" {
			// 表里也没记录这一端：只回显它自己的版本，不提示
			info.Latest = current
			info.HasUpdate = false
			info.Mandatory = false
			info.Notes = ""
			return info
		}
		// 清掉版本对不上的同端资产：清单里可能还留着 0.10.79 的安卓包，
		// 留着它客户端就会照着下——那正是"提示 78、装的却是 79"的来源。
		kept := info.Assets[:0]
		for i := range info.Assets {
			as := info.Assets[i]
			if as.Platform == platform && versionOfAsset(&as) != want {
				continue
			}
			kept = append(kept, as)
		}
		info.Assets = kept
		info.Latest = want
		info.HasUpdate = compareSemver(want, current) > 0
		info.Mandatory = m.MinVersion != "" && compareSemver(current, m.MinVersion) < 0
		// 更新说明必须换成「这一版」的：安卓弹出一大段电脑端 0.10.79 的
		// 歌词说明，用户只会以为自己下错了包。
		if note, at := changelogOf(want, platform); note != "" {
			info.Notes = note
			if at != "" {
				info.ReleasedAt = at
			}
		} else {
			info.Notes = ""
		}
		// 清单里没有这一端的资产时补一条，否则客户端拿不到下载地址
		// （截图里那个「安装包 0 B、点下载报网络错误」就是这么来的）。
		if platformAssetIn(info.Assets, platform) == nil {
			if as := builtinAssetFor(platform, want); as.Name != "" {
				info.Assets = append(info.Assets, as)
			}
		}
		if !info.HasUpdate {
			info.Notes = ""
		}
	}

	// 本地有安装包时，把它的真实大小与校验值补进去，并把地址指到本机。
	// 局域网里从服务器拉 13MB 只要一两秒，比任何 GitHub 加速源都靠得住。
	// 注意要按「这一端资产自己的版本」去找包：0.10.79 的包绝不能顶到
	// 0.10.78 的资产上，否则安卓会下到它不想要的那一版。
	// 只有安卓端（或没带平台的旧调用）才需要补安卓包的地址与大小，
	// 别的端拿到一条安卓资产只会多一次无用的探测。
	if as := androidAsset(info.Assets); as != nil && (platform == "" || platform == "android") {
		want := versionOfAsset(as)
		if want == "" {
			want = info.Latest
		}
		if apk, ok := localAPK(want); ok {
			as.Size = apk.Size
			if apk.SHA256 != "" {
				as.SHA256 = apk.SHA256
			}
			// 本机有包就一律指向本机：客户端不必再去试 GitHub 或加速源，
			// 少一次几秒的探测失败，也少一次下到一半换源的折腾。
			as.URL = "/api/v1/system/update/apk"
		} else {
			// 本机还没有这一版的包：后台开始拉，用户这一轮可能还是要等，
			// 但重试或第二台设备就能从本机直取。
			a.maybePrefetch(m)
		}
	} else {
		a.maybePrefetch(m)
	}
	return info
}

// fetchManifest 先尝试远端清单，失败就退回内置清单。
//
// 为什么一定要有内置清单：NAS 大多在国内家庭宽带后面，github.com 的
// releases 重定向经常连不上。以前这里直接把 error 甩给客户端，用户看到的
// 就是"检查失败"——明明新版本早就发了，却永远升不上去。
// 服务端自己就知道"我是哪个版本、我带了什么更新说明"，这份信息不该依赖外网。
func fetchManifest(ctx context.Context) (*UpdateManifest, string, error) {
	updateCache.Lock()
	defer updateCache.Unlock()

	if time.Since(updateCache.at) < manifestTTL && (updateCache.data != nil || updateCache.err != nil) {
		return updateCache.data, updateCache.warn, updateCache.err
	}

	url := manifestURL()
	if url == "" {
		// 连仓库都没配：直接用内置清单，照样能提示更新
		m := builtinManifest()
		updateCache.at, updateCache.data, updateCache.err = time.Now(), m, nil
		updateCache.warn = "未配置 GITHUB_REPO，已按内置版本清单提示"
		return m, updateCache.warn, nil
	}

	cctx, cancel := context.WithTimeout(ctx, 8*time.Second)
	defer cancel()

	fail := func(err error) (*UpdateManifest, string, error) {
		m := builtinManifest()
		updateCache.at, updateCache.data, updateCache.err = time.Now(), m, nil
		updateCache.warn = fmt.Sprintf("外网版本清单不可达（%v），已改用内置清单", err)
		return m, updateCache.warn, nil
	}

	req, _ := http.NewRequestWithContext(cctx, http.MethodGet, url, nil)
	req.Header.Set("Cache-Control", "no-cache")
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return fail(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return fail(fmt.Errorf("返回 %d", resp.StatusCode))
	}

	var m UpdateManifest
	if err := json.NewDecoder(io.LimitReader(resp.Body, 1<<20)).Decode(&m); err != nil {
		return fail(fmt.Errorf("格式错误: %w", err))
	}
	if strings.TrimSpace(m.Version) == "" {
		return fail(fmt.Errorf("清单缺少 version"))
	}

	updateCache.at, updateCache.data, updateCache.err = time.Now(), &m, nil
	updateCache.warn = ""
	return &m, "", nil
}

// builtinManifest 用编译进二进制的版本号与更新说明凑出一份清单。
//
// 它永远不会失败，因此"检查更新"不会再因为外网问题整体失败。
// 下载地址按 Release 的命名约定拼，客户端会拿去竞速（先试本机服务器）。
func builtinManifest() *UpdateManifest {
	c := loadChangelog()
	ver := strings.TrimPrefix(strings.TrimSpace(c.Current), "v")
	if ver == "" {
		ver = strings.TrimPrefix(version, "v")
	}
	repo := strings.TrimSpace(os.Getenv("GITHUB_REPO"))
	if repo == "" {
		repo = "1240882294/gy-music"
	}

	m := &UpdateManifest{Version: ver, Channel: "stable"}
	if len(c.History) > 0 {
		top := c.History[0]
		if strings.TrimPrefix(top.Version, "v") == ver {
			m.ReleasedAt = top.Date
			m.Notes = strings.Join(top.Notes, "\n")
		}
	}
	// 内置清单也要按端给版本。
	// 以前这里统一用 ver（清单里最新的那一版，通常是最先前进的电脑端），
	// 于是外网一断，安卓就会被反复提示升级到一个它根本没发布的版本。
	type builtinPkg struct {
		platform string
		arch     string
		name     string
	}
	pkgs := []builtinPkg{
		{"android", "arm64-v8a", fmt.Sprintf("gy-music-%s.apk", platformLatest["android"])},
		{"windows", "x64", fmt.Sprintf("GY-Music_%s_x64-setup.exe", platformLatest["windows"])},
	}
	for _, p := range pkgs {
		v := platformLatest[p.platform]
		if v == "" || p.name == "" {
			continue
		}
		base := fmt.Sprintf("https://github.com/%s/releases/download/v%s", repo, v)
		as := UpdateAsset{Platform: p.platform, Arch: p.arch, Name: p.name, URL: base + "/" + p.name}
		if p.platform == "android" {
			if apk, ok := localAPK(v); ok {
				as.Size = apk.Size
				as.SHA256 = apk.SHA256
				// 指向本机：客户端拿到后优先走局域网
				as.URL = "/api/v1/system/update/apk"
			}
		}
		m.Assets = append(m.Assets, as)
	}
	return m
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

	// 本机有就绝不绕外网：NAS 在内网，客户端从服务器拉是几十 MB/s，
	// 走 GitHub 加速源则可能只有几 KB/s，还经常断。
	// 注意版本要用「清单里的最新版」，不能用服务端自己的版本——
	// 服务端镜像常常落后一版，按自己的版本找会把旧包当成新包发出去。
	info := a.buildUpdateInfoFor(r.Context(), "", platform)
	if platform == "android" {
		// 找包要按「这一端自己那一版」：清单里有安卓资产就按它的版本，
		// 清单里没有（这一轮安卓没发版）就退回平台基线版本，
		// 这样局域网里依然能把正确的那一版直接发出去。
		want := ""
		if as := androidAsset(info.Assets); as != nil {
			want = versionOfAsset(as)
		}
		if want == "" {
			want = platformLatest["android"]
		}
		if apk, ok := localAPK(want); ok && (arch == "" || arch == "arm64-v8a") {
			if apk.SHA256 != "" {
				w.Header().Set("X-Checksum-SHA256", apk.SHA256)
			}
			w.Header().Set("Content-Type", "application/vnd.android.package-archive")
			http.ServeFile(w, r, apk.Path)
			return
		}
	}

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

	// 清单指向本机（说明本机有包）时，直接吐文件
	if strings.HasPrefix(hit.URL, "/") {
		if apk, ok := localAPK(apkVerRe.FindString(hit.Name)); ok {
			if apk.SHA256 != "" {
				w.Header().Set("X-Checksum-SHA256", apk.SHA256)
			}
			w.Header().Set("Content-Type", "application/vnd.android.package-archive")
			http.ServeFile(w, r, apk.Path)
			return
		}
		writeErr(w, http.StatusNotFound, "apk_not_found", "本机没有对应版本的安装包")
		return
	}

	// 只允许下载自己清单里的域名，避免变成任意 URL 代理
	if !strings.HasPrefix(hit.URL, "https://github.com/") && !strings.HasPrefix(hit.URL, "https://objects.githubusercontent.com/") {
		writeErr(w, http.StatusBadRequest, "invalid_url", "清单里的下载地址不在允许范围")
		return
	}

	// 走到这里说明本机没有包，只能实时代理。安卓包顺手在后台拉下来，
	// 当前这个用户重试、或者第二台设备再来，就命中本机了。
	// 电脑端 exe 不进本地 APK 缓存（prefetchAPK 只处理 .apk，这里再挡一层）。
	if hit.Platform == "android" {
		go a.prefetchAPK(info.Latest, hit.URL, hit.SHA256, hit.Size)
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
