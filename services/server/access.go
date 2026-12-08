package main

import (
	"context"
	"net/http"
	"strconv"
	"strings"
	"sync"
	"time"
)

// accessCache 让每个请求不必都打一次 users 表。
// 流式播放会连续发很多请求，缓存 3 秒足够，管理员改完也会立刻失效。
type accessCache struct {
	mu     sync.RWMutex
	grants map[string]libGrant
}

// 曲库访问控制（按账号授权，不再是一刀切）。
//
// 自托管场景里，服务器上的音乐往往是主人自己的收藏：家人/朋友可以登录、
// 在线听歌、建歌单、看推荐，但不该顺手把整块硬盘翻一遍。
// 所以「能不能看本地曲库」是一个**权限**，按账号给（users.library_access）：
//
//   - 已授权：能浏览、流播、下载服务器本地曲库，局域网里直接走内网；
//   - 未授权：只能在线听歌，歌单 / 收藏 / 猜你喜欢照旧写在自己账号下，
//     歌曲缓存只留在自己手机上，不上传服务器。
//
// 以前这里是 settings 里一个全局开关，一开全开、一关全关：
// 想给某个人开权限，就得把所有人都放开，做不到精确控制。
// 现在管理员在后台「用户」页逐个点允许 / 不允许，互不影响；
// 「全部允许 / 全部禁止」只作为批量操作保留。
//
// 注意：关的是「看到 / 播到本地文件」，不是「能不能听歌」。
// 在线搜歌、榜单、收藏、猜你想听全部照旧，只是数据来源换成在线音源。

type libGrant struct {
	allow bool
	exp   time.Time
}

func (a *App) invalidateLibraryAccess() {
	a.acc.mu.Lock()
	a.acc.grants = map[string]libGrant{}
	a.acc.mu.Unlock()
}

// userLibraryAllowed 查这个账号有没有本地曲库授权。
//
// 出错一律按「没有」处理：宁可少给权限，也不要因为数据库抖动把整库暴露出去。
// 流式播放会连续发很多请求，缓存 3 秒足够，管理员改完也会立刻失效。
func (a *App) userLibraryAllowed(ctx context.Context, username string) bool {
	if strings.TrimSpace(username) == "" {
		return false
	}
	key := strings.ToLower(username)

	a.acc.mu.RLock()
	if g, ok := a.acc.grants[key]; ok && time.Now().Before(g.exp) {
		v := g.allow
		a.acc.mu.RUnlock()
		return v
	}
	a.acc.mu.RUnlock()

	var allow bool
	err := a.db.QueryRowContext(ctx,
		`SELECT library_access FROM users WHERE lower(username) = lower($1)`, username).Scan(&allow)
	if err != nil {
		allow = false
	}

	a.acc.mu.Lock()
	if a.acc.grants == nil {
		a.acc.grants = map[string]libGrant{}
	}
	a.acc.grants[key] = libGrant{allow: allow, exp: time.Now().Add(3 * time.Second)}
	a.acc.mu.Unlock()
	return allow
}

// canReadLibrary 管理员恒可读；普通用户只看自己的授权。
func (a *App) canReadLibrary(r *http.Request) bool {
	if roleOf(r) == "admin" {
		return true
	}
	return a.userLibraryAllowed(r.Context(), nameOf(r))
}

// libraryOnlyPrefixes 是「只服务本地文件」的路径。
// 无权限时整段挡掉，不让客户端靠试接口把曲库摸出来。
var libraryOnlyPrefixes = []string{
	"/api/v1/library/",
	"/api/v1/stream/",
	"/api/v1/cover/",
	"/api/v1/lyrics/",
	"/api/v1/system/lyrics",
	"/api/v1/downloads",
	"/api/v1/stats/listening",
	"/api/v1/recommend/similar",
	"/api/v1/recommend/daily",
	"/api/v1/radio/",
}

func isLibraryOnlyPath(p string) bool {
	for _, pre := range libraryOnlyPrefixes {
		if strings.HasPrefix(p, pre) {
			return true
		}
	}
	return false
}

