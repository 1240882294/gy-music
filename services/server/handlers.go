package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"log"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

func (a *App) handleHealth(w http.ResponseWriter, r *http.Request) {
	dbOK := true
	if err := a.db.PingContext(r.Context()); err != nil {
		dbOK = false
	}
	code := http.StatusOK
	if !dbOK {
		code = http.StatusServiceUnavailable
	}
	writeJSON(w, code, map[string]any{
		"status":  map[bool]string{true: "ok", false: "degraded"}[dbOK],
		"version": version,
		"build":   buildTime,
		"db":      dbOK,
		"time":    time.Now().Format(time.RFC3339),
	})
}

func (a *App) handleSystemInfo(w http.ResponseWriter, r *http.Request) {
	out := map[string]any{
		"version": version,
		"build":   buildTime,
	}
	p, _ := a.loadPlugin(r.Context())
	out["plugins"] = []map[string]any{{
		"id": p.ID, "name": p.Name, "configured": p.BaseURL != "", "enabled": p.Enabled,
	}}

	// 曲库规模、磁盘路径属于内部信息，不再对匿名请求开放：
	// 这个接口是登录前就要调的（探活 / 查版本），以前会把「有多少首歌、
	// 存在哪个目录」直接吐给任何能连上端口的人。带有效令牌时才补上。
	if name, role, err := a.verifyToken(bearer(r)); err == nil && name != "" {
		if role == "admin" {
			if live, ok := a.liveRole(r.Context(), name); ok {
				role = live
			}
		}
		if role == "admin" || a.userLibraryAllowed(r.Context(), name) {
			if stats, serr := a.libraryStats(r.Context()); serr == nil {
				out["library"] = stats
				out["musicDir"] = a.cfg.MusicDir
			}
		}
	}
	writeJSON(w, 200, out)
}

func (a *App) handleLogin(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	key := loginKey(r, in.Username)
	uname := strings.TrimSpace(in.Username)
	if left, locked := loginLimiter.blocked(key); locked {
		secs := int(left.Seconds()) + 1
		w.Header().Set("Retry-After", strconv.Itoa(secs))
		log.Printf("login blocked user=%q ip=%s retry_after=%ds", uname, clientIP(r), secs)
		writeErr(w, http.StatusTooManyRequests, "too_many_attempts",
			"登录尝试过于频繁，请 "+strconv.Itoa(int(left.Minutes())+1)+" 分钟后再试")
		return
	}
	u, err := a.loginWithDB(r.Context(), uname, in.Password)
	if err != nil {
		loginLimiter.fail(key)
		switch {
		case errors.Is(err, errWrongPassword):
			log.Printf("login failed user=%q ip=%s reason=wrong_password", uname, clientIP(r))
			writeErr(w, http.StatusUnauthorized, "wrong_password", "密码错误")
		case errors.Is(err, errUserNotFound):
			log.Printf("login failed user=%q ip=%s reason=user_not_found", uname, clientIP(r))
			writeErr(w, http.StatusUnauthorized, "user_not_found", "账号不存在")
		default:
			log.Printf("login failed user=%q ip=%s reason=db_error: %v", uname, clientIP(r), err)
			writeErr(w, http.StatusInternalServerError, "login_failed", "登录失败，请稍后重试")
		}
		return
	}
	loginLimiter.reset(key)
	access := a.libraryAccessInfo(r.Context(), u.Username, u.Role)
	writeJSON(w, 200, map[string]any{
		"token":       a.signToken(u.Username, u.Role),
		"user":        u.Username,
		"role":        u.Role,
		"displayName": u.DisplayName,
		"expiresIn":   int(tokenTTL.Seconds()),
		// 客户端据此决定要不要画「本地曲库」入口，省得点进去看 403
		"allowUserLibrary": access.AllowUserLibrary,
		"canReadLibrary":   access.CanReadLibrary,
		"libraryAccess":    access.CanReadLibrary,
	})
}

// ---------------------------------------------------------------- plugins

