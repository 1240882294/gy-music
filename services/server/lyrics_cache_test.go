package main

import (
	"net/http/httptest"
	"strings"
	"testing"
)

// 榜单补封面靠标题松比对，错了会贴错图，比不贴更糟。
func TestSameSong(t *testing.T) {
	cases := []struct {
		a, b string
		want bool
	}{
		{"黄昏", "黄昏", true},
		{"黄昏 (Live)", "黄昏", true},
		{"叹云兮 (电视剧《芸汐传》片尾曲)", "叹云兮", true},
		{"【抖音热歌】晴天", "晴天", true},
		{"晴天", "晴天 - 周杰伦", true},
		{"黄昏", "黄昏里", true}, // 包含即认，宁可放过也别错杀：封面只是视觉
		{"晴天", "雨天", false},
		{"(纯音乐)", "", false},
	}
	for _, c := range cases {
		if got := sameSong(c.a, c.b); got != c.want {
			t.Errorf("sameSong(%q, %q) = %v, want %v", c.a, c.b, got, c.want)
		}
	}
}

// LRC 导出给「把词存到本地」用，时间轴格式错一位就整首对不上。
func TestWriteLRC(t *testing.T) {
	w := httptest.NewRecorder()
	writeLRC(w, []LyricLine{
		{TimeMS: 0, Text: "第一句"},
		{TimeMS: 65432, Text: "第二句"},
		{TimeMS: -1, Text: "没有时间轴的一行"},
	})
	body := w.Body.String()
	for _, want := range []string{"[00:00.00]第一句", "[01:05.43]第二句", "\n没有时间轴的一行"} {
		if !strings.Contains(body, want) {
			t.Errorf("LRC 里缺少 %q，实际:\n%s", want, body)
		}
	}
}
