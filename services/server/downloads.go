package main

import (
	"encoding/json"
	"strconv"
	"strings"
)

// SQMusic 的 task/list 返回的是它自己的数据库实体（DownloadInfo），
// 字段名长、嵌套在 data.records 里，直接丢给前端只能看到一坨 JSON。
// 这里把它收敛成播放器真正关心的几件事：哪首歌、什么音质、成功还是失败。

type DownloadTask struct {
	ID         int    `json:"id"`
	GID        string `json:"gid,omitempty"`
	Title      string `json:"title"`
	Artist     string `json:"artist"`
	Album      string `json:"album,omitempty"`
	Quality    string `json:"quality,omitempty"`
	Plug       string `json:"plug,omitempty"`
	Status     string `json:"status"` // waiting / loading / success / error / retry / supplement / unknown
	StatusText string `json:"statusText"`
	OK         bool   `json:"ok"`
	Failed     bool   `json:"failed"`
	Message    string `json:"message,omitempty"`
	File       string `json:"file,omitempty"`
	UpdatedAt  string `json:"updatedAt,omitempty"`
}

type DownloadSummary struct {
	Total   int `json:"total"`
	Success int `json:"success"`
	Failed  int `json:"failed"`
	Running int `json:"running"`
	Waiting int `json:"waiting"`
}

// parseSQTasks 尽最大努力从上游响应里取出任务列表。
// 拿不到 records 时返回空列表和一句说明，而不是把整个响应体丢给界面。
func parseSQTasks(raw []byte) ([]DownloadTask, DownloadSummary, string) {
	sum := DownloadSummary{}
	items := []DownloadTask{}

	var root any
	if err := json.Unmarshal(raw, &root); err != nil {
		return items, sum, "SQMusic 返回的不是 JSON"
	}

	records := findRecords(root)
	if records == nil {
		return items, sum, "SQMusic 没有返回任务列表（data.records 为空）"
	}

	for _, r := range records {
		m, ok := r.(map[string]any)
		if !ok {
			continue
		}
		t := buildTask(m)
		if t.Title == "" && t.Message == "" {
			continue
		}
		switch t.Status {
		case "success":
			sum.Success++
		case "error":
			sum.Failed++
		case "loading", "supplement":
			sum.Running++
		default:
			sum.Waiting++
		}
		items = append(items, t)
	}
	sum.Total = len(items)
	return items, sum, ""
}

// findRecords 兼容 {data:{records:[]}} / {data:{list:[]}} / 顶层数组等几种写法。
func findRecords(v any) []any {
	switch x := v.(type) {
	case map[string]any:
		for _, k := range []string{"records", "list", "rows"} {
			if arr, ok := x[k].([]any); ok {
				return arr
			}
		}
		for _, k := range []string{"data", "result", "page"} {
			if vv, ok := x[k]; ok {
				if arr := findRecords(vv); arr != nil {
					return arr
				}
			}
		}
	case []any:
		return x
	}
	return nil
}

func buildTask(m map[string]any) DownloadTask {
	title := str(m, "downloadMusicname", "downloadMusicName", "songName", "name")
	file := str(m, "downloadFile", "downloadPath", "filePath", "path")
	artist := str(m, "downloadArtistname", "downloadArtistName", "artistName", "singer")
	album := str(m, "downloadAlbumname", "downloadAlbumName", "albumName")

	// downloadFile 通常是「歌名 - 歌手」或完整落盘路径；标签字段缺失时从它兜底
	if title == "" && file != "" {
		base := file
		if i := strings.LastIndexAny(base, `/\`); i >= 0 {
			base = base[i+1:]
		}
		base = strings.TrimSuffix(base, ".flac")
		base = strings.TrimSuffix(base, ".mp3")
		base = strings.TrimSuffix(base, ".m4a")
		base = strings.TrimSuffix(base, ".ape")
		title = base
	}
	if artist == "" {
		if parts := strings.SplitN(title, " - ", 2); len(parts) == 2 {
			title, artist = strings.TrimSpace(parts[0]), strings.TrimSpace(parts[1])
		}
	}
	if title == "" {
		title = "未知曲目"
	}

	rawStatus := strings.ToLower(str(m, "downloadStatus", "status", "taskStatus", "state"))
	status, text, okFlag, failFlag := mapStatus(rawStatus)

	msg := str(m, "downloadMsg", "errorMsg", "message", "remark")
	if msg == "" && failFlag {
		msg = "下载失败，上游没有给出原因"
	}

	return DownloadTask{
		ID:         num(m, "id"),
		GID:        str(m, "downloadGid", "gid"),
		Title:      title,
		Artist:     artist,
		Album:      album,
		Quality:    prettyQuality(str(m, "downloadBrType", "brType", "quality", "downloadBits")),
		Plug:       str(m, "downloadPlugName", "plugName", "source"),
		Status:     status,
		StatusText: text,
		OK:         okFlag,
		Failed:     failFlag,
		Message:    msg,
		File:       file,
		UpdatedAt:  str(m, "downloadUpdateTime", "downloadTime", "updateTime", "createTime"),
	}
}

// mapStatus 对齐 SQMusic 的 DownloadStatus 枚举：
// waiting / loading / success / error / retry / supplement / supplement_success
func mapStatus(s string) (status, text string, ok, failed bool) {
	switch s {
	case "success", "supplement_success", "finished", "complete", "completed", "done", "ok":
		return "success", "成功", true, false
	case "error", "failed", "fail":
		return "error", "失败", false, true
	case "loading", "downloading", "running", "processing", "process":
		return "loading", "下载中", false, false
	case "supplement":
		return "supplement", "补充下载", false, false
	case "retry":
		return "retry", "等待重试", false, false
	case "waiting", "queue", "queued", "pending":
		return "waiting", "排队中", false, false
	case "":
		return "unknown", "未知", false, false
	default:
		return s, s, false, false
	}
}

// prettyQuality 把 kw_flac_2000,kw_mp3_320 收敛成 FLAC 2000kbps。
func prettyQuality(s string) string {
	if s == "" {
		return ""
	}
	first := strings.Split(s, ",")[0]
	parts := strings.Split(first, "_")

	format := ""
	rate := ""
	for _, p := range parts {
		switch strings.ToLower(p) {
		case "flac", "mp3", "ape", "wav", "m4a", "aac", "ogg", "opus", "hires":
			if format == "" {
				format = strings.ToUpper(p)
			}
		default:
			if _, err := strconv.Atoi(p); err == nil && rate == "" {
				rate = p
			}
		}
	}
	if format == "" {
		return s
	}
	if rate != "" {
		return format + " " + rate + "kbps"
	}
	return format
}

func str(m map[string]any, keys ...string) string {
	for _, k := range keys {
		v, ok := m[k]
		if !ok || v == nil {
			continue
		}
		switch t := v.(type) {
		case string:
			if s := strings.TrimSpace(t); s != "" && s != "null" {
				return s
			}
		case float64:
			return strconv.FormatFloat(t, 'f', -1, 64)
		case json.Number:
			return t.String()
		}
	}
	return ""
}

func num(m map[string]any, key string) int {
	switch t := m[key].(type) {
	case float64:
		return int(t)
	case json.Number:
		n, _ := t.Int64()
		return int(n)
	case string:
		n, _ := strconv.Atoi(t)
		return n
	}
	return 0
}
