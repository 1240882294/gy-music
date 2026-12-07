package main

import (
	"os"
	"path/filepath"
	"testing"
)

// countAudio 要跳过群晖的 @eaDir、隐藏目录，也不该把封面图算成歌。
func TestCountAudio(t *testing.T) {
	root := t.TempDir()

	must := func(p string, n int) {
		full := filepath.Join(root, p)
		if err := os.MkdirAll(filepath.Dir(full), 0o755); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(full, make([]byte, n), 0o644); err != nil {
			t.Fatal(err)
		}
	}

	must("周杰伦/范特西/01 - 简单爱.flac", 100)
	must("周杰伦/范特西/02 - 爸我回来了.mp3", 200)
	must("周杰伦/范特西/cover.jpg", 50)     // 封面不算
	must("@eaDir/01 - 简单爱.flac", 100) // 群晖缩略图目录要跳过
	must(".hidden/x.mp3", 100)        // 隐藏目录跳过
	must("散装.wav", 300)

	files, bytes := countAudio(root)
	if files != 3 {
		t.Fatalf("文件数应为 3，实际 %d", files)
	}
	if bytes != 600 {
		t.Fatalf("字节数应为 600，实际 %d", bytes)
	}
}

func TestSkipDir(t *testing.T) {
	for _, name := range []string{"@eaDir", "#recycle", ".hidden", ".Trash"} {
		if !skipDir(name) {
			t.Errorf("%q 应该跳过", name)
		}
	}
	for _, name := range []string{"周杰伦", "Library", "SQMusic", "LyraNest"} {
		if skipDir(name) {
			t.Errorf("%q 不该跳过", name)
		}
	}
}
