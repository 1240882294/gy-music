package main

import (
	"context"
	"net/netip"
	"testing"
)

func TestIsBlockedIP(t *testing.T) {
	blocked := []string{
		"127.0.0.1",       // 回环
		"127.1.2.3",       // 整个 127/8
		"10.0.0.5",        // 私有
		"172.16.3.4",      // 私有
		"192.168.1.10",    // 私有（家用路由器 / NAS）
		"169.254.169.254", // 云元数据（AWS / 腾讯云 / 华为云）
		"100.100.100.200", // 阿里云元数据
		"100.64.0.1",      // CGNAT / Tailscale
		"0.0.0.0",
		"::1",
		"fd00::1", // ULA
		"fe80::1", // 链路本地
	}
	for _, s := range blocked {
		ip, err := netip.ParseAddr(s)
		if err != nil {
			t.Fatalf("解析失败 %s: %v", s, err)
		}
		if !isBlockedIP(ip) {
			t.Errorf("%s 应当被拦截，实际放行", s)
		}
	}

	// 这些是上游音乐平台 / CDN 的地址，不能误封
	allowed := []string{
		"1.1.1.1",
		"8.8.8.8",
		"223.5.5.5",
		"101.226.4.6",
		"2408:8000::1",
	}
	for _, s := range allowed {
		ip, err := netip.ParseAddr(s)
		if err != nil {
			t.Fatalf("解析失败 %s: %v", s, err)
		}
		if isBlockedIP(ip) {
			t.Errorf("%s 被误封", s)
		}
	}
}

func TestCheckOutboundURL(t *testing.T) {
	ctx := context.Background()

	bad := []string{
		"http://127.0.0.1:8080/healthz",
		"http://localhost:8080/",
		"http://169.254.169.254/latest/meta-data/",
		"http://[::1]/",
		"http://192.168.31.1/",
		"http://metadata.tencentyun.com/latest/meta-data/",
		"http://100.100.100.200/latest/meta-data/",
		"file:///etc/passwd",
		"gopher://127.0.0.1:6379/_INFO",
	}
	for _, u := range bad {
		if err := checkOutboundURL(ctx, u); err == nil {
			t.Errorf("%s 应当被拒绝", u)
		}
	}

	// 公网地址应当放行（不做实际请求）
	if err := checkOutboundURL(ctx, "https://y.qq.com/n/ryqq/playlist/123"); err != nil {
		t.Errorf("公网地址被误拒: %v", err)
	}
}

func TestImportHostAllowed(t *testing.T) {
	ok := []string{
		"https://y.qq.com/n/ryqq/playlist/123",
		"https://c6.y.qq.com/base/fcgi-bin/u?__=abc",
		"https://url.cn/abc",
		"https://m.kugou.com/songlist/gcid_abc/",
		"https://kugou.fm/abc",
		"https://www.kuwo.cn/playlist_detail/123",
		"https://163cn.tv/abc",
		"http://music.163.com/playlist?id=1",
	}
	for _, u := range ok {
		if !importHostAllowed(u) {
			t.Errorf("%s 应当放行", u)
		}
	}

	bad := []string{
		"http://127.0.0.1:8080/api",
		"http://evil.com/y.qq.com/playlist/123", // 域名看起来像，主机不是
		"http://y.qq.com.evil.com/playlist/123",
		"http://169.254.169.254/",
		"http://internal.corp/",
		"ftp://y.qq.com/x",
	}
	for _, u := range bad {
		if importHostAllowed(u) {
			t.Errorf("%s 不该放行", u)
		}
	}
}

func TestIsQQShareHost(t *testing.T) {
	if !isQQShareHost("https://y.qq.com/n/ryqq/playlist/771") {
		t.Error("正常 QQ 地址应识别")
	}
	if isQQShareHost("http://evil.com/?y.qq.com") {
		t.Error("域名里带 y.qq.com 的第三方地址不该识别为 QQ")
	}
}

func TestLoginLimiter(t *testing.T) {
	g := &loginGuard{m: map[string]*loginState{}}
	key := "1.2.3.4|alice"
	for i := 0; i < loginMaxFails; i++ {
		if _, locked := g.blocked(key); locked {
			t.Fatalf("第 %d 次就被锁了", i+1)
		}
		g.fail(key)
	}
	if _, locked := g.blocked(key); !locked {
		t.Fatal("连续失败 5 次后应当锁定")
	}
	if _, locked := g.blocked("1.2.3.4|bob"); locked {
		t.Fatal("不同账号不该被连带锁")
	}
	g.reset(key)
	if _, locked := g.blocked(key); locked {
		t.Fatal("reset 后应当解锁")
	}
}
