package main

import (
	"context"
	"crypto/rand"
	"database/sql"
	"embed"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"os/signal"
	"sort"
	"strings"
	"syscall"
	"time"

	_ "github.com/jackc/pgx/v5/stdlib"
)

var (
	version   = "0.10.87"
	buildTime = "dev"
)

//go:embed migrations/*.sql
var migrationFS embed.FS

type Config struct {
	Port        string
	DatabaseURL string
	MusicDir    string
	LyricDir    string
	AdminUser   string
	AdminPass   string
	Secret      string
}

type App struct {
	cfg  Config
	db   *sql.DB
	sq   *SQMusic
	scan *Scanner
	lyr  *LyricIndex
	acc  accessCache
	// rc 缓存「用户名 → 当前角色」，防止旧 token 在账号降级/删除后继续生效
	rc roleCache
}

// ---------------------------------------------------------------- router

type route struct {
	method  string
	pattern []string
	auth    bool
	fn      http.HandlerFunc
}

type Router struct {
	routes []route
}

func (r *Router) Handle(method, pattern string, auth bool, fn http.HandlerFunc) {
	r.routes = append(r.routes, route{
		method:  method,
		pattern: strings.Split(strings.Trim(pattern, "/"), "/"),
		auth:    auth,
		fn:      fn,
	})
}

func (r *Router) match(method, path string) (*route, map[string]string) {
	segs := strings.Split(strings.Trim(path, "/"), "/")
	for i := range r.routes {
		rt := &r.routes[i]
		if rt.method != method && !(method == http.MethodHead && rt.method == http.MethodGet) {
			continue
		}
		if len(rt.pattern) != len(segs) {
			continue
		}
		params := map[string]string{}
		ok := true
		for j, p := range rt.pattern {
			if strings.HasPrefix(p, "{") && strings.HasSuffix(p, "}") {
				params[p[1:len(p)-1]] = segs[j]
				continue
			}
			if p != segs[j] {
				ok = false
				break
			}
		}
		if ok {
			return rt, params
		}
	}
	return nil, nil
}

// ---------------------------------------------------------------- main

func main() {
	// 先接管日志，再打任何一条 —— 否则启动阶段的错误进不了日志看板
	captureLogs()

	cfg := Config{
		Port:        env("PORT", "8080"),
		DatabaseURL: env("DATABASE_URL", "postgres://music:music@localhost:5432/music?sslmode=disable"),
		MusicDir:    env("MUSIC_DIR", "/music"),
		LyricDir:    env("LYRIC_DIR", ""),
		AdminUser:   env("ADMIN_USER", "admin"),
		AdminPass:   env("ADMIN_PASSWORD", "admin"),
		Secret:      env("JWT_SECRET", "dev-secret-change-me"),
	}

	// 令牌的签名密钥必须够强，否则等于谁都能签发一个 admin token。
	// 没配 / 用了默认值 / 太短，就地换一把随机密钥：重启后所有人重新登录，
	// 但比「用一个全世界都知道的字符串签 token」安全得多。
	if cfg.Secret == "" || cfg.Secret == "dev-secret-change-me" || len(cfg.Secret) < 16 {
		buf := make([]byte, 32)
		if _, err := rand.Read(buf); err != nil {
			log.Fatalf("random secret: %v", err)
		}
		cfg.Secret = base64.RawURLEncoding.EncodeToString(buf)
		log.Printf("警告: JWT_SECRET 未设置或长度不足 16 位，已临时生成随机密钥；" +
			"重启后需要重新登录。生产环境请在 .env 配置 32 位以上的随机串")
	}

	db, err := connectDB(cfg.DatabaseURL)
	if err != nil {
		log.Fatalf("db: %v", err)
	}
	if err := migrate(db); err != nil {
		log.Fatalf("migrate: %v", err)
	}

	if err := ensureAdminOn(db, cfg); err != nil {
		log.Fatalf("ensure admin: %v", err)
	}

	app := &App{cfg: cfg, db: db}
	app.sq = NewSQMusic()
	// 榜单每周维护：启动补空 + 后台定时刷新（只在这里起一次，routes() 每个请求都会跑）
	go app.rankScheduler(context.Background())
	// 「猜你想听」同样每周一份：后台预热，首页打开就是现成的
	go app.guessScheduler(context.Background())
	app.scan = NewScanner(db, cfg.MusicDir)
	app.lyr = NewLyricIndex()

	// 首次启动后台扫一次，不阻塞
	go func() {
		if n, err := app.scan.Run(context.Background()); err != nil {
			log.Printf("initial scan: %v", err)
		} else {
			log.Printf("initial scan done: %d tracks", n)
		}
		// 扫描完再建歌词索引：两个遍历串行，避免同时打满磁盘
		app.lyr.ensure(app.lyricRoots())
		if st := app.lyr.Stats(); st["files"] != nil {
			log.Printf("lyric index ready: %v lrc files", st["files"])
		}
	}()

	srv := &http.Server{
		Addr:              ":" + cfg.Port,
		Handler:           app,
		ReadHeaderTimeout: 10 * time.Second,
	}

	go func() {
		log.Printf("core-api %s listening on :%s (music=%s)", version, cfg.Port, cfg.MusicDir)
		if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Fatalf("listen: %v", err)
		}
	}()

	stop := make(chan os.Signal, 1)
	signal.Notify(stop, syscall.SIGINT, syscall.SIGTERM)
	<-stop
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	_ = srv.Shutdown(ctx)
}

