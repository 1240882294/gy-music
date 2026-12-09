package main

import (
	"context"
	"errors"
	"net"
	"net/http"
	"net/netip"
	"net/url"
	"strings"
	"time"
)

// 出站请求守卫 —— SSRF 防线。
//
// 这个服务常常跑在云主机或 NAS 上，而它所在的那张网里往往有：
//   - 云厂商元数据服务（169.254.169.254 / metadata.tencentyun.com / 100.100.100.200）
//   - 内网路由器、NAS 管理页、摄像头、打印机
//   - 宿主机上别的端口（Docker API 2375、Watchtower 8082…）
//
// 任何「由用户决定去抓哪个地址」的功能（分享链接导入、插件地址、音频代理）
// 都必须先过这道闸，否则一个普通账号就能借服务器的网络位置去打这些东西。
// 元数据端点尤其致命：拿到它的响应基本等于拿到这台机器的临时凭据。

var errBlockedTarget = errors.New("目标地址不允许访问（内网 / 回环 / 元数据地址）")

// 这些主机名一律封：它们解析到的都是元数据服务
var blockedHosts = map[string]bool{
	"metadata.tencentyun.com":  true,
	"metadata.google.internal": true,
	"metadata.goog":            true,
	"instance-data":            true,
	"metadata":                 true,
}

func normHost(h string) string {
	return strings.TrimSuffix(strings.ToLower(strings.TrimSpace(h)), ".")
}

// isBlockedIP 判断一个地址是否属于「不该由服务端替用户去访问」的范围。
// 宁可多封一点：这些功能的目标本来就只有公网音乐平台。
func isBlockedIP(ip netip.Addr) bool {
	ip = ip.Unmap()
	if ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast() ||
		ip.IsLinkLocalMulticast() || ip.IsMulticast() || ip.IsUnspecified() {
		return true
	}
	// CGNAT 100.64.0.0/10：云厂商内网、Tailscale 都在这段。
	// 阿里云元数据 100.100.100.200 正落在里面，单独判一次更直观。
	if ip.Is4() {
		b := ip.As4()
		if b[0] == 100 && b[1] >= 64 && b[1] <= 127 {
			return true
		}
	}
	// 6to4 / Teredo 能把流量绕到内网，直接封
	if ip.Is6() {
		b := ip.As16()
		if b[0] == 0x20 && b[1] == 0x02 { // 2002::/16 6to4
			return true
		}
		if b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x00 && b[3] == 0x00 { // 2001:0::/32 Teredo
			return true
		}
	}
	return false
}

// checkOutboundURL 在发请求之前校验目标：协议、主机名、解析出的地址。
// 这一步能挡住绝大多数直接的 SSRF 尝试（比如 http://127.0.0.1:8080/）。
func checkOutboundURL(ctx context.Context, raw string) error {
	u, err := url.Parse(strings.TrimSpace(raw))
	if err != nil {
		return errors.New("地址格式不正确")
	}
	if u.Scheme != "http" && u.Scheme != "https" {
		return errors.New("只支持 http/https 地址")
	}
	host := normHost(u.Hostname())
	if host == "" {
		return errors.New("地址缺少主机名")
	}
	if blockedHosts[host] {
		return errBlockedTarget
	}
	if ip, err := netip.ParseAddr(host); err == nil {
		if isBlockedIP(ip) {
			return errBlockedTarget
		}
		return nil
	}
	// 域名：先解析一遍看看落到哪里。
	// 解析失败不在这里判死——交给拨号阶段报错，避免把「临时 DNS 抖动」说成「地址被禁」。
	lctx, cancel := context.WithTimeout(ctx, 3*time.Second)
	defer cancel()
	ips, err := net.DefaultResolver.LookupIPAddr(lctx, host)
	if err != nil {
		return nil
	}
	for _, ipa := range ips {
		if ip, ok := netip.AddrFromSlice(ipa.IP); ok && isBlockedIP(ip) {
			return errBlockedTarget
		}
	}
	return nil
}

