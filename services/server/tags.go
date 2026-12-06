package main

// 音频元数据解析：标签、内嵌封面、时长。
//
// 为什么自己算时长：扫描只需要一个数字，为此引入 ffmpeg 会让镜像从 22 MB 涨到 100 MB，
// 而 flac/mp3/m4a 三种主流格式的时长都能从文件头几十字节里直接读出来，不需要解码。
// 标签用 dhowden/tag，纯 Go、无 cgo，覆盖 ID3v1/v2、FLAC Vorbis、MP4 ilst、OGG。

import (
	"crypto/sha256"
	"encoding/binary"
	"encoding/hex"
	"io"
	"os"
	"path/filepath"
	"strings"

	"github.com/dhowden/tag"
)

// 超过这个大小的封面直接丢弃：多半是扫描件，存进库只会拖慢查询
const maxCoverBytes = 2 << 20

// MediaMeta 是一个音频文件的全部可用元信息。
// 标签缺失的字段保持零值，由调用方用文件名兜底。
type MediaMeta struct {
	Title       string
	Artist      string
	Album       string
	AlbumArtist string
	Genre       string
	TrackNo     int
	DiscNo      int
	Year        int
	DurationMS  int
	Cover       []byte
	CoverMIME   string
}

// readMediaMeta 解析单个音频文件。任何一步失败都不影响其余部分：
// 标签读不出来还有文件名，时长算不出来就是 0（客户端显示 --:--）。
func readMediaMeta(fullPath string) MediaMeta {
	var m MediaMeta

	if f, err := os.Open(fullPath); err == nil {
		if md, err := tag.ReadFrom(f); err == nil {
			m.Title = cleanTag(md.Title())
			m.Artist = cleanTag(md.Artist())
			m.Album = cleanTag(md.Album())
			m.AlbumArtist = cleanTag(md.AlbumArtist())
			m.Genre = cleanTag(md.Genre())
			m.Year = md.Year()
			m.TrackNo, _ = md.Track()
			m.DiscNo, _ = md.Disc()

			// dhowden/tag 对 "3/10" 这种带总数的写法会返回 0，
			// 而 ffmpeg、foobar2000 默认就是这么写的。回头从原始字段里捞。
			raw := md.Raw()
			if m.TrackNo == 0 {
				m.TrackNo = rawNumber(raw, "tracknumber", "track")
			}
			if m.DiscNo == 0 {
				m.DiscNo = rawNumber(raw, "discnumber", "disc", "disk")
			}
			if m.AlbumArtist == "" {
				m.AlbumArtist = cleanTag(rawText(raw, "albumartist", "album artist", "album_artist"))
			}
			if m.Genre == "" {
				m.Genre = cleanTag(rawText(raw, "genre"))
			}
			if p := md.Picture(); p != nil && len(p.Data) > 0 && len(p.Data) <= maxCoverBytes {
				m.Cover = p.Data
				m.CoverMIME = normalizeMIME(p.MIMEType, p.Ext, p.Data)
			}
		}
		f.Close()
	}

	switch strings.ToLower(filepath.Ext(fullPath)) {
	case ".flac":
		m.DurationMS = flacDurationMS(fullPath)
	case ".mp3":
		m.DurationMS = mp3DurationMS(fullPath)
	case ".m4a", ".mp4":
		m.DurationMS = mp4DurationMS(fullPath)
	case ".ogg", ".opus":
		m.DurationMS = oggDurationMS(fullPath)
	case ".wav":
		m.DurationMS = wavDurationMS(fullPath)
	}
	return m
}

// ---------------------------------------------------------------- 标签清洗

// rawText 按 key 不区分大小写地取值。
// 各格式的 key 风格不一样（ID3 用 TRACKNUMBER，Vorbis 用 TRACKNUMBER，MP4 用 ©nam），
// 这里统一成小写比较，省得为每种格式写一套映射。
func rawText(raw map[string]interface{}, keys ...string) string {
	if raw == nil {
		return ""
	}
	for k, v := range raw {
		lk := strings.ToLower(k)
		for _, want := range keys {
			if lk == want {
				if s, ok := v.(string); ok {
					return s
				}
			}
		}
	}
	return ""
}

// rawNumber 取 "3" 或 "3/10" 形式的序号，只保留斜杠前的部分。
func rawNumber(raw map[string]interface{}, keys ...string) int {
	s := strings.TrimSpace(rawText(raw, keys...))
	if i := strings.IndexAny(s, "/-"); i > 0 {
		s = strings.TrimSpace(s[:i])
	}
	n := 0
	for _, r := range s {
		if r < '0' || r > '9' {
			return n
		}
		n = n*10 + int(r-'0')
		if n > 9999 {
			return 0
		}
	}
	return n
}

