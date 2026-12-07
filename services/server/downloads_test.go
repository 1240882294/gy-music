package main

import (
	"encoding/json"
	"testing"

	"golang.org/x/text/encoding/simplifiedchinese"
)

func TestParseLRC(t *testing.T) {
	src := `[ti:测试]
[ar:歌手]
[offset:-100]
[00:12.34]第一行
[00:15.00][01:20.50]副歌
[00:18]没有毫秒
`
	lines := parseLRC(src)
	if len(lines) != 4 {
		t.Fatalf("got %d lines, want 4: %+v", len(lines), lines)
	}
	// [offset:-100] 表示整体延后 100ms，即显示时间 = 标签时间 + 100
	want := []struct {
		ms   int
		text string
	}{
		{12340 + 100, "第一行"},
		{15000 + 100, "副歌"},
		{18000 + 100, "没有毫秒"},
		{80500 + 100, "副歌"},
	}
	for i, w := range want {
		if lines[i].TimeMS != w.ms || lines[i].Text != w.text {
			t.Errorf("line %d = (%d,%q), want (%d,%q)", i, lines[i].TimeMS, lines[i].Text, w.ms, w.text)
		}
	}
}

func TestParseLRCTextOnly(t *testing.T) {
	lines := parseLRC("第一句\n第二句\n\n第三句")
	if len(lines) != 3 {
		t.Fatalf("got %d, want 3", len(lines))
	}
	for _, l := range lines {
		if l.TimeMS != -1 {
			t.Errorf("纯文本歌词不该有时间轴: %+v", l)
		}
	}
}

func TestDecodeLyricTextGBK(t *testing.T) {
	gbk, err := simplifiedchinese.GBK.NewEncoder().String("夜空中最亮的星")
	if err != nil {
		t.Fatal(err)
	}
	if got := decodeLyricText([]byte(gbk)); got != "夜空中最亮的星" {
		t.Errorf("gbk decode = %q", got)
	}
	if got := decodeLyricText([]byte("\ufeff晴天")); got != "晴天" {
		t.Errorf("bom strip = %q", got)
	}
}

func TestParseSQTasks(t *testing.T) {
	// 按 SQMusic v3 的 DownloadInfo 实体结构构造：data.records[downloadStatus...]
	raw := []byte(`{"code":200,"data":{"current":1,"pages":1,"records":[
		{"id":1,"downloadGid":"g1","downloadMusicname":"我欲成仙","downloadArtistname":"刘欢",
		 "downloadAlbumname":"直接影响","downloadBrType":"kw_flac_2000,kw_mp3_320",
		 "downloadStatus":"success","downloadMsg":"","downloadFile":"/music/刘欢/我欲成仙.flac",
		 "downloadPlugName":"kw","downloadUpdateTime":"2026-12-07 08:00:00"},
		{"id":2,"downloadMusicname":"坏文件","downloadStatus":"error","downloadMsg":"音源返回 404"},
		{"id":3,"downloadMusicname":"第一首","downloadStatus":"loading"},
		{"id":4,"downloadMusicname":"排队中","downloadStatus":"waiting"}
	]}}`)

	items, sum, note := parseSQTasks(raw)
	if note != "" {
		t.Fatalf("note = %q", note)
	}
	if len(items) != 4 || sum.Total != 4 {
		t.Fatalf("items=%d sum=%+v", len(items), sum)
	}
	if sum.Success != 1 || sum.Failed != 1 || sum.Running != 1 || sum.Waiting != 1 {
		t.Errorf("summary = %+v", sum)
	}
	if !items[0].OK || items[0].Quality != "FLAC 2000kbps" || items[0].Artist != "刘欢" {
		t.Errorf("task0 = %+v", items[0])
	}
	if !items[1].Failed || items[1].Message != "音源返回 404" {
		t.Errorf("task1 = %+v", items[1])
	}
	if items[1].StatusText != "失败" || items[2].StatusText != "下载中" {
		t.Errorf("status text wrong: %+v", items)
	}
}

func TestParseSQTasksFileFallback(t *testing.T) {
	// 老版本没有 downloadMusicname，只有 downloadFile「歌名 - 歌手」
	raw := []byte(`{"records":[{"id":9,"downloadFile":"晴天 - 周杰伦.flac","downloadStatus":"success"}]}`)
	items, _, _ := parseSQTasks(raw)
	if len(items) != 1 || items[0].Title != "晴天" || items[0].Artist != "周杰伦" {
		t.Fatalf("fallback = %+v", items)
	}
}

func TestParseSQTasksEmpty(t *testing.T) {
	items, sum, note := parseSQTasks([]byte(`{"code":200,"data":{"records":[]}}`))
	if len(items) != 0 || sum.Total != 0 {
		t.Errorf("items=%v sum=%+v", items, sum)
	}
	if note != "" {
		t.Errorf("空列表不该报错: %q", note)
	}

	_, _, note = parseSQTasks([]byte(`{"code":500,"message":"boom"}`))
	if note == "" {
		t.Error("拿不到 records 时应给出说明")
	}
	if _, err := json.Marshal(DownloadSummary{}); err != nil {
		t.Fatal(err)
	}
}

func TestPrettyQuality(t *testing.T) {
	cases := map[string]string{
		"kw_flac_2000,kw_mp3_320": "FLAC 2000kbps",
		"kw_mp3_128":              "MP3 128kbps",
		"flac":                    "FLAC",
		"":                        "",
		"2000,320,128":            "2000,320,128",
	}
	for in, want := range cases {
		if got := prettyQuality(in); got != want {
			t.Errorf("prettyQuality(%q) = %q, want %q", in, got, want)
		}
	}
}
