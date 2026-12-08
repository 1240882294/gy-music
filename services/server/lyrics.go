package main

import (
	"bytes"
	"context"
	"encoding/json"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/dhowden/tag"
	"golang.org/x/text/encoding/simplifiedchinese"
)

// 歌词：优先同名 .lrc，其次同目录唯一的 .lrc，最后退回音频文件里的内嵌歌词。
//
// 不做在线搜词。那需要打第三方接口，还得为每首歌做模糊匹配，
// 匹配错了比没有歌词更糟；本地文件命中率高且完全离线。

type LyricLine struct {
	TimeMS int    `json:"timeMs"` // -1 表示无时间轴（纯文本歌词）
	Text   string `json:"text"`
}

type Lyrics struct {
	Source string      `json:"source"` // lrc | embedded | online | none
	File   string      `json:"file,omitempty"`
	Lines  []LyricLine `json:"lines"`
	// Hint 只在取词失败时出现，说明卡在哪一步。
	// 客户端把它显示在空歌词区域，用户一眼能看出是"音源没词"还是"接口报错"。
	Hint string `json:"hint,omitempty"`
}

var (
	// [mm:ss] / [mm:ss.xx] / [mm:ss.xxx] / [mm:ss:xx]
	lrcTimeRe   = regexp.MustCompile(`\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]`)
	lrcOffsetRe = regexp.MustCompile(`\[offset:\s*([+-]?\d+)\s*\]`)
)

func (a *App) handleLyrics(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid id")
		return
	}

	var rel, title, artist string
	err = a.db.QueryRowContext(r.Context(),
		`SELECT path, title, artist FROM tracks WHERE id = $1`, id).Scan(&rel, &title, &artist)
	if err != nil || rel == "" {
		writeErr(w, 404, "not_found", "track not found")
		return
	}
	full := filepath.Join(a.cfg.MusicDir, filepath.FromSlash(rel))

	if p, ok := a.lyr.Find(full, title, artist, a.lyricRoots()); ok {
		if b, err := os.ReadFile(p); err == nil {
			if lines := parseLRC(decodeLyricText(b)); len(lines) > 0 {
				writeJSON(w, 200, Lyrics{Source: "lrc", File: filepath.Base(p), Lines: lines})
				return
			}
		}
	}

	if raw := readEmbeddedLyrics(full); strings.TrimSpace(raw) != "" {
		if lines := parseLRC(raw); len(lines) > 0 {
			writeJSON(w, 200, Lyrics{Source: "embedded", Lines: lines})
			return
		}
	}

	// ------------------------------------------------------------- 在线补词
	//
	// 本地没有词（没有同名 .lrc、也没内嵌）时，按「歌名 + 歌手」去在线音源找一次，
	// 找到就回填 lyric_cache：第一次请求慢几秒，之后同一首直接读库，
	// 断网也能给出来。这是「本地歌没词就走网上」的那条路。
	//
	// 注意这里用 WithoutCancel：在线取词要靠上游接口，客户端中途切歌、
	// 或者 HTTP 连接提前关掉都不应该把已经发出的查询打断——查到了还是要存下来。
	ctx := context.WithoutCancel(r.Context())

	if cached, src, ok := a.loadLyricCache(ctx, id); ok {
		if wantLRC(r) {
			writeLRC(w, cached)
			return
		}
		writeJSON(w, 200, Lyrics{Source: src, Lines: cached})
		return
	}

	// 12 秒封顶：客户端读超时是 15 秒，必须比它短，否则用户先看到「请求失败」
	qctx, cancel := context.WithTimeout(ctx, 12*time.Second)
	defer cancel()

	src0 := a.defaultSource(qctx)
	lines, hint, used := a.resolveOnlineLyric(qctx, src0, "", title, artist)
	if len(lines) > 0 {
		a.saveLyricCache(ctx, id, used, lines)
		if wantLRC(r) {
			writeLRC(w, lines)
			return
		}
		writeJSON(w, 200, Lyrics{Source: used, Lines: lines})
		return
	}

	writeJSON(w, 200, Lyrics{Source: "none", Lines: []LyricLine{}, Hint: hint})
}

