package main

import (
	"io/fs"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"sync"
	"time"
	"unicode"

	"golang.org/x/text/width"
)

// 全库歌词索引
//
// 现实里的音乐目录很少规整：音频在 /music/Library/歌手/专辑/，歌词却在
// /music/Lyrics/歌手 - 歌名.lrc，或者一个「歌词」目录里平铺几千个 .lrc。
// 只按"同目录同名"去找，等于一半歌都显示没有歌词。
//
// 所以这里把整个音乐根目录（以及可选的 LYRIC_DIR）下所有 .lrc 建一张表：
// 既能按"歌手 - 歌名"命中，也能按纯歌名命中，先看同目录，再看全库。
// 索引带 TTL，扫描或手动刷新后失效重建，不会每次请求都去走磁盘。

const lyricIndexTTL = 10 * time.Minute

type LyricIndex struct {
	mu    sync.Mutex
	built time.Time
	files int
	roots []string
	byKey map[string][]string
	err   string
}

func NewLyricIndex() *LyricIndex {
	return &LyricIndex{byKey: map[string][]string{}}
}

// Reset 让下一次查找重新遍历磁盘。扫描完成、手动刷新时调用。
func (x *LyricIndex) Reset() {
	x.mu.Lock()
	x.built = time.Time{}
	x.mu.Unlock()
}

func (x *LyricIndex) Stats() map[string]any {
	x.mu.Lock()
	defer x.mu.Unlock()
	built := ""
	if !x.built.IsZero() {
		built = x.built.Format(time.RFC3339)
	}
	return map[string]any{
		"files": x.files,
		"built": built,
		"roots": x.roots,
		"error": x.err,
	}
}

// ensure 在过期或未建时重建索引。整段持锁：重建期间其它请求等一会儿，
// 也好过并发建出三份表互相覆盖。
func (x *LyricIndex) ensure(roots []string) {
	x.mu.Lock()
	defer x.mu.Unlock()

	if !x.built.IsZero() && time.Since(x.built) < lyricIndexTTL {
		return
	}

	idx := make(map[string][]string, 4096)
	files := 0
	for _, root := range roots {
		root = strings.TrimSpace(root)
		if root == "" {
			continue
		}
		_ = filepath.WalkDir(root, func(path string, d fs.DirEntry, err error) error {
			if err != nil {
				return nil // 无权限目录直接跳过，不要让整次建表失败
			}
			if d.IsDir() {
				if strings.HasPrefix(d.Name(), ".") && path != root {
					return filepath.SkipDir
				}
				return nil
			}
			if !strings.EqualFold(filepath.Ext(path), ".lrc") {
				return nil
			}
			files++
			for _, k := range lrcKeys(path) {
				idx[k] = append(idx[k], path)
			}
			return nil
		})
	}

	x.byKey = idx
	x.files = files
	x.roots = append([]string{}, roots...)
	x.built = time.Now()
	x.err = ""
}

// Find 按优先级找歌词：
//  1. 同目录同名（最快，也最准）
//  2. 全库同名 / 同名但带歌手前缀
//  3. 全库按歌名命中（歌词目录与音频目录分开的情况）
//
// 多个候选时优先同目录，其次路径里带歌手名的，最后取路径最短的那个。
func (x *LyricIndex) Find(audioPath, title, artist string, roots []string) (string, bool) {
	base := strings.TrimSuffix(audioPath, filepath.Ext(audioPath))
	for _, ext := range []string{".lrc", ".LRC", ".Lrc"} {
		if st, err := os.Stat(base + ext); err == nil && !st.IsDir() {
			return base + ext, true
		}
	}

	x.ensure(roots)

	x.mu.Lock()
	defer x.mu.Unlock()

	dir := filepath.Dir(audioPath)
	for _, k := range trackKeys(title, artist, audioPath) {
		list := x.byKey[k]
		if len(list) == 0 {
			continue
		}
		if p, ok := pickLyric(list, dir, artist); ok {
			return p, true
		}
	}
	return "", false
}

