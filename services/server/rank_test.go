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
	if c.title != "酷我热歌榜" || c.pub != "2026-12-07" {
		t.Fatalf("榜单标题/日期不对: %q %q", c.title, c.pub)
	}
	if len(c.items) != 2 {
		t.Fatalf("歌曲数不对: %d", len(c.items))
	}
	first := c.items[0]
	if first.ID != "668801544" || first.Title == "" || first.Source != "kw" {
		t.Fatalf("首条字段不对: %+v", first)
	}
	if first.DurationMs != 189000 {
		t.Fatalf("时长换算错: %d", first.DurationMs)
	}
	if c.items[1].DurationMs != 215000 {
		// 数字型 song_duration
		t.Fatalf("数字型时长换算错: %d", c.items[1].DurationMs)
	}
	if b, _ := json.Marshal(c.items[0]); len(b) == 0 {
		t.Fatal("序列化失败")
	}
}
