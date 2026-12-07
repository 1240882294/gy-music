package main

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"
)

// 客户端来问版本时，比较的必须是客户端自己的版本号。
// 之前这里是拿服务端版本比，导致手机端永远显示"已是最新"。
func TestUpdateCheckComparesClientVersion(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{
			"version": "0.9.0",
			"channel": "stable",
			"releasedAt": "2026-12-07T00:00:00Z",
			"notes": "设置页与应用内更新",
			"minVersion": "0.8.0",
			"assets": [{"platform":"android","arch":"universal","name":"a.apk","url":"https://github.com/x/y/releases/download/v0.9.0/a.apk","size":1,"sha256":"00"}]
		}`))
	}))
	defer srv.Close()

	t.Setenv("UPDATE_MANIFEST_URL", srv.URL)
	updateCache.Lock()
	updateCache.at = time.Time{}
	updateCache.data, updateCache.err = nil, nil
	updateCache.Unlock()

	a := &App{}

	old := a.buildUpdateInfo(context.Background(), "0.8.0")
	if old.Current != "0.8.0" {
		t.Fatalf("current 应回显客户端版本，得到 %q", old.Current)
	}
	if !old.HasUpdate {
		t.Fatal("0.8.0 应该看到 0.9.0 的更新")
	}
	if len(old.Assets) != 1 || old.Assets[0].Platform != "android" {
		t.Fatalf("资产列表不对: %+v", old.Assets)
	}

	same := a.buildUpdateInfo(context.Background(), "0.9.0")
	if same.HasUpdate {
		t.Fatal("0.9.0 不该再提示更新")
	}
	if same.Mandatory {
		t.Fatal("0.9.0 高于 minVersion，不该强制更新")
	}
}

func TestSemver(t *testing.T) {
	cases := []struct {
		a, b string
		want int
	}{
		{"0.9.0", "0.8.9", 1},
		{"v0.9.0", "0.9.0", 0},
		{"1.0.0-rc1", "1.0.0", 0},
		{"0.10.0", "0.9.9", 1},
	}
	for _, c := range cases {
		if got := compareSemver(c.a, c.b); got != c.want {
			t.Fatalf("compareSemver(%q,%q)=%d want %d", c.a, c.b, got, c.want)
		}
	}
}

func resetUpdateCache() {
	updateCache.Lock()
	updateCache.at = time.Time{}
	updateCache.data, updateCache.err, updateCache.warn = nil, nil, ""
	updateCache.Unlock()
}

// 内网 NAS 连不上 GitHub 时必须仍然能提示版本。
// 旧实现把拉取失败直接塞进 error，客户端整块显示"检查失败"，
// 新版明明发了用户也升不上去——这是 0.9.5 之后最影响使用的一个问题。
func TestUpdateCheckFallsBackToBuiltin(t *testing.T) {
	// 指向一个必然拒绝连接的地址，模拟外网不可达
	t.Setenv("UPDATE_MANIFEST_URL", "http://127.0.0.1:1/latest.json")
	resetUpdateCache()

	a := &App{}
	info := a.buildUpdateInfo(context.Background(), "0.9.4")

	if info.Err != "" {
		t.Fatalf("外网不可达不该报错，得到 %q", info.Err)
	}
	if info.Latest == "" {
		t.Fatal("内置清单没给出最新版本号")
	}
	if !info.HasUpdate {
		t.Fatalf("0.9.4 应该看到 %s 的更新", info.Latest)
	}
	if info.Warning == "" {
		t.Fatal("降级到内置清单时应给出提示")
	}
	if len(info.Assets) == 0 || info.Assets[0].Platform != "android" {
		t.Fatalf("内置清单应带安卓资产: %+v", info.Assets)
	}
}

// 本机有安装包时，清单里的地址要指回本机，客户端才能走局域网。
func TestUpdateUsesLocalAPK(t *testing.T) {
	dir := t.TempDir()
	name := "gy-music-" + builtinManifest().Version + ".apk"
	body := make([]byte, 2048)
	if err := os.WriteFile(filepath.Join(dir, name), body, 0o644); err != nil {
		t.Fatal(err)
	}
	t.Setenv("UPDATE_APK_DIR", dir)
	t.Setenv("UPDATE_MANIFEST_URL", "http://127.0.0.1:1/latest.json")
	resetUpdateCache()

	info := (&App{}).buildUpdateInfo(context.Background(), "0.1.0")
	if len(info.Assets) == 0 {
		t.Fatal("没有资产")
	}
	got := info.Assets[0]
	if got.URL != "/api/v1/system/update/apk" {
		t.Fatalf("应指向本机分发，得到 %q", got.URL)
	}
	if got.Size != int64(len(body)) {
		t.Fatalf("大小不对: %d", got.Size)
	}
	if got.SHA256 == "" {
		t.Fatal("应带校验值")
	}
}
