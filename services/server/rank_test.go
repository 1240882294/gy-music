package main

import (
	"encoding/json"
	"os"
	"testing"
)

// 酷我榜单里 song_duration 是秒，而且有时候是字符串、有时候是数字。
// 字段取错会得到 24 秒这种离谱时长，播放页进度条一开场就满格。
func TestParseRankBody(t *testing.T) {
	raw, err := os.ReadFile("testdata/rank_sample.json")
	if err != nil {
		t.Skip("没有样例文件")
	}
	c, err := parseRankBody(raw)
	if err != nil {
		t.Fatal(err)
	}
	if c.Name != "酷我热歌榜" || c.Pub != "2026-12-07" {
		t.Fatalf("榜单标题/日期不对: %q %q", c.Name, c.Pub)
	}
	if len(c.Items) != 2 {
		t.Fatalf("歌曲数不对: %d", len(c.Items))
	}
	first := c.Items[0]
	if first.ID != "668801544" || first.Title == "" || first.Source != "kw" {
		t.Fatalf("首条字段不对: %+v", first)
	}
	if first.DurationMs != 189000 {
		t.Fatalf("时长换算错: %d", first.DurationMs)
	}
	if c.Items[1].DurationMs != 215000 {
		// 数字型 song_duration
		t.Fatalf("数字型时长换算错: %d", c.Items[1].DurationMs)
	}
	if b, _ := json.Marshal(c.Items[0]); len(b) == 0 {
		t.Fatal("序列化失败")
	}
}

// QQ 的 songId 是数字，酷狗的 duration 有时是字符串有时是数字，
// 两家的歌手字段名也不一样（singerName / authors[].author_name）。
// 这三处是最容易在换接口版本时悄悄变空的地方，单独盯一下。
func TestParseQQRankBody(t *testing.T) {
	raw := []byte(`{
	  "code":0,
	  "req":{"code":0,"data":{"data":{
	    "title":"热歌榜","period":"2026-12-07",
	    "song":[
	      {"rank":1,"songId":764256,"title":"一眼万年","singerName":"林俊杰",
	       "cover":"https://y.gtimg.cn/music/photo_new/T002R300x300M000000TuW8h0AH2n4_3.jpg"},
	      {"rank":2,"songId":"101834242","title":"恋爱的条件","singerName":"BESTie"}
	    ]}}}}
	`)
	s, err := parseQQRankBody(raw)
	if err != nil {
		t.Fatal(err)
	}
	if s.Name != "热歌榜" || s.Pub != "2026-12-07" {
		t.Fatalf("标题/日期不对: %q %q", s.Name, s.Pub)
	}
	if len(s.Items) != 2 {
		t.Fatalf("歌曲数不对: %d", len(s.Items))
	}
	if s.Items[0].ID != "764256" || s.Items[0].Source != "qq" {
		t.Fatalf("数字型 songId 没转成字符串: %+v", s.Items[0])
	}
	if s.Items[1].ID != "101834242" {
		t.Fatalf("字符串型 songId 解析错: %+v", s.Items[1])
	}
	if s.Items[0].Cover == "" || s.Items[0].Artist != "林俊杰" {
		t.Fatalf("封面/歌手丢了: %+v", s.Items[0])
	}
}

func TestParseKGRankBody(t *testing.T) {
	raw := []byte(`{
	  "status":1,
	  "data":{"total":500,"info":[
	    {"hash":"FB6C0A7EC637ECFA8438A4B4475F0170","songname":"白日梦醒",
	     "duration":211,"rank_id_publish_date":"2026-12-07 08:30:01",
	     "authors":[{"author_name":"周太初"}]},
	    {"hash":"AAAA","songname":"第二首","duration":"180",
	     "authors":[{"author_name":"甲"},{"author_name":"乙"}]}
	  ]}}
	`)
	s, err := parseKGRankBody(raw)
	if err != nil {
		t.Fatal(err)
	}
	if s.Pub != "2026-12-07" {
		t.Fatalf("发布日期没截到天: %q", s.Pub)
	}
	if len(s.Items) != 2 {
		t.Fatalf("歌曲数不对: %d", len(s.Items))
	}
	if s.Items[0].DurationMs != 211000 || s.Items[0].ID != "FB6C0A7EC637ECFA8438A4B4475F0170" {
		t.Fatalf("首条字段不对: %+v", s.Items[0])
	}
	if s.Items[1].DurationMs != 180000 {
		t.Fatalf("字符串型时长换算错: %d", s.Items[1].DurationMs)
	}
	if s.Items[1].Artist != "甲 / 乙" {
		t.Fatalf("多歌手拼接错: %q", s.Items[1].Artist)
	}
}

// 老客户端只传裸编号，必须还能落到酷我，不能 400 也不能回落到第一项之外。
func TestNormalizeBang(t *testing.T) {
	cases := map[string]string{
		"":        "kw:16",
		"16":      "kw:16",
		"kw:17":   "kw:17",
		"qq:26":   "qq:26",
		"kg:8888": "kg:8888",
	}
	for in, want := range cases {
		if got := normalizeBang(in); got != want {
			t.Fatalf("normalizeBang(%q)=%q, 期望 %q", in, got, want)
		}
	}
	if b, ok := rankBoardByID("93"); !ok || b.BID != "93" || b.Platform != "kw" {
		t.Fatalf("裸编号应落到酷我: %+v %v", b, ok)
	}
	if _, ok := rankBoardByID("qq:26"); !ok {
		t.Fatal("qq:26 应该在列表里")
	}
}
