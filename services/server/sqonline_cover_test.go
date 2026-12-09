package main

import "testing"

func TestBestCoverMatch(t *testing.T) {
	items := []OnlineSong{
		{Title: "偏爱 (Live)", Artist: "张芸京", Cover: "https://x/live.jpg"},
		{Title: "偏爱", Artist: "别人的翻唱", Cover: "https://x/other.jpg"},
		{Title: "偏爱", Artist: "张芸京", Cover: "https://x/right.jpg"},
	}
	if got := bestCoverMatch(items, "偏爱", "张芸京"); got != "https://x/right.jpg" {
		t.Fatalf("同歌名时应优先歌手也对上的那条，got %q", got)
	}

	// 歌手对不上时退而求其次，仍比没有封面强
	if got := bestCoverMatch(items[:2], "偏爱", "张芸京"); got != "https://x/other.jpg" {
		t.Fatalf("没有歌手匹配时应退回同名第一条，got %q", got)
	}

	// 歌名不一致的一律不用，免得贴错专辑图
	if got := bestCoverMatch(items, "偏爱你", "张芸京"); got != "" {
		t.Fatalf("歌名不同不该返回封面，got %q", got)
	}
}

func TestCoverOfMap(t *testing.T) {
	cases := []map[string]any{
		{"pic": "https://a/1.jpg"},
		{"cover": "https://a/2.jpg"},
		{"albumPic": "https://a/3.jpg"},
		{"picUrl": "https://a/4.jpg"},
	}
	for _, m := range cases {
		if got := coverOfMap(m); got == "" {
			t.Fatalf("字段 %v 没取到封面", m)
		}
	}
	if got := coverOfMap(map[string]any{"name": "x"}); got != "" {
		t.Fatalf("没有图片字段时应返回空串，got %q", got)
	}
}