// wantLRC 判断调用方要不要纯文本 .lrc（?format=lrc）。
// 客户端展示用不到它，是给「把词导到本地播放器」这类场景留的口子。
func wantLRC(r *http.Request) bool {
	return strings.EqualFold(strings.TrimSpace(r.URL.Query().Get("format")), "lrc")
}

// writeLRC 把结构化的行还原成标准 LRC 文本。
// 纯文本词（timeMs < 0）不写时间轴，直接一行一句。
func writeLRC(w http.ResponseWriter, lines []LyricLine) {
	var b strings.Builder
	for _, ln := range lines {
		if ln.TimeMS >= 0 {
			ms := ln.TimeMS
			b.WriteString("[")
			b.WriteString(twoDigits(ms / 60000))
			b.WriteString(":")
			b.WriteString(twoDigits(ms % 60000 / 1000))
			b.WriteString(".")
			b.WriteString(twoDigits(ms % 1000 / 10))
			b.WriteString("]")
		}
		b.WriteString(ln.Text)
		b.WriteString("\n")
	}
	w.Header().Set("Content-Type", "text/plain; charset=utf-8")
	w.Header().Set("Content-Disposition", "inline; filename=\"lyrics.lrc\"")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write([]byte(b.String()))
}

func twoDigits(n int) string {
	if n < 10 {
		return "0" + strconv.Itoa(n)
	}
	return strconv.Itoa(n)
}

func (a *App) loadLyricCache(ctx context.Context, id int64) ([]LyricLine, string, bool) {
	if a.db == nil {
		return nil, "", false
	}
	var raw []byte
	var src string
	err := a.db.QueryRowContext(ctx,
		`SELECT payload, source FROM lyric_cache WHERE track_id = $1`, id).Scan(&raw, &src)
	if err != nil {
		return nil, "", false
	}
	var lines []LyricLine
	if json.Unmarshal(raw, &lines) != nil || len(lines) == 0 {
		return nil, "", false
	}
	return lines, src, true
}

func (a *App) saveLyricCache(ctx context.Context, id int64, source string, lines []LyricLine) {
	if a.db == nil || len(lines) == 0 {
		return
	}
	raw, err := json.Marshal(lines)
	if err != nil {
		return
	}
	if source == "" {
		source = "online"
	}
	_, err = a.db.ExecContext(ctx, `
		INSERT INTO lyric_cache (track_id, source, payload, fetched_at) VALUES ($1, $2, $3, now())
		ON CONFLICT (track_id) DO UPDATE SET source = $2, payload = $3, fetched_at = now()`,
		id, source, raw)
	if err != nil {
		log.Printf("save lyric cache %d: %v", id, err)
	}
}

// handleLyricIndex 让管理后台/客户端能看到歌词索引建了多少个文件、覆盖哪些目录。
func (a *App) handleLyricIndex(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, a.lyr.Stats())
}

// handleLyricRebuild 强制重建索引。放歌词文件之后不必重启容器，手动刷新一次即可。
func (a *App) handleLyricRebuild(w http.ResponseWriter, r *http.Request) {
	if roleOf(r) != "admin" {
		writeErr(w, http.StatusForbidden, "forbidden", "只有管理员可以刷新歌词索引")
		return
	}
	roots := a.lyricRoots()
	a.lyr.Reset()
	a.lyr.ensure(roots)
	writeJSON(w, 200, a.lyr.Stats())
}

// lyricRoots 是建索引要遍历的目录：音乐根目录 + 可选的歌词目录。
// LYRIC_DIR 支持逗号分隔多个路径，方便"歌词单独放一个盘"的部署。
func (a *App) lyricRoots() []string {
	roots := []string{a.cfg.MusicDir}
	for _, p := range strings.FieldsFunc(a.cfg.LyricDir, func(r rune) bool {
		return r == ',' || r == '\n'
	}) {
		if p = strings.TrimSpace(p); p != "" {
			roots = append(roots, p)
		}
	}
	return roots
}

