package main

import (
	"context"
	"net/http"
	"net/http/httptest"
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
