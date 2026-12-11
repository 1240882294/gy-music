/**
 * 鸿蒙端数据模型。字段与 Android 端 Models.kt 一一对应，
 * 保证同一份服务端响应在两端解析出来的东西是一样的。
 */

export interface Track {
  id: number;
  title: string;
  artist: string;
  album: string;
  format: string;
  durationMs: number;
  hasCover: boolean;
  /** 在线试听三件套，本地曲库的歌为空 */
  onlineSource?: string;
  onlineId?: string;
  onlineQuality?: string;
  /** 在线结果的封面是外部 URL；本地歌仍走 /cover/{id} */
  coverUrl?: string;
  playedAt?: string;
  /** 收藏时间：本地来自 favorites.favoritedAt，在线来自 online_favorites.createdAt。
   *  「喜欢」列表靠它把本地/在线两类歌按收藏先后统一排序，不再分段。 */
  favoritedAt?: string;
}

export interface OnlineSong {
  id: string;
  source: string;
  title: string;
  artist: string;
  album?: string;
  durationMs?: number;
  cover?: string;
  qualities?: string[];
  quality?: string;
  owned?: boolean;
  localId?: number;
  /** 在线收藏时间（服务端 online_favorites.createdAt），用于「喜欢」统一排序 */
  createdAt?: string;
}

export interface RankBoard {
  id: string;
  name: string;
}

export interface RankData {
  name: string;
  pub: string;
  items: OnlineSong[];
  bangs: RankBoard[];
  updatedAt?: string;
  nextAt?: string;
  refreshed?: boolean;
  stale?: boolean;
  warning?: string;
}

export interface GuessSong {
  kind: string;
  title: string;
  artist: string;
  album?: string;
  reason: string;
  seed?: string;
  durationMs?: number;
  localId?: number;
  format?: string;
  hasCover?: boolean;
  source?: string;
  songId?: string;
  quality?: string;
  cover?: string;
}

export interface GuessArtist {
  name: string;
  weight: number;
}

export interface GuessData {
  items: GuessSong[];
  artists: GuessArtist[];
  localPlays: number;
  onlinePlays: number;
  favorites: number;
  updatedAt?: string;
  nextAt?: string;
  refreshed?: boolean;
  stale?: boolean;
  warning?: string;
  note?: string;
}

export interface LyricLine {
  timeMs: number;
  text: string;
}

export interface ChangelogEntry {
  version: string;
  date: string;
  title: string;
  notes: string[];
}

export interface UpdateAsset {
  platform: string;
  arch: string;
  name: string;
  url: string;
  size: number;
  sha256: string;
}

export interface UpdateInfo {
  current: string;
  latest: string;
  hasUpdate: boolean;
  mandatory: boolean;
  notes: string;
  assets: UpdateAsset[];
  sources: string[];
  warning?: string;
  error: string;
}

export interface Playlist {
  id: number;
  name: string;
  description?: string;
  trackCount: number;
  durationMs: number;
  coverTrackId?: number;
  /** 非空表示从外部平台导入：qq / kg / kw / wy */
  origin?: string;
  cover?: string;
  onlineCount?: number;
}

/** 歌单里的一条流媒体曲目。与服务端 playlist_online_items 对齐。 */
export interface PlaylistOnlineItem {
  source: string;
  songId: string;
  title: string;
  artist: string;
  album?: string;
  cover?: string;
  durationMs?: number;
  quality?: string;
  position?: number;
}

export interface PlaylistDetail {
  playlist: Playlist;
  items: Track[];
  onlineItems: PlaylistOnlineItem[];
  total?: number;
}

/** 外部歌单解析结果 */
export interface ExtPlaylistInfo {
  platform: string;
  platformName: string;
  playlistId: string;
  name: string;
  cover?: string;
  count: number;
  tracks: PlaylistOnlineItem[];
  warning?: string;
}

export interface LibraryAccess {
  allowUserLibrary: boolean;
  isAdmin: boolean;
  canReadLibrary: boolean;
}

/** 在线曲目 → 统一的 Track，交给 playTrack 走在线流 */
export function fromPlaylistOnline(i: PlaylistOnlineItem): Track {
  const t: Track = {
    id: hashId(str(i.source) + ':' + str(i.songId)),
    title: str(i.title),
    artist: str(i.artist),
    album: str(i.album),
    format: '在线',
    durationMs: num(i.durationMs),
    hasCover: str(i.cover).length > 0,
    onlineSource: str(i.source),
    onlineId: str(i.songId),
    onlineQuality: str(i.quality),
    coverUrl: str(i.cover)
  };
  return t;
}

export interface TrackDetail {
  id: number;
  title: string;
  artist: string;
  album: string;
  genre?: string;
  format: string;
  durationMs: number;
  sizeBytes: number;
  fileName: string;
  filePath: string;
  bitrateKbps: number;
  sampleRateHz: number;
  channels: number;
  bitDepth: number;
  year: number;
  trackNo: number;
}

/** 在线流的格式与体积：服务端探一次直链响应头才有，探测失败时字段为 0/空。 */
export interface OnlineMediaInfo {
  format: string;
  sizeBytes: number;
  bitrateKbps: number;
}

/** 服务端补的封面：查不到时 cover 为空串，客户端继续用首字占位。 */
export interface OnlineCover {
  cover: string;
  source?: string;
}