func env(k, def string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return def
}

func connectDB(dsn string) (*sql.DB, error) {
	db, err := sql.Open("pgx", dsn)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(16)
	db.SetMaxIdleConns(8)
	db.SetConnMaxLifetime(time.Hour)

	var lastErr error
	for i := 0; i < 30; i++ {
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		lastErr = db.PingContext(ctx)
		cancel()
		if lastErr == nil {
			return db, nil
		}
		log.Printf("waiting for postgres (%d/30): %v", i+1, lastErr)
		time.Sleep(2 * time.Second)
	}
	return nil, lastErr
}

func migrate(db *sql.DB) error {
	entries, err := migrationFS.ReadDir("migrations")
	if err != nil {
		return err
	}
	names := make([]string, 0, len(entries))
	for _, e := range entries {
		if strings.HasSuffix(e.Name(), ".sql") {
			names = append(names, e.Name())
		}
	}
	sort.Strings(names)
	for _, n := range names {
		body, err := migrationFS.ReadFile("migrations/" + n)
		if err != nil {
			return err
		}
		if _, err := db.Exec(string(body)); err != nil {
			return fmt.Errorf("%s: %w", n, err)
		}
	}
	return nil
}

// ---------------------------------------------------------------- http

// statusWriter 记住最终写出的状态码，供访问日志打出来。
// 以前日志只有「POST /api/v1/auth/login 0s」，401/429/200 长得一模一样，
// 用户在后台看日志根本分不清是密码错、被限流还是成功了。
type statusWriter struct {
	http.ResponseWriter
	status int
}

func (s *statusWriter) WriteHeader(code int) {
	s.status = code
	s.ResponseWriter.WriteHeader(code)
}

func (s *statusWriter) Write(b []byte) (int, error) {
	if s.status == 0 {
		s.status = http.StatusOK
	}
	return s.ResponseWriter.Write(b)
}

// Flush 透传，流式接口（在线歌试听/搜歌进度）依赖它逐块刷出。
func (s *statusWriter) Flush() {
	if f, ok := s.ResponseWriter.(http.Flusher); ok {
		f.Flush()
	}
}

func (s *statusWriter) Unwrap() http.ResponseWriter {
	return s.ResponseWriter
}

