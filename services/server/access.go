package main

import (
	"context"
	"net/http"
	"strings"
	"sync"
	"time"
)

// 曲库访问控制。
//
// 自托管场景里，服务器上的音乐往往是主人自己的收藏：家人/朋友可以拿账号
// 在线听歌、建歌单、看推荐，但不该顺手把整块硬盘翻一遍。
// 所以「能不能看本地曲库」做成一个总开关，默认关闭，只对管理员开放；
// 管理员在后台可以随时把它打开。
//
// 注意：关的是「看到/播到本地文件」，不是「能不能听歌」。
// 在线搜歌、榜单、收藏、猜你想听全部照旧，只是数据来源换成在线音源。

const settingUserLibrary = "access:user-library"

// accessCache 让每个请求不必都打一次 settings 表。
// 流式播放会连续发很多请求，缓存 3 秒足够，管理员改完也会立刻失效。
type accessCache struct {
	mu  sync.RWMutex
	val bool
	exp time.Time
}

func (a *App) invalidateLibraryAccess() {
	a.acc.mu.Lock()
	a.acc.exp = time.Time{}
	a.acc.mu.Unlock()
}

// userLibraryAllowed 返回「普通用户是否可以读本地曲库」。
// 出错时按关闭处理：宁可少给权限，也不要因为数据库抖动把整库暴露出去。
func (a *App) userLibraryAllowed(ctx context.Context) bool {
	a.acc.mu.RLock()
	if time.Now().Before(a.acc.exp) {
		v := a.acc.val
		a.acc.mu.RUnlock()
		return v
	}
	a.acc.mu.RUnlock()

	var v struct {
		Enabled bool `json:"enabled"`
	}
	_, err := a.getSetting(ctx, settingUserLibrary, &v)
	allowed := err == nil && v.Enabled

	a.acc.mu.Lock()
	a.acc.val = allowed
	a.acc.exp = time.Now().Add(3 * time.Second)
	a.acc.mu.Unlock()
	return allowed
}

// canReadLibrary 管理员恒可读；普通用户看开关。
func (a *App) canReadLibrary(r *http.Request) bool {
	if roleOf(r) == "admin" {
		return true
	}
	return a.userLibraryAllowed(r.Context())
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

// LibraryAccessInfo 同时告诉客户端三件事：我是谁、开关开没开、我现在能看什么。
// 客户端据此隐藏「本地曲库」入口，而不是点进去才吃一个 403。
type LibraryAccessInfo struct {
	AllowUserLibrary bool   `json:"allowUserLibrary"`
	IsAdmin          bool   `json:"isAdmin"`
	CanReadLibrary   bool   `json:"canReadLibrary"`
	UpdatedAt        string `json:"updatedAt,omitempty"`
}

func (a *App) libraryAccessInfo(ctx context.Context, name, role string) LibraryAccessInfo {
	info := LibraryAccessInfo{IsAdmin: role == "admin"}
	info.AllowUserLibrary = a.userLibraryAllowed(ctx)
	var v struct {
		Enabled   bool   `json:"enabled"`
		UpdatedAt string `json:"updatedAt"`
	}
	if _, err := a.getSetting(ctx, settingUserLibrary, &v); err == nil {
		info.UpdatedAt = v.UpdatedAt
	}
	info.CanReadLibrary = info.IsAdmin || info.AllowUserLibrary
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

	if err := a.putSetting(r.Context(), settingUserLibrary, map[string]any{
		"enabled":   enabled,
		"updatedAt": time.Now().Format(time.RFC3339),
	}); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	a.invalidateLibraryAccess()
	writeJSON(w, 200, a.libraryAccessInfo(r.Context(), nameOf(r), roleOf(r)))
}
