package main

import (
	"encoding/json"
	"testing"
)

func TestExtractShareURL(t *testing.T) {
	cases := []struct{ in, want string }{
		{"分享歌单《夜曲》 https://y.qq.com/n/ryqq/playlist/7707261125 （来自QQ音乐）",
			"https://y.qq.com/n/ryqq/playlist/7707261125"},
		{"【酷狗】https://www.kugou.com/yy/special/single/9180602.html，快来听",
			"https://www.kugou.com/yy/special/single/9180602.html"},
		{"https://music.163.com/#/playlist?id=3778678", "https://music.163.com/#/playlist?id=3778678"},
		{"没有链接的一段话", ""},
	}
	for _, c := range cases {
		if got := extractShareURL(c.in); got != c.want {
			t.Errorf("extractShareURL(%q) = %q, want %q", c.in, got, c.want)
		}
	}
}

func TestDetectExtPlatform(t *testing.T) {
	cases := []struct{ link, src, id string }{
		{"https://y.qq.com/n/ryqq/playlist/7707261125", "qq", "7707261125"},
		{"https://y.qq.com/n/yqq/playlist/123", "qq", "123"},
		{"https://i.y.qq.com/n2/m/share/details/taoge.html?id=456&hosteuin=abc", "qq", "456"},
		// 手机端「分享 → 复制链接」短链 302 之后的真实地址
		{"https://i2.y.qq.com/n3/other/pages/details/playlist.html?ADTAG=cbshare&appshare=ohqm&id=5172926506&openinqqmusic=1", "qq", "5172926506"},
		{"https://y.qq.com/n/ryqq/playlist?disstid=7707261125", "qq", "7707261125"},
		{"https://www.kugou.com/yy/special/single/9180602.html", "kg", "9180602"},
		{"https://m.kugou.com/plist/list/777?specialid=1", "kg", "777"},
		{"https://www.kuwo.cn/playlist_detail/3692189174", "kw", "3692189174"},
		{"https://m.kuwo.cn/newh5/playlist/3692189174", "kw", "3692189174"},
		{"https://music.163.com/playlist?id=3778678", "wy", "3778678"},
		{"https://music.163.com/#/playlist?id=3778678", "wy", "3778678"},
		{"https://example.com/playlist/1", "", ""},
	}
	for _, c := range cases {
		src, id := detectExtPlatform(c.link)
		if src != c.src || id != c.id {
			t.Errorf("detect(%q) = (%q,%q), want (%q,%q)", c.link, src, id, c.src, c.id)
		}
	}
}

func TestFlexID(t *testing.T) {
	var v struct {
		A flexID `json:"a"`
		B flexID `json:"b"`
	}
	if err := json.Unmarshal([]byte(`{"a":123,"b":"456"}`), &v); err != nil {
		t.Fatal(err)
	}
	if v.A != "123" || v.B != "456" {
		t.Fatalf("got %q %q", v.A, v.B)
	}
}
