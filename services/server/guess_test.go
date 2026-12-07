package main

import "testing"

// 「猜你想听」的纯函数部分：去重键、歌手匹配、交错顺序。
// 这三件事错了，推荐会看起来「乱」或「重复」，但接口不会报错，
// 所以必须有测试兜住。

func TestGuessKey(t *testing.T) {
	cases := []struct{ title, artist, want string }{
		{"夜曲", "周杰伦", "夜曲|周杰伦"},
		{"  夜曲 ", " 周杰伦 ", "夜曲|周杰伦"},
		{"NIGHT", "Jay", "night|jay"},
		// 多歌手只取第一个：同一首歌在两个音源里合作歌手写法常常不同
		{"千里之外", "周杰伦 / 费玉清", "千里之外|周杰伦"},
	}
	for _, c := range cases {
		if got := guessKey(c.title, c.artist); got != c.want {
			t.Errorf("guessKey(%q,%q)=%q, want %q", c.title, c.artist, got, c.want)
		}
	}
}

func TestArtistMatches(t *testing.T) {
	cases := []struct {
		cand, seed string
		want       bool
	}{
		{"周杰伦", "周杰伦", true},
		{"周杰伦 / 费玉清", "周杰伦", true},
		{"周杰伦 / 费玉清", "费玉清", true},
		{"周杰伦", "费玉清", false},
		{"", "周杰伦", false},
		{"周杰伦", "", false},
		// 大小写无关
		{"Jay Chou", "jay chou", true},
	}
	for _, c := range cases {
		if got := artistMatches(c.cand, c.seed); got != c.want {
			t.Errorf("artistMatches(%q,%q)=%v, want %v", c.cand, c.seed, got, c.want)
		}
	}
}

func TestMergeGuessInterleavesAndDedupes(t *testing.T) {
	mk := func(kind, title, artist string) GuessSong {
		return GuessSong{Kind: kind, Title: title, Artist: artist}
	}
	buckets := []guessBucket{
		{
			seed:   tasteArtist{Name: "周杰伦", Weight: 10},
			local:  []GuessSong{mk("local", "夜曲", "周杰伦"), mk("local", "稻香", "周杰伦")},
			online: []GuessSong{mk("online", "晴天", "周杰伦"), mk("online", "七里香", "周杰伦")},
		},
		{
			seed: tasteArtist{Name: "陈奕迅", Weight: 6},
			// 「十年」在两个来源都出现，只应保留一条
			local:  []GuessSong{mk("local", "十年", "陈奕迅")},
			online: []GuessSong{mk("online", "十年", "陈奕迅"), mk("online", "浮夸", "陈奕迅")},
		},
	}

	got := mergeGuess(buckets, 10)
	// 第 1 轮：周杰伦 本地1 + 在线1，陈奕迅 本地（十年），在线那条重复 → 顺延到浮夸
	// 第 2 轮：周杰伦 本地2 + 在线2
	wantOrder := []string{"夜曲", "晴天", "十年", "浮夸", "稻香", "七里香"}
	if len(got) != len(wantOrder) {
		t.Fatalf("长度 = %d, want %d: %+v", len(got), len(wantOrder), got)
	}
	for i, want := range wantOrder {
		if got[i].Title != want {
			t.Errorf("第 %d 首 = %q, want %q", i, got[i].Title, want)
		}
	}
}

func TestMergeGuessRespectsLimit(t *testing.T) {
	b := []guessBucket{{
		seed:  tasteArtist{Name: "A"},
		local: []GuessSong{{Kind: "local", Title: "a1", Artist: "A"}, {Kind: "local", Title: "a2", Artist: "A"}},
	}}
	if got := mergeGuess(b, 1); len(got) != 1 {
		t.Fatalf("limit=1 时返回 %d 条", len(got))
	}
	if got := mergeGuess(b, 0); len(got) != 0 {
		t.Fatalf("limit=0 时返回 %d 条", len(got))
	}
}