// findLRC 返回与音频同名的 .lrc；没有同名时，仅在同目录只有一首歌的情况下
// 才认那唯一的 .lrc —— 一张专辑一个目录时，随便拿一个 .lrc 张冠李戴更糟。
//
// 现在主流程走 LyricIndex（支持歌词与音频分目录存放），这个函数保留给
// 单测和"只想看同目录"的调用方，逻辑不变。
func findLRC(audioPath string) (string, bool) {
	base := strings.TrimSuffix(audioPath, filepath.Ext(audioPath))

	for _, ext := range []string{".lrc", ".LRC"} {
		if st, err := os.Stat(base + ext); err == nil && !st.IsDir() {
			return base + ext, true
		}
	}

	dir := filepath.Dir(audioPath)
	ents, err := os.ReadDir(dir)
	if err != nil {
		return "", false
	}

	want := strings.ToLower(filepath.Base(base))
	var anyLRC string
	audios := 0
	for _, e := range ents {
		if e.IsDir() {
			continue
		}
		ext := strings.ToLower(filepath.Ext(e.Name()))
		if ext == ".lrc" {
			p := filepath.Join(dir, e.Name())
			if strings.ToLower(strings.TrimSuffix(e.Name(), filepath.Ext(e.Name()))) == want {
				return p, true
			}
			if anyLRC == "" {
				anyLRC = p
			}
			continue
		}
		if audioExt[ext] {
			audios++
		}
	}
	if anyLRC != "" && audios <= 1 {
		return anyLRC, true
	}
	return "", false
}

func readEmbeddedLyrics(path string) string {
	f, err := os.Open(path)
	if err != nil {
		return ""
	}
	defer f.Close()
	md, err := tag.ReadFrom(f)
	if err != nil {
		return ""
	}
	return md.Lyrics()
}

// decodeLyricText 处理两种现实里最常见的情况：带 BOM 的 UTF-8，和 GBK/GB18030。
// 国内很多歌词站下载下来就是 GBK，直接当 UTF-8 读会整篇乱码。
func decodeLyricText(b []byte) string {
	b = bytes.TrimPrefix(b, []byte{0xEF, 0xBB, 0xBF})
	if utf8.Valid(b) {
		return string(b)
	}
	if out, err := simplifiedchinese.GB18030.NewDecoder().Bytes(b); err == nil {
		return string(out)
	}
	return string(b)
}

// parseLRC 同时兼容「带时间轴」和「纯文本」两种歌词。
// 一行多个时间标签（副歌复用）会展开成多行，这是 LRC 的标准写法。
func parseLRC(text string) []LyricLine {
	text = strings.TrimPrefix(text, "\ufeff")

	offset := 0
	if m := lrcOffsetRe.FindStringSubmatch(text); len(m) == 2 {
		offset, _ = strconv.Atoi(m[1])
	}

	out := make([]LyricLine, 0, 64)
	for _, raw := range strings.Split(text, "\n") {
		line := strings.TrimSpace(strings.TrimRight(raw, "\r"))
		if line == "" {
			continue
		}

		times := lrcTimeRe.FindAllStringSubmatch(line, -1)
		if len(times) == 0 {
			// [ar:xxx] [ti:xxx] 这类元信息跳过，其余当纯文本歌词
			if strings.HasPrefix(line, "[") && strings.Contains(line, ":") {
				continue
			}
			out = append(out, LyricLine{TimeMS: -1, Text: line})
			continue
		}

		body := strings.TrimSpace(lrcTimeRe.ReplaceAllString(line, ""))
		for _, m := range times {
			min, _ := strconv.Atoi(m[1])
			sec, _ := strconv.Atoi(m[2])
			ms := 0
			switch len(m[3]) {
			case 1:
				ms, _ = strconv.Atoi(m[3])
				ms *= 100
			case 2:
				ms, _ = strconv.Atoi(m[3])
				ms *= 10
			case 3:
				ms, _ = strconv.Atoi(m[3])
			}
			t := min*60000 + sec*1000 + ms - offset
			if t < 0 {
				t = 0
			}
			out = append(out, LyricLine{TimeMS: t, Text: body})
		}
	}

	// 有时间轴才排序；纯文本保持原顺序
	timed := false
	for _, l := range out {
		if l.TimeMS >= 0 {
			timed = true
			break
		}
	}
	if timed {
		sort.SliceStable(out, func(i, j int) bool { return out[i].TimeMS < out[j].TimeMS })
	}
	return out
}