// cleanTag 去掉不可见的空字符和首尾空白。
// 有些 tagger 会在字符串末尾塞 \x00 或 BOM，直接进数据库会让排序和搜索都变奇怪。
func cleanTag(s string) string {
	s = strings.TrimSpace(strings.ReplaceAll(s, "\x00", ""))
	s = strings.TrimPrefix(s, "\ufeff")
	return strings.TrimSpace(s)
}

// normalizeMIME 优先用标签声明的类型，声明缺失或不合法时按文件头魔数判断。
// 不做这一步，<img> 拿到 application/octet-stream 会直接不渲染。
func normalizeMIME(declared, ext string, data []byte) string {
	d := strings.ToLower(strings.TrimSpace(declared))
	if strings.HasPrefix(d, "image/") {
		return d
	}
	if m := sniffImageMIME(data); m != "" {
		return m
	}
	switch strings.ToLower(ext) {
	case "png":
		return "image/png"
	case "gif":
		return "image/gif"
	case "webp":
		return "image/webp"
	case "bmp":
		return "image/bmp"
	}
	return "image/jpeg"
}

func sniffImageMIME(b []byte) string {
	switch {
	case len(b) > 3 && b[0] == 0xFF && b[1] == 0xD8:
		return "image/jpeg"
	case len(b) > 8 && string(b[:8]) == "\x89PNG\r\n\x1a\n":
		return "image/png"
	case len(b) > 6 && string(b[:6]) == "GIF89a",
		len(b) > 6 && string(b[:6]) == "GIF87a":
		return "image/gif"
	case len(b) > 12 && string(b[:4]) == "RIFF" && string(b[8:12]) == "WEBP":
		return "image/webp"
	}
	return ""
}

// coverHashOf 给封面内容算一个稳定短哈希，同一张专辑的多首歌只存一份。
func coverHashOf(data []byte) string {
	sum := sha256.Sum256(data)
	return hex.EncodeToString(sum[:16])
}

// ---------------------------------------------------------------- FLAC

// flacDurationMS 读 STREAMINFO：采样率 20 bit、总采样数 36 bit，都在同一块里。
// 这是精确值，不依赖码率估算。
func flacDurationMS(path string) int {
	f, err := os.Open(path)
	if err != nil {
		return 0
	}
	defer f.Close()

	var hdr [4]byte
	if _, err := io.ReadFull(f, hdr[:]); err != nil || string(hdr[:]) != "fLaC" {
		return 0
	}

	// 元数据块头：1 字节（最后一块标志 + 类型），3 字节大端长度
	for {
		var bh [4]byte
		if _, err := io.ReadFull(f, bh[:]); err != nil {
			return 0
		}
		last := bh[0]&0x80 != 0
		typ := bh[0] & 0x7F
		size := int(bh[1])<<16 | int(bh[2])<<8 | int(bh[3])

		if typ == 0 { // STREAMINFO，固定 34 字节
			buf := make([]byte, size)
			if _, err := io.ReadFull(f, buf); err != nil || len(buf) < 18 {
				return 0
			}
			v := binary.BigEndian.Uint64(buf[10:18])
			rate := int(v >> 44)
			total := int64(v & 0xFFFFFFFFF)
			if rate <= 0 || total <= 0 {
				return 0
			}
			return int(total * 1000 / int64(rate))
		}
		if _, err := f.Seek(int64(size), io.SeekCurrent); err != nil {
			return 0
		}
		if last {
			return 0
		}
	}
}

// ---------------------------------------------------------------- MP3

var mp3BitrateV1L3 = [16]int{0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0}
var mp3BitrateV2L3 = [16]int{0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0}
var mp3SampleRate = map[int][3]int{
	3: {44100, 48000, 32000}, // MPEG1
	2: {22050, 24000, 16000}, // MPEG2
	0: {11025, 12000, 8000},  // MPEG2.5
}

