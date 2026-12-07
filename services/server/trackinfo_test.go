package main

import "testing"

func TestAvgBitrate(t *testing.T) {
	// 9.3MB / 3:59 ≈ 320kbps
	if got := avgBitrate(9_300_000, 239_000); got < 300 || got > 320 {
		t.Fatalf("码率估算偏差太大: %d", got)
	}
	if avgBitrate(0, 1000) != 0 || avgBitrate(1000, 0) != 0 {
		t.Fatal("缺参数时应返回 0，不能算出离谱数字")
	}
}

func TestQualityPrefRate(t *testing.T) {
	list := []string{"KW_MP3_128", "KW_MP3_320", "KW_FLAC_2000"}
	cases := []struct{ pref, want string }{
		{"standard", "KW_MP3_128"},
		{"high", "KW_MP3_320"},
		{"lossless", "KW_FLAC_2000"},
		{"auto", "KW_FLAC_2000"},
	}
	for _, c := range cases {
		if got := qualityPrefRate(c.pref, list, "kw"); got != c.want {
			t.Fatalf("%s → %s，期望 %s", c.pref, got, c.want)
		}
	}
	// 没有候选列表（榜单条目）时给音源默认枚举，保证直链请求有码率可填
	if got := qualityPrefRate("high", nil, "kw"); got != "kw_MP3_320" {
		t.Fatalf("无候选时的默认值不对: %s", got)
	}
}