/** 本地音频缓存条目：播放过的在线歌存一份，断网还能放。 */
export interface CachedAudio {
  key: string;
  file: string;
  bytes: number;
  at: number;
  track: Track;
}

/* ---------------------------------------------------------------- 工具 */

export function str(v: string | undefined): string {
  return v === undefined || v === null ? '' : v;
}

export function num(v: number | undefined): number {
  return v === undefined || v === null ? 0 : v;
}

export function bool(v: boolean | undefined): boolean {
  return v === true;
}

export function online(t: Track): boolean {
  const id = t.onlineId;
  return id !== undefined && id !== null && id.length > 0;
}

/** 在线歌的稳定 key，队列去重、缓存文件名都用它 */
export function trackKey(t: Track): string {
  if (online(t)) {
    return 'on:' + str(t.onlineSource) + ':' + str(t.onlineId) + ':' + str(t.onlineQuality);
  }
  return 'lo:' + t.id;
}

/** FNV-1a，用来给在线歌分配一个不会撞本地号的负 id */
export function hashId(s: string): number {
  let h = 2166136261;
  for (let i = 0; i < s.length; i++) {
    h = h ^ s.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  h = h >>> 0;
  return -(Math.abs(h) % 1000000000) - 1;
}

/** 复制一首歌并打上收藏时间。ArkTS 不支持对象展开（arkts-no-spread），显式构造。 */
export function withFavTime(t: Track, favAt: string): Track {
  const out: Track = {
    id: t.id,
    title: t.title,
    artist: t.artist,
    album: t.album,
    format: t.format,
    durationMs: t.durationMs,
    hasCover: t.hasCover,
    onlineSource: t.onlineSource,
    onlineId: t.onlineId,
    onlineQuality: t.onlineQuality,
    coverUrl: t.coverUrl,
    playedAt: t.playedAt,
    favoritedAt: favAt
  };
  return out;
}

export function fromOnlineSong(s: OnlineSong): Track {
  const t: Track = {
    id: hashId(str(s.source) + ':' + str(s.id)),
    title: str(s.title),
    artist: str(s.artist),
    album: str(s.album),
    format: '在线',
    durationMs: num(s.durationMs),
    hasCover: str(s.cover).length > 0,
    onlineSource: str(s.source),
    onlineId: str(s.id),
    onlineQuality: str(s.quality),
    coverUrl: str(s.cover),
    favoritedAt: str(s.createdAt)
  };
  return t;
}

export function fromGuessSong(g: GuessSong): Track {
  const lid = num(g.localId);
  if (lid > 0) {
    const t: Track = {
      id: lid,
      title: str(g.title),
      artist: str(g.artist),
      album: str(g.album),
      format: str(g.format).length > 0 ? str(g.format) : '本地',
      durationMs: num(g.durationMs),
      hasCover: bool(g.hasCover)
    };
    return t;
  }
  const t2: Track = {
    id: hashId(str(g.source) + ':' + str(g.songId)),
    title: str(g.title),
    artist: str(g.artist),
    album: str(g.album),
    format: '在线',
    durationMs: num(g.durationMs),
    hasCover: str(g.cover).length > 0,
    onlineSource: str(g.source),
    onlineId: str(g.songId),
    onlineQuality: str(g.quality),
    coverUrl: str(g.cover)
  };
  return t2;
}

/** 4:05；取不到时长返回空串，不显示 --:-- 这种噪音 */
export function fmtDuration(ms: number): string {
  if (ms <= 0) return '';
  const total = Math.floor(ms / 1000);
  const m = Math.floor(total / 60);
  const s = total % 60;
  return m + ':' + (s < 10 ? '0' + s : String(s));
}

export function fmtSize(bytes: number): string {
  if (bytes <= 0) return '';
  if (bytes < 1024 * 1024) return Math.round(bytes / 1024) + ' KB';
  return (Math.round(bytes / 1024 / 1024 * 10) / 10).toFixed(1) + ' MB';
}

export function qualityLabel(q: string): string {
  const s = str(q).toUpperCase();
  if (s.indexOf('FLAC') >= 0) return 'FLAC';
  if (s.indexOf('APE') >= 0) return 'APE';
  if (s.indexOf('MP3') >= 0) return 'MP3';
  if (s.indexOf('M4A') >= 0) return 'M4A';
  return str(q);
}

export function sampleRateLabel(hz: number): string {
  if (hz <= 0) return '';
  if (hz % 1000 === 0) return (hz / 1000) + ' kHz';
  return (hz / 1000).toFixed(1) + ' kHz';
}

export function greeting(): string {
  const h = new Date().getHours();
  if (h >= 5 && h <= 10) return '早上好';
  if (h >= 11 && h <= 13) return '中午好';
  if (h >= 14 && h <= 17) return '下午好';
  if (h >= 18 && h <= 22) return '晚上好';
  return '夜深了';
}

/** 相对时间：3 天前 / 2 小时前 */
export function relTime(iso: string): string {
  if (str(iso).length === 0) return '';
  const t = Date.parse(iso);
  if (isNaN(t)) return '';
  const diff = Date.now() - t;
  if (diff < 0) return '刚刚';
  const min = Math.floor(diff / 60000);
  if (min < 1) return '刚刚';
  if (min < 60) return min + ' 分钟前';
  const hour = Math.floor(min / 60);
  if (hour < 24) return hour + ' 小时前';
  const day = Math.floor(hour / 24);
  if (day < 30) return day + ' 天前';
  return Math.floor(day / 30) + ' 个月前';
}