// mp3DurationMS 优先读 Xing/Info 头里的总帧数（VBR 也准），
// 没有这个头就按首帧码率当 CBR 估算。
func mp3DurationMS(path string) int {
	f, err := os.Open(path)
	if err != nil {
		return 0
	}
	defer f.Close()

	st, err := f.Stat()
	if err != nil {
		return 0
	}
	fileSize := st.Size()

	// 跳过 ID3v2：10 字节头 + syncsafe 长度，有 footer 再加 10
	var id3 [10]byte
	audioStart := int64(0)
	if n, _ := f.ReadAt(id3[:], 0); n == 10 && string(id3[:3]) == "ID3" {
		size := int64(id3[6])<<21 | int64(id3[7])<<14 | int64(id3[8])<<7 | int64(id3[9])
		audioStart = 10 + size
		if id3[5]&0x10 != 0 {
			audioStart += 10
		}
	}

	buf := make([]byte, 64*1024)
	n, _ := f.ReadAt(buf, audioStart)
	buf = buf[:n]

	// 找第一帧同步字：11 个 1
	pos := -1
	for i := 0; i+4 <= len(buf); i++ {
		if buf[i] == 0xFF && buf[i+1]&0xE0 == 0xE0 {
			pos = i
			break
		}
	}
	if pos < 0 {
		return 0
	}

	h := buf[pos : pos+4]
	ver := int((h[1] >> 3) & 0x03)
	layer := int((h[1] >> 1) & 0x03) // 1=Layer III
	brIdx := int(h[2] >> 4)
	srIdx := int((h[2] >> 2) & 0x03)
	padding := int((h[2] >> 1) & 0x01)
	mono := int(h[3]>>6) == 3

	rates, ok := mp3SampleRate[ver]
	if !ok || srIdx == 3 {
		return 0
	}
	sampleRate := rates[srIdx]
	if sampleRate == 0 {
		return 0
	}

	// Layer III 的 side info 长度决定 Xing 头在哪
	var sideInfo int
	if ver == 3 {
		if mono {
			sideInfo = 17
		} else {
			sideInfo = 32
		}
	} else {
		if mono {
			sideInfo = 9
		} else {
			sideInfo = 17
		}
	}

	xing := pos + 4 + sideInfo
	if xing+8 <= len(buf) && (string(buf[xing:xing+4]) == "Xing" || string(buf[xing:xing+4]) == "Info") {
		flags := binary.BigEndian.Uint32(buf[xing+4 : xing+8])
		if flags&0x01 != 0 && xing+12 <= len(buf) {
			frames := int(binary.BigEndian.Uint32(buf[xing+8 : xing+12]))
			spf := 1152
			if ver != 3 {
				spf = 576
			}
			if frames > 0 {
				return frames * spf * 1000 / sampleRate
			}
		}
	}

	bitrates := mp3BitrateV1L3
	if ver != 3 {
		bitrates = mp3BitrateV2L3
	}
	if brIdx == 0 || brIdx == 15 {
		return 0
	}
	// 位率表只对 Layer III 成立；Layer I/II 在音乐库里几乎见不到，直接放弃
	if layer != 1 {
		return 0
	}
	kbps := bitrates[brIdx]
	if kbps == 0 {
		return 0
	}
	audioBytes := fileSize - audioStart - int64(padding)
	if audioBytes <= 0 {
		return 0
	}
	return int(audioBytes * 8 / int64(kbps))
}

// ---------------------------------------------------------------- MP4 / M4A

// mp4DurationMS 找 moov/mvhd 里的 timescale 与 duration。
// moov 可能在整个文件末尾（非 faststart 编码），所以按 atom 长度跳着找，不整文件读入。
func mp4DurationMS(path string) int {
	f, err := os.Open(path)
	if err != nil {
		return 0
	}
	defer f.Close()

	st, err := f.Stat()
	if err != nil {
		return 0
	}
	return findMoovMVHD(f, 0, st.Size(), 0)
}

func findMoovMVHD(f *os.File, start, end int64, depth int) int {
	if depth > 4 {
		return 0
	}
	pos := start
	for pos+8 <= end {
		var hdr [16]byte
		if _, err := f.ReadAt(hdr[:8], pos); err != nil {
			return 0
		}
		size := int64(binary.BigEndian.Uint32(hdr[:4]))
		typ := string(hdr[4:8])
		hdrLen := int64(8)
		if size == 1 {
			if _, err := f.ReadAt(hdr[:16], pos); err != nil {
				return 0
			}
			size = int64(binary.BigEndian.Uint64(hdr[8:16]))
			hdrLen = 16
		} else if size == 0 {
			size = end - pos
		}
		if size < hdrLen || pos+size > end {
			return 0
		}

		switch typ {
		case "moov":
			if v := findMoovMVHD(f, pos+hdrLen, pos+size, depth+1); v > 0 {
				return v
			}
		case "mvhd":
			return parseMVHD(f, pos+hdrLen, size-hdrLen)
		}
		pos += size
	}
	return 0
}

