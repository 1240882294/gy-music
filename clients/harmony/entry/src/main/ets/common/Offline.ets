import { common } from '@kit.AbilityKit';
import { fileIo as fs } from '@kit.CoreFileKit';
import { http } from '@kit.NetworkKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Track, CachedAudio, trackKey } from './Models';

const TAG = 'GYOffline';

/**
 * 鸿蒙端离线层，结构对齐 Android 的 OfflineCache：
 *
 * - 接口快照（列表、榜单、猜你想听、歌单）落在 filesDir/offline/api/ 下，
 *   联网成功就覆盖，断网时原样读回来。界面因此不会变成空白。
 * - 音频缓存单独放 filesDir/offline/audio/，清理缓存时清掉它，
 *   但不动 API 快照——用户要的是"清歌不清界面"。
 */
export class Offline {
  private apiDir: string = '';
  private audioDir: string = '';
  private indexPath: string = '';
  private index: CachedAudio[] = [];
  private ready: boolean = false;
  private downloading: string[] = [];

  async init(ctx: common.UIAbilityContext): Promise<void> {
    const root = ctx.filesDir + '/offline';
    this.apiDir = root + '/api';
    this.audioDir = root + '/audio';
    this.indexPath = root + '/audio_index.json';
    this.mkdir(this.apiDir);
    this.mkdir(this.audioDir);
    this.loadIndex();
    this.ready = true;
  }

  private mkdir(dir: string): void {
    try {
      if (!fs.accessSync(dir)) {
        fs.mkdirSync(dir, true);
      }
    } catch (e) {
      hilog.warn(0x0000, TAG, 'mkdir %{public}s: %{public}s', dir, (e as Error).message);
    }
  }

  /* ------------------------------------------------------------ 接口快照 */

  put(key: string, text: string): void {
    if (!this.ready || key.length === 0) return;
    try {
      const p = this.apiDir + '/' + this.fileName(key) + '.json';
      const f = fs.openSync(p, fs.OpenMode.READ_WRITE | fs.OpenMode.CREATE | fs.OpenMode.TRUNC);
      fs.writeSync(f.fd, text);
      fs.closeSync(f);
    } catch (e) {
      hilog.warn(0x0000, TAG, 'snapshot write failed: %{public}s', (e as Error).message);
    }
  }

  get(key: string): string {
    if (!this.ready) return '';
    try {
      const p = this.apiDir + '/' + this.fileName(key) + '.json';
      if (!fs.accessSync(p)) return '';
      return fs.readTextSync(p);
    } catch (e) {
      return '';
    }
  }

  count(): number {
    try {
      return fs.listFileSync(this.apiDir).length;
    } catch (e) {
      return 0;
    }
  }

  bytes(): number {
    let total = 0;
    try {
      const names = fs.listFileSync(this.apiDir);
      for (let i = 0; i < names.length; i++) {
        total += fs.statSync(this.apiDir + '/' + names[i]).size;
      }
    } catch (e) {
      // 目录还不存在就是 0
    }
    return total;
  }

  clearSnapshots(): void {
    try {
      const names = fs.listFileSync(this.apiDir);
      for (let i = 0; i < names.length; i++) {
        fs.unlinkSync(this.apiDir + '/' + names[i]);
      }
    } catch (e) {
      hilog.warn(0x0000, TAG, 'clear snapshot: %{public}s', (e as Error).message);
    }
  }

  private fileName(key: string): string {
    let out = '';
    for (let i = 0; i < key.length; i++) {
      const c = key.charCodeAt(i);
      const ok = (c >= 48 && c <= 57) || (c >= 65 && c <= 90) || (c >= 97 && c <= 122) || c === 45 || c === 95;
      out += ok ? key.charAt(i) : '_';
    }
    return out;
  }

  /* ------------------------------------------------------------ 音频缓存 */

  private loadIndex(): void {
    try {
      if (!fs.accessSync(this.indexPath)) {
        this.index = [];
        return;
      }
      const text = fs.readTextSync(this.indexPath);
      const arr = JSON.parse(text) as CachedAudio[];
      this.index = arr === undefined || arr === null ? [] : arr;
    } catch (e) {
      this.index = [];
    }
  }

  private saveIndex(): void {
    try {
      const f = fs.openSync(this.indexPath, fs.OpenMode.READ_WRITE | fs.OpenMode.CREATE | fs.OpenMode.TRUNC);
      fs.writeSync(f.fd, JSON.stringify(this.index));
      fs.closeSync(f);
    } catch (e) {
      hilog.warn(0x0000, TAG, 'save index: %{public}s', (e as Error).message);
    }
  }

