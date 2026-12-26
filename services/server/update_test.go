package main

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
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
	// 本机放的是「安卓那一版」的包。不能再用清单全局版本命名了——
	// 三端版本独立之后，全局版本往往是电脑端的，和安卓包不是一回事。
	ver := platformLatest["android"]
	name := "gy-music-" + ver + ".apk"
	body := make([]byte, 2048)
	if err := os.WriteFile(filepath.Join(dir, name), body, 0o644); err != nil {
		t.Fatal(err)
	}
	t.Setenv("UPDATE_APK_DIR", dir)
	t.Setenv("UPDATE_MANIFEST_URL", "http://127.0.0.1:1/latest.json")
	resetUpdateCache()

	info := (&App{}).buildUpdateInfoFor(context.Background(), "0.1.0", "android")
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

// 三端版本分裂时，只能拿「自己那一端」的版本比。
// 清单里只有电脑端的 0.10.79，安卓 0.10.78 不该被提示升级——
// 那一版安卓根本没发布过，升上去就是把用户推到别的端的版本号上。
func TestUpdateCheckPerPlatform(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{
			"version": "0.10.79",
			"channel": "stable",
			"assets": [
				{"platform":"windows","arch":"x64","name":"GY-Music_0.10.79_x64-setup.exe","url":"https://github.com/x/y/releases/download/v0.10.79/a.exe"}
			]
		}`))
	}))
	defer srv.Close()

	t.Setenv("UPDATE_MANIFEST_URL", srv.URL)
	resetUpdateCache()
	a := &App{}

	// 安卓：清单里没有安卓包 → 按发布表回显它自己那一版，不提示
	androidWant := platformLatest["android"]
	android := a.buildUpdateInfoFor(context.Background(), androidWant, "android")
	if android.HasUpdate {
		t.Fatalf("安卓 %s 不该被提示升级到 %q", androidWant, android.Latest)
	}
	if android.Latest != androidWant {
		t.Fatalf("安卓 latest 应回显自己的版本，得到 %q", android.Latest)
	}

	// 电脑端：按发布表提示自己那一版
	winWant := platformLatest["windows"]
	win := a.buildUpdateInfoFor(context.Background(), "0.10.78", "windows")
	if !win.HasUpdate {
		t.Fatal("电脑端 0.10.78 应该看到 " + winWant + " 的更新")
	}
	if win.Latest != winWant {
		t.Fatalf("电脑端 latest 应为 %s，得到 %q", winWant, win.Latest)
	}

	// 电脑端已经是最新：不该再提示
	win2 := a.buildUpdateInfoFor(context.Background(), winWant, "windows")
	if win2.HasUpdate {
		t.Fatal("电脑端 " + winWant + " 不该再提示更新")
	}
}

// 清单里只有电脑端的包时，还停在旧版的安卓必须能拿到"为安卓发布的那一版"。
//
// 线上真实故障：手机 0.10.76，服务端拿 latest.json 的全局 0.10.79 去比，
// 直接跨过 0.10.78 报 79；而 79 根本没打过安卓包，用户看到 0 B、点下载报网络错误。
// 反过来，如果把"清单里没安卓资产"当成"安卓没发版"，76 又永远升不到 78。
func TestUpdateCheckAndroidGetsItsOwnVersion(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{
			"version": "0.10.79",
			"channel": "stable",
			"notes": "电脑端歌词补全",
			"assets": [
				{"platform":"windows","arch":"x64","name":"GY-Music_0.10.79_x64-setup.exe","url":"https://github.com/x/y/releases/download/v0.10.79/a.exe"}
			]
		}`))
	}))
	defer srv.Close()

	t.Setenv("UPDATE_MANIFEST_URL", srv.URL)
	resetUpdateCache()
	a := &App{}

	wantAndroid := platformLatest["android"]
	info := a.buildUpdateInfoFor(context.Background(), "0.10.76", "android")
	if info.Latest != wantAndroid {
		t.Fatalf("0.10.76 应被告知升到 %s，得到 %q", wantAndroid, info.Latest)
	}
	if !info.HasUpdate {
		t.Fatal("0.10.76 应该收到安卓最新版的更新")
	}
	as := androidAsset(info.Assets)
	if as == nil {
		t.Fatal("清单里没有安卓资产时应补一条，否则客户端没有下载地址")
	}
	if !strings.Contains(as.Name, wantAndroid) {
		t.Fatalf("下发的安卓包必须是 %s 的，得到 %q", wantAndroid, as.Name)
	}
	// 说明必须换成安卓自己那一版，不能把电脑端 79 的歌词说明塞给手机
	if strings.Contains(info.Notes, "lrclib") || !strings.Contains(info.Notes, "安卓端 "+wantAndroid) {
		t.Fatalf("安卓应看到自己那一版的说明，而不是电脑端的：%q", info.Notes)
	}

	// 鸿蒙同理：清单里没有 harmony 资产，也要按表提示它自己那一版
	hmWant := platformLatest["harmony"]
	hm := a.buildUpdateInfoFor(context.Background(), "0.10.76", "harmony")
	if !hm.HasUpdate || hm.Latest != hmWant {
		t.Fatalf("鸿蒙 0.10.76 应提示 %s，得到 %q hasUpdate=%v", hmWant, hm.Latest, hm.HasUpdate)
	}

	// 电脑端不受影响
	winWant := platformLatest["windows"]
	win := a.buildUpdateInfoFor(context.Background(), "0.10.77", "windows")
	if !win.HasUpdate || win.Latest != winWant {
		t.Fatalf("电脑端 0.10.77 应提示 %s，得到 %q", winWant, win.Latest)
	}
}

// 清单里还留着错版本的安卓资产时，不能让它顶掉"安卓该升的那一版"。
// 线上出现过：提示 0.10.78，资产地址却指向 0.10.79 的包。
func TestUpdateCheckDropsStaleAndroidAsset(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{
			"version": "0.10.79",
			"channel": "stable",
			"assets": [
				{"platform":"android","arch":"arm64-v8a","name":"gy-music-0.10.79.apk","url":"https://github.com/x/y/releases/download/v0.10.79/gy-music-0.10.79.apk","size":0},
				{"platform":"windows","arch":"x64","name":"GY-Music_0.10.79_x64-setup.exe","url":"https://github.com/x/y/releases/download/v0.10.79/a.exe"}
			]
		}`))
	}))
	defer srv.Close()

	t.Setenv("UPDATE_MANIFEST_URL", srv.URL)
	resetUpdateCache()
	a := &App{}

	wantAndroid := platformLatest["android"]
	info := a.buildUpdateInfoFor(context.Background(), "0.10.76", "android")
	if info.Latest != wantAndroid {
		t.Fatalf("安卓应升到 %s，得到 %q", wantAndroid, info.Latest)
	}
	as := androidAsset(info.Assets)
	if as == nil {
		t.Fatalf("应补出 %s 的安卓资产", wantAndroid)
	}
	if !strings.Contains(as.Name, wantAndroid) || strings.Contains(as.Name, "0.10.78") {
		t.Fatalf("安卓资产仍是错版本：name=%q url=%q", as.Name, as.URL)
	}
	// 电脑端资产不受影响
	if win := platformAssetIn(info.Assets, "windows"); win == nil {
		t.Fatal("不该误删电脑端资产")
	}
}
