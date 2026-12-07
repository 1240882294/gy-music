import { http } from '@kit.NetworkKit';
import { preferences } from '@kit.ArkData';
import { common } from '@kit.AbilityKit';

export interface Track {
  id: number;
  title: string;
  artist: string;
  album: string;
  genre?: string;
  year?: number;
  format: string;
  durationMs: number;
  hasCover: boolean;
  playedAt?: string;
}

export interface LyricLine {
  timeMs: number;
  text: string;
}

export interface UpdateAsset {
  platform: string;
  arch: string;
  name: string;
  url: string;
  size: number;
  sha256: string;
}

export interface ChangelogEntry {
  version: string;
  date: string;
  title: string;
  notes: string[];
}

export interface UpdateInfo {
  current: string;
  latest: string;
  hasUpdate: boolean;
  mandatory: boolean;
  notes: string;
  assets: UpdateAsset[];
  sources: string[];
  error: string;
}

interface LoginResp {
  token: string;
  user: string;
  role: string;
  displayName: string;
}

interface TrackListResp {
  items: Track[];
  total?: number;
  date?: string;
}

interface FavIdsResp {
  ids: number[];
}

interface ChangelogResp {
  current: string;
  history: ChangelogEntry[];
}

interface LyricResp {
  lines: LyricLine[];
}

interface LoginReq {
  username: string;
  password: string;
}

/**
 * 鸿蒙端 API。选路逻辑与 Android / 桌面端一致：
 * 并发探测 /healthz，取最快，缓存，失败再重探。
 */
export class Api {
  base: string = '';
  token: string = '';
  user: string = '';
  role: string = 'user';
  private store: preferences.Preferences | null = null;

  async init(ctx: common.UIAbilityContext): Promise<void> {
    this.store = await preferences.getPreferences(ctx, 'gymusic');
    this.base = await this.get('server', '');
    this.token = await this.get('token', '');
    this.user = await this.get('user', '');
  }

  private async get(key: string, def: string): Promise<string> {
    if (this.store === null) return def;
    const v = await this.store.get(key, def);
    return v as string;
  }

  private async put(key: string, value: string): Promise<void> {
    if (this.store === null) return;
    await this.store.put(key, value);
    await this.store.flush();
  }

  async saveServer(url: string): Promise<void> {
    this.base = url;
    await this.put('server', url);
  }

  async logout(): Promise<void> {
    this.token = '';
    await this.put('token', '');
  }

  private async request(path: string, method: http.RequestMethod, body: string): Promise<string> {
    if (this.base.length === 0) {
      throw new Error('还没有配置服务器地址');
    }
    const req = http.createHttp();
    const header: Record<string, string> = {
      'Content-Type': 'application/json'
    };
    if (this.token.length > 0) {
      header['Authorization'] = 'Bearer ' + this.token;
    }
    try {
      const resp = await req.request(this.base + path, {
        method: method,
        header: header,
        extraData: body,
        connectTimeout: 8000,
        readTimeout: 15000
      });
      const text = resp.result as string;
      if (resp.responseCode >= 200 && resp.responseCode < 300) {
        return text;
      }
      let msg = 'HTTP ' + resp.responseCode;
      try {
        const err = JSON.parse(text) as Record<string, string>;
        if (err['message'] !== undefined) msg = err['message'];
      } catch (e) {
        // 保持原始状态码
      }
      throw new Error(msg);
    } finally {
      req.destroy();
    }
  }

  /** 单条链路探测，返回毫秒；不可达返回 -1 */
  async probe(url: string): Promise<number> {
    const t0 = Date.now();
    const req = http.createHttp();
    try {
      const resp = await req.request(url.replace(/\/$/, '') + '/healthz', {
        method: http.RequestMethod.GET,
        connectTimeout: 1200,
        readTimeout: 1200
      });
      if (resp.responseCode === 200) return Date.now() - t0;
      return -1;
    } catch (e) {
      return -1;
    } finally {
      req.destroy();
    }
  }

  /** 并发探测所有候选，取最快 */
  async pick(candidates: string[]): Promise<string> {
    const tasks: Promise<number>[] = [];
    for (let i = 0; i < candidates.length; i++) {
      tasks.push(this.probe(candidates[i]));
    }
    const results = await Promise.all(tasks);
    let best = -1;
    let bestIdx = -1;
    for (let i = 0; i < results.length; i++) {
      if (results[i] >= 0 && (best < 0 || results[i] < best)) {
        best = results[i];
        bestIdx = i;
      }
    }
    if (bestIdx < 0) {
      throw new Error('所有地址都连不上');
    }
    return candidates[bestIdx];
  }