func (a *App) handleListPlugins(w http.ResponseWriter, r *http.Request) {
	p, err := a.loadPlugin(r.Context())
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	// 不把密码回传给前端
	if p.Password != "" {
		p.Password = "******"
	}
	writeJSON(w, 200, map[string]any{"items": []PluginConfig{p}})
}

func (a *App) handleSavePlugin(w http.ResponseWriter, r *http.Request) {
	// 插件配置里存着上游账号密码，BaseURL 还能指定请求去哪。
	// 这两个能力叠加等于：改地址 + 让服务端把凭据发过去。
	// 以前这里只看登录状态，普通账号即可改——必须收紧到管理员。
	if roleOf(r) != "admin" {
		writeErr(w, http.StatusForbidden, "forbidden", "需要管理员权限")
		return
	}
	id := params(r)["id"]
	if id != "sqmusic" {
		writeErr(w, 404, "not_found", "unknown plugin: "+id)
		return
	}
	old, err := a.loadPlugin(r.Context())
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}

	var in PluginConfig
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	if in.BaseURL != "" {
		if !strings.HasPrefix(in.BaseURL, "http://") && !strings.HasPrefix(in.BaseURL, "https://") {
			writeErr(w, 400, "invalid_base_url", "API 地址必须以 http:// 或 https:// 开头")
			return
		}
	}
	// 前端回传掩码时沿用旧密码
	if in.Password == "******" {
		in.Password = old.Password
	}

	in.ID = "sqmusic"
	if in.Name == "" {
		in.Name = "SQMusic"
	}
	if len(in.Sources) == 0 {
		in.Sources = defaultSources
	}
	if err := a.savePlugin(r.Context(), in); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	a.sq.clearToken() // 配置变了，token 作废

	out := in
	if out.Password != "" {
		out.Password = "******"
	}
	writeJSON(w, 200, out)
}

func (a *App) handleTestPlugin(w http.ResponseWriter, r *http.Request) {
	// 测试会按配置的 BaseURL 发请求，并可能带上游凭据 —— 同 handleSavePlugin，管理员专属。
	if roleOf(r) != "admin" {
		writeErr(w, http.StatusForbidden, "forbidden", "需要管理员权限")
		return
	}
	if params(r)["id"] != "sqmusic" {
		writeErr(w, 404, "not_found", "unknown plugin")
		return
	}
	var in struct {
		Source string `json:"source"`
	}
	_ = decode(r, &in)

	cfg, err := a.loadPlugin(r.Context())
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	cfg.BaseURL = strings.TrimRight(strings.TrimSpace(cfg.BaseURL), "/")
	if cfg.BaseURL == "" {
		writeErr(w, 400, "not_configured", "请先填写后端 API 地址")
		return
	}

	start := time.Now()
	var result map[string]any

	if in.Source != "" {
		result, err = a.sqProbeSource(r.Context(), in.Source)
	} else {
		result, err = a.sqProbe(r.Context(), cfg)
	}

	// 记录最近一次测试结果
	cfg.LastTestAt = time.Now()
	cfg.LastTestOK = err == nil
	cfg.LastError = ""
	if err != nil {
		cfg.LastError = err.Error()
	}
	_ = a.savePlugin(r.Context(), cfg)

	if err != nil {
		writeJSON(w, 200, map[string]any{
			"ok": false, "error": err.Error(), "latencyMs": time.Since(start).Milliseconds(),
		})
		return
	}
	result["ok"] = true
	writeJSON(w, 200, result)
}

// ---------------------------------------------------------------- library

func (a *App) handleScan(w http.ResponseWriter, r *http.Request) {
	// 全盘重扫是重 IO 操作，普通账号反复触发能把磁盘打满。
	// 以前只靠「曲库可见」这一层挡，有曲库权限的家人账号也能按。
	if roleOf(r) != "admin" {
		writeErr(w, http.StatusForbidden, "forbidden", "需要管理员权限")
		return
	}
	if !a.startScan() {
		writeErr(w, http.StatusConflict, "scan_running", "已有扫描任务在进行")
		return
	}
	writeJSON(w, 202, map[string]any{"status": "started"})
}

