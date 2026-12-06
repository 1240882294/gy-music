package main

import (
	"context"
	"database/sql"
	"fmt"
	"io/fs"
	"log"
	"path/filepath"
	"regexp"
	"runtime"
	"strings"
	"sync"
	"time"
)

var audioExt = map[string]bool{
	".mp3": true, ".flac": true, ".m4a": true, ".aac": true,
	".ogg": true, ".opus": true, ".wav": true, ".ape": true,
	".wv": true, ".wma": true, ".aiff": true, ".dsf": true,
}

// 去掉 "01 " / "01 - " / "01. " 这类前导序号
var trackNoRe = regexp.MustCompile(`^\s*\d{1,3}\s*[-._]?\s+`)

type Scanner struct {
	root string
	db   *sql.DB

	mu      sync.Mutex
	running bool
	lastRun time.Time
	tracks  int
}

func NewScanner(db *sql.DB, root string) *Scanner {
	return &Scanner{root: root, db: db}
}

func (s *Scanner) Running() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.running
}

func (s *Scanner) LastRun() time.Time {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.lastRun
}

// metaVersion 是元数据解析逻辑的版本。改动解析方式时 +1，
// 让已有曲库在下次扫描时自动重解析，而不是因为 mtime 没变被跳过。
const metaVersion = 2

// scanItem 是遍历阶段收集到的一个待处理文件。
type scanItem struct {
	rel  string
	full string
	size int64
	mod  time.Time
}

// parseResult 是并发解析阶段的产物：concurrency 的限制让这里必须带回原始 item。
type parseResult struct {
	item scanItem
	meta MediaMeta
}

func (s *Scanner) Run(ctx context.Context) (int, error) {
	s.mu.Lock()
	if s.running {
		s.mu.Unlock()
		return 0, errScanRunning
	}
	s.running = true
	s.mu.Unlock()

	defer func() {
		s.mu.Lock()
		s.running = false
		s.lastRun = time.Now()
		s.mu.Unlock()
	}()

	started := time.Now().Add(-2 * time.Second)

	// 1. 先取已有记录的 size/mtime。没变过的文件不必再解析标签，
	//    几千首的库第二次扫描会从分钟级降到秒级。
	type knownFile struct {
		size    int64
		mod     time.Time
		version int
	}
	known := map[string]knownFile{}
	if rows, err := s.db.QueryContext(ctx, `SELECT path, size_bytes, mtime, meta_version FROM tracks`); err == nil {
		for rows.Next() {
			var rel string
			var k knownFile
			var mt sql.NullTime
			if err := rows.Scan(&rel, &k.size, &mt, &k.version); err == nil {
				k.mod = mt.Time
				known[rel] = k
			}
		}
		rows.Close()
	}

	// 2. 遍历。只收集，不解析——解析要读文件头，放在这里会串行卡住整个扫描。
	var (
		todo      []scanItem
		unchanged []string
	)
	err := filepath.WalkDir(s.root, func(path string, d fs.DirEntry, err error) error {
		if err != nil {
			return nil // 跳过无权限目录
		}
		if ctx.Err() != nil {
			return ctx.Err()
		}
		if d.IsDir() {
			if strings.HasPrefix(d.Name(), ".") && path != s.root {
				return filepath.SkipDir
			}
			return nil
		}
		ext := strings.ToLower(filepath.Ext(path))
		if !audioExt[ext] {
			return nil
		}
		rel, rerr := filepath.Rel(s.root, path)
		if rerr != nil {
			return nil
		}
		rel = filepath.ToSlash(rel)

		info, ierr := d.Info()
		if ierr != nil {
			return nil
		}
		if old, ok := known[rel]; ok && old.size == info.Size() && old.mod.Equal(info.ModTime()) && old.version >= metaVersion {
			unchanged = append(unchanged, rel)
			return nil
		}
		todo = append(todo, scanItem{rel: rel, full: path, size: info.Size(), mod: info.ModTime()})
		return nil
	})
	if err != nil {
		return 0, err
	}

	// 3. 并发解析变更的文件。磁盘是瓶颈，8 路足够跑满机械盘，再高只是互相抢磁头。
	workers := runtime.NumCPU()
	if workers > 8 {
		workers = 8
	}
	if workers < 1 {
		workers = 1
	}

	jobs := make(chan scanItem)
	results := make(chan parseResult, workers*2)
	var wg sync.WaitGroup
	for i := 0; i < workers; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for it := range jobs {
				results <- parseResult{item: it, meta: readMediaMeta(it.full)}
			}
		}()
	}
	go func() {
		for _, it := range todo {
			jobs <- it
		}
		close(jobs)
		wg.Wait()
		close(results)
	}()

	count := len(unchanged)
	for r := range results {
		if ctx.Err() != nil {
			// 取消后也要把 channel 读空，否则生产端会永久阻塞在发送上。
			continue
		}
		if err := s.upsert(ctx, r.item, r.meta); err != nil {
			log.Printf("scan upsert %s: %v", r.item.rel, err)
			continue
		}
		count++
	}

	// 4. 未变的记录要把 updated_at 往前推，否则会被当成"文件已删除"清理掉。
	for i := 0; i < len(unchanged); i += 400 {
		j := i + 400
		if j > len(unchanged) {
			j = len(unchanged)
		}
		batch := unchanged[i:j]
		ph := make([]string, len(batch))
		args := make([]any, len(batch))
		for k, p := range batch {
			ph[k] = fmt.Sprintf("$%d", k+1)
			args[k] = p
		}
		if _, err := s.db.ExecContext(ctx,
			`UPDATE tracks SET updated_at = now() WHERE path IN (`+strings.Join(ph, ",")+`)`,
			args...); err != nil {
			log.Printf("scan touch batch: %v", err)
		}
	}

	// 5. 清理本轮没出现的记录（文件被删/移动）
	res, derr := s.db.ExecContext(ctx, `DELETE FROM tracks WHERE updated_at < $1`, started)
	if derr == nil {
		if n, _ := res.RowsAffected(); n > 0 {
			log.Printf("scan: removed %d stale tracks", n)
		}
	}

	s.mu.Lock()
	s.tracks = count
	s.mu.Unlock()
	return count, nil
}

