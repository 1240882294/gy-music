package main

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

// 代理这一层最容易出的问题是把 Range 头丢了，导致播放器拖不动进度条。
func TestProxyMediaForwardsRange(t *testing.T) {
	var gotRange string
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotRange = r.Header.Get("Range")
		w.Header().Set("Content-Type", "audio/flac")
		w.Header().Set("Content-Range", "bytes 100-199/1000")
		w.Header().Set("Accept-Ranges", "bytes")
		w.WriteHeader(http.StatusPartialContent)
		_, _ = w.Write([]byte(strings.Repeat("x", 100)))
	}))
	defer upstream.Close()

	req := httptest.NewRequest(http.MethodGet, "/api/v1/plugins/sqmusic/stream?id=1", nil)
	req.Header.Set("Range", "bytes=100-199")
	rec := httptest.NewRecorder()

	(&App{}).proxyMedia(rec, req, upstream.URL+"/a.flac")

	if gotRange != "bytes=100-199" {
		t.Fatalf("Range 没透传，上游收到 %q", gotRange)
	}
	if rec.Code != http.StatusPartialContent {
		t.Fatalf("状态码 = %d, want 206", rec.Code)
	}
	if rec.Body.Len() != 100 {
		t.Fatalf("body = %d 字节, want 100", rec.Body.Len())
	}
	if ct := rec.Header().Get("Content-Type"); ct != "audio/flac" {
		t.Fatalf("Content-Type = %q", ct)
	}
	if cr := rec.Header().Get("Content-Range"); cr != "bytes 100-199/1000" {
		t.Fatalf("Content-Range = %q", cr)
	}
}

func TestProxyMediaUpstreamError(t *testing.T) {
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusForbidden)
		_, _ = w.Write([]byte("hotlink denied"))
	}))
	defer upstream.Close()

	req := httptest.NewRequest(http.MethodGet, "/x", nil)
	rec := httptest.NewRecorder()
	(&App{}).proxyMedia(rec, req, upstream.URL+"/a.mp3")

	if rec.Code != 502 {
		t.Fatalf("上游 403 应转成 502，实际 %d", rec.Code)
	}
	if !strings.Contains(rec.Body.String(), "hotlink denied") {
		t.Fatalf("应把上游原因带出来，实际 %s", rec.Body.String())
	}
}

// 防盗链靠 UA/Referer，代理必须自己补上，不能原样转发手机的空头。
func TestProxyMediaSendsBrowserHeaders(t *testing.T) {
	var ua, ref string
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		ua = r.Header.Get("User-Agent")
		ref = r.Header.Get("Referer")
		w.Header().Set("Content-Type", "audio/mpeg")
		_, _ = w.Write([]byte("ok"))
	}))
	defer upstream.Close()

	req := httptest.NewRequest(http.MethodGet, "/x", nil)
	rec := httptest.NewRecorder()
	(&App{}).proxyMedia(rec, req, upstream.URL+"/a.mp3")

	if !strings.Contains(ua, "Mozilla") {
		t.Fatalf("UA 没设置：%q", ua)
	}
	if !strings.HasPrefix(ref, upstream.URL) {
		t.Fatalf("Referer 应该是音源站点：%q", ref)
	}
}
