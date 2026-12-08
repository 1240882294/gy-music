import { preferences } from '@kit.ArkData';
import { common } from '@kit.AbilityKit';
import { fileIo as fs } from '@kit.CoreFileKit';
import { Track } from './Models';

const SEP = '\u0001';

/** 落盘的一份播放现场：队列 + 当前曲 + 进度 */
export interface QueueState {
  queue: Track[];
  currentKey: string;
  posMs: number;
}

interface StateFile {
  queue?: Track[];
  currentKey?: string;
  posMs?: number;
  rankBang?: string;
  onlineQuality?: string;
}

/**
 * 客户端本地偏好：搜索历史、歌词偏移、播放队列。
 *
 * 队列没塞进 preferences：300 首的 JSON 有几十 KB，放文件更稳，
 * 而且 preferences 的 flush 是整份重写，播放中频繁写会卡。
 */
export class Store {
  private sp: preferences.Preferences | null = null;
  private statePath: string = '';
  private state: StateFile = {};
  lyricOffset: number = 0;
  private hist: string[] = [];

  async init(ctx: common.UIAbilityContext): Promise<void> {
    this.sp = await preferences.getPreferences(ctx, 'gymusic_ui');
    this.statePath = ctx.filesDir + '/play_state.json';
    const raw = (await this.sp.get('searchHist', '')) as string;
    this.hist = this.split(raw);
    const off = (await this.sp.get('lyricOffset', 0)) as number;
    this.lyricOffset = off;
    this.loadState();
  }

  private loadState(): void {
    if (this.statePath.length === 0) return;
    try {
      if (!fs.accessSync(this.statePath)) {
        this.state = {};
        return;
      }
      const text = fs.readTextSync(this.statePath);
      this.state = JSON.parse(text) as StateFile;
      if (this.state === null || this.state === undefined) this.state = {};
    } catch (e) {
      this.state = {};
    }
  }

  private saveState(): void {
    if (this.statePath.length === 0) return;
    try {
      const f = fs.openSync(this.statePath, fs.OpenMode.READ_WRITE | fs.OpenMode.CREATE | fs.OpenMode.TRUNC);
      fs.writeSync(f.fd, JSON.stringify(this.state));
      fs.closeSync(f);
    } catch (e) {
      // 落盘失败不影响播放
    }
  }

  /* ------------------------------------------------------------ 队列 */

  loadQueue(): QueueState {
    const q = this.state.queue;
    const s: QueueState = {
      queue: q === undefined || q === null ? [] : q,
      currentKey: this.state.currentKey === undefined ? '' : this.state.currentKey,
      posMs: this.state.posMs === undefined ? 0 : this.state.posMs
    };
    return s;
  }

  saveQueue(queue: Track[], currentKey: string, posMs: number): void {
    this.state.queue = queue.length > 300 ? queue.slice(0, 300) : queue;
    this.state.currentKey = currentKey;
    this.state.posMs = posMs;
    this.saveState();
  }

  savePosition(posMs: number): void {
    this.state.posMs = posMs;
    this.saveState();
  }

  /* ------------------------------------------------------------ 偏好 */

  get rankBang(): string {
    const v = this.state.rankBang;
    return v === undefined || v.length === 0 ? 'kw:16' : v;
  }

  setRankBang(v: string): void {
    this.state.rankBang = v;
    this.saveState();
  }

  get onlineQuality(): string {
    const v = this.state.onlineQuality;
    return v === undefined ? '' : v;
  }

  setOnlineQuality(v: string): void {
    this.state.onlineQuality = v;
    this.saveState();
  }

  /* ------------------------------------------------------------ 搜索历史 */

  private split(raw: string): string[] {
    if (raw.length === 0) return [];
    const out: string[] = [];
    const parts = raw.split(SEP);
    for (let i = 0; i < parts.length && out.length < 8; i++) {
      const v = parts[i].trim();
      if (v.length > 0) out.push(v);
    }
    return out;
  }

  searchHistory(): string[] {
    return this.hist.slice();
  }

  async addSearch(q: string): Promise<string[]> {
    const key = q.trim();
    if (key.length === 0) return this.hist;
    const next: string[] = [key];
    for (let i = 0; i < this.hist.length; i++) {
      if (this.hist[i].toLowerCase() !== key.toLowerCase() && next.length < 8) {
        next.push(this.hist[i]);
      }
    }
    this.hist = next;
    if (this.sp !== null) {
      await this.sp.put('searchHist', next.join(SEP));
      await this.sp.flush();
    }
    return this.hist.slice();
  }

  async clearSearch(): Promise<void> {
    this.hist = [];
    if (this.sp !== null) {
      await this.sp.put('searchHist', '');
      await this.sp.flush();
    }
  }

  async setLyricOffset(v: number): Promise<void> {
    this.lyricOffset = v;
    if (this.sp !== null) {
      await this.sp.put('lyricOffset', v);
      await this.sp.flush();
    }
  }
}
