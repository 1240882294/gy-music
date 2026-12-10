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
  /** 每个歌单的加入顺序：歌单 id -> 曲目 key 列表，最新加的排最前 */
  playlistOrder?: Record<string, string[]>;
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

  /* ------------------------------------------------------------ 歌单加入顺序 */

  /**
   * 记一次「把某首歌加进某歌单」，最新的排到最前面。
   *
   * 服务端已经把新歌的 position 排到最小，但鸿蒙端打开歌单时是把「本地曲目」
   * 和「在线曲目」分两段拼的，在线那段整体压在本地后面，新加的在线歌就会掉到
   * 队伍末尾。这里在客户端记一份「谁先进来」的顺序，打开歌单时据此重排，
   * 保证刚加的那首永远在第 1 个，旧歌依次往下叠。只改鸿蒙端，不碰服务端。
   */
  notePlaylistAdd(playlistId: number, trackKey: string): void {
    if (this.state.playlistOrder === undefined || this.state.playlistOrder === null) {
      this.state.playlistOrder = {};
    }
    const id = String(playlistId);
    const prev = this.state.playlistOrder[id];
    const next: string[] = [trackKey];
    if (prev !== undefined && prev !== null) {
      for (let i = 0; i < prev.length; i++) {
        if (prev[i] !== trackKey) next.push(prev[i]);
      }
    }
    this.state.playlistOrder[id] = next;
    this.saveState();
  }

  /** 取某歌单记下来的加入顺序（最新在前） */
  playlistOrder(playlistId: number): string[] {
    if (this.state.playlistOrder === undefined || this.state.playlistOrder === null) return [];
    const v = this.state.playlistOrder[String(playlistId)];
    return v === undefined || v === null ? [] : v;
  }

  /** 从歌单删掉一首歌时，同步把顺序记录里的它清掉 */
  notePlaylistRemove(playlistId: number, trackKey: string): void {
    if (this.state.playlistOrder === undefined || this.state.playlistOrder === null) return;
    const id = String(playlistId);
    const prev = this.state.playlistOrder[id];
    if (prev === undefined || prev === null) return;
    const next: string[] = [];
    for (let i = 0; i < prev.length; i++) {
      if (prev[i] !== trackKey) next.push(prev[i]);
    }
    this.state.playlistOrder[id] = next;
    this.saveState();
  }

  /** 歌单整个删掉时，把它的顺序记录也丢了 */
  dropPlaylist(playlistId: number): void {
    if (this.state.playlistOrder === undefined || this.state.playlistOrder === null) return;
    this.state.playlistOrder[String(playlistId)] = [];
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