func (a *App) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	start := time.Now()
	sw := &statusWriter{ResponseWriter: w, status: http.StatusOK}
	w = sw
	defer func() { a.logRequest(r, sw.status, time.Since(start)) }()

	// CORS：回显来源而不是写死 *，并带上 Vary。
	// 这里不用 Cookie 鉴权（Bearer 头 + query token），所以不存在 CSRF；
	// 但回显 + Vary 让后续要收紧成白名单时只需要改这一处。
	if origin := r.Header.Get("Origin"); origin != "" {
		w.Header().Set("Access-Control-Allow-Origin", origin)
		w.Header().Set("Vary", "Origin")
	}
	// Range 必须放行：桌面端（Tauri）与网页端不同源，更新下载要向本机服务端
	// 发 Range 做 8 段并发分片；预检里少了 Range，浏览器会直接把请求拦下，
	// 表现为「远程更新下载失败」。Content-Range/Content-Length 一并暴露，
	// 客户端才能确认分段长度。
	w.Header().Set("Access-Control-Allow-Headers", "Authorization, Content-Type, Range")
	w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
	w.Header().Set("Access-Control-Expose-Headers", "X-New-Token, Content-Range, Content-Length, Accept-Ranges, X-Checksum-SHA256")
	// 基础安全头：接口是纯 JSON，这几条不会影响任何客户端，
	// 但能挡掉「把 JSON 当 HTML 渲染」和「被 iframe 套住」这类边角问题。
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("X-Frame-Options", "DENY")
	w.Header().Set("Referrer-Policy", "no-referrer")
	if r.Method == http.MethodOptions {
		w.WriteHeader(http.StatusNoContent)
		return
	}

	rt, params := a.routes().match(r.Method, r.URL.Path)
	if rt == nil {
		writeErr(w, http.StatusNotFound, "not_found", "no route for "+r.Method+" "+r.URL.Path)
		return
	}

	if rt.auth {
		tok := bearer(r)
		// <audio>/<img> 这类标签没法加请求头，流式与封面额外接受 query token。
		// 只对这两个路径放开，避免 token 出现在管理接口的 URL 里。
		if tok == "" && (strings.HasPrefix(r.URL.Path, "/api/v1/stream/") ||
			strings.HasPrefix(r.URL.Path, "/api/v1/cover/") ||
			strings.HasPrefix(r.URL.Path, "/api/v1/plugins/sqmusic/stream")) {
			tok = r.URL.Query().Get("token")
		}
		name, role, err := a.verifyToken(tok)
		if err != nil {
			writeErr(w, http.StatusUnauthorized, "unauthorized", err.Error())
			return
		}
		// token 里的 role 是签发时的快照。管理员被降级、账号被删，
		// 旧 token 原本还能用满 7 天——这里按库里的最新角色覆盖。
		live, ok := a.liveRole(r.Context(), name)
		if !ok {
			writeErr(w, http.StatusUnauthorized, "unauthorized", "账号不存在或已被删除")
			return
		}
		role = live
		r = r.WithContext(context.WithValue(r.Context(), ctxUser, name))
		r = r.WithContext(context.WithValue(r.Context(), ctxRole, role))
		// 滑动续期：token 过半就静默换发新的一张，放进响应头让客户端存下。
		// 客户端不认这个头也不影响旧行为。
		a.maybeRenewToken(w, tok, name, role)
	}

	// 普通用户默认看不到本地曲库：整段挡在最前面，不依赖每个 handler 自己记得校验。
	// 管理员永远放行；开关打开后普通用户也放行。
	if !a.canReadLibrary(r) && isLibraryOnlyPath(r.URL.Path) {
		writeErr(w, http.StatusForbidden, "library_locked", "本地曲库仅管理员可见")
		return
	}

	ctx := context.WithValue(r.Context(), paramsKey{}, params)
	rt.fn(w, r.WithContext(ctx))
}

func (a *App) logRequest(r *http.Request, status int, d time.Duration) {
	if strings.HasPrefix(r.URL.Path, "/api/v1/stream/") ||
		strings.HasPrefix(r.URL.Path, "/api/v1/plugins/sqmusic/stream") {
		return // 流式请求不刷日志
	}
	if r.URL.Path == "/api/v1/system/logs" {
		return // 看日志这个动作本身别刷屏
	}
	log.Printf("%s %s %d %s", r.Method, r.URL.Path, status, d.Round(time.Millisecond))
}

