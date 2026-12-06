package main

import "testing"

func TestParsePath(t *testing.T) {
	cases := []struct{ rel, artist, album, title string }{
		{"周杰伦/叶惠美/03 - 晴天.flac", "周杰伦", "叶惠美", "晴天"},
		{"周杰伦/晴天.mp3", "周杰伦", "", "晴天"},
		{"晴天.mp3", "", "", "晴天"},
		{"A/B/01. Song.mp3", "A", "B", "Song"},
	}
	for _, c := range cases {
		a, al, ti := parsePath(c.rel)
		if a != c.artist || al != c.album || ti != c.title {
			t.Errorf("parsePath(%q) = (%q,%q,%q), want (%q,%q,%q)", c.rel, a, al, ti, c.artist, c.album, c.title)
		}
	}
}

func TestRawNumber(t *testing.T) {
	cases := map[string]int{"3": 3, "3/10": 3, "12": 12, " 07 ": 7, "": 0, "A1": 0, "1-5": 1}
	for in, want := range cases {
		raw := map[string]interface{}{"TRACKNUMBER": in}
		if got := rawNumber(raw, "tracknumber"); got != want {
			t.Errorf("rawNumber(%q) = %d, want %d", in, got, want)
		}
	}
}

func TestCleanTag(t *testing.T) {
	cases := map[string]string{
		"  晴天\x00 ":   "晴天",
		"\ufeffIntro": "Intro",
		"":            "",
	}
	for in, want := range cases {
		if got := cleanTag(in); got != want {
			t.Errorf("cleanTag(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestNormalizeMIME(t *testing.T) {
	// 声明合法时直接采信
	if got := normalizeMIME("image/png", "jpg", nil); got != "image/png" {
		t.Errorf("declared mime lost: %s", got)
	}
	// 声明为空时按魔数判断
	png := []byte("\x89PNG\r\n\x1a\n0000")
	if got := normalizeMIME("", "", png); got != "image/png" {
		t.Errorf("png sniff = %s", got)
	}
	// 什么都没有时退回扩展名，再退回 jpeg
	if got := normalizeMIME("", "webp", nil); got != "image/webp" {
		t.Errorf("ext fallback = %s", got)
	}
	if got := normalizeMIME("", "", nil); got != "image/jpeg" {
		t.Errorf("default = %s", got)
	}
}
