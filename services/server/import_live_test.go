package main

import (
	"context"
	"os"
	"testing"
)

// 外部歌单解析的联网测试。默认跳过，避免 CI 依赖外网。
//
//	LIVE_IMPORT=1 LIVE_URL="https://music.163.com/#/playlist?id=3778678" \
//	  go test -run TestLiveImport -v
//
// 四个平台的页面结构会变，这条测试是"上游改版了"最早的一处报警。
func TestLiveImport(t *testing.T) {
	if os.Getenv("LIVE_IMPORT") == "" {
		t.Skip("set LIVE_IMPORT=1 to hit real endpoints")
	}
	link := os.Getenv("LIVE_URL")
	if link == "" {
		t.Fatal("LIVE_URL required")
	}
	a := &App{}
	pl, err := a.resolveExtPlaylist(context.Background(), link)
	if err != nil {
		t.Fatalf("resolve: %v", err)
	}
	t.Logf("platform=%s name=%q cover=%q tracks=%d", pl.Platform, pl.Name, pl.Cover, len(pl.Tracks))
	for i, tr := range pl.Tracks {
		if i >= 3 {
			break
		}
		t.Logf("  %s | %s | %s | %dms | %s", tr.Source, tr.Title, tr.Artist, tr.DurationMs, tr.Cover)
	}
	if len(pl.Tracks) == 0 {
		t.Fatal("no tracks")
	}
	if pl.Tracks[0].Source == "" || pl.Tracks[0].SongID == "" || pl.Tracks[0].Title == "" {
		t.Fatalf("bad first track: %+v", pl.Tracks[0])
	}
}
