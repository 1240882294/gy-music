import { http } from '@kit.NetworkKit';
import { preferences } from '@kit.ArkData';
import { common } from '@kit.AbilityKit';
import { util } from '@kit.ArkTS';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { Offline } from './Offline';
import {
  Track, OnlineSong, RankData, RankBoard, GuessData, GuessSong, GuessArtist,
  LyricLine, ChangelogEntry, UpdateInfo, Playlist, TrackDetail,
  PlaylistDetail, ExtPlaylistInfo, LibraryAccess, PlaylistOnlineItem,
  OnlineMediaInfo,
  OnlineCover,
  str, num, bool, fromOnlineSong
} from './Models';

/**
 * 服务器前面套了反向代理认证（Lucky 的网页认证、Nginx auth_request 之类）时，
 * 被拦下的请求拿到的不是我们的 JSON，而是一张 HTML 登录页；也可能是 302 跳过去。
 *
 * 客户端不认这一层，就会把它当成普通 HTTP 错误；音频流更直接被播放器判成
 * 「源不可用」，界面上只剩一句 failed to prepare。所以统一在这里认出来，
 * 换成一句能指导操作的提示——用户看到「放行 /api/」就知道该去哪儿改。
 */
const AUTH_GATE_MSG: string = '服务器开启了网页认证，需在 Lucky 里放行 /api/ 路径';

