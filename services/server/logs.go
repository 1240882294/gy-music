package main

import (
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"
)

// 日志看板：把服务端日志同时留在内存环形缓冲里，供管理后台和客户端拉取。
//
// 为什么不做文件日志：容器里的文件要额外挂载，NAS 用户多配一个路径就多一处出错点；
// 而且排障要看的多半是"刚刚发生了什么"，重启前的历史意义不大。
// 真要长期留存，docker logs 已经在做了。

type LogEntry struct {
	Time  string `json:"time"`
	Level string `json:"level"` // info / warn / error
	Msg   string `json:"msg"`
}

type logRing struct {
	mu  sync.Mutex
	buf []LogEntry
	max int
	out io.Writer
}

var appLogs = &logRing{max: 600, out: os.Stdout}

// Write 实现 io.Writer，接住 log.SetOutput 的所有输出。
func (l *logRing) Write(p []byte) (int, error) {
	l.mu.Lock()
	defer l.mu.Unlock()

	now := time.Now()
	for _, line := range strings.Split(strings.TrimRight(string(p), "\n"), "\n") {
		line = strings.TrimSpace(line)
		if line == "" {
			continue
		}
		l.buf = append(l.buf, LogEntry{
			Time:  now.Format("2006-01-02 15:04:05"),
			Level: logLevel(line),
			Msg:   line,
		})
	}
	// 超量时整段裁掉，避免每写一条都重新分配
	if over := len(l.buf) - l.max; over > 0 {
		l.buf = append([]LogEntry(nil), l.buf[over:]...)
	}

	if l.out != nil {
		fmt.Fprintf(l.out, "%s %s\n", now.Format("15:04:05"), strings.TrimRight(string(p), "\n"))
	}
	return len(p), nil
}

func (l *logRing) len() int {
	l.mu.Lock()
	defer l.mu.Unlock()
	return len(l.buf)
}

// snapshot 取最近 limit 条；level 为空或 all 表示不过滤。
func (l *logRing) snapshot(limit int, level string) []LogEntry {
	l.mu.Lock()
	defer l.mu.Unlock()

	out := make([]LogEntry, 0, len(l.buf))
	for _, e := range l.buf {
		if level != "" && level != "all" && e.Level != level {
			continue
		}
		out = append(out, e)
	}
	if limit > 0 && len(out) > limit {
		out = out[len(out)-limit:]
	}
	return out
}

func logLevel(line string) string {
	s := strings.ToLower(line)
	switch {
	case strings.Contains(s, "error"), strings.Contains(s, "fail"), strings.Contains(s, "fatal"), strings.Contains(s, "panic"):
		return "error"
	case strings.Contains(s, "warn"), strings.Contains(s, "slow"), strings.Contains(s, "timeout"):
		return "warn"
	default:
		return "info"
	}
}

// captureLogs 接管标准 log 输出。必须在任何 log.Printf 之前调用。
func captureLogs() {
	log.SetFlags(0)
	log.SetOutput(appLogs)
}

// handleLogs 返回内存里的最近日志。仅管理员可见——日志里可能出现路径与内网地址。
func (a *App) handleLogs(w http.ResponseWriter, r *http.Request) {
	if roleOf(r) != "admin" {
		writeErr(w, 403, "forbidden", "需要管理员权限")
		return
	}
	q := r.URL.Query()
	limit, _ := strconv.Atoi(q.Get("limit"))
	if limit <= 0 || limit > 1000 {
		limit = 300
	}
	writeJSON(w, 200, map[string]any{
		"items":   appLogs.snapshot(limit, q.Get("level")),
		"total":   appLogs.len(),
		"version": version,
	})
}