  async login(username: string, password: string): Promise<void> {
    const body: LoginReq = { username: username, password: password };
    const text = await this.request('/api/v1/auth/login', http.RequestMethod.POST, JSON.stringify(body));
    const r = JSON.parse(text) as LoginResp;
    this.token = r.token;
    this.user = r.user;
    this.role = r.role;
    await this.put('token', r.token);
    await this.put('user', r.user);
  }

  async tracks(limit: number = 500): Promise<Track[]> {
    const text = await this.request('/api/v1/library/tracks?limit=' + limit, http.RequestMethod.GET, '');
    const r = JSON.parse(text) as TrackListResp;
    return r.items === undefined ? [] : r.items;
  }

  async daily(limit: number = 30, refresh: number = 0): Promise<Track[]> {
    const extra = refresh > 0 ? '&refresh=' + refresh : '';
    const text = await this.request('/api/v1/recommend/daily?limit=' + limit + extra,
      http.RequestMethod.GET, '');
    const r = JSON.parse(text) as TrackListResp;
    return r.items === undefined ? [] : r.items;
  }

  async similar(id: number, limit: number = 20): Promise<Track[]> {
    const text = await this.request('/api/v1/recommend/similar?id=' + id + '&limit=' + limit,
      http.RequestMethod.GET, '');
    const r = JSON.parse(text) as TrackListResp;
    return r.items === undefined ? [] : r.items;
  }

  async favorites(limit: number = 500): Promise<Track[]> {
    const text = await this.request('/api/v1/favorites?limit=' + limit, http.RequestMethod.GET, '');
    const r = JSON.parse(text) as TrackListResp;
    return r.items === undefined ? [] : r.items;
  }

  async favoriteIds(): Promise<number[]> {
    const text = await this.request('/api/v1/favorites/ids', http.RequestMethod.GET, '');
    const r = JSON.parse(text) as FavIdsResp;
    return r.ids === undefined ? [] : r.ids;
  }

  async setFavorite(id: number, on: boolean): Promise<void> {
    await this.request('/api/v1/favorites/' + id,
      on ? http.RequestMethod.PUT : http.RequestMethod.DELETE, '');
  }

  async history(limit: number = 60): Promise<Track[]> {
    const text = await this.request('/api/v1/history?limit=' + limit, http.RequestMethod.GET, '');
    const r = JSON.parse(text) as TrackListResp;
    return r.items === undefined ? [] : r.items;
  }

  /** 起播时上报一条播放记录，服务端的「最近播放」和推荐都靠它。 */
  async reportPlay(id: number): Promise<void> {
    await this.request('/api/v1/history/' + id, http.RequestMethod.POST, '{}');
  }

  async search(q: string, limit: number = 50): Promise<Track[]> {
    const text = await this.request(
      '/api/v1/library/search?limit=' + limit + '&q=' + encodeURIComponent(q),
      http.RequestMethod.GET, '');
    const r = JSON.parse(text) as TrackListResp;
    return r.items === undefined ? [] : r.items;
  }

  async lyrics(id: number): Promise<LyricLine[]> {
    const text = await this.request('/api/v1/lyrics/' + id, http.RequestMethod.GET, '');
    const r = JSON.parse(text) as LyricResp;
    return r.lines === undefined ? [] : r.lines;
  }

  /** current 传客户端自身版本，服务端据此判断是否有更新。 */
  async checkUpdate(current: string): Promise<UpdateInfo> {
    const text = await this.request(
      '/api/v1/system/update/check?current=' + encodeURIComponent(current) + '&platform=harmony',
      http.RequestMethod.GET, '');
    return JSON.parse(text) as UpdateInfo;
  }

  async changelog(): Promise<ChangelogEntry[]> {
    const text = await this.request('/api/v1/system/changelog', http.RequestMethod.GET, '');
    const r = JSON.parse(text) as ChangelogResp;
    return r.history === undefined ? [] : r.history;
  }

  streamUrl(id: number): string {
    // AVPlayer 不能自定义请求头，走 query token（服务端只对 stream/cover 放开）
    return this.base + '/api/v1/stream/' + id + '?token=' + encodeURIComponent(this.token);
  }

  coverUrl(id: number): string {
    return this.base + '/api/v1/cover/' + id + '?token=' + encodeURIComponent(this.token);
  }
}
