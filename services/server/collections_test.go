package main

import (
	"testing"
	"time"
)

func ids(list []Track) []int64 {
	out := make([]int64, len(list))
	for i, t := range list {
		out[i] = t.ID
	}
	return out
}

func sampleCandidates() []Track {
	return []Track{
		{ID: 1, Title: "A1", Artist: "林羲燚", Genre: "民谣", Album: "山不说话"},
		{ID: 2, Title: "A2", Artist: "林羲燚", Genre: "民谣", Album: "山不说话"},
		{ID: 3, Title: "B1", Artist: "张韶涵", Genre: "流行", Album: "有形的翅膀"},
		{ID: 4, Title: "C1", Artist: "陌生人", Genre: "摇滚", Album: "别的"},
		{ID: 5, Title: "D1", Artist: "测试歌手", Genre: "电子", Album: "夜航"},
	}
}

func TestRankTracksPrefersFavoriteArtist(t *testing.T) {
	p := preference{
		artists: map[string]float64{"林羲燚": 8},
		genres:  map[string]float64{"民谣": 4},
		albums:  map[string]float64{},
		recent:  map[int64]time.Time{},
	}
	got := ids(rankTracks(sampleCandidates(), p, "2026-12-07|admin", time.Now(), 2))
	if len(got) != 2 {
		t.Fatalf("期望 2 首，实际 %d", len(got))
	}
	for _, id := range got {
		if id != 1 && id != 2 {
			t.Fatalf("同歌手优先失效，返回 %v", got)
		}
	}
}

func TestRankTracksPushesRecentlyPlayedToBottom(t *testing.T) {
	now := time.Now()
	p := preference{
		artists: map[string]float64{"林羲燚": 8},
		genres:  map[string]float64{"民谣": 4},
		albums:  map[string]float64{},
		// 刚听完的一首，即使是最爱歌手也不该立刻再推
		recent: map[int64]time.Time{1: now.Add(-time.Minute)},
	}
	got := ids(rankTracks(sampleCandidates(), p, "2026-12-07|admin", now, 5))
	if got[len(got)-1] != 1 {
		t.Fatalf("刚播放的曲目没有沉底：%v", got)
	}
}

func TestRankTracksDeterministicPerDay(t *testing.T) {
	p := preference{
		artists: map[string]float64{},
		genres:  map[string]float64{},
		albums:  map[string]float64{},
		recent:  map[int64]time.Time{},
	}
	now := time.Now()
	a := ids(rankTracks(sampleCandidates(), p, "2026-12-07|admin", now, 5))
	b := ids(rankTracks(sampleCandidates(), p, "2026-12-07|admin", now, 5))
	for i := range a {
		if a[i] != b[i] {
			t.Fatalf("同一天两次结果不一致：%v vs %v", a, b)
		}
	}

	// 换一天应当大概率换序；用固定样本断言具体不同，防止 seed 没接上
	c := ids(rankTracks(sampleCandidates(), p, "2026-12-08|admin", now, 5))
	same := true
	for i := range a {
		if a[i] != c[i] {
			same = false
			break
		}
	}
	if same {
		t.Fatalf("跨天顺序没有变化，日期种子可能没生效")
	}
}

func TestRankTracksEmptyPreferenceStillReturns(t *testing.T) {
	p := preference{
		artists: map[string]float64{},
		genres:  map[string]float64{},
		albums:  map[string]float64{},
		recent:  map[int64]time.Time{},
	}
	got := rankTracks(sampleCandidates(), p, "seed", time.Now(), 3)
	if len(got) != 3 {
		t.Fatalf("空偏好也应返回 3 首，实际 %d", len(got))
	}
}

func TestRankTracksLimit(t *testing.T) {
	p := preference{recent: map[int64]time.Time{}}
	got := rankTracks(sampleCandidates(), p, "seed", time.Now(), 100)
	if len(got) != 5 {
		t.Fatalf("limit 大于候选数时应全返回，实际 %d", len(got))
	}
}
