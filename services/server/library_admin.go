package main

import (
	"context"
	"database/sql"
	"errors"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

// 曲库管理：磁盘侧统计 + 删歌。
//
// 统计走真实文件系统而不是数据库：用户关心的是"挂载进来多少首"，
// 库里缺的那部分恰恰是扫描失败或被跳过的，只看 count(*) 看不出问题。

// audioExt 复用 library.go 里的定义，避免两处扩展名清单各写一份、日后改漏。
// 群晖缩略图目录、mac 的 ._ 资源叉、回收站，扫进去只会污染计数
func skipDir(name string) bool {
	switch name {
	case "@eaDir", "#recycle", ".@__thumb", "lost+found", ".Trash", ".Trashes":
		return true
	}
	return strings.HasPrefix(name, ".")
}

type diskRoot struct {
	Path  string `json:"path"`  // 相对音乐根目录；根目录本身是 "."
	Files int    `json:"files"` // 音频文件数
	Bytes int64  `json:"bytes"`
	InDB  int    `json:"inDb"` // 已入库数量
}

type diskReport struct {
	Root      string     `json:"root"`
	Files     int        `json:"files"`
	Bytes     int64      `json:"bytes"`
	InDB      int        `json:"inDb"`
	Missing   int        `json:"missing"` // 磁盘有、库里没有
	Roots     []diskRoot `json:"roots"`
	ScannedAt time.Time  `json:"scannedAt"`
}

var (
	diskMu     sync.Mutex
	diskCache  *diskReport
	diskExpiry time.Time
)

// countAudio 数一个目录下的音频文件。返回 (文件数, 字节数)。
func countAudio(root string) (int, int64) {
	var files int
	var bytes int64
	_ = filepath.WalkDir(root, func(p string, d os.DirEntry, err error) error {
		if err != nil {
			return nil // 单个目录没权限就跳过，不要让整次统计失败
		}
		if d.IsDir() {
			if p != root && skipDir(d.Name()) {
				return filepath.SkipDir
			}
			return nil
		}
		if !audioExt[strings.ToLower(filepath.Ext(d.Name()))] {
			return nil
		}
		if info, e := d.Info(); e == nil {
			files++
			bytes += info.Size()
		}
		return nil
	})
	return files, bytes
}

func (a *App) diskReport(ctx context.Context, force bool) (*diskReport, error) {
	diskMu.Lock()
	defer diskMu.Unlock()
	if !force && diskCache != nil && time.Now().Before(diskExpiry) {
		return diskCache, nil
	}

	root := a.cfg.MusicDir
	rep := &diskReport{Root: root, ScannedAt: time.Now()}

	entries, _ := os.ReadDir(root)
	var subs []string
	rootFiles, rootBytes := 0, int64(0)
	for _, e := range entries {
		name := e.Name()
		if !e.IsDir() {
			if audioExt[strings.ToLower(filepath.Ext(name))] {
				if info, err := e.Info(); err == nil {
					rootFiles++
					rootBytes += info.Size()
				}
			}
			continue
		}
		if skipDir(name) {
			continue
		}
		subs = append(subs, name)
	}

	// 每个一级子目录（就用户挂进来的那几个盘）单独统计
	for _, name := range subs {
		f, b := countAudio(filepath.Join(root, name))
		if f == 0 {
			continue
		}
		rep.Roots = append(rep.Roots, diskRoot{Path: name, Files: f, Bytes: b})
		rep.Files += f
		rep.Bytes += b
	}
	// 根目录下直接放的文件
	if rootFiles > 0 {
		rep.Roots = append(rep.Roots, diskRoot{Path: ".", Files: rootFiles, Bytes: rootBytes})
		rep.Files += rootFiles
		rep.Bytes += rootBytes
	}

	// 逐个子目录对一下库里的数量，差多少一眼看见
	for i := range rep.Roots {
		prefix := rep.Roots[i].Path
		var n int
		if prefix == "." {
			// 根下散文件：path 里不带分隔符
			_ = a.db.QueryRowContext(ctx,
				`SELECT count(*) FROM tracks WHERE path NOT LIKE '%/%'`).Scan(&n)
		} else {
			_ = a.db.QueryRowContext(ctx,
				`SELECT count(*) FROM tracks WHERE path LIKE $1`, prefix+"/%").Scan(&n)
		}
		rep.Roots[i].InDB = n
	}
	if err := a.db.QueryRowContext(ctx, `SELECT count(*) FROM tracks`).Scan(&rep.InDB); err != nil {
		return nil, err
	}
	rep.Missing = rep.Files - rep.InDB

	diskCache = rep
	diskExpiry = time.Now().Add(60 * time.Second)
	return rep, nil
}

func (a *App) handleLibraryDisk(w http.ResponseWriter, r *http.Request) {
	force := r.URL.Query().Get("force") == "1"
	rep, err := a.diskReport(r.Context(), force)
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	writeJSON(w, 200, rep)
}

// handleDeleteTrack 删一首歌。
//
// 权限：这个接口动的是服务器上的库，普通用户一律不允许，哪怕只删数据库记录——
// 记录一没，所有设备的曲库里都少一首，性质和删文件一样。
// 普通用户"删本地下载"是纯客户端动作（删手机上的文件），根本不走这个接口。
func (a *App) handleDeleteTrack(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid id")
		return
	}
	deleteFile := r.URL.Query().Get("file") == "1"

	if roleOf(r) != "admin" {
		writeErr(w, 403, "forbidden", "只有管理员可以删除服务器上的曲目")
		return
	}

	var rel, title string
	err = a.db.QueryRowContext(r.Context(),
		`SELECT path, title FROM tracks WHERE id = $1`, id).Scan(&rel, &title)
	if errors.Is(err, sql.ErrNoRows) {
		writeErr(w, 404, "not_found", "曲目不存在")
		return
	}
	if err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}

	fileDeleted := false
	fileErr := ""
	if deleteFile && rel != "" {
		abs := filepath.Join(a.cfg.MusicDir, filepath.FromSlash(rel))
		// 目录穿越兜底：rel 来自数据库，但数据库里的值也可能是历史脏数据
		if clean := filepath.Clean(abs); !strings.HasPrefix(clean, filepath.Clean(a.cfg.MusicDir)+string(os.PathSeparator)) {
			writeErr(w, 400, "bad_path", "路径不在音乐目录内，已拒绝")
			return
		}
		if err := os.Remove(abs); err != nil && !os.IsNotExist(err) {
			fileErr = err.Error()
		} else {
			fileDeleted = true
		}
	}

	if _, err := a.db.ExecContext(r.Context(), `DELETE FROM tracks WHERE id = $1`, id); err != nil {
		writeErr(w, 500, "db_error", err.Error())
		return
	}
	// 歌词索引里还挂着这条，立刻失效，别等 TTL
	if a.lyr != nil {
		a.lyr.Reset()
	}
	diskMu.Lock()
	diskCache = nil
	diskMu.Unlock()

	log.Printf("删除曲目 #%d《%s》 删文件=%v 结果=%v %s", id, title, deleteFile, fileDeleted, fileErr)
	writeJSON(w, 200, map[string]any{
		"deleted":     true,
		"fileDeleted": fileDeleted,
		"fileError":   fileErr,
	})
}
