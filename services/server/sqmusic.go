package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

// SQMusic 客户端：外部 API 插件，不与其共享数据库，只走 HTTP。
// 契约来源：https://59799517.github.io/simple_sq_music_plus/
//   POST /api/config/login   {username,password,device} -> token
//   GET  /api/config/version 免鉴权，用作探活
//   GET  /api/music/searchSong?plugName=&keyword=&pageSize=&pageIndex=
//   POST /api/download/downloadSong
//   POST /api/task/list
// 鉴权头：sqmusic: <token>

type SQMusic struct {
	http *http.Client

	mu       sync.Mutex
	token    string
	tokenExp time.Time
}

func NewSQMusic() *SQMusic {
	return &SQMusic{http: &http.Client{Timeout: 20 * time.Second}}
}

func (s *SQMusic) cachedToken() (string, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.token != "" && time.Now().Before(s.tokenExp) {
		return s.token, true
	}
	return "", false
}

func (s *SQMusic) setToken(t string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.token = t
	s.tokenExp = time.Now().Add(30 * time.Minute)
}

func (s *SQMusic) clearToken() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.token = ""
	s.tokenExp = time.Time{}
}

// pluginConfig 读取并做基础校验。
func (a *App) pluginConfig(ctx context.Context) (PluginConfig, error) {
	p, err := a.loadPlugin(ctx)
	if err != nil {
		return p, err
	}
	p.BaseURL = strings.TrimRight(strings.TrimSpace(p.BaseURL), "/")
	if p.BaseURL == "" {
		return p, errors.New("未配置 SQMusic 后端 API 地址")
	}
	return p, nil
}

func (a *App) sqDo(ctx context.Context, method, path string, body any) ([]byte, int, error) {
	cfg, err := a.pluginConfig(ctx)
	if err != nil {
		return nil, 0, err
	}

	resp, code, err := a.sqRaw(ctx, cfg, method, path, body)
	if err != nil {
		return nil, code, err
	}
	// token 失效则重登一次
	if (code == http.StatusUnauthorized || code == http.StatusForbidden) && cfg.Username != "" {
		a.sq.clearToken()
		if lerr := a.sqLogin(ctx, cfg); lerr != nil {
			return resp, code, fmt.Errorf("鉴权失败: %w", lerr)
		}
		return a.sqRaw(ctx, cfg, method, path, body)
	}
	return resp, code, nil
}

func (a *App) sqRaw(ctx context.Context, cfg PluginConfig, method, path string, body any) ([]byte, int, error) {
	var rd io.Reader
	if body != nil {
		raw, err := json.Marshal(body)
		if err != nil {
			return nil, 0, err
		}
		rd = bytes.NewReader(raw)
	}

	req, err := http.NewRequestWithContext(ctx, method, cfg.BaseURL+path, rd)
	if err != nil {
		return nil, 0, err
	}
	if body != nil {
		req.Header.Set("Content-Type", "application/json")
	}
	if tok, ok := a.sq.cachedToken(); ok {
		req.Header.Set("sqmusic", tok)
	}

	resp, err := a.sq.http.Do(req)
	if err != nil {
		return nil, 0, fmt.Errorf("连接 SQMusic 失败: %w", err)
	}
	defer resp.Body.Close()
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	return raw, resp.StatusCode, nil
}

// sqLogin 用插件配置里的账号换取 token。
func (a *App) sqLogin(ctx context.Context, cfg PluginConfig) error {
	if cfg.Username == "" {
		return errors.New("未配置 SQMusic 账号")
	}
	payload := map[string]any{
		"username": cfg.Username,
		"password": cfg.Password,
		"device":   "gy-music",
	}
	raw, code, err := a.sqRaw(ctx, cfg, http.MethodPost, "/api/config/login", payload)
	if err != nil {
		return err
	}
	if code >= 400 {
		return fmt.Errorf("登录返回 %d: %s", code, truncate(string(raw), 200))
	}

	var m map[string]any
	if err := json.Unmarshal(raw, &m); err != nil {
		return fmt.Errorf("登录响应无法解析: %w", err)
	}
	if tok := findToken(m); tok != "" {
		a.sq.setToken(tok)
		return nil
	}
	return errors.New("登录响应中没有 token")
}

// findToken 兼容多种返回结构：{tokenValue} / {data:{tokenValue}} / {data:"<jwt>"}
func findToken(m map[string]any) string {
	if v, ok := m["tokenValue"].(string); ok && v != "" {
		return v
	}
	if v, ok := m["token"].(string); ok && v != "" {
		return v
	}
	switch d := m["data"].(type) {
	case map[string]any:
		return findToken(d)
	case string:
		if d != "" {
			return d
		}
	}
	return ""
}

// Probe 探活 + 可选登录，用于"测试连接"。
func (a *App) sqProbe(ctx context.Context, cfg PluginConfig) (map[string]any, error) {
	out := map[string]any{}

	start := time.Now()
	raw, code, err := a.sqRaw(ctx, cfg, http.MethodGet, "/api/config/version", nil)
	latency := time.Since(start).Milliseconds()
	if err != nil {
		return out, err
	}
	out["latencyMs"] = latency
	out["httpStatus"] = code
	if code >= 400 {
		return out, fmt.Errorf("探活返回 %d: %s", code, truncate(string(raw), 200))
	}
	out["version"] = extractVersion(raw)

	if cfg.Username != "" {
		a.sq.clearToken()
		if err := a.sqLogin(ctx, cfg); err != nil {
			return out, err
		}
		out["auth"] = "ok"
	} else {
		out["auth"] = "skipped"
	}
	return out, nil
}

// ProbeSource 用一次真实搜索验证单个音源可用性。
func (a *App) sqProbeSource(ctx context.Context, plug string) (map[string]any, error) {
	q := url.Values{}
	q.Set("plugName", plug)
	q.Set("keyword", "test")
	q.Set("pageSize", "1")
	q.Set("pageIndex", "1")

	start := time.Now()
	raw, code, err := a.sqDo(ctx, http.MethodGet, "/api/music/searchSong?"+q.Encode(), nil)
	if err != nil {
		return nil, err
	}
	if code >= 400 {
		return nil, fmt.Errorf("音源 %s 返回 %d: %s", plug, code, truncate(string(raw), 200))
	}
	var m map[string]any
	_ = json.Unmarshal(raw, &m)
	return map[string]any{
		"plug":      plug,
		"latencyMs": time.Since(start).Milliseconds(),
		"ok":        true,
		"sample":    sampleCount(m),
	}, nil
}

// extractVersion 兼容 {"data":"3.0.15"} / {"data":{"version":"3.0.15"}} / 裸字符串
func extractVersion(raw []byte) string {
	var v any
	if err := json.Unmarshal(raw, &v); err == nil {
		if s := digString(v, "version"); s != "" {
			return s
		}
		if s := digString(v, "data"); s != "" {
			return s
		}
	}
	return strings.Trim(string(raw), `"`)
}

func digString(v any, key string) string {
	m, ok := v.(map[string]any)
	if !ok {
		return ""
	}
	switch x := m[key].(type) {
	case string:
		return x
	case map[string]any:
		if s, ok := x["version"].(string); ok {
			return s
		}
	}
	return ""
}

func sampleCount(m map[string]any) int {
	for _, k := range []string{"data", "list", "records", "rows"} {
		switch v := m[k].(type) {
		case []any:
			return len(v)
		case map[string]any:
			if n := sampleCount(v); n > 0 {
				return n
			}
		}
	}
	return 0
}

func truncate(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n] + "..."
}
