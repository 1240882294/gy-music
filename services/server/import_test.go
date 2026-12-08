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
		// 酷狗新版分享：gcid 形式的歌单，没有数字 specialid
		{"https://m.kugou.com/songlist/gcid_3zbidn6kz8z069/?src_cid=3zbidn6kz8z069", "kg", "gcid_3zbidn6kz8z069"},
		{"https://www.kugou.com/songlist/gcid_3zbidn6kz8z069/", "kg", "gcid_3zbidn6kz8z069"},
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

// 酷狗 gcid 分享页的 $output 里，歌名可能自带引号和花括号，
// 抠 JSON 时必须按字符串状态配平，不能一路数到最后一个 "}"。
func TestKugouGcidPage(t *testing.T) {
	page := `<html><body><script>window.$output = {"encode_gic":"gcid_x","info":{` +
		`"listinfo":{"name":"随机2","pic":"http://c1.kgimg.com/stdmusic/{size}/2020/a.jpg"},` +
		`"songs":[` +
		`{"hash":"H1","name":"阿悠悠 - 醉仙美","timelen":184790,` +
		`"cover":"http://imge.kugou.com/stdmusic/{size}/2020/b.jpg","albuminfo":{"name":"醉仙美"}},` +
		`{"hash":"H2","name":"{DJ} - 测试 \"引号\"","timelen":120000,"remark":"测试"}` +
		`]}};</script></body></html>`

	raw, ok := extractJSONObject(page, "window.$output")
	if !ok {
		t.Fatal("没有抠出 window.$output")
	}
	var p kgGcidPage
	if err := json.Unmarshal([]byte(raw), &p); err != nil {
		t.Fatalf("解析失败: %v", err)
	}
	if p.Info.ListInfo.Name != "随机2" || len(p.Info.Songs) != 2 {
		t.Fatalf("got name=%q songs=%d", p.Info.ListInfo.Name, len(p.Info.Songs))
	}
	if title, artist := splitKugouName(p.Info.Songs[0].Name); title != "醉仙美" || artist != "阿悠悠" {
		t.Fatalf("split = %q / %q", title, artist)
	}
	// 歌名里的 " - " 也要正确切开，前半段就是歌手
	if title, artist := splitKugouName(p.Info.Songs[1].Name); title != `测试 "引号"` || artist != "{DJ}" {
		t.Fatalf("split2 = %q / %q", title, artist)
	}
	if got := kgCoverURL(p.Info.Songs[0].Cover); got != "https://imge.kugou.com/stdmusic/480/2020/b.jpg" {
		t.Fatalf("cover = %q", got)
	}
	if got := kgCoverURL(p.Info.ListInfo.Pic); got != "https://c1.kgimg.com/stdmusic/480/2020/a.jpg" {
		t.Fatalf("playlist cover = %q", got)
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
