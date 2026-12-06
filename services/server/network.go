package main

import (
	"context"
	"net"
	"net/http"
	"os"
	"strings"
)

// 网络探测：服务端视角的客户端来源。
// 客户端真正的"内网/公网"判定在客户端做（并发 RTT 探测），这里只提供辅助信息。

type NetworkInfo struct {
	ClientIP  string   `json:"clientIp"`
	Network   string   `json:"network"` // lan | wan | unknown
	Scheme    string   `json:"scheme"`
	Forwarded string   `json:"forwardedFor,omitempty"`
	PublicURL string   `json:"publicUrl"`
	LANURLs   []string `json:"lanUrls"`
}

func (a *App) handleNetworkInfo(w http.ResponseWriter, r *http.Request) {
	ip := clientIP(r)
	info := NetworkInfo{
		ClientIP:  ip,
		Scheme:    schemeOf(r),
		Forwarded: r.Header.Get("X-Forwarded-For"),
		LANURLs:   lanURLs(),
	}
	switch {
	case ip == "":
		info.Network = "unknown"
	case isPrivate(ip):
		info.Network = "lan"
	default:
		info.Network = "wan"
	}
	if u, ok := a.settingString(r.Context(), "public_url"); ok {
		info.PublicURL = u
	} else {
		info.PublicURL = os.Getenv("PUBLIC_URL")
	}
	// 容器内枚举到的网卡地址对客户端无意义（是 docker 网桥），
	// 因此配置优先：管理后台 > 环境变量 > 自动探测。
	if v, ok := a.settingString(r.Context(), "lan_urls"); ok && v != "" {
		info.LANURLs = splitURLs(v)
	} else if v := os.Getenv("LAN_URLS"); v != "" {
		info.LANURLs = splitURLs(v)
	}
	writeJSON(w, 200, info)
}

func (a *App) handleSetNetworkInfo(w http.ResponseWriter, r *http.Request) {
	if roleOf(r) != "admin" {
		writeErr(w, 403, "forbidden", "需要管理员权限")
		return
	}
	var in struct {
		PublicURL string `json:"publicUrl"`
		LANURLs   string `json:"lanUrls"`
	}
	if err := decode(r, &in); err != nil {
		writeErr(w, 400, "bad_request", err.Error())
		return
	}
	in.PublicURL = strings.TrimRight(strings.TrimSpace(in.PublicURL), "/")
	if in.PublicURL != "" && !strings.HasPrefix(in.PublicURL, "http") {
		writeErr(w, 400, "invalid_url", "公网地址必须以 http:// 或 https:// 开头")
		return
	}
	if err := a.putSetting(r.Context(), "public_url", in.PublicURL); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	if err := a.putSetting(r.Context(), "lan_urls", strings.TrimSpace(in.LANURLs)); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "publicUrl": in.PublicURL})
}

func splitURLs(v string) []string {
	parts := strings.FieldsFunc(v, func(r rune) bool { return r == ',' || r == '\n' || r == ' ' })
	out := []string{}
	for _, p := range parts {
		p = strings.TrimRight(strings.TrimSpace(p), "/")
		if p != "" {
			out = append(out, p)
		}
	}
	return out
}

func (a *App) settingString(ctx context.Context, key string) (string, bool) {
	var s string
	found, err := a.getSetting(ctx, key, &s)
	if err != nil || !found {
		return "", false
	}
	return s, true
}

func clientIP(r *http.Request) string {
	if xff := r.Header.Get("X-Forwarded-For"); xff != "" {
		if i := strings.IndexByte(xff, ','); i > 0 {
			return strings.TrimSpace(xff[:i])
		}
		return strings.TrimSpace(xff)
	}
	if rip := r.Header.Get("X-Real-IP"); rip != "" {
		return strings.TrimSpace(rip)
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

func isPrivate(ipStr string) bool {
	ip := net.ParseIP(ipStr)
	if ip == nil {
		return false
	}
	return ip.IsPrivate() || ip.IsLoopback() || ip.IsLinkLocalUnicast()
}

func schemeOf(r *http.Request) string {
	if p := r.Header.Get("X-Forwarded-Proto"); p != "" {
		return p
	}
	if r.TLS != nil {
		return "https"
	}
	return "http"
}

// lanURLs 枚举本机可被局域网访问的地址，客户端可据此自动发现内网入口。
func lanURLs() []string {
	port := os.Getenv("PORT")
	if port == "" {
		port = "8080"
	}
	if p := os.Getenv("PUBLIC_PORT"); p != "" {
		port = p
	}
	out := []string{}
	ifaces, err := net.Interfaces()
	if err != nil {
		return out
	}
	for _, iface := range ifaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 {
			continue
		}
		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, addr := range addrs {
			ipnet, ok := addr.(*net.IPNet)
			if !ok {
				continue
			}
			ip4 := ipnet.IP.To4()
			if ip4 == nil || !ip4.IsPrivate() {
				continue
			}
			out = append(out, "http://"+ip4.String()+":"+port)
		}
	}
	return out
}
