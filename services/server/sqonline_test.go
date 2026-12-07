package main

import (
	"strings"
	"testing"
)

// 上游 searchSong 的真实形状：AjaxResult 包一层 data，records 里是 PlugSearchMusicResult。
const onlineSearchSample = `{
  "code": 200,
  "msg": "success",
  "data": {
    "searchTotal": 360,
    "records": [
      {
        "id": "228908",
        "name": "晴天",
        "artistName": ["周杰伦"],
        "albumName": "叶惠美",
        "duration": "269000",
        "pic": "https://img.example.com/a.jpg",
        "plugName": "kw",
        "brTypes": ["KW_MP3_128", "KW_MP3_320", "KW_FLAC_2000"]
      },
      {
        "id": "999",
        "name": "晴天（深情版）",
        "artistName": [{"name": "Lucky小爱"}],
        "duration": 0,
        "brTypes": ["KW_MP3_128"]
      }
    ]
  }
}`

func TestParseOnlineSongs(t *testing.T) {
	items, total, note := parseOnlineSongs([]byte(onlineSearchSample), "kw")
	if note != "" {
		t.Fatalf("不该有错误: %s", note)
	}
	if total != 360 {
		t.Fatalf("total = %d, want 360", total)
	}
	if len(items) != 2 {
		t.Fatalf("items = %d, want 2", len(items))
	}

	first := items[0]
	if first.Title != "晴天" || first.Artist != "周杰伦" {
		t.Fatalf("解析错: %+v", first)
	}
	// 默认码率应该是 2000 的 FLAC，不是列表里第一个 128
	if first.Quality != "KW_FLAC_2000" {
		t.Fatalf("quality = %s, want KW_FLAC_2000", first.Quality)
	}
	if first.DurationMs != 269000 {
		t.Fatalf("duration = %d", first.DurationMs)
	}

	// 歌手字段被序列化成对象数组时也要认
	if items[1].Artist != "Lucky小爱" {
		t.Fatalf("对象形式歌手解析失败: %+v", items[1])
	}
}

func TestParseOnlineSongsUpstreamError(t *testing.T) {
	raw := `{"code":500,"msg":"未登录","data":null}`
	items, _, note := parseOnlineSongs([]byte(raw), "kw")
	if len(items) != 0 {
		t.Fatalf("出错时不该返回条目")
	}
	if note != "未登录" {
		t.Fatalf("note = %q, want 未登录", note)
	}
}

func TestPickQuality(t *testing.T) {
	cases := []struct {
		in   []string
		want string
	}{
		{[]string{"KW_MP3_128", "KW_MP3_320", "KW_FLAC_2000"}, "KW_FLAC_2000"},
		{[]string{"QQ_MP3_320", "QQ_MP3_128"}, "QQ_MP3_320"},
		{[]string{"NETEASE_MP3_128"}, "NETEASE_MP3_128"},
		{nil, ""},
	}
	for _, c := range cases {
		if got := pickQuality(c.in); got != c.want {
			t.Fatalf("pickQuality(%v) = %q, want %q", c.in, got, c.want)
		}
	}
}

func TestSplitArtists(t *testing.T) {
	got := splitArtists("周杰伦 / 费玉清")
	if len(got) != 2 || got[0] != "周杰伦" || got[1] != "费玉清" {
		t.Fatalf("splitArtists = %v", got)
	}
	if got := splitArtists(""); got != nil {
		t.Fatalf("空歌手应为 nil, got %v", got)
	}
}

func TestBrTypesOfAlwaysNonEmpty(t *testing.T) {
	// 上游硬性要求 brTypes 非空，只给 brType 会抛「未找到可供下载的bit」
	got := brTypesOf("KW_FLAC_2000", nil)
	if len(got) != 1 || got[0] != "KW_FLAC_2000" {
		t.Fatalf("brTypesOf = %v", got)
	}
}

func TestQualityScore(t *testing.T) {
	if qualityScore("KW_FLAC_2000") != 2000 {
		t.Fatalf("score 解析失败")
	}
	if qualityScore("flac") != 0 {
		t.Fatalf("非枚举名应为 0")
	}
	if !strings.Contains(pickQuality([]string{"A_1", "B_9"}), "B") {
		t.Fatalf("应取数字大的")
	}
}
