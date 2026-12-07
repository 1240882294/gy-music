package main

import (
	"encoding/binary"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
)

// 歌曲详情。
//
// 列表里的 Track 只带够列表用的字段（标题、歌手、时长、格式）；
// 详情页要显示「平均码率 / 采样率 / 文件类型 / 文件路径」，
// 这些必须从音频文件本身读——数据库里没存，也不值得为它加一列再全库重扫。
// 一次请求读几十字节的文件头就能拿到，代价可以忽略。

type TrackDetail struct {
	Track
	FileName     string `json:"fileName"`
	FilePath     string `json:"filePath"`
	BitrateKbps  int    `json:"bitrateKbps"`
	SampleRateHz int    `json:"sampleRateHz"`
	Channels     int    `json:"channels"`
	BitDepth     int    `json:"bitDepth"`
}

func (a *App) handleTrackDetail(w http.ResponseWriter, r *http.Request) {
	id, err := strconv.ParseInt(params(r)["id"], 10, 64)
	if err != nil {
		writeErr(w, 400, "bad_request", "invalid id")
		return
	}

	var t Track
	err = a.db.QueryRowContext(r.Context(), `
		SELECT id, title, artist, album, album_artist, genre, track_no, disc_no, year,
		       format, size_bytes, duration_ms, cover_hash <> '', path
		FROM tracks WHERE id = $1`, id).Scan(
		&t.ID, &t.Title, &t.Artist, &t.Album, &t.AlbumArtist, &t.Genre,
		&t.TrackNo, &t.DiscNo, &t.Year, &t.Format, &t.SizeBytes, &t.DurationMS,
		&t.HasCover, &t.Path)
	if err != nil {
		writeErr(w, 404, "not_found", "track not found")
		return
	}

	d := TrackDetail{Track: t, FileName: filepath.Base(filepath.FromSlash(t.Path))}
	if st, ok := a.probeTrack(t.Path, t.DurationMS, t.SizeBytes); ok {
		d.SampleRateHz = st.rate
		d.Channels = st.channels
		d.BitDepth = st.bits
	}
	d.BitrateKbps = avgBitrate(t.SizeBytes, t.DurationMS)

	// 客户端只显示相对路径（/music/音乐/...），不暴露容器的真实挂载点
	d.FilePath = "/music/" + strings.TrimPrefix(filepath.ToSlash(t.Path), "/")
	writeJSON(w, 200, d)
}

// avgBitrate 用文件大小 / 时长算平均码率，比只读首帧更能代表整首。
func avgBitrate(size int64, durationMs int) int {
	if size <= 0 || durationMs <= 0 {
		return 0
	}
	// bytes*8 / 秒 / 1000 = bytes*8 / 毫秒
	return int(size * 8 / int64(durationMs))
}

type probeStat struct {
	rate     int
	channels int
	bits     int
}

// probeTrack 读取音频头，拿采样率/声道/位深。解析不了就返回 false，
// 详情页只是少显示两行，不影响任何功能。
func (a *App) probeTrack(rel string, durationMs int, size int64) (probeStat, bool) {
	if rel == "" {
		return probeStat{}, false
	}
	abs := filepath.Join(a.cfg.MusicDir, filepath.FromSlash(rel))
	f, err := os.Open(abs)
	if err != nil {
		return probeStat{}, false
	}
	defer f.Close()

	ext := strings.ToLower(filepath.Ext(abs))
	switch ext {
	case ".mp3":
		if st, ok := probeMP3(f); ok {
			return st, true
		}
	case ".flac":
		if st, ok := probeFLAC(f); ok {
			return st, true
		}
	}
	return probeStat{}, false
}

// probeMP3 跳 ID3 后找第一帧同步字，采样率与声道在帧头里。
func probeMP3(f *os.File) (probeStat, bool) {
	var id3 [10]byte
	start := int64(0)
	if n, _ := f.ReadAt(id3[:], 0); n == 10 && string(id3[:3]) == "ID3" {
		size := int64(id3[6])<<21 | int64(id3[7])<<14 | int64(id3[8])<<7 | int64(id3[9])
		start = 10 + size
		if id3[5]&0x10 != 0 {
			start += 10
		}
	}
	buf := make([]byte, 16*1024)
	n, _ := f.ReadAt(buf, start)
	buf = buf[:n]
	for i := 0; i+4 <= len(buf); i++ {
		if buf[i] != 0xFF || buf[i+1]&0xE0 != 0xE0 {
			continue
		}
		ver := int((buf[i+1] >> 3) & 0x03)
		srIdx := int((buf[i+2] >> 2) & 0x03)
		rates, ok := mp3SampleRate[ver]
		if !ok || srIdx == 3 {
			return probeStat{}, false
		}
		mode := int(buf[i+3] >> 6) // 3 = 单声道
		ch := 2
		if mode == 3 {
			ch = 1
		}
		return probeStat{rate: rates[srIdx], channels: ch}, true
	}
	return probeStat{}, false
}

// probeFLAC 解析 STREAMINFO：采样率 20bit、声道 3bit、位深 5bit。
func probeFLAC(f *os.File) (probeStat, bool) {
	var magic [4]byte
	if _, err := io.ReadFull(f, magic[:]); err != nil || string(magic[:]) != "fLaC" {
		return probeStat{}, false
	}
	for {
		var bh [4]byte
		if _, err := io.ReadFull(f, bh[:]); err != nil {
			return probeStat{}, false
		}
		last := bh[0]&0x80 != 0
		typ := bh[0] & 0x7F
		size := int(bh[1])<<16 | int(bh[2])<<8 | int(bh[3])
		if typ == 0 {
			buf := make([]byte, size)
			if _, err := io.ReadFull(f, buf); err != nil || len(buf) < 18 {
				return probeStat{}, false
			}
			v := binary.BigEndian.Uint64(buf[10:18])
			return probeStat{
				rate:     int(v >> 44),
				channels: int((v>>41)&0x07) + 1,
				bits:     int((v>>36)&0x1F) + 1,
			}, true
		}
		if _, err := f.Seek(int64(size), io.SeekCurrent); err != nil {
			return probeStat{}, false
		}
		if last {
			return probeStat{}, false
		}
	}
}
