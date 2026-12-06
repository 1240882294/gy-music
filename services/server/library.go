package main

import (
	"context"
	"database/sql"
	"io/fs"
	"log"
	"path/filepath"
	"regexp"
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
	count := 0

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
		artist, album, title := parsePath(rel)
		info, ierr := d.Info()
		if ierr != nil {
			return nil
		}

		if _, err := s.db.ExecContext(ctx, `
			INSERT INTO tracks (path, title, artist, album, format, size_bytes, mtime, updated_at)
			VALUES ($1,$2,$3,$4,$5,$6,$7,now())
			ON CONFLICT (path) DO UPDATE SET
			  title = EXCLUDED.title, artist = EXCLUDED.artist, album = EXCLUDED.album,
			  format = EXCLUDED.format, size_bytes = EXCLUDED.size_bytes,
			  mtime = EXCLUDED.mtime, updated_at = now()`,
			rel, title, artist, album, strings.TrimPrefix(ext, "."), info.Size(), info.ModTime()); err != nil {
			log.Printf("scan upsert %s: %v", rel, err)
			return nil
		}
		count++
		return nil
	})
	if err != nil {
		return count, err
	}

	// 清理本轮未出现的记录（文件被删/移动）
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