func pickLyric(list []string, dir, artist string) (string, bool) {
	if len(list) == 0 {
		return "", false
	}
	for _, p := range list {
		if filepath.Dir(p) == dir {
			return p, true
		}
	}
	artistKey := normName(artist)
	sorted := append([]string{}, list...)
	sort.SliceStable(sorted, func(i, j int) bool {
		ai := artistKey != "" && strings.Contains(normName(sorted[i]), artistKey)
		aj := artistKey != "" && strings.Contains(normName(sorted[j]), artistKey)
		if ai != aj {
			return ai
		}
		if len(sorted[i]) != len(sorted[j]) {
			return len(sorted[i]) < len(sorted[j])
		}
		return sorted[i] < sorted[j]
	})
	return sorted[0], true
}

// ---------------------------------------------------------------- 名字归一

// normName 只保留字母、数字与汉字，去掉空格、标点、全角符号。
// 这样「周杰伦 - 稻香」「周杰伦-稻香」「稻香 (Live)」都能落在同一个键上。
func normName(s string) string {
	// 全角字母数字先折成半角：中文来源的文件名里「ＡＢＣ」「１２３」很常见，
	// 不折的话「A-B-C」和「Ａ－Ｂ－Ｃ」会变成两个键，互相找不到。
	s = width.Fold.String(s)
	var b strings.Builder
	b.Grow(len(s))
	for _, r := range strings.ToLower(s) {
		if unicode.IsLetter(r) || unicode.IsDigit(r) {
			b.WriteRune(r)
		}
	}
	return b.String()
}

// stripGroups 去掉结尾的括号说明：(Live)、【伴奏】、（电视剧主题曲）…
// 歌词文件名里最常见的就是这类后缀，和曲目标题对不上就是因为它们。
func stripGroups(s string) string {
	for {
		t := strings.TrimSpace(s)
		cut := -1
		for _, pair := range [][2]string{{"(", ")"}, {"（", "）"}, {"[", "]"}, {"【", "】"}} {
			if strings.HasSuffix(t, pair[1]) {
				if i := strings.LastIndex(t, pair[0]); i > cut {
					cut = i
				}
			}
		}
		if cut <= 0 {
			return t
		}
		s = t[:cut]
	}
}

// trackKeys 是一首歌可以用来匹配歌词的几种写法，按可信度排序。
func trackKeys(title, artist, audioPath string) []string {
	base := strings.TrimSuffix(filepath.Base(audioPath), filepath.Ext(audioPath))
	base = strings.TrimSpace(trackNoRe.ReplaceAllString(base, ""))

	cands := []string{
		title,
		stripGroups(title),
		base,
		stripGroups(base),
		artist + " " + title,
		title + " " + artist,
	}

	seen := make(map[string]bool, len(cands))
	out := make([]string, 0, len(cands))
	for _, c := range cands {
		k := normName(c)
		if k == "" || seen[k] {
			continue
		}
		seen[k] = true
		out = append(out, k)
	}
	return out
}

// lrcKeys 是一个歌词文件可能对应的曲名写法，全部入表。
func lrcKeys(path string) []string {
	name := strings.TrimSpace(strings.TrimSuffix(filepath.Base(path), filepath.Ext(path)))
	if name == "" {
		return nil
	}

	variants := []string{
		name,
		trackNoRe.ReplaceAllString(name, ""),
		stripGroups(name),
	}

	// 「歌手 - 歌名」/「歌手-歌名」两种常见写法，两边都作为候选
	if i := strings.LastIndex(name, " - "); i >= 0 {
		variants = append(variants, name[i+3:])
	}
	if i := strings.Index(name, " - "); i >= 0 {
		variants = append(variants, name[:i])
	}
	if i := strings.LastIndex(name, "-"); i >= 0 {
		variants = append(variants, name[i+1:])
	}

	seen := make(map[string]bool, len(variants)*2)
	out := make([]string, 0, len(variants)*2)
	for _, v := range variants {
		for _, s := range []string{v, stripGroups(v)} {
			k := normName(s)
			if k == "" || len(k) < 2 || seen[k] {
				continue
			}
			seen[k] = true
			out = append(out, k)
		}
	}
	return out
}