// LibraryAccessInfo 同时告诉客户端三件事：我是谁、我这台账号有没有授权、
// 我现在能看什么。客户端据此隐藏「本地曲库」入口，而不是点进去才吃一个 403。
type LibraryAccessInfo struct {
	// AllowUserLibrary 保留旧字段名，语义改为「当前账号是否可以读本地曲库」
	AllowUserLibrary bool   `json:"allowUserLibrary"`
	IsAdmin          bool   `json:"isAdmin"`
	CanReadLibrary   bool   `json:"canReadLibrary"`
	Granted          int    `json:"granted"`
	Total            int    `json:"total"`
	UpdatedAt        string `json:"updatedAt,omitempty"`
}

func (a *App) libraryAccessInfo(ctx context.Context, name, role string) LibraryAccessInfo {
	info := LibraryAccessInfo{IsAdmin: role == "admin"}
	if info.IsAdmin {
		info.CanReadLibrary = true
	} else {
		info.CanReadLibrary = a.userLibraryAllowed(ctx, name)
	}
	info.AllowUserLibrary = info.CanReadLibrary
	_ = a.db.QueryRowContext(ctx, `
		SELECT count(*) FILTER (WHERE library_access), count(*)
		FROM users WHERE role <> 'admin'`).Scan(&info.Granted, &info.Total)
	info.UpdatedAt = time.Now().Format(time.RFC3339)
	return info
}

func (a *App) handleGetLibraryAccess(w http.ResponseWriter, r *http.Request) {
	name, role := nameOf(r), roleOf(r)
	if name == "" {
		writeErr(w, 401, "unauthorized", "未登录")
		return
	}
	writeJSON(w, 200, a.libraryAccessInfo(r.Context(), name, role))
}

// handleSetLibraryAccess 批量：把「全部普通用户」的授权一次性设为开 / 关。
// 个体差异会被这次批量操作覆盖，之后仍可逐个再调。
func (a *App) handleSetLibraryAccess(w http.ResponseWriter, r *http.Request) {
	if roleOf(r) != "admin" {
		writeErr(w, http.StatusForbidden, "forbidden", "需要管理员权限")
		return
	}
	var in struct {
		Enabled *bool `json:"enabled"`
		// 兼容 allowUserLibrary 这种更直白的写法
		Allow *bool `json:"allowUserLibrary"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	enabled := false
	switch {
	case in.Enabled != nil:
		enabled = *in.Enabled
	case in.Allow != nil:
		enabled = *in.Allow
	default:
		writeErr(w, 400, "bad_request", "enabled 必填")
		return
	}

	if _, err := a.db.ExecContext(r.Context(),
		`UPDATE users SET library_access = $1 WHERE role <> 'admin'`, enabled); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	a.invalidateLibraryAccess()
	info := a.libraryAccessInfo(r.Context(), nameOf(r), roleOf(r))
	writeJSON(w, 200, info)
}

// handleSetUserLibraryAccess 单个账号：只改这个人，不动别人。
// 管理员账号恒有权限，改它没有意义，直接拒掉免得管理页出现自相矛盾的开关。
func (a *App) handleSetUserLibraryAccess(w http.ResponseWriter, r *http.Request) {
	if roleOf(r) != "admin" {
		writeErr(w, http.StatusForbidden, "forbidden", "需要管理员权限")
		return
	}
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid id")
		return
	}
	var in struct {
		Allowed *bool `json:"allowed"`
		Enabled *bool `json:"enabled"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	allowed := false
	switch {
	case in.Allowed != nil:
		allowed = *in.Allowed
	case in.Enabled != nil:
		allowed = *in.Enabled
	default:
		writeErr(w, 400, "bad_request", "allowed 必填")
		return
	}

	res, err := a.db.ExecContext(r.Context(),
		`UPDATE users SET library_access = $1 WHERE id = $2 AND role <> 'admin'`, allowed, id)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	if n, _ := res.RowsAffected(); n == 0 {
		// 要么 id 不存在，要么这人是管理员
		var role string
		if err := a.db.QueryRowContext(r.Context(), `SELECT role FROM users WHERE id = $1`, id).Scan(&role); err != nil {
			writeErr(w, 404, "not_found", "用户不存在")
			return
		}
		writeErr(w, 400, "admin_always_allowed", "管理员默认拥有本地曲库权限，无需单独授权")
		return
	}
	a.invalidateLibraryAccess()
	writeJSON(w, 200, map[string]any{"ok": true, "id": id, "libraryAccess": allowed})
}