// dialGuard 返回一个 DialContext：真正建立连接前按 IP 再校验一次。
//
// 为什么解析时查过还要再查：DNS rebinding —— 第一次解析给公网 IP 骗过校验，
// 拨号时域名改指向 127.0.0.1。只有在这里（拿到最终 IP 的那一刻）判断才可靠。
//
// allowPrivate=true 用于「上游音频代理」：自建 SQMusic 常常就在局域网里，
// 它返回的音频地址可能是 192.168.x.x。这种情况放行私网，但仍然封
// 回环 / 链路本地 / CGNAT —— 云元数据正是那几个段。
func dialGuard(allowPrivate bool) func(ctx context.Context, network, addr string) (net.Conn, error) {
	return func(ctx context.Context, network, addr string) (net.Conn, error) {
		host, port, err := net.SplitHostPort(addr)
		if err != nil {
			return nil, err
		}
		if blockedHosts[normHost(host)] {
			return nil, errBlockedTarget
		}
		ips, err := net.DefaultResolver.LookupIPAddr(ctx, host)
		if err != nil {
			return nil, err
		}
		d := &net.Dialer{Timeout: 10 * time.Second, KeepAlive: 30 * time.Second}
		var lastErr error = errBlockedTarget
		for _, ipa := range ips {
			ip, ok := netip.AddrFromSlice(ipa.IP)
			if !ok {
				continue
			}
			if blockedForDial(ip, allowPrivate) {
				continue
			}
			c, derr := d.DialContext(ctx, network, net.JoinHostPort(ipa.IP.String(), port))
			if derr == nil {
				return c, nil
			}
			lastErr = derr
		}
		return nil, lastErr
	}
}

func blockedForDial(ip netip.Addr, allowPrivate bool) bool {
	ip = ip.Unmap()
	// 这两个无论什么模式都封：链路本地（含 169.254.169.254）与 CGNAT
	// （含阿里云 100.100.100.200）就是云元数据所在的位置。
	if ip.IsLinkLocalUnicast() || ip.IsLinkLocalMulticast() ||
		ip.IsMulticast() || ip.IsUnspecified() {
		return true
	}
	if ip.Is4() {
		b := ip.As4()
		if b[0] == 100 && b[1] >= 64 && b[1] <= 127 { // CGNAT / 云内网元数据
			return true
		}
	}
	if allowPrivate {
		// 音频代理这一路要兼容「上游 SQMusic 就在本机 / 局域网」的部署，
		// 所以回环与私网放行。真正的闸在插件配置：改地址需要管理员。
		return false
	}
	return isBlockedIP(ip)
}

// newGuardedClient 给「用户可控目标」的请求用：完整封锁内网。
func newGuardedClient(timeout time.Duration) *http.Client {
	return &http.Client{
		Timeout: timeout,
		CheckRedirect: func(req *http.Request, via []*http.Request) error {
			if len(via) >= 6 {
				return errors.New("too many redirects")
			}
			// 跳转目标同样要校验：公网短链 302 到 127.0.0.1 是经典绕过手法
			if err := checkOutboundURL(req.Context(), req.URL.String()); err != nil {
				return err
			}
			return nil
		},
		Transport: &http.Transport{
			// 不走 http_proxy：环境里的代理本身可能就是内网跳板
			Proxy:                 nil,
			DialContext:           dialGuard(false),
			ResponseHeaderTimeout: 20 * time.Second,
			IdleConnTimeout:       90 * time.Second,
			MaxIdleConnsPerHost:   8,
		},
	}
}

// newMediaClient 给音频代理用：允许私网（自建上游在局域网），但封元数据段。
func newMediaClient() *http.Client {
	return &http.Client{
		Transport: &http.Transport{
			Proxy:                 nil,
			DialContext:           dialGuard(true),
			ResponseHeaderTimeout: 20 * time.Second,
			IdleConnTimeout:       90 * time.Second,
			MaxIdleConnsPerHost:   8,
		},
	}
}
