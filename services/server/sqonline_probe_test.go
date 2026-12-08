package main

import (
	"context"
	"net/http"
	"net/http/httptest"
	"testing"
)

// 探测要能从 206 的 Content-Range 里拿到整包大小，而不是 2 字节的分片大小。
func TestProbeMediaReadsTotalSize(t *testing.T) {
	var gotRange string
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		gotRange = r.Header.Get("Range")
		w.Header().Set("Content-Type", "application/octet-stream")
		w.Header().Set("Content-Range", "bytes 0-1/4123456")
		w.WriteHeader(http.StatusPartialContent)
		_, _ = w.Write([]byte("ID"))
	}))
	defer upstream.Close()

	info := probeMedia(context.Background(), upstream.URL+"/music/abc.mp3", "KW_MP3_128", 260000)
	if gotRange != "bytes=0-1" {
		t.Fatalf("Range = %q, want bytes=0-1", gotRange)
	}
	if info.SizeBytes != 4123456 {
		t.Fatalf("SizeBytes = %d, want 4123456", info.SizeBytes)
	}
	// 4123456*8/260000 ≈ 126kbps
	if info.BitrateKbps < 120 || info.BitrateKbps > 130 {
		t.Fatalf("BitrateKbps = %d, want ~126", info.BitrateKbps)
	}
	if info.Format != "MP3" {
		t.Fatalf("Format = %q, want MP3（路径扩展名优先）", info.Format)
	}
}

func TestFormatFromPathAndType(t *testing.T) {
	cases := map[string]string{
		"https://x/y/a.flac?token=1": "FLAC",
		"https://x/y/a.m4a":          "M4A",
		"https://x/y/a":              "",
	}
	for in, want := range cases {
		if got := formatFromPath(in); got != want {
			t.Fatalf("formatFromPath(%q) = %q, want %q", in, got, want)
		}
	}
	if got := formatFromContentType("audio/flac; charset=binary"); got != "FLAC" {
		t.Fatalf("formatFromContentType = %q", got)
	}
	if got := formatFromQuality("QQ_FLAC_2000"); got != "FLAC" {
		t.Fatalf("formatFromQuality = %q", got)
	}
}