func parseMVHD(f *os.File, off, size int64) int {
	if size < 20 {
		return 0
	}
	buf := make([]byte, size)
	if _, err := f.ReadAt(buf, off); err != nil {
		return 0
	}
	version := buf[0]
	var timescale uint32
	var duration uint64
	if version == 1 {
		if len(buf) < 32 {
			return 0
		}
		timescale = binary.BigEndian.Uint32(buf[20:24])
		duration = binary.BigEndian.Uint64(buf[24:32])
	} else {
		if len(buf) < 20 {
			return 0
		}
		timescale = binary.BigEndian.Uint32(buf[12:16])
		duration = uint64(binary.BigEndian.Uint32(buf[16:20]))
	}
	if timescale == 0 || duration == 0 {
		return 0
	}
	return int(duration * 1000 / uint64(timescale))
}

// ---------------------------------------------------------------- OGG / Opus

// oggDurationMS 用末页的 granule position（总采样数）除以采样率。
// Opus 的 granule 恒按 48 kHz 计，即使原始采样率不同。
func oggDurationMS(path string) int {
	f, err := os.Open(path)
	if err != nil {
		return 0
	}
	defer f.Close()

	// 先看第一页的 ident 头拿采样率
	head := make([]byte, 128)
	n, _ := f.ReadAt(head, 0)
	head = head[:n]
	if len(head) < 32 || string(head[:4]) != "OggS" {
		return 0
	}
	// page header 27 字节 + segment 表，ident packet 紧跟其后
	segCount := int(head[26])
	dataOff := 27 + segCount
	if dataOff+8 > len(head) {
		return 0
	}
	rate := 0
	switch {
	case len(head) > dataOff+7 && string(head[dataOff:dataOff+7]) == "\x01vorbis":
		// 0x01 "vorbis" + version(4) + channels(1) 之后是采样率
		if len(head) >= dataOff+16 {
			rate = int(binary.LittleEndian.Uint32(head[dataOff+12 : dataOff+16]))
		}
	case len(head) > dataOff+8 && string(head[dataOff:dataOff+8]) == "OpusHead":
		rate = 48000
	}
	if rate <= 0 {
		return 0
	}

	// 末页：从尾部找最后一个 "OggS"，granule 在页头偏移 6..14
	st, err := f.Stat()
	if err != nil {
		return 0
	}
	const tail = 64 * 1024
	start := st.Size() - tail
	if start < 0 {
		start = 0
	}
	buf := make([]byte, st.Size()-start)
	n, _ = f.ReadAt(buf, start)
	buf = buf[:n]
	idx := -1
	for i := len(buf) - 4; i >= 0; i-- {
		if buf[i] == 'O' && buf[i+1] == 'g' && buf[i+2] == 'g' && buf[i+3] == 'S' {
			idx = i
			break
		}
	}
	if idx < 0 || idx+14 > len(buf) {
		return 0
	}
	granule := int64(binary.LittleEndian.Uint64(buf[idx+6 : idx+14]))
	if granule <= 0 {
		return 0
	}
	return int(granule * 1000 / int64(rate))
}

// ---------------------------------------------------------------- WAV

// wavDurationMS 用 fmt 块的 byteRate 除 data 块大小，PCM 精确。
func wavDurationMS(path string) int {
	f, err := os.Open(path)
	if err != nil {
		return 0
	}
	defer f.Close()

	var hdr [12]byte
	if _, err := io.ReadFull(f, hdr[:]); err != nil || string(hdr[:4]) != "RIFF" || string(hdr[8:12]) != "WAVE" {
		return 0
	}

	byteRate := 0
	for {
		var ch [8]byte
		if _, err := io.ReadFull(f, ch[:]); err != nil {
			return 0
		}
		id := string(ch[:4])
		size := int64(binary.LittleEndian.Uint32(ch[4:8]))

		switch id {
		case "fmt ":
			buf := make([]byte, size)
			if _, err := io.ReadFull(f, buf); err != nil || len(buf) < 12 {
				return 0
			}
			byteRate = int(binary.LittleEndian.Uint32(buf[8:12]))
			// 内容已读完，只补奇数长度的对齐字节
			if size%2 == 1 {
				if _, err := f.Seek(1, io.SeekCurrent); err != nil {
					return 0
				}
			}
		case "data":
			if byteRate > 0 && size > 0 {
				return int(size * 1000 / int64(byteRate))
			}
			return 0
		default:
			// 未知块整段跳过（LIST、fact 之类），注意块按偶数字节对齐
			if _, err := f.Seek(size+size%2, io.SeekCurrent); err != nil {
				return 0
			}
		}
	}
}
