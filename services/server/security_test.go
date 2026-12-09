package main

import (
	"context"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync/atomic"
	"testing"
)

// 权限门禁：这几个接口能改上游地址 / 触发全盘扫描，普通账号必须被挡。
// 直接调 handler（角色检查在真正碰数据库之前就返回），所以不需要 DB。
func TestSensitiveHandlersRequireAdmin(t *testing.T) {
	app := &App{cfg: Config{Secret: "test-secret-1234567890"}}
	userCtx := context.WithValue(context.Background(), ctxUser, "bob")
	userCtx = context.WithValue(userCtx, ctxRole, "user")

	cases := []struct {
		name string
		fn   func(w *httptest.ResponseRecorder, r *http.Request)
	}{
		{"savePlugin", func(w *httptest.ResponseRecorder, r *http.Request) {
			app.handleSavePlugin(w, r.WithContext(context.WithValue(r.Context(), paramsKey{}, map[string]string{"id": "sqmusic"})))
		}},
		{"testPlugin", func(w *httptest.ResponseRecorder, r *http.Request) {
			app.handleTestPlugin(w, r.WithContext(context.WithValue(r.Context(), paramsKey{}, map[string]string{"id": "sqmusic"})))
		}},
		{"scan", func(w *httptest.ResponseRecorder, r *http.Request) { app.handleScan(w, r) }},
	}

	for _, c := range cases {
		req := httptest.NewRequest("POST", "/", strings.NewReader("{}")).WithContext(userCtx)
		req.Header.Set("Content-Type", "application/json")
		rr := httptest.NewRecorder()
		c.fn(rr, req)
		if rr.Code != 403 {
			t.Errorf("%s: 普通用户应当 403，实际 %d %s", c.name, rr.Code, rr.Body.String())
		}
	}
}

// SSRF：把内网地址当「分享链接」贴进来，必须直接拒绝，不能真去请求。
// 判据是很快返回「暂不认识这个链接」——说明连 DNS / TCP 都没发起。
func TestImportRejectsInternalTargets(t *testing.T) {
	app := &App{}
	targets := []string{
		"http://127.0.0.1:6433/healthz",
		"http://169.254.169.254/latest/meta-data/",
		"http://192.168.31.1/cgi-bin/luci",
		"http://100.100.100.200/latest/meta-data/",
		"http://evil.com/y.qq.com/playlist/1",
	}
	for _, u := range targets {
		body := `{"url":"` + u + `"}`
		req := httptest.NewRequest("POST", "/api/v1/import/preview", strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		rr := httptest.NewRecorder()
		app.handleImportPreview(rr, req)
		if rr.Code == 200 {
			t.Errorf("%s 竟然被受理了: %s", u, rr.Body.String())
			continue
		}
		if !strings.Contains(rr.Body.String(), "暂不认识这个链接") {
			t.Errorf("%s 的拒绝理由不对: %s", u, rr.Body.String())
		}
	}
}

// 真正的 SSRF 验证：内网起一个「陷阱服务」，把它的地址当分享链接贴进去。
// 修复前这里会被请求（hits>0），修复后应当在发出任何网络请求前就被拦掉。
func TestImportDoesNotReachInternalServer(t *testing.T) {
	var hits int32
	trap := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		atomic.AddInt32(&hits, 1)
		w.Write([]byte("secret"))
	}))
	defer trap.Close()

	app := &App{}
	body := `{"url":"` + trap.URL + `/n/ryqq/playlist/1"}`
	req := httptest.NewRequest("POST", "/api/v1/import/preview", strings.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	rr := httptest.NewRecorder()
	app.handleImportPreview(rr, req)

	if n := atomic.LoadInt32(&hits); n != 0 {
		t.Fatalf("SSRF 仍然可达：内网陷阱被请求了 %d 次（响应：%s）", n, rr.Body.String())
	}
	if rr.Code == 200 {
		t.Fatalf("内网链接不该被受理：%s", rr.Body.String())
	}
}
