package main

import (
	"context"
	"io"
	"net/http"
	"path"
	"strconv"
	"strings"
	"sync"
	"time"
)

// 在线流的「体检」：格式、体积、真实码率。
//
// 播放页那行「QQ 音乐 · 在线流 · 128k · MP3 · 3.9 MB」里，
// 平台和音质客户端自己就知道，但格式和体积只有拿到直链后才问得出来：
// 上游搜索接口不返回文件大小，客户端也拿不到响应头（播放器不暴露）。
// 所以服务端在这里用 Range: bytes=0-1 探一次，从 Content-Range 里取总长度。
//
// 为什么不在 /stream 响应头里带出去：播放器的 Range 请求是它自己发的，
// 客户端读不到响应头；而且播放页要在开播前就把这行画出来。

type onlineProbe struct {
	Format      string `json:"format"`
	SizeBytes   int64  `json:"sizeBytes"`
	BitrateKbps int    `json:"bitrateKbps"`
	ContentType string `json:"contentType,omitempty"`
}

type probeCacheEntry struct {
	info onlineProbe
	exp  time.Time
}

var (
	probeCacheMu sync.Mutex
	probeCache   = map[string]probeCacheEntry{}
)

const probeCacheTTL = 10 * time.Minute

func probeCacheGet(key string) (onlineProbe, bool) {
	probeCacheMu.Lock()
	defer probeCacheMu.Unlock()
	e, ok := probeCache[key]
	if !ok || time.Now().After(e.exp) {
		if ok {
			delete(probeCache, key)
		}
		return onlineProbe{}, false
	}
	return e.info, true
}

func probeCachePut(key string, info onlineProbe) {
	probeCacheMu.Lock()
	defer probeCacheMu.Unlock()
	// 清掉过期项，顺手把表压在一个可控大小
	if len(probeCache) > 256 {
		now := time.Now()
		for k, e := range probeCache {
			if now.After(e.exp) {
				delete(probeCache, k)
			}
		}
	}
	probeCache[key] = probeCacheEntry{info: info, exp: time.Now().Add(probeCacheTTL)}
}

// handleOnlineProbe 返回在线歌的格式与体积。
//
// 探测失败不算致命错误：客户端拿不到就少显示两段，歌照样能播。
// 所以这里即使 502 也只是一个可选信息接口，不阻塞播放。
func (a *App) handleOnlineProbe(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	source, id := q.Get("source"), q.Get("id")
	quality, pref := q.Get("quality"), q.Get("pref")
	key := strings.Join([]string{source, id, quality, pref}, "|")
	if info, ok := probeCacheGet(key); ok {
		writeJSON(w, 200, info)
		return
	}

	target, err := a.playableURL(r.Context(), source, id, quality, pref,
		q.Get("title"), q.Get("artist"))
	if err != nil {
		writeErr(w, 502, "stream_unavailable", err.Error())
		return
	}

	durMs := 0
	if n, e := strconv.Atoi(q.Get("duration")); e == nil && n > 0 {
		durMs = n
	}
	info := probeMedia(r.Context(), target, quality, durMs)
	if info.Format == "" && info.SizeBytes == 0 {
		writeErr(w, 502, "probe_failed", "上游没有返回可用的音频信息")
		return
	}
	probeCachePut(key, info)
	writeJSON(w, 200, info)
}

// probeMedia 只取头两个字节，靠 Content-Range 拿总长度。
//
// 不直接用 HEAD：部分音源/CDN 对 HEAD 返回 405 或干脆不给 Content-Length。
// Range 请求则几乎所有音频 CDN 都支持；不支持时退回整包的 Content-Length。
func probeMedia(ctx context.Context, target, quality string, durationMs int) onlineProbe {
	info := onlineProbe{Format: formatFromQuality(quality)}

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, target, nil)
	if err != nil {
		return info
	}
	req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
	req.Header.Set("Range", "bytes=0-1")

	resp, err := mediaClient.Do(req)
	if err != nil {
		return info
	}
	defer resp.Body.Close()
	// 只读两个字节就关，不让探测本身把整首歌拖下来
	_, _ = io.Copy(io.Discard, io.LimitReader(resp.Body, 64))
	if resp.StatusCode >= 400 && resp.StatusCode != http.StatusRequestedRangeNotSatisfiable {
		return info
	}

	ct := resp.Header.Get("Content-Type")
	info.ContentType = ct
	// 扩展名最可信：各家 CDN 的 Content-Type 常常统一是 application/octet-stream
	if f := formatFromPath(target); f != "" {
		info.Format = f
	} else if f := formatFromContentType(ct); f != "" {
		info.Format = f
	}

	size := int64(0)
	if cr := resp.Header.Get("Content-Range"); cr != "" {
		if i := strings.LastIndex(cr, "/"); i >= 0 && i+1 < len(cr) {
			size, _ = strconv.ParseInt(strings.TrimSpace(cr[i+1:]), 10, 64)
		}
	}
	if size <= 0 && resp.StatusCode == http.StatusOK {
		// 200 说明上游无视了 Range，Content-Length 就是整包大小
		size = resp.ContentLength
	}
	if size < 0 {
		size = 0
	}
	info.SizeBytes = size

	// 体积 ÷ 时长 = 实际平均码率，比枚举名上的标称值诚实
	if size > 0 && durationMs > 0 {
		info.BitrateKbps = int(size * 8 / int64(durationMs))
	}
	return info
}

// formatFromPath 从直链路径里认格式。查询串不参与，避免 ?type=mp3 这种误判。
func formatFromPath(raw string) string {
	u := raw
	if i := strings.IndexAny(u, "?#"); i >= 0 {
		u = u[:i]
	}
	ext := strings.ToLower(strings.TrimPrefix(path.Ext(u), "."))
	switch ext {
	case "mp3":
		return "MP3"
	case "flac":
		return "FLAC"
	case "m4a", "mp4":
		return "M4A"
	case "aac":
		return "AAC"
	case "ogg", "opus":
		return "OGG"
	case "wav":
		return "WAV"
	case "ape":
		return "APE"
	}
	return ""
}

func formatFromContentType(ct string) string {
	ct = strings.ToLower(strings.TrimSpace(ct))
	if i := strings.Index(ct, ";"); i >= 0 {
		ct = strings.TrimSpace(ct[:i])
	}
	switch ct {
	case "audio/mpeg", "audio/mp3", "audio/x-mpeg":
		return "MP3"
	case "audio/flac", "audio/x-flac":
		return "FLAC"
	case "audio/mp4", "audio/x-m4a", "audio/m4a":
		return "M4A"
	case "audio/aac", "audio/x-aac":
		return "AAC"
	case "audio/ogg", "audio/opus":
		return "OGG"
	case "audio/wav", "audio/x-wav":
		return "WAV"
	}
	return ""
}

// formatFromQuality 是最后的兜底：枚举名里就写着 MP3 / FLAC。
func formatFromQuality(q string) string {
	u := strings.ToUpper(q)
	switch {
	case strings.Contains(u, "FLAC"):
		return "FLAC"
	case strings.Contains(u, "APE"):
		return "APE"
	case strings.Contains(u, "AAC"):
		return "AAC"
	case strings.Contains(u, "MP3"):
		return "MP3"
	}
	return ""
}