func (a *App) routes() *Router {
	r := &Router{}

	r.Handle("GET", "/healthz", false, a.handleHealth)
	r.Handle("GET", "/api/v1/system/info", false, a.handleSystemInfo)
	r.Handle("POST", "/api/v1/auth/login", false, a.handleLogin)

	// 插件（SQMusic 等外部下载器）
	r.Handle("GET", "/api/v1/plugins", true, a.handleListPlugins)
	r.Handle("PUT", "/api/v1/plugins/{id}", true, a.handleSavePlugin)
	r.Handle("POST", "/api/v1/plugins/{id}/test", true, a.handleTestPlugin)
	// 插件中心的在线搜歌、试听、下载
	r.Handle("GET", "/api/v1/plugins/sqmusic/search", true, a.handleOnlineSearch)
	r.Handle("POST", "/api/v1/plugins/sqmusic/download", true, a.handleOnlineDownload)
	r.Handle("GET", "/api/v1/plugins/sqmusic/stream", true, a.handleOnlineStream)
	r.Handle("GET", "/api/v1/plugins/sqmusic/probe", true, a.handleOnlineProbe)
	r.Handle("GET", "/api/v1/plugins/sqmusic/cover", true, a.handleOnlineCover)
	r.Handle("GET", "/api/v1/plugins/sqmusic/lyric", true, a.handleOnlineLyric)

	// 用户（多账号与角色）
	r.Handle("GET", "/api/v1/users", true, a.handleListUsers)
	r.Handle("POST", "/api/v1/users", true, a.handleCreateUser)
	r.Handle("PATCH", "/api/v1/users/{id}", true, a.handleUpdateUser)
	r.Handle("PUT", "/api/v1/users/{id}/library-access", true, a.handleSetUserLibraryAccess)
	r.Handle("DELETE", "/api/v1/users/{id}", true, a.handleDeleteUser)

	// 曲库访问控制：按账号授权（后台用户页逐个开关），批量接口保留
	r.Handle("GET", "/api/v1/system/library-access", true, a.handleGetLibraryAccess)
	r.Handle("PUT", "/api/v1/system/library-access", true, a.handleSetLibraryAccess)

	// 外部歌单导入（QQ 音乐 / 酷狗 / 酷我 / 网易云分享链接）
	r.Handle("POST", "/api/v1/import/preview", true, a.handleImportPreview)
	r.Handle("POST", "/api/v1/import/playlist", true, a.handleImportPlaylist)

	// 版本与更新
	//
	// check 保留鉴权（有 token 时能看到更准的版本信息），但 download / apk
	// 必须公开：安装包本身就是对外分发的资源（GitHub Release 也是公开的），
	// 而 <a href> 下载、后台「下载」按钮、各端分片下载器都没法可靠带 Authorization 头。
	// 之前这两个接口走了鉴权，导致管理后台点「下载」和各端更新一律 HTTP 401。
	r.Handle("GET", "/api/v1/system/update/check", true, a.handleUpdateCheck)
	r.Handle("POST", "/api/v1/system/update/apply", true, a.handleUpdateApply)
	r.Handle("GET", "/api/v1/system/update/download", false, a.handleUpdateDownload)
	r.Handle("GET", "/api/v1/system/update/apk", false, a.handleUpdateApk)
	r.Handle("GET", "/api/v1/system/changelog", true, a.handleChangelog)
	r.Handle("GET", "/api/v1/system/notice", true, a.handleNotice)

	// 网络（内外网识别辅助）
	r.Handle("GET", "/api/v1/system/network", true, a.handleNetworkInfo)
	r.Handle("PUT", "/api/v1/system/network", true, a.handleSetNetworkInfo)
	r.Handle("GET", "/api/v1/system/logs", true, a.handleLogs)

	// 曲库
	r.Handle("POST", "/api/v1/library/scan", true, a.handleScan)
	r.Handle("GET", "/api/v1/library/stats", true, a.handleStats)
	r.Handle("GET", "/api/v1/library/tracks", true, a.handleTracks)
	r.Handle("GET", "/api/v1/library/tracks/{id}", true, a.handleTrackDetail)
	r.Handle("GET", "/api/v1/stream/{id}", true, a.handleStream)
	r.Handle("GET", "/api/v1/cover/{id}", true, a.handleCover)
	r.Handle("GET", "/api/v1/lyrics/{id}", true, a.handleLyrics)
	r.Handle("GET", "/api/v1/system/lyrics", true, a.handleLyricIndex)
	r.Handle("POST", "/api/v1/system/lyrics/rebuild", true, a.handleLyricRebuild)

	// 搜索 / 歌手 / 专辑 / 聆听报告
	r.Handle("GET", "/api/v1/library/search", true, a.handleLibrarySearch)
	// 曲库管理：磁盘文件统计、删歌（删服务器文件仅管理员）
	r.Handle("GET", "/api/v1/library/disk", true, a.handleLibraryDisk)
	r.Handle("DELETE", "/api/v1/library/tracks/{id}", true, a.handleDeleteTrack)
	r.Handle("GET", "/api/v1/library/albums", true, a.handleAlbums)
	r.Handle("GET", "/api/v1/library/albums/tracks", true, a.handleAlbumTracks)
	r.Handle("GET", "/api/v1/library/artists", true, a.handleArtists)
	r.Handle("GET", "/api/v1/library/artists/tracks", true, a.handleArtistTracks)
	r.Handle("GET", "/api/v1/stats/listening", true, a.handleListeningStats)

	// 歌单
	r.Handle("GET", "/api/v1/playlists", true, a.handlePlaylists)
	r.Handle("POST", "/api/v1/playlists", true, a.handleCreatePlaylist)
	r.Handle("GET", "/api/v1/playlists/{id}", true, a.handlePlaylistDetail)
	r.Handle("PATCH", "/api/v1/playlists/{id}", true, a.handleUpdatePlaylist)
	// 鸿蒙的 http.RequestMethod 没有 PATCH，改名走 PUT，同一个处理器
	r.Handle("PUT", "/api/v1/playlists/{id}", true, a.handleUpdatePlaylist)
	r.Handle("DELETE", "/api/v1/playlists/{id}", true, a.handleDeletePlaylist)
	r.Handle("POST", "/api/v1/playlists/{id}/items", true, a.handlePlaylistAdd)
	r.Handle("DELETE", "/api/v1/playlists/{id}/items/{trackId}", true, a.handlePlaylistRemove)
	r.Handle("POST", "/api/v1/playlists/{id}/online-items", true, a.handlePlaylistAddOnline)
	r.Handle("DELETE", "/api/v1/playlists/{id}/online-items/{songId}", true, a.handlePlaylistRemoveOnline)
	r.Handle("PUT", "/api/v1/playlists/{id}/order", true, a.handlePlaylistOrder)

	// 收藏 / 播放历史 / 每日推荐
	r.Handle("GET", "/api/v1/favorites", true, a.handleFavorites)
	r.Handle("GET", "/api/v1/favorites/ids", true, a.handleFavoriteIDs)
	// 网络歌曲收藏单独一组：普通 favorites 要 JOIN tracks，在线歌没有那条记录
	r.Handle("GET", "/api/v1/favorites/online", true, a.handleOnlineFavList)
	r.Handle("POST", "/api/v1/favorites/online", true, a.handleOnlineFavAdd)
	r.Handle("POST", "/api/v1/favorites/online/remove", true, a.handleOnlineFavDel)
	// 酷我榜单：热歌 / 新歌 / 飙升 / 经典
	r.Handle("GET", "/api/v1/plugins/sqmusic/rank", true, a.handleOnlineRank)
	r.Handle("PUT", "/api/v1/favorites/{id}", true, func(w http.ResponseWriter, r *http.Request) {
		a.handleFavoriteSet(w, r, true)
	})
	r.Handle("DELETE", "/api/v1/favorites/{id}", true, func(w http.ResponseWriter, r *http.Request) {
		a.handleFavoriteSet(w, r, false)
	})
	r.Handle("GET", "/api/v1/history", true, a.handleHistory)
	// 必须排在 /history/{id} 前面：两段路径长度一样，
	// 否则 "online" 会被当成 track id，解析失败直接 400。
	r.Handle("POST", "/api/v1/history/online", true, a.handleReportOnlinePlay)
	r.Handle("POST", "/api/v1/history/{id}", true, a.handleReportPlay)
	r.Handle("GET", "/api/v1/recommend/daily", true, a.handleDaily)
	r.Handle("GET", "/api/v1/recommend/guess", true, a.handleGuess)
	r.Handle("GET", "/api/v1/recommend/similar", true, a.handleSimilar)

	// 搜索 / 下载
	r.Handle("GET", "/api/v1/search", true, a.handleSearch)
	r.Handle("GET", "/api/v1/downloads", true, a.handleListDownloads)
	r.Handle("POST", "/api/v1/downloads", true, a.handleCreateDownload)

	return r
}

