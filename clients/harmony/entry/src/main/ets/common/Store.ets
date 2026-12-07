import { preferences } from '@kit.ArkData';
import { common } from '@kit.AbilityKit';

const SEP = '\u0001';

/**
 * 客户端本地偏好：搜索历史、歌词偏移。
 * 单独开一个 preferences 文件，避免和服务器地址、token 混在一起。
 */
export class Store {
  private sp: preferences.Preferences | null = null;
  lyricOffset: number = 0;
  private hist: string[] = [];

  async init(ctx: common.UIAbilityContext): Promise<void> {
    this.sp = await preferences.getPreferences(ctx, 'gymusic_ui');
    const raw = (await this.sp.get('searchHist', '')) as string;
    this.hist = this.split(raw);
    const off = (await this.sp.get('lyricOffset', 0)) as number;
    this.lyricOffset = off;
  }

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