// upsert 把一条记录写进库。标签优先，缺失字段用文件名兜底——
// 很多下载器的文件标签是空的，纯靠标签会得到一片"未知曲目"。
func (s *Scanner) upsert(ctx context.Context, it scanItem, m MediaMeta) error {
	dirArtist, dirAlbum, fileTitle := parsePath(it.rel)

	title, artist, album := m.Title, m.Artist, m.Album
	if title == "" {
		title = fileTitle
	}
	if artist == "" {
		artist = m.AlbumArtist
	}
	if artist == "" {
		artist = dirArtist
	}
	if album == "" {
		album = dirAlbum
	}
	title, artist, album = cleanTag(title), cleanTag(artist), cleanTag(album)

	coverHash := ""
	if len(m.Cover) > 0 {
		h := coverHashOf(m.Cover)
		if _, err := s.db.ExecContext(ctx, `
			INSERT INTO covers (hash, mime, bytes, data) VALUES ($1,$2,$3,$4)
			ON CONFLICT (hash) DO NOTHING`,
			h, m.CoverMIME, len(m.Cover), m.Cover); err != nil {
			log.Printf("scan cover %s: %v", it.rel, err)
		} else {
			coverHash = h
		}
	}

	_, err := s.db.ExecContext(ctx, `
		INSERT INTO tracks (path, title, artist, album, album_artist, genre,
		                    track_no, disc_no, year, format, size_bytes, duration_ms,
		                    cover_hash, meta_version, mtime, updated_at)
		VALUES ($1,$2,$3,$4,$5,$6,$7,$8,$9,$10,$11,$12,$13,$14,$15,now())
		ON CONFLICT (path) DO UPDATE SET
		  title = EXCLUDED.title, artist = EXCLUDED.artist, album = EXCLUDED.album,
		  album_artist = EXCLUDED.album_artist, genre = EXCLUDED.genre,
		  track_no = EXCLUDED.track_no, disc_no = EXCLUDED.disc_no, year = EXCLUDED.year,
		  format = EXCLUDED.format, size_bytes = EXCLUDED.size_bytes,
		  duration_ms = EXCLUDED.duration_ms, cover_hash = EXCLUDED.cover_hash,
		  meta_version = EXCLUDED.meta_version,
		  mtime = EXCLUDED.mtime, updated_at = now()`,
		it.rel, title, artist, album, m.AlbumArtist, m.Genre,
		m.TrackNo, m.DiscNo, m.Year, strings.TrimPrefix(strings.ToLower(filepath.Ext(it.rel)), "."),
		it.size, m.DurationMS, coverHash, metaVersion, it.mod)
	return err
}

var errScanRunning = &scanErr{"scan already running"}

type scanErr struct{ s string }

func (e *scanErr) Error() string { return e.s }

// parsePath 支持三种目录布局：
//
//	Artist/Album/01 - Title.flac   （推荐，与 SQMusic 模板一致）
//	Artist/Title.mp3
//	Title.mp3
func parsePath(rel string) (artist, album, title string) {
	rel = filepath.ToSlash(rel)
	parts := strings.Split(rel, "/")
	base := parts[len(parts)-1]
	base = strings.TrimSuffix(base, filepath.Ext(base))
	title = strings.TrimSpace(trackNoRe.ReplaceAllString(base, ""))
	if title == "" {
		title = base
	}

	switch {
	case len(parts) >= 3:
		artist = parts[len(parts)-3]
		album = parts[len(parts)-2]
	case len(parts) == 2:
		artist = parts[0]
	}
	return
}
