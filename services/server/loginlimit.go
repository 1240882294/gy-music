package main

import (
	"net"
	"net/http"
	"strings"
	"sync"
	"time"
)

// 登录失败限速。
//
// 审计时实测：连续 6 次错误密码，每次都是 43ms、没有延迟也没有 429。
// 配合「密码至少 6 位」的下限，弱密码在局域网/公网被跑穿只是时间问题。
// 现在的策略：
//   - 同一个 来源IP+用户名 连续失败 5 次 → 锁 5 分钟（返回 429）；
//   - 成功一次立刻清零；
//   - 15 分钟没动静的记录自动过期，map 不会无限长。
//
// 为什么不用 X-Forwarded-For：那个头客户端可以随便写，按它计数等于没计数。
// 反代后面 RemoteAddr 是网关地址，等于全局一个桶——对家用场景正合适。

const (
	loginMaxFails  = 5
	loginLockFor   = 5 * time.Minute
	loginFailDecay = 15 * time.Minute
)

type loginState struct {
	fails int
	until time.Time
	last  time.Time
}

type loginGuard struct {
	mu sync.Mutex
	m  map[string]*loginState
}

var loginLimiter = &loginGuard{m: map[string]*loginState{}}

func loginKey(r *http.Request, user string) string {
	ip, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		ip = r.RemoteAddr
	}
	return ip + "|" + strings.ToLower(strings.TrimSpace(user))
}

// blocked 返回剩余锁定时间；ok=false 表示可以继续尝试。
func (g *loginGuard) blocked(key string) (time.Duration, bool) {
	now := time.Now()
	g.mu.Lock()
	defer g.mu.Unlock()
	st, ok := g.m[key]
	if !ok {
		return 0, false
	}
	if now.Before(st.until) {
		return time.Until(st.until), true
	}
	if now.Sub(st.last) > loginFailDecay {
		delete(g.m, key)
	}
	return 0, false
}

func (g *loginGuard) fail(key string) {
	now := time.Now()
	g.mu.Lock()
	defer g.mu.Unlock()
	// 简单防膨胀：超过一万条就整体清一遍过期项
	if len(g.m) > 10000 {
		for k, v := range g.m {
			if now.Sub(v.last) > loginFailDecay {
				delete(g.m, k)
			}
		}
	}
	st, ok := g.m[key]
	if !ok || now.Sub(st.last) > loginFailDecay {
		st = &loginState{}
		g.m[key] = st
	}
	st.fails++
	st.last = now
	if st.fails >= loginMaxFails {
		st.until = now.Add(loginLockFor)
		st.fails = 0
	}
}

func (g *loginGuard) reset(key string) {
	g.mu.Lock()
	delete(g.m, key)
	g.mu.Unlock()
}