  /** 命中返回本地绝对路径，未缓存返回空串 */
  audioPath(t: Track): string {
    const k = trackKey(t);
    for (let i = 0; i < this.index.length; i++) {
      if (this.index[i].key === k) {
        const p = this.index[i].file;
        return fs.accessSync(p) ? p : '';
      }
    }
    return '';
  }

  audioBytes(): number {
    let total = 0;
    for (let i = 0; i < this.index.length; i++) {
      total += this.index[i].bytes;
    }
    return total;
  }

  audioCount(): number {
    return this.index.length;
  }

  cachedTracks(): Track[] {
    const out: Track[] = [];
    for (let i = 0; i < this.index.length; i++) {
      out.push(this.index[i].track);
    }
    return out;
  }

  isCached(t: Track): boolean {
    return this.audioPath(t).length > 0;
  }

  /**
   * 边听边存：起播后把这首歌整份拉下来，下次断网还能放。
   * 失败静默——缓存是加分项，不能因为它打断播放。
   */
  async saveAudio(ctx: common.UIAbilityContext, url: string, t: Track): Promise<boolean> {
    if (!this.ready) return false;
    const k = trackKey(t);
    if (this.audioPath(t).length > 0) return true;
    for (let i = 0; i < this.downloading.length; i++) {
      if (this.downloading[i] === k) return false;
    }
    this.downloading.push(k);
    const file = this.audioDir + '/' + this.hashName(k) + '.mp3';
    try {
      const req = http.createHttp();
      const resp = await req.request(url, {
        method: http.RequestMethod.GET,
        expectDataType: http.HttpDataType.ARRAY_BUFFER,
        connectTimeout: 15000,
        readTimeout: 120000
      });
      req.destroy();
      if (resp.responseCode < 200 || resp.responseCode >= 300) {
        return false;
      }
      const buf = resp.result as ArrayBuffer;
      if (buf.byteLength <= 0) return false;
      const f = fs.openSync(file, fs.OpenMode.READ_WRITE | fs.OpenMode.CREATE | fs.OpenMode.TRUNC);
      fs.writeSync(f.fd, buf);
      fs.closeSync(f);
      const size = fs.statSync(file).size;
      if (size <= 0) {
        try { fs.unlinkSync(file); } catch (e) { /* ignore */ }
        return false;
      }
      // 同一首重新缓存时先删旧条目
      this.removeEntry(k, false);
      const item: CachedAudio = { key: k, file: file, bytes: size, at: Date.now(), track: t };
      this.index.push(item);
      this.saveIndex();
      return true;
    } catch (e) {
      hilog.warn(0x0000, TAG, 'cache audio failed: %{public}s', (e as Error).message);
      try {
        if (fs.accessSync(file)) fs.unlinkSync(file);
      } catch (e2) {
        // 半成品清不掉也不影响播放
      }
      return false;
    } finally {
      const rest: string[] = [];
      for (let i = 0; i < this.downloading.length; i++) {
        if (this.downloading[i] !== k) rest.push(this.downloading[i]);
      }
      this.downloading = rest;
    }
  }

  private removeEntry(key: string, delFile: boolean): void {
    const next: CachedAudio[] = [];
    for (let i = 0; i < this.index.length; i++) {
      const it = this.index[i];
      if (it.key === key) {
        if (delFile) {
          try { fs.unlinkSync(it.file); } catch (e) { /* ignore */ }
        }
      } else {
        next.push(it);
      }
    }
    this.index = next;
  }

  clearAudio(): void {
    for (let i = 0; i < this.index.length; i++) {
      try {
        fs.unlinkSync(this.index[i].file);
      } catch (e) {
        // 文件可能已被系统清掉
      }
    }
    this.index = [];
    this.saveIndex();
  }

  /** 超出上限时删最旧的几条，默认 200 首 */
  trimAudio(maxCount: number): void {
    if (this.index.length <= maxCount) return;
    this.index.sort((a: CachedAudio, b: CachedAudio) => a.at - b.at);
    while (this.index.length > maxCount) {
      const it = this.index.shift();
      if (it !== undefined) {
        try { fs.unlinkSync(it.file); } catch (e) { /* ignore */ }
      }
    }
    this.saveIndex();
  }

  private hashName(s: string): string {
    let h = 2166136261;
    for (let i = 0; i < s.length; i++) {
      h = h ^ s.charCodeAt(i);
      h = Math.imul(h, 16777619);
    }
    return (h >>> 0).toString(16);
  }
}