function looksLikeAuthGate(code: number, text: string): boolean {
  if (code >= 300 && code < 400) return true;
  if (text.length === 0) return false;
  const t = text.replace(/^\s+/, '').toLowerCase();
  if (t.length < 5) return false;
  return t.indexOf('<!doctype') === 0 || t.indexOf('<html') === 0 ||
    t.indexOf('<head') === 0 || t.indexOf('<body') === 0;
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

/**
 * 一条待同步的写操作（离线写队列）。
 *
 * 本地优先：写操作先落进这个队列并持久化，再尝试发；发成功就划掉，
 * 断网/失败就留着，等联网后 flushPending 补传。所有条目都是幂等接口
 * （收藏、历史、加/删歌单曲目等服务端都做了去重），重放不会产生重复数据。
 * 创建歌单是非幂等的（依赖服务端返回的 id），不入队，仍要求在线。
 */
interface PendingWrite {
  /** 去重键：同一资源的同类操作只保留最新一条，避免队列无限膨胀 */
  key: string;
  /**
   * 请求方法存方法名字符串。
   * 坑：http.RequestMethod 在鸿蒙是字符串枚举（值就是 "POST"/"PUT"…），
   * 0.10.67 用 Number(method) 存成 NaN，还原时全部匹配失败 → 写操作全变 GET，
   * 服务端没执行却被队列当成成功，于是「收藏/加歌单显示成功但列表没有」。
   */
  method: string;
  path: string;
  body: string;
  at: number;
}

/** RequestMethod 转方法名；同为枚举类型，可直接比较 */
function methodName(m: http.RequestMethod): string {
  if (m === http.RequestMethod.POST) return 'POST';
  if (m === http.RequestMethod.PUT) return 'PUT';
  if (m === http.RequestMethod.DELETE) return 'DELETE';
  return 'GET';
}

/** 方法名还原成 RequestMethod；不允许断言，显式映射。鸿蒙没有 PATCH。 */
function toMethod(s: string): http.RequestMethod {
  if (s === 'POST') return http.RequestMethod.POST;
  if (s === 'PUT') return http.RequestMethod.PUT;
  if (s === 'DELETE') return http.RequestMethod.DELETE;
  return http.RequestMethod.GET;
}

/**
 * 在线收藏列表里的一行。服务端字段是 songId，而 OnlineSong.id 是「在线歌自己的 id」，
 * 两者得手动对上——直接 as OnlineSong[] 会得到一堆 id 为 undefined 的行，
 * 结果就是收藏明明成功了，爱心还是空心（isOnlineFav 比不到）。
 */
interface OnlineFavRow {
  source: string;
  songId: string;
  title: string;
  artist: string;
  album?: string;
  cover?: string;
  durationMs?: number;
  quality?: string;
  createdAt?: string;
}

/**
 * 把字符串按 UTF-8 编成字节，用作 POST 正文。
 *
 * 为什么要走 ArrayBuffer 而不是直接给字符串：带中文的正文交给系统 HTTP 栈时，
 * 长度/编码容易对不上（有版本按字符数算 Content-Length，一个汉字 3 字节），
 * 服务端读不满就提前断开，客户端只看到网络错误——界面上就是「连接不上服务器」。
 * 登录、收藏本地歌这些正文全是 ASCII，所以一直没暴露；一带上中文歌名就必炸。
 */
function utf8Body(text: string): ArrayBuffer {
  const enc = new util.TextEncoder();
  return enc.encodeInto(text).buffer as ArrayBuffer;
}

/** 是否纯 ASCII：是的话沿用字符串正文，不走字节路径（这条路径已经验证过是通的） */
function isAscii(text: string): boolean {
  for (let i = 0; i < text.length; i++) {
    if (text.charCodeAt(i) > 0x7F) return false;
  }
  return true;
}

interface ChangelogResp {
  current: string;
  history: ChangelogEntry[];
}

interface LyricResp {
  lines: LyricLine[];
  hint?: string;
}

interface LoginReq {
  username: string;
  password: string;
}

interface OnlineSearchResp {
  items: OnlineSong[];
  note?: string;
}

interface RankResp {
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

interface GuessResp {
  items: GuessSong[];
  artists: GuessArtist[];
  localPlays?: number;
  onlinePlays?: number;
  favorites?: number;
  updatedAt?: string;
  nextAt?: string;
  refreshed?: boolean;
  stale?: boolean;
  warning?: string;
  note?: string;
}

interface PlaylistListResp {
  items: Playlist[];
}

interface ImportPlaylistResp {
  playlist: Playlist;
  imported: number;
  platform: string;
  warning?: string;
}

interface DetailResp {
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

interface OnlineDownloadReq {
  source: string;
  id: string;
  title: string;
  artist: string;
  album: string;
  quality: string;
  /** 可选码率列表；服务端用它排序挑档，空数组表示听服务端安排 */
  qualities: string[];
  pref: string;
}

interface OnlineFavReq {
  source: string;
  /** 服务端字段名是 songId（不是 id），写错会被判成「source 与 songId 必填」 */
  songId: string;
  title: string;
  artist: string;
  album: string;
  cover: string;
  durationMs: number;
  quality: string;
}

/** 搜索一次的结果：在线结果 + 服务端给的提示语 */
export interface OnlineSearchResult {
  items: OnlineSong[];
  note: string;
}

/** 出厂内置服务器：装完即用，用户在设置里改过之后以本地保存的为准。 */
export const DEFAULT_SERVER: string = 'https://gy.jypp.top:6433';

/**
 * 鸿蒙端 API。选路逻辑与 Android / 桌面端一致：并发探测 /healthz，取最快。
 *
 * 所有列表接口都带一个 cacheKey：成功就把原文存进离线快照，
 * 网络失败时把上一次的原文读回来——这样断网不是"白屏"，而是"停在昨天"。
 */
export class Api {
  base: string = DEFAULT_SERVER;
  token: string = '';
  user: string = '';
  /** 服务器上设的显示名；没设过就是空串，界面回退到用户名 */
  displayName: string = '';
  role: string = 'user';
  /**
   * 「在线音质」偏好，用服务端认的枚举：standard / high / lossless / auto。
   *
   * 取流和探测都得带上它。只改客户端传的 quality 是不够的——搜索接口
   * 给的 quality 是这首歌的最高档（多半是 FLAC），服务端在一档拿不到时会
   * 回退到最高码率，于是设置里选「标准」照样放无损，看着像开关坏了。
   * 带上 pref，服务端会按偏好那档回源，回退链也以它为先。
   */
  pref: string = 'auto';
  /** 最近一次请求是否走了离线快照 */
  offline: boolean = false;
  private store: preferences.Preferences | null = null;
  private cache: Offline | null = null;
  /** 离线写队列：本地先落盘，联网后补传。init 时从 Preferences 恢复 */
  private pending: PendingWrite[] = [];
  /** 防止多个写操作同时 flush 造成重复发送 */
  private flushing: boolean = false;

  async init(ctx: common.UIAbilityContext, cache: Offline): Promise<void> {
    this.cache = cache;
    this.store = await preferences.getPreferences(ctx, 'gymusic');
    this.base = await this.get('server', '');
    if (this.base.length === 0) {
      this.base = DEFAULT_SERVER;
    }
    this.token = await this.get('token', '');
    this.user = await this.get('user', '');
    this.displayName = await this.get('displayName', '');
    await this.loadPending();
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

  private async request(path: string, method: http.RequestMethod, body: string,
    cacheKey: string = '', readTimeout: number = 15000): Promise<string> {
    if (this.base.length === 0) {
      throw new Error('还没有配置服务器地址');
    }
    const req = http.createHttp();
    const header: Record<string, string> = { 'Content-Type': 'application/json' };
    if (this.token.length > 0) {
      header['Authorization'] = 'Bearer ' + this.token;
    }
    try {
      // 空 body 不传 extraData：DELETE 带一个空串时，有些系统版本会在发请求前
      // 就抛「参数错误」，看起来像连不上服务器。
      const opt: http.HttpRequestOptions = {
        method: method,
        header: header,
        connectTimeout: 8000,
        readTimeout: readTimeout
      };
      if (body.length > 0) {
        // 纯 ASCII 走字符串（现成可用），带中文才改发字节，避免长度按字符数算
        opt.extraData = isAscii(body) ? body : utf8Body(body);
      }

      // 第一段只包住「真正发请求」：原生层抛错才算网络不通。
      // 以前把整段响应处理（含 401/429 等业务错误）一起放进 try，
      // 非 2xx 时抛出的「密码错误」「登录过于频繁」没有 HTTP 前缀，
      // 又被 catch 当成网络异常改写成「连接不上服务器」——登录失败永远看不出真实原因。
      let resp: http.HttpResponse | null = null;
      try {
        resp = await req.request(this.base + path, opt);
      } catch (e) {
        const err = e as Error;
        this.offline = true;
        /*
         * 原生层抛错时把原因写进日志：以前一律显示「连接不上服务器」，
         * 但超时、编码长度对不上、TLS 失败、域名解析失败其实是不同的病，
         * 不打出来就没法定位。
         */
        hilog.error(0x0000, 'GYApi', 'request failed: ' + path + ' -> ' + err.message);
        if (cacheKey.length > 0 && this.cache !== null) {
          const cached = this.cache.get(cacheKey);
          if (cached.length > 0) return cached;
        }
        throw new Error('连接不上服务器');
      }
      if (resp === null) {
        throw new Error('连接不上服务器');
      }
      const text: string = resp.result as string;
      // 滑动续期：服务端在 token 过半时静默换发新 token，存下后就不会再过期。
      // 头名大小写按系统实现可能不同，忽略大小写找一次。
      if (resp.header !== undefined && resp.header !== null) {
        const hdr = resp.header as Record<string, string>;
        const keys = Object.keys(hdr);
        for (let i = 0; i < keys.length; i++) {
          if (keys[i].toLowerCase() === 'x-new-token') {
            const fresh = hdr[keys[i]];
            if (fresh.length > 0 && fresh !== this.token) {
              this.token = fresh;
              await this.put('token', fresh);
            }
            break;
          }
        }
      }
      // 先认反代认证：302 到登录页、或 2xx 直接回一张 HTML 登录页。
      // 不认就会落到下面当成普通 HTTP 错误，甚至被兜成「连接不上服务器」。
      if (looksLikeAuthGate(resp.responseCode, text)) {
        throw new Error(AUTH_GATE_MSG);
      }
      if (resp.responseCode >= 200 && resp.responseCode < 300) {
        this.offline = false;
        if (cacheKey.length > 0 && this.cache !== null) {
          this.cache.put(cacheKey, text);
        }
        return text;
      }
      // 非 2xx：服务端明确回了 JSON，就把真实原因原样交给界面。
      // 401 显示「密码错误 / 账号不存在」，429 显示「登录尝试过于频繁…」，
      // 只有连响应都收不到时才叫「连接不上服务器」。
      let msg = 'HTTP ' + resp.responseCode;
      try {
        const err = JSON.parse(text) as Record<string, string>;
        const m: string | undefined = err['message'];
        if (m !== undefined && m.length > 0) msg = m;
      } catch (e) {
        // 保持原始状态码
      }
      if (msg === 'HTTP 401') msg = '账号或密码错误';
      if (msg === 'HTTP 429') msg = '登录尝试过于频繁，请稍后再试';
      throw new Error(msg);
    } finally {
      req.destroy();
    }
  }

  /* ============================================================ 离线写队列
   * 本地优先：所有幂等写操作先落本地队列，再尝试发往服务端；
   * 断网就留在队列里，联网成功后由 flushPending 自动补传。
   * 业务层的本地状态已经乐观更新，所以这里网络失败不抛给上层，
   * 免得把已经生效的本地改动又回滚掉。
   * ============================================================ */

  private async loadPending(): Promise<void> {
    try {
      if (this.store === null) return;
      const raw = (await this.store.get('pendingWrites', '')) as string;
      if (raw.length === 0) {
        this.pending = [];
        return;
      }
      const arr = JSON.parse(raw) as PendingWrite[];
      this.pending = arr === undefined || arr === null ? [] : arr;
    } catch (e) {
      this.pending = [];
    }
  }

  private async savePending(): Promise<void> {
    if (this.store === null) return;
    try {
      await this.store.put('pendingWrites', JSON.stringify(this.pending));
      await this.store.flush();
    } catch (e) {
      // 落盘失败不影响队列在内存里继续工作
    }
  }

  /** 待补传条数，供设置页/提示用 */
  pendingCount(): number {
    return this.pending.length;
  }

  /**
   * 入队一条写操作。同一 key 只保留最新一条（如同一首歌反复收藏/取消，
   * 最终状态由最后那条决定），避免断网期间队列无限膨胀。
   */
  private async enqueue(key: string, method: http.RequestMethod,
    path: string, body: string): Promise<void> {
    const next: PendingWrite[] = [];
    for (let i = 0; i < this.pending.length; i++) {
      if (this.pending[i].key !== key) next.push(this.pending[i]);
    }
    next.push({ key: key, method: methodName(method), path: path, body: body, at: Date.now() });
    this.pending = next;
    await this.savePending();
    // 入队后立刻试一次；断网会静默留在队列里
    await this.flushPending();
  }

  /**
   * 补传所有待办。逐条串行发送，成功的划掉，网络失败的保留等下次。
   * 返回本次成功条数。flushing 防止并发写操作时重复发送同一批。
   */
  async flushPending(): Promise<number> {
    if (this.flushing || this.pending.length === 0) return 0;
    // 还没登录/没配置地址就别发，等连上再说
    if (this.base.length === 0 || this.token.length === 0) return 0;
    this.flushing = true;
    let sent = 0;
    try {
      /*
       * 快照本批次要发的 key：发送 await 期间用户可能又操作（enqueue 会改
       * this.pending），绝不能用 this.pending = remain 整体覆盖，否则会把
       * 期间新入队的写丢掉。改为逐条成功后按 key 从实时队列移除。
       */
      const batch: PendingWrite[] = [];
      for (let i = 0; i < this.pending.length; i++) batch.push(this.pending[i]);
      for (let i = 0; i < batch.length; i++) {
        const w = batch[i];
        try {
          await this.request(w.path, toMethod(w.method), w.body);
          sent++;
          // 只删这一条，别的（含本批失败项、期间新入队项）都留在实时队列
          const next: PendingWrite[] = [];
          for (let j = 0; j < this.pending.length; j++) {
            if (this.pending[j].key !== w.key) next.push(this.pending[j]);
          }
          this.pending = next;
        } catch (e) {
          // 业务错误（HTTP 4xx/5xx）也保留：可能是临时的服务端抖动，
          // 重试幂等接口是安全的。认证网关拦截（302/HTML）尤其要留着，
          // 等用户在 Lucky 放行 /api/ 后自动补上。
        }
      }
      await this.savePending();
    } finally {
      this.flushing = false;
    }
    return sent;
  }

  /**
   * 幂等写操作的统一入口：先入队落本地，再尝试发送。
   * 断网时不抛错——本地状态已经乐观更新，队列会在联网后补传。
   */
  private async write(key: string, method: http.RequestMethod,
    path: string, body: string): Promise<void> {
    await this.enqueue(key, method, path, body);
  }

  /**
   * 播放失败时再问一句：到底是音源坏了，还是被反代认证网关拦了。
   *
   * 播放器（AVPlayer）只会说「源不可用」，302 和 403 在它眼里长得一样；
   * 这里用一次 1 字节的 Range 请求把答案问清楚，只有确认是认证拦截才返回提示，
   * 其他情况返回空串——免得把「音源 502」也误报成要改网关。
   */
  async diagnoseStream(url: string): Promise<string> {
    if (url.length === 0) return '';
    const req = http.createHttp();
    try {
      const resp = await req.request(url, {
        method: http.RequestMethod.GET,
        header: { 'Range': 'bytes=0-0' },
        connectTimeout: 5000,
        readTimeout: 5000
      });
      // result 可能是 ArrayBuffer（音频体），只有字符串才需要看首字符
      let body: string = '';
      if (typeof resp.result === 'string') {
        body = resp.result as string;
      }
      if (looksLikeAuthGate(resp.responseCode, body)) return AUTH_GATE_MSG;
      return '';
    } catch (e) {
      return '';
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
    this.displayName = r.displayName === undefined ? '' : r.displayName;
    this.role = r.role;
    await this.put('token', r.token);
    await this.put('user', r.user);
    await this.put('displayName', this.displayName);
  }

  /* ------------------------------------------------------------ 曲库 */

  async tracks(limit: number = 500): Promise<Track[]> {
    const text = await this.request('/api/v1/library/tracks?limit=' + limit,
      http.RequestMethod.GET, '', 'tracks');
    const r = JSON.parse(text) as TrackListResp;
    return r.items === undefined ? [] : r.items;
  }

  async daily(limit: number = 30, refresh: number = 0): Promise<Track[]> {
    const extra = refresh > 0 ? '&refresh=' + refresh : '';
    const text = await this.request('/api/v1/recommend/daily?limit=' + limit + extra,
      http.RequestMethod.GET, '', 'daily');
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
    const text = await this.request('/api/v1/favorites?limit=' + limit,
      http.RequestMethod.GET, '', 'favorites');
    const r = JSON.parse(text) as TrackListResp;
    return r.items === undefined ? [] : r.items;
  }

  async favoriteIds(): Promise<number[]> {
    const text = await this.request('/api/v1/favorites/ids',
      http.RequestMethod.GET, '', 'favids');
    const r = JSON.parse(text) as FavIdsResp;
    return r.ids === undefined ? [] : r.ids;
  }

  async setFavorite(id: number, on: boolean): Promise<void> {
    // 离线写队列：本地先记着，联网自动补传。收藏接口幂等，重放安全
    await this.write('fav:' + id,
      on ? http.RequestMethod.PUT : http.RequestMethod.DELETE,
      '/api/v1/favorites/' + id, '');
  }

  async history(limit: number = 60): Promise<Track[]> {
    const text = await this.request('/api/v1/history?limit=' + limit,
      http.RequestMethod.GET, '', 'history');
    const r = JSON.parse(text) as TrackListResp;
    return r.items === undefined ? [] : r.items;
  }

  async reportPlay(id: number): Promise<void> {
    // 播放历史幂等（服务端 30 秒判重），可入队补传
    await this.write('hist:' + id, http.RequestMethod.POST,
      '/api/v1/history/' + id, '{}');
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

  /**
   * 在线歌词。本地歌没配 lrc、也没有内嵌词时用它兜底——
   * 服务端三步取词（插件词库 → 歌曲详情 → 搜索），拿不到会带 hint 回来。
   */
  async onlineLyrics(t: Track): Promise<LyricLine[]> {
    const q: string = '/api/v1/plugins/sqmusic/lyric?source=' + encodeURIComponent(str(t.onlineSource)) +
      '&id=' + encodeURIComponent(str(t.onlineId)) +
      '&title=' + encodeURIComponent(t.title) +
      '&artist=' + encodeURIComponent(t.artist);
    const text = await this.request(q, http.RequestMethod.GET, '');
    const r = JSON.parse(text) as LyricResp;
    return r.lines === undefined ? [] : r.lines;
  }

  /** 歌词为空时页面显示的说明，比干巴巴一句「没有歌词」有用 */
  async lyricHint(t: Track): Promise<string> {
    try {
      const q: string = '/api/v1/plugins/sqmusic/lyric?source=' + encodeURIComponent(str(t.onlineSource)) +
        '&id=' + encodeURIComponent(str(t.onlineId)) +
        '&title=' + encodeURIComponent(t.title) +
        '&artist=' + encodeURIComponent(t.artist);
      const text = await this.request(q, http.RequestMethod.GET, '');
      const r = JSON.parse(text) as LyricResp;
      return str(r.hint);
    } catch (e) {
      return '';
    }
  }

  /* ------------------------------------------------------------ 榜单与猜你想听 */

  async rank(bang: string = 'kw:16', limit: number = 30, refresh: boolean = false): Promise<RankData> {
    const q = '/api/v1/plugins/sqmusic/rank?bang=' + encodeURIComponent(bang) +
      '&limit=' + limit + (refresh ? '&refresh=1' : '');
    /*
     * 强制刷新时服务端要回源 + 补封面，比平时慢得多，
     * 给它 25 秒；平时 15 秒就够。
     */
    let text = '';
    try {
      text = await this.request(q, http.RequestMethod.GET, '', 'rank_' + bang, refresh ? 25000 : 15000);
    } catch (e) {
      /*
       * 服务端回 502（上游音源挂了、被风控）时不要再甩给用户一个空榜单，
       * 手里有上次的快照就先顶上，界面会显示「这次没连上…」。
       */
      const cached = this.cache === null ? '' : this.cache.get('rank_' + bang);
      if (cached.length === 0) {
        throw e as Error;
      }
      text = cached;
      this.offline = true;
    }
    const r = JSON.parse(text) as RankResp;
    const items: OnlineSong[] = r.items === undefined ? [] : r.items;
    const bangs: RankBoard[] = r.bangs === undefined ? [] : r.bangs;
    const d: RankData = {
      name: str(r.name),
      pub: str(r.pub),
      items: items,
      bangs: bangs,
      updatedAt: str(r.updatedAt),
      nextAt: str(r.nextAt),
      refreshed: bool(r.refreshed),
      stale: bool(r.stale),
      warning: str(r.warning)
    };
    return d;
  }

  async guess(limit: number = 40, refresh: boolean = false): Promise<GuessData> {
    const q = '/api/v1/recommend/guess?limit=' + limit + (refresh ? '&refresh=1' : '');
    const text = await this.request(q, http.RequestMethod.GET, '', 'guess');
    const r = JSON.parse(text) as GuessResp;
    const d: GuessData = {
      items: r.items === undefined ? [] : r.items,
      artists: r.artists === undefined ? [] : r.artists,
      localPlays: num(r.localPlays),
      onlinePlays: num(r.onlinePlays),
      favorites: num(r.favorites),
      updatedAt: str(r.updatedAt),
      nextAt: str(r.nextAt),
      refreshed: bool(r.refreshed),
      stale: bool(r.stale),
      warning: str(r.warning),
      note: str(r.note)
    };
    return d;
  }

  /* ------------------------------------------------------------ 在线音源 */

  async onlineSearch(q: string, limit: number = 20, source: string = ''): Promise<OnlineSearchResult> {
    let path = '/api/v1/plugins/sqmusic/search?q=' + encodeURIComponent(q) + '&limit=' + limit;
    if (source.length > 0) path += '&source=' + encodeURIComponent(source);
    const text = await this.request(path, http.RequestMethod.GET, '');
    const r = JSON.parse(text) as OnlineSearchResp;
    const res: OnlineSearchResult = {
      items: r.items === undefined ? [] : r.items,
      note: str(r.note)
    };
    return res;
  }

  async reportOnlinePlay(t: Track): Promise<void> {
    if (t.onlineId === undefined) return;
    const body: Record<string, string> = {
      'source': str(t.onlineSource),
      'songId': str(t.onlineId),
      'title': t.title,
      'artist': t.artist,
      'album': t.album,
      'cover': str(t.coverUrl),
      'durationMs': String(t.durationMs),
      'quality': str(t.onlineQuality)
    };
    await this.write('ohist:' + str(t.onlineSource) + ':' + str(t.onlineId),
      http.RequestMethod.POST, '/api/v1/history/online', JSON.stringify(body));
  }

  async onlineFavorites(): Promise<OnlineSong[]> {
    const text = await this.request('/api/v1/favorites/online',
      http.RequestMethod.GET, '', 'online_favs');
    const raw = JSON.parse(text) as Record<string, Object>;
    const items = raw['items'] as OnlineFavRow[];
    if (items === undefined || items === null) return [];
    // songId → id：不转的话 OnlineSong.id 全是 undefined，爱心永远点不亮
    const out: OnlineSong[] = [];
    for (let i = 0; i < items.length; i++) {
      const r = items[i];
      out.push({
        id: str(r.songId),
        source: str(r.source),
        title: str(r.title),
        artist: str(r.artist),
        album: str(r.album),
        durationMs: num(r.durationMs),
        cover: str(r.cover),
        quality: str(r.quality),
        createdAt: str(r.createdAt)
      });
    }
    return out;
  }

  async onlineFavAdd(t: Track): Promise<void> {
    /*
     * 直接以查询串形式入队（正文留空）：部分鸿蒙机型发带中文的 POST 正文会断连，
     * 查询串那条链路一直稳，且服务端两种写法都认。这样 outbox 重放时也稳。
     * add/remove 共用 key 'onfav:source:id'，断网期间反复点只保留最终状态。
     */
    const q = '/api/v1/favorites/online?source=' + encodeURIComponent(str(t.onlineSource)) +
      '&songId=' + encodeURIComponent(str(t.onlineId)) +
      '&title=' + encodeURIComponent(t.title) +
      '&artist=' + encodeURIComponent(t.artist) +
      '&album=' + encodeURIComponent(t.album) +
      '&cover=' + encodeURIComponent(str(t.coverUrl)) +
      '&durationMs=' + t.durationMs +
      '&quality=' + encodeURIComponent(str(t.onlineQuality));
    await this.write('onfav:' + str(t.onlineSource) + ':' + str(t.onlineId),
      http.RequestMethod.POST, q, '');
  }

  async onlineFavRemove(source: string, id: string): Promise<void> {
    const q = '/api/v1/favorites/online/remove?source=' + encodeURIComponent(source) +
      '&songId=' + encodeURIComponent(id);
    await this.write('onfav:' + source + ':' + id,
      http.RequestMethod.POST, q, '');
  }

  /**
   * 把在线歌提交给服务器入库（真正下载到服务器曲库）。
   *
   * 这个接口比别的慢一个量级：服务端要先向上游要一次下载任务才算受理，
   * 上游慢的时候十几秒很常见。默认 15s 读超时会让客户端先断，
   * 界面上就成了「连接不上服务器」——所以这里单独放宽到 3 分钟。
   */
  async onlineDownload(t: Track): Promise<string> {
    const body: OnlineDownloadReq = {
      source: str(t.onlineSource),
      id: str(t.onlineId),
      title: t.title,
      artist: t.artist,
      album: t.album,
      quality: str(t.onlineQuality),
      // 必须是数组：以前写成字符串 "[]"，服务端按 []string 解析直接 400
      qualities: [],
      pref: this.pref
    };
    const text = await this.request('/api/v1/plugins/sqmusic/download',
      http.RequestMethod.POST, JSON.stringify(body), '', 180000);
    const o = JSON.parse(text) as Record<string, string>;
    const q = o['quality'];
    return q === undefined ? str(t.onlineQuality) : q;
  }

  /* ------------------------------------------------------------ 歌单与详情 */

  async playlists(): Promise<Playlist[]> {
    const text = await this.request('/api/v1/playlists', http.RequestMethod.GET, '', 'playlists');
    const r = JSON.parse(text) as PlaylistListResp;
    return r.items === undefined ? [] : r.items;
  }

  async createPlaylist(name: string): Promise<Playlist> {
    const body: Record<string, string> = { 'name': name };
    const text = await this.request('/api/v1/playlists', http.RequestMethod.POST, JSON.stringify(body));
    return JSON.parse(text) as Playlist;
  }

  async addToPlaylist(playlistId: number, trackId: number): Promise<void> {
    const body: Record<string, number> = { 'trackId': trackId };
    await this.write('plitem:' + playlistId + ':' + trackId,
      http.RequestMethod.POST, '/api/v1/playlists/' + playlistId + '/items',
      JSON.stringify(body));
  }

  /** 删歌单：只删歌单本身，子表由服务端 CASCADE，曲库文件不动 */
  async deletePlaylist(playlistId: number): Promise<void> {
    try {
      // 带个空 JSON 体，和安卓端一致：服务端不读它，但部分系统版本对
      // 完全无体的 DELETE 处理不一致
      await this.request('/api/v1/playlists/' + playlistId, http.RequestMethod.DELETE, '{}');
    } catch (e) {
      // 请求报错时复核一次：真删掉了（响应丢了）就别再让用户点第二次
      const list = await this.playlists();
      for (let i = 0; i < list.length; i++) {
        if (list[i].id === playlistId) {
          throw e as Error;
        }
      }
    }
  }

  /**
   * 改歌单名。
   * 鸿蒙的 RequestMethod 没有 PATCH，服务端对同一个处理器同时开了 PUT。
   */
  async renamePlaylist(playlistId: number, name: string): Promise<string> {
    const body: Record<string, string> = { 'name': name };
    const text = await this.request('/api/v1/playlists/' + playlistId,
      http.RequestMethod.PUT, JSON.stringify(body));
    const o = JSON.parse(text) as Playlist;
    return o.name === undefined ? name : o.name;
  }

  /**
   * 在线歌的格式与体积（播放页信息行用）。
   * 探测失败就抛；调用方吞掉即可，这一行是装饰信息，不该挡住播放。
   */
  async onlineMediaInfo(t: Track, pref: string = ''): Promise<OnlineMediaInfo> {
    // 不传就按设置里的偏好探：显示出来的格式/体积要和实际在放的那一档对得上
    const p = pref.length > 0 ? pref : this.pref;
    const q = 'source=' + encodeURIComponent(str(t.onlineSource)) +
      '&id=' + encodeURIComponent(str(t.onlineId)) +
      '&quality=' + encodeURIComponent(str(t.onlineQuality)) +
      '&pref=' + encodeURIComponent(p) +
      '&duration=' + t.durationMs +
      '&title=' + encodeURIComponent(str(t.title)) +
      '&artist=' + encodeURIComponent(str(t.artist));
    const text = await this.request('/api/v1/plugins/sqmusic/probe?' + q,
      http.RequestMethod.GET, '', '', 8000);
    return JSON.parse(text) as OnlineMediaInfo;
  }

  /**
   * 没有封面时向服务端要一次。
   * 上游搜索结果常缺专辑图（酷我尤甚），服务端会按「详情 → 同名重搜 → 换源」
   * 去捞；查不到就返回空串，调用方继续用首字占位。
   */
  async fetchOnlineCover(t: Track): Promise<string> {
    const q = 'source=' + encodeURIComponent(str(t.onlineSource)) +
      '&id=' + encodeURIComponent(str(t.onlineId)) +
      '&title=' + encodeURIComponent(str(t.title)) +
      '&artist=' + encodeURIComponent(str(t.artist));
    const text = await this.request('/api/v1/plugins/sqmusic/cover?' + q,
      http.RequestMethod.GET, '', '', 10000);
    const r = JSON.parse(text) as OnlineCover;
    return str(r.cover);
  }

  /** 歌单详情：本地曲目与在线曲目分两组返回，客户端自己决定怎么拼 */
  async playlistDetail(id: number): Promise<PlaylistDetail> {
    const text = await this.request('/api/v1/playlists/' + id, http.RequestMethod.GET, '');
    return JSON.parse(text) as PlaylistDetail;
  }

  async addOnlineToPlaylist(playlistId: number, it: PlaylistOnlineItem): Promise<void> {
    await this.write('plonline:' + playlistId + ':' + str(it.source) + ':' + str(it.songId),
      http.RequestMethod.POST, '/api/v1/playlists/' + playlistId + '/online-items',
      JSON.stringify(it));
  }

  /**
   * 外部歌单解析。
   * 解析要回源到 QQ/酷狗/酷我，十秒级都正常，读超时给到 25 秒。
   */
  async importPreview(url: string): Promise<ExtPlaylistInfo> {
    const body: Record<string, string> = { 'url': url };
    const text = await this.request('/api/v1/import/preview', http.RequestMethod.POST,
      JSON.stringify(body), '', 25000);
    return JSON.parse(text) as ExtPlaylistInfo;
  }

  async importPlaylist(url: string, name: string): Promise<Playlist> {
    const body: Record<string, string> = { 'url': url, 'name': name };
    const text = await this.request('/api/v1/import/playlist', http.RequestMethod.POST,
      JSON.stringify(body), '', 30000);
    const r = JSON.parse(text) as ImportPlaylistResp;
    return r.playlist;
  }

  /** 当前账号能不能看本地曲库（管理员恒 true） */
  async libraryAccess(): Promise<LibraryAccess> {
    const text = await this.request('/api/v1/system/library-access', http.RequestMethod.GET, '');
    return JSON.parse(text) as LibraryAccess;
  }

  async trackDetail(id: number): Promise<TrackDetail | null> {
    try {
      const text = await this.request('/api/v1/library/tracks/' + id, http.RequestMethod.GET, '');
      return JSON.parse(text) as DetailResp;
    } catch (e) {
      return null;
    }
  }

  /* ------------------------------------------------------------ 版本 */

  async checkUpdate(current: string): Promise<UpdateInfo> {
    const text = await this.request(
      '/api/v1/system/update/check?current=' + encodeURIComponent(current) + '&platform=harmony',
      http.RequestMethod.GET, '');
    const r = JSON.parse(text) as UpdateInfo;
    return r;
  }

  async changelog(): Promise<ChangelogEntry[]> {
    const text = await this.request('/api/v1/system/changelog',
      http.RequestMethod.GET, '', 'changelog');
    const r = JSON.parse(text) as ChangelogResp;
    return r.history === undefined ? [] : r.history;
  }

  /* ------------------------------------------------------------ 播放地址 */

  private streamToken(): string {
    return this.token.length > 0 ? '&token=' + encodeURIComponent(this.token) : '';
  }

  /** 本地歌走 /stream/{id}，在线歌走插件代理（直链有防盗链，必须服务端转） */
  streamUrl(t: Track): string {
    if (t.onlineId !== undefined && t.onlineId.length > 0) {
      const q = 'source=' + encodeURIComponent(str(t.onlineSource)) +
        '&id=' + encodeURIComponent(str(t.onlineId)) +
        '&quality=' + encodeURIComponent(str(t.onlineQuality)) +
        '&pref=' + encodeURIComponent(this.pref) +
        '&title=' + encodeURIComponent(t.title) +
        '&artist=' + encodeURIComponent(t.artist);
      return this.base + '/api/v1/plugins/sqmusic/stream?' + q + this.streamToken();
    }
    return this.streamUrlById(t.id);
  }

  streamUrlById(id: number): string {
    return this.base + '/api/v1/stream/' + id + '?token=' + encodeURIComponent(this.token);
  }

  streamUrlPlain(id: number): string {
    return this.base + '/api/v1/stream/' + id + '?token=' + encodeURIComponent(this.token);
  }

  coverOf(t: Track): string {
    const cu = str(t.coverUrl);
    if (cu.length > 0) return cu;
    if (t.hasCover) return this.coverUrl(t.id);
    return '';
  }

  coverUrl(id: number): string {
    return this.base + '/api/v1/cover/' + id + '?token=' + encodeURIComponent(this.token);
  }

  /** 在线歌自己带封面 URL；本地歌走 /cover/{id}，返回值与 coverOf 相同 */
  onlineCover(s: OnlineSong): string {
    return str(s.cover);
  }

  /** 供页面把 OnlineSong 统一包成 Track */
  asTrack(s: OnlineSong): Track {
    return fromOnlineSong(s);
  }
}