func (a *App) handleStats(w http.ResponseWriter, r *http.Request) {
	stats, err := a.libraryStats(r.Context())
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 200, stats)
}

func (a *App) handleTracks(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	limit, _ := strconv.Atoi(q.Get("limit"))
	offset, _ := strconv.Atoi(q.Get("offset"))
	items, total, err := a.listTracks(r.Context(), q.Get("q"), limit, offset)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	if items == nil {
		items = []Track{}
	}
	writeJSON(w, 200, map[string]any{"items": items, "total": total})
}

func (a *App) handleStream(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid id")
		return
	}
	rel, format, err := a.trackPath(r.Context(), id)
	if err != nil || rel == "" {
		writeErr(w, 404, "not_found", "track not found")
		return
	}
	abs := filepath.Join(a.cfg.MusicDir, filepath.FromSlash(rel))
	f, err := os.Open(abs)
	if err != nil {
		writeErr(w, 404, "file_missing", "文件不存在："+rel)
		return
	}
	defer f.Close()
	st, err := f.Stat()
	if err != nil {
		writeErr(w, 500, "io_error", err.Error())
		return
	}

	w.Header().Set("Content-Type", mimeFor(format))
	w.Header().Set("Accept-Ranges", "bytes")
	w.Header().Set("Cache-Control", "private, max-age=3600")
	// ServeContent 自带 Range / HEAD / 条件请求
	http.ServeContent(w, r, filepath.Base(abs), st.ModTime(), f)
}

func (a *App) handleCover(w http.ResponseWriter, r *http.Request) {
	id, _ := strconv.ParseInt(params(r)["id"], 10, 64)

	// 优先内嵌封面：扫描时已从音频文件里提取，并按内容哈希去重存进 covers 表。
	// 这条路径对"整个专辑只有一个 mp3 带封面"的库特别关键。
	var (
		hash string
		mime string
		data []byte
	)
	err := a.db.QueryRowContext(r.Context(), `
		SELECT c.hash, c.mime, c.data
		FROM tracks t JOIN covers c ON c.hash = t.cover_hash
		WHERE t.id = $1 AND t.cover_hash <> ''`, id).Scan(&hash, &mime, &data)
	if err == nil && len(data) > 0 {
		if mime == "" {
			mime = "image/jpeg"
		}
		w.Header().Set("Content-Type", mime)
		w.Header().Set("Cache-Control", "public, max-age=604800, immutable")
		// ETag 用内容哈希：封面换了必然换哈希，客户端不用重新校验整个文件
		w.Header().Set("ETag", `"`+hash+`"`)
		http.ServeContent(w, r, "", time.Time{}, bytes.NewReader(data))
		return
	}

	// 没有内嵌封面，退回去找同目录的图片文件
	rel, _, err := a.trackPath(r.Context(), id)
	if err != nil {
		writeErr(w, 404, "not_found", "track not found")
		return
	}
	dir := filepath.Dir(filepath.Join(a.cfg.MusicDir, filepath.FromSlash(rel)))
	for _, name := range []string{"cover.jpg", "folder.jpg", "cover.png", "front.jpg", "albumart.jpg"} {
		p := filepath.Join(dir, name)
		if f, err := os.Open(p); err == nil {
			defer f.Close()
			st, _ := f.Stat()
			if st != nil {
				w.Header().Set("Cache-Control", "public, max-age=86400")
				http.ServeContent(w, r, name, st.ModTime(), f)
				return
			}
		}
	}
	writeErr(w, 404, "no_cover", "该专辑没有封面文件")
}

// ---------------------------------------------------------------- search / download

