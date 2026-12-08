package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
)

// 预取是「下载不动」的核心修复：服务端必须真能把包落到本机，
// 并且校验不符时不能留下坏文件。这里用 httptest 模拟 GitHub，
// 顺便把镜像前缀指向同一个服务器（先 404，触发回落）。
func TestPrefetchAPK(t *testing.T) {
	dir := t.TempDir()
	t.Setenv("UPDATE_APK_DIR", dir)

	payload := bytes.Repeat([]byte("gy-music-apk-payload"), 4096)
	sum := sha256.Sum256(payload)

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/apk/gy-music-0.10.20.apk" {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Length", itoa(len(payload)))
		_, _ = w.Write(payload)
	}))
	defer srv.Close()

	// 镜像前缀故意给个 404 路径：应当自动回落到原始地址
	t.Setenv("UPDATE_MIRRORS", srv.URL+"/mirror/")

	a := &App{}
	a.prefetchAPK("0.10.20", srv.URL+"/apk/gy-music-0.10.20.apk", hex.EncodeToString(sum[:]), int64(len(payload)))

	dest := filepath.Join(dir, "gy-music-0.10.20.apk")
	st, err := os.Stat(dest)
	if err != nil {
		t.Fatalf("安装包没有落盘：%v", err)
	}
	if st.Size() != int64(len(payload)) {
		t.Fatalf("大小不对：%d != %d", st.Size(), len(payload))
	}
	if _, err := os.Stat(dest + ".part"); !os.IsNotExist(err) {
		t.Fatalf("临时文件没清掉")
	}
	apk, ok := localAPK("0.10.20")
	if !ok || apk.Size != int64(len(payload)) {
		t.Fatalf("localAPK 没能识别新包：%+v ok=%v", apk, ok)
	}
}

// 校验值不对时必须丢弃，不能把坏包留在盘上让客户端反复装失败。
func TestPrefetchAPKRejectsBadChecksum(t *testing.T) {
	dir := t.TempDir()
	t.Setenv("UPDATE_APK_DIR", dir)

	payload := bytes.Repeat([]byte("x"), 2048)
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write(payload)
	}))
	defer srv.Close()

	t.Setenv("UPDATE_MIRRORS", srv.URL+"/mirror/")

	a := &App{}
	a.prefetchAPK("0.10.21", srv.URL+"/gy-music-0.10.21.apk", "deadbeef", int64(len(payload)))

	if _, err := os.Stat(filepath.Join(dir, "gy-music-0.10.21.apk")); !os.IsNotExist(err) {
		t.Fatalf("校验失败的包不该留下")
	}
	if _, err := os.Stat(filepath.Join(dir, "gy-music-0.10.21.apk.part")); !os.IsNotExist(err) {
		t.Fatalf("临时文件没清掉")
	}
}

func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	var b []byte
	for n > 0 {
		b = append([]byte{byte('0' + n%10)}, b...)
		n /= 10
	}
	return string(b)
}
