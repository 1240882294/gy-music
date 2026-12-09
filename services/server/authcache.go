package main

import (
	"context"
	"strings"
	"sync"
	"time"
)

// token 里带着签发那一刻的角色。问题是它不能自证「现在还是管理员」：
// 管理员被降级、账号被删掉、权限被收回，旧 token 还能用满 7 天。
// 审计里这是实打实的问题——降级一个账号并不等于立刻失去权限。
//
// 这里每个请求按用户名查一次真实角色（缓存 5 秒，流式播放不会打爆数据库），
// 查不到就当作账号已失效，直接 401。

type roleSnapshot struct {
	role string
	exp  time.Time
}

type roleCache struct {
	mu sync.RWMutex
	m  map[string]roleSnapshot
}

// liveRole 返回这个用户名「现在」的角色；ok=false 表示账号已不存在。
func (a *App) liveRole(ctx context.Context, username string) (string, bool) {
	name := strings.TrimSpace(username)
	if name == "" {
		return "", false
	}
	key := strings.ToLower(name)
	now := time.Now()

	a.rc.mu.RLock()
	if s, ok := a.rc.m[key]; ok && now.Before(s.exp) {
		a.rc.mu.RUnlock()
		return s.role, true
	}
	a.rc.mu.RUnlock()

	var role string
	err := a.db.QueryRowContext(ctx,
		`SELECT role FROM users WHERE lower(username) = lower($1)`, name).Scan(&role)
	if err != nil {
		return "", false
	}

	a.rc.mu.Lock()
	if a.rc.m == nil {
		a.rc.m = map[string]roleSnapshot{}
	}
	a.rc.m[key] = roleSnapshot{role: role, exp: now.Add(5 * time.Second)}
	a.rc.mu.Unlock()
	return role, true
}

// dropRole 在改动某个账号的角色 / 删除账号后调用，让缓存立刻失效。
func (a *App) dropRole(username string) {
	key := strings.ToLower(strings.TrimSpace(username))
	if key == "" {
		return
	}
	a.rc.mu.Lock()
	delete(a.rc.m, key)
	a.rc.mu.Unlock()
}

// dropAllRoles 在批量改权限后调用。
func (a *App) dropAllRoles() {
	a.rc.mu.Lock()
	a.rc.m = map[string]roleSnapshot{}
	a.rc.mu.Unlock()
}