func (a *App) handleSearch(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	keyword := strings.TrimSpace(q.Get("q"))
	scope := q.Get("scope")
	source := q.Get("source")
	if keyword == "" {
		writeErr(w, 400, "bad_request", "q 不能为空")
		return
	}
	if source == "" {
		source = "kw"
	}

	resp := map[string]any{}

	if scope == "" || scope == "local" || scope == "all" {
		if !a.canReadLibrary(r) {
			// 普通用户无本地曲库权限：这一段直接给空，前端按「只搜在线」渲染，
			// 比抛 403 好——搜歌是常用动作，不该整页失败。
			resp["local"] = map[string]any{"items": []Track{}, "total": 0, "libraryLocked": true}
		} else {
			items, total, err := a.listTracks(r.Context(), keyword, 20, 0)
			if err != nil {
				writeErr(w, 500, "db_error", err.Error())
				return
			}
			if items == nil {
				items = []Track{}
			}
			resp["local"] = map[string]any{"items": items, "total": total}
		}
	}

	if scope == "" || scope == "online" || scope == "all" {
		uv := strings.Join([]string{
			"plugName=" + source,
			"keyword=" + url.QueryEscape(keyword),
			"pageSize=20",
			"pageIndex=1",
		}, "&")
		raw, code, err := a.sqDo(r.Context(), http.MethodGet, "/api/music/searchSong?"+uv, nil)
		switch {
		case err != nil:
			resp["online"] = map[string]any{"error": err.Error()}
		case code >= 400:
			resp["online"] = map[string]any{"error": "SQMusic 返回 " + strconv.Itoa(code)}
		default:
			var v any
			_ = json.Unmarshal(raw, &v)
			resp["online"] = v
		}
	}

	writeJSON(w, 200, resp)
}

func (a *App) handleCreateDownload(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Source  string `json:"source"`
		ID      string `json:"id"`
		Name    string `json:"name"`
		Artist  string `json:"artist"`
		Album   string `json:"album"`
		Quality string `json:"quality"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	if in.Source == "" || in.ID == "" {
		writeErr(w, 400, "bad_request", "source 与 id 必填")
		return
	}
	if in.Quality == "" {
		in.Quality = "flac"
	}

	body := map[string]any{
		"plugName":   in.Source,
		"id":         in.ID,
		"name":       in.Name,
		"artistName": in.Artist,
		"albumName":  in.Album,
		"brType":     in.Quality,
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
	var v any
	_ = json.Unmarshal(raw, &v)
	writeJSON(w, 202, map[string]any{"accepted": true, "upstream": v})
}

func (a *App) handleListDownloads(w http.ResponseWriter, r *http.Request) {
	raw, code, err := a.sqDo(r.Context(), http.MethodPost, "/api/task/list", map[string]any{
		"pageSize": 50, "pageIndex": 1,
	})
	if err != nil {
		writeJSON(w, 200, map[string]any{
			"items": []DownloadTask{}, "summary": DownloadSummary{}, "note": err.Error(),
		})
		return
	}
	if code >= 400 {
		writeJSON(w, 200, map[string]any{
			"items": []DownloadTask{}, "summary": DownloadSummary{},
			"note": "SQMusic 返回 " + strconv.Itoa(code),
		})
		return
	}

	// 上游那套 download_info 实体字段太多，前端只关心歌名/音质/成败，
	// 这里直接映射好再返回，别让界面去解析它的内部结构。
	items, sum, note := parseSQTasks(raw)
	resp := map[string]any{"items": items, "summary": sum}
	if note != "" {
		resp["note"] = note
	}
	// 排查契约变化时才需要原文，加 ?raw=1 才带，平时不占带宽
	if r.URL.Query().Get("raw") == "1" {
		resp["raw"] = json.RawMessage(raw)
	}
	writeJSON(w, 200, resp)
}

// ---------------------------------------------------------------- misc

func mimeFor(format string) string {
	switch strings.ToLower(format) {
	case "mp3":
		return "audio/mpeg"
	case "flac":
		return "audio/flac"
	case "m4a", "aac":
		return "audio/mp4"
	case "ogg", "opus":
		return "audio/ogg"
	case "wav":
		return "audio/wav"
	case "ape":
		return "audio/x-ape"
	default:
		return "application/octet-stream"
	}
}
