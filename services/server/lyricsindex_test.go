package main

import "testing"

func TestNormName(t *testing.T) {
	cases := map[string]string{
		"周杰伦 - 稻香":    "周杰伦稻香",
		"周杰伦-稻香.lrc":  "周杰伦稻香lrc",
		"稻香 (Live)":   "稻香live",
		"ＡＢＣ　１２３":     "abc123",
	}
	for in, want := range cases {
		if got := normName(in); got != want {
			t.Errorf("normName(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestStripGroups(t *testing.T) {
	cases := map[string]string{
		"稻香 (Live)":                "稻香",
		"神奇伙伴-(浙江卫视《神奇伙伴》主题曲)": "神奇伙伴-",
		"【测试】歌名":                  "【测试】歌名",
		"歌名（电视剧《X》片尾曲）":          "歌名",
	}
	for in, want := range cases {
		if got := stripGroups(in); got != want {
			t.Errorf("stripGroups(%q) = %q, want %q", in, got, want)
		}
	}
}

// 歌词文件和音频分开放时，要能靠「歌手 - 歌名」或纯歌名命中。
func TestLrcKeysCrossDirectory(t *testing.T) {
	keys := map[string]bool{}
	for _, k := range lrcKeys("/music/Lyrics/周杰伦 - 稻香.lrc") {
		keys[k] = true
	}
	for _, want := range []string{"周杰伦稻香", "稻香"} {
		if !keys[want] {
			t.Errorf("缺少键 %q，实际 %v", want, keys)
		}
	}

	keys = map[string]bool{}
	for _, k := range lrcKeys("/music/Lyrics/01 稻香.lrc") {
		keys[k] = true
	}
	if !keys["稻香"] {
		t.Errorf("序号前缀没去掉，实际 %v", keys)
	}
}

func TestTrackKeysHitLrc(t *testing.T) {
	want := map[string]bool{}
	for _, k := range lrcKeys("/music/Lyrics/周杰伦 - 稻香.lrc") {
		want[k] = true
	}
	for _, k := range trackKeys("稻香", "周杰伦", "/music/Library/周杰伦/叶惠美/01 稻香.flac") {
		if want[k] {
			return
		}
	}
	t.Fatal("曲目标题没有命中跨目录的歌词文件")
}