// ---------------------------------------------------------------- helpers

type paramsKey struct{}

func params(r *http.Request) map[string]string {
	v, _ := r.Context().Value(paramsKey{}).(map[string]string)
	return v
}

func bearer(r *http.Request) string {
	h := r.Header.Get("Authorization")
	if strings.HasPrefix(h, "Bearer ") {
		return strings.TrimPrefix(h, "Bearer ")
	}
	return ""
}

func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	enc := json.NewEncoder(w)
	enc.SetEscapeHTML(false)
	_ = enc.Encode(v)
}

func writeErr(w http.ResponseWriter, code int, kind, msg string) {
	writeJSON(w, code, map[string]any{"error": kind, "message": msg})
}

func decode(r *http.Request, v any) error {
	defer r.Body.Close()
	return json.NewDecoder(io.LimitReader(r.Body, 1<<20)).Decode(v)
}

// ensureAdminOn 在 users 表为空时创建初始管理员（密码取自 ADMIN_PASSWORD）。
func ensureAdminOn(db *sql.DB, cfg Config) error {
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	app := &App{cfg: cfg, db: db}
	return app.ensureAdmin(ctx)
}

// maybeRenewToken 在 token 过半时静默换发一张新 token，放进响应头让客户端存下。
// 只在过半才换，避免每次请求都重算 HMAC；流式/封面请求拿不到这个头也不影响。
func (a *App) maybeRenewToken(w http.ResponseWriter, tok, name, role string) {
	if exp := tokenExp(tok); exp-time.Now().Unix() < int64(tokenTTL.Seconds()/2) {
		w.Header().Set("X-New-Token", a.signToken(name, role))
	}
}
