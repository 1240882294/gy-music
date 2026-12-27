import { common } from '@kit.AbilityKit';
import { promptAction, window } from '@kit.ArkUI';
import { inputMethod } from '@kit.IMEKit';
import {
  Api, OnlineSearchResult, DEFAULT_SERVER
} from '../common/Api';
import { Player } from '../common/Player';
import { Store, QueueState } from '../common/Store';
import { Offline } from '../common/Offline';
import {
  Track, OnlineSong, RankData, RankBoard, GuessData, GuessSong, LyricLine,
  ChangelogEntry, UpdateInfo, Playlist, TrackDetail,
  ExtPlaylistInfo, PlaylistOnlineItem, fromPlaylistOnline,
  OnlineMediaInfo,
  str, num, bool, online, trackKey, fromOnlineSong, fromGuessSong, withFavTime,
  fmtDuration, fmtSize, qualityLabel, sampleRateLabel, greeting, relTime
} from '../common/Models';
import { LOCAL_CHANGELOG } from '../common/ChangelogData';
import {
  FxBoard, FxGlyph, FxPoint, FxLink, FxBubble, FxLabel,
  FX_YUNJIE, FX_XINXIANG, FX_FUME, FX_LUMI, FX_CAPPELLA, FX_TILT, FX_DIORAMA, FX_PENDOLO,
  fxThemeName, fxThemeKey, fxThemeOf, fxNextTheme, fxThemeOrder, fxThemeEn,
  fxGlyphColor, fxGlyphShadow, fxGlowRgb, fxBgColors,
  fxBuildBoard, fxFmtTime, fxEmptyBoard
} from '../common/FxLyrics';

const SPEEDS: number[] = [1, 1.25, 1.5, 2, 0.75];
const APP_VERSION: string = '0.10.82';

/** 「喜欢」列表排序用的中间条目：显式声明，避免 ArkTS 对内联对象数组的推断歧义 */
interface FavSortEntry {
  t: Track;
  i: number;
  ts: number;
}

/** 「最近」混排用的中间条目：服务端曲库历史 + 本机在线播放记录 */
interface HistSortEntry {
  t: Track;
  ts: number;
}

interface FxDioObj {
  x: number;
  y: number;
  w: number;
  h: number;
  rot: number;
}


const FALLBACK_BANGS: RankBoard[] = [
  { id: 'kw:16', name: '酷我 热歌' },
  { id: 'kw:17', name: '酷我 新歌' },
  { id: 'kw:93', name: '酷我 飙升' },
  { id: 'kw:26', name: '酷我 经典' }
];

const QUALITIES: string[] = ['自动', '省流', '标准', '高品', '无损'];
/** 与 QUALITIES 一一对应；空串 = 自动，不干预音源给的档位 */
const QUALITY_VALS: string[] = ['', '128k', '320k', 'flac', 'flac24bit'];
const QUALITY_HINTS: string[] = ['跟随音源最高档', '128k', '320k', '无损', '无损 24bit'];
/** 黑胶沟槽：盘面直径的百分比，由外到内。再多会糊成一层灰雾 */
const GROOVES: number[] = [0.96, 0.92, 0.88, 0.84, 0.80, 0.76, 0.72, 0.68, 0.64, 0.60, 0.56];
/** Dock 那颗只有 52vp，圈数要减，否则挤成一片灰 */
const GROOVES_SM: number[] = [0.92, 0.82, 0.72, 0.62];

/**
 * GY Music · 鸿蒙端
 *
 * 与 Android 端功能一一对应：首页（猜你想听 / 每日推荐 / 热曲榜 / 最近播放）、
 * 曲库四页签、我的、歌曲详情、右滑菜单、圆形播放钮 + 胶囊 Dock、
 * 以及离线快照与队列持久化。
 */
@Entry
@Component
struct Index {
  // ---------------- 连接与数据 ----------------
  @State connected: boolean = false;
  @State offline: boolean = false;
  @State tracks: Track[] = [];
  @State daily: Track[] = [];
  @State favorites: Track[] = [];
  @State history: Track[] = [];
  @State favIds: number[] = [];
  @State playlists: Playlist[] = [];
  @State busy: boolean = false;
  @State msg: string = '';

  @State serverInput: string = DEFAULT_SERVER;
  /** 更新日志默认只露最新一版，展开才铺全部 */
  @State logOpen: boolean = false;
  @State userInput: string = '';
  @State passInput: string = '';

  // ---------------- 页面 ----------------
  @State page: string = 'home';        // home | library | mine
  /** 进入曲库前的来路（home / mine），返回时逐层退回而不是直接把应用划没 */
  private libraryFrom: string = 'home';
  @State showNow: boolean = false;
  @State nowTab: number = 0;
  @State showSearch: boolean = false;
  @State showSettings: boolean = false;
  @State showMenu: boolean = false;
  @State showDetail: boolean = false;
  @State showPlaylists: boolean = false;
  @State showAddTo: boolean = false;
  @State showQueue: boolean = false;
  /** 右滑返回的起手 X（vp），只有从边缘起手才算返回 */
  @State edgeStartX: number = 9999;
  @State showSleep: boolean = false;

  @State detailTrack: Track | null = null;
  @State detailList: Track[] = [];
  @State detailInfo: TrackDetail | null = null;
  /** 播放页那条技术信息（本地歌要现读文件头才知道码率） */
  @State nowInfo: TrackDetail | null = null;
  /** 在线歌的格式与体积：服务端探一次直链响应头才有 */
  @State nowProbe: OnlineMediaInfo | null = null;
  /** 当前在线音质的可读名，切完立刻回显，不用等重新解析 */
  @State nowQuality: string = '';
  /** 读过的曲目详情缓存，同一首来回切不重复请求 */
  private infoCache: Map<number, TrackDetail> = new Map();
  @State playlistTarget: Track | null = null;
  /** 正在改名的歌单；非空时弹出改名输入框 */
  @State renameTarget: Playlist | null = null;
  @State renameText: string = '';

  // ---------------- 歌单导入与详情 ----------------
  /** 普通用户被关掉本地曲库时，整个「曲库」页换成提示，不再请求 */
  @State libLocked: boolean = false;
  @State showImport: boolean = false;
  @State importUrl: string = '';
  @State importBusy: boolean = false;
  @State importHint: string = '';
  /** 整屏歌单页里「新建」输入的名字 */
  @State newPlName: string = '';
  /** 非空表示正打开某个歌单的详情 */
  @State plDetail: Playlist | null = null;
  @State plTracks: Track[] = [];
  @State plLoading: boolean = false;
  /** 歌单内搜索：整屏页，只过滤当前歌单 */
  @State plSearch: boolean = false;
  @State plQuery: string = '';

  // ---------------- 播放 ----------------
  @State queue: Track[] = [];
  @State current: Track | null = null;
  @State playing: boolean = false;
  @State posMs: number = 0;
  @State durMs: number = 0;
  @State dragging: boolean = false;
  @State dragMs: number = 0;
  @State lyrics: LyricLine[] = [];
  /** 底部手势条高度：Dock 得自己让开，否则圆形播放钮会被压掉一半 */
  @State bottomInset: number = 0;

  // ---------------- 动效歌词（方案 D · 云阶 / 心象）测试页 ----------------
  @State fxOpen: boolean = false;
  @State fxShowPicker: boolean = false;
  @State fxTheme: number = FX_YUNJIE;
  @State fxBoard: FxBoard = fxEmptyBoard();
  @State fxPos: number = 0;
  @State fxBoardW: number = 360;
  @State fxBoardH: number = 503;
  @State fxScale: number = 0.97;
  @State fxDragging: boolean = false;
  @State fxDragMs: number = 0;
  private fxTimer: number = -1;
  private fxCanvasReady: boolean = false;
  private fxCanvasSettings: RenderingContextSettings = new RenderingContextSettings(true);
  private fxCanvasCtx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.fxCanvasSettings);

  /** Dock 那颗唱片的角度：播放时按时间累加，暂停就停在当前值 */
  @State spinAngle: number = 0;
  private spinTimer: number = -1;
  /** 队列 / 歌单详情要能"打开就滚到当前曲"，必须拿得到滚动控制器 */
  private queueScroller: Scroller = new Scroller();
  private plScroller: Scroller = new Scroller();
  /** 「我的」页长按待删的歌单 */
  @State pendingDel: Playlist | null = null;
  /** 显示名：服务器设过就用它，否则回退用户名 */
  @State displayName: string = '';
  /** 窗口宽度（vp），播放页封面按它算大小，宽屏/窄屏都不塌 */
  @State winW: number = 360;
  @State winH: number = 780;
  @State lyricHint: string = '';
  private lyricKey: string = '';
  @State activeLyric: number = -1;
  @State lyricOffset: number = 0;
  /**
   * 播放模式：0 列表循环 / 1 单曲循环 / 2 随机播放。
   * 和安卓一致，三态合成一个键，点一下换一种；
   * 原来占两个键的「随机 + 循环」空出来的位置放当前播放列表。
   */
  @State playMode: number = 0;
  @State radio: boolean = true;
  @State speedIdx: number = 0;
  @State extending: boolean = false;
  @State resumePos: number = 0;

  // ---------------- 榜单 / 猜你想听 ----------------
  @State rank: RankData | null = null;
  /**
   * 榜单封面兜底：服务端补图依赖 SQMusic，老版本服务端还可能没这条路。
   * 这里在客户端按「歌名 + 歌手」搜一次，把封面 URL 记下来。
   * key 是 source:id，只存内存，切榜单自动失效重建。
   */
  @State rankCovers: Map<string, string> = new Map();
  @State rankLoading: boolean = false;
  @State rankRefreshing: boolean = false;
  /** 榜单这条链路的即时反馈，弹不出 toast 时它还在页面上 */
  @State rankMsg: string = '';
  /** 首屏自动重试次数，避免上游抖动一次就空一整屏 */
  private rankRetry: number = 0;
  @State rankBang: string = 'kw:16';
  @State guess: GuessData | null = null;
  @State guessLoading: boolean = false;
  @State guessRefreshing: boolean = false;

  // ---------------- 睡眠 ----------------
  @State sleepUntil: number = 0;
  @State sleepTrack: boolean = false;
  @State sleepLabel: string = '';

  // ---------------- 搜索 ----------------
  @State query: string = '';
  @State results: Track[] = [];
  @State searching: boolean = false;
  @State searchHist: string[] = [];
  @State onlineResults: OnlineSong[] = [];
  @State searchNote: string = '';
  @State onlineBusy: string[] = [];
  @State tab: number = 0;              // 曲库 0..3，4 = 歌单目录
  /**
   * 曲库页签切换的过渡状态：内容淡入 + 轻微横向滑入。
   * 只为盖住列表重建那一帧的顿挫，不参与任何数据 / 缓存 / 收藏逻辑。
   */
  @State libAnimOpacity: number = 1;
  @State libAnimX: number = 0;
  /** 曲库页顶部那条搜索框：只过滤当前页签，不发请求，断网也能用 */
  @State libQuery: string = '';
  /**
   * 长按刚开过详情页时要挡住紧随其后的 onClick，
   * 否则松手会顺手把这首播了、盖住刚打开的详情。
   */
  private rowLongPressed: boolean = false;
  @State mineTab: number = 0;          // 我的 0 喜欢 1 在线收藏

  // ---------------- 设置与更新 ----------------
  @State clHistory: ChangelogEntry[] = LOCAL_CHANGELOG;
  @State checkingUpdate: boolean = false;
  @State updateHas: boolean = false;
  @State updateTip: string = '尚未检查';
  @State updateNotes: string = '';
  @State onlineQuality: string = '';
  /**
   * 封面刷新计数。
   *
   * 主播放页的大封面挂在 Swiper 里，换歌时只改 current 的话，
   * Image 组件不会重新加载——底部 dock 已经是新海报，主页面还停在上一张/空白。
   * 每次起播把它 +1，封面那两处 if 都读它，逼着组件树重建一次。
   */
  @State coverTick: number = 0;
  /** 加载失败的那张封面地址：同一首不再反复重试，直接显示首字占位 */
  @State coverFailed: string = '';
  /** 服务端补来的封面：当前曲没有专辑图时用它兜底 */
  @State nowCoverUrl: string = '';
  /** 已经向服务端问过封面的曲目 key，避免来回切歌时重复打接口 */
  private coverAsked: string[] = [];

  // ---------------- 缓存 ----------------
  @State snapCount: number = 0;
  @State snapBytes: number = 0;
  @State audioCount: number = 0;
  @State audioBytes: number = 0;
  @State cacheTick: number = 0;
  @State downloading: string[] = [];

  private api: Api = new Api();
  private player: Player = new Player();
  private store: Store = new Store();
  private cache: Offline = new Offline();
  private ctx: common.UIAbilityContext | null = null;
  private lyricScroller: Scroller = new Scroller();
  // 歌词区可视高度：算首尾留白，让第一句和最后一句也能停在正中
  @State lyricH: number = 0;
  // 手指按住歌词时不抢滚动，松手 2.5 秒后重新接管
  private lyricDragging: boolean = false;
  private lyricLockTimer: number = -1;
  private searchTimer: number = -1;
  private sleepTimer: number = -1;
  private dailySeq: number = 0;
  private lastPosSave: number = 0;

  aboutToAppear(): void {
    const ctx = getContext(this) as common.UIAbilityContext;
    this.ctx = ctx;
    window.getLastWindow(ctx).then((w: window.Window) => {
      /*
       * 底部不需要再让一次。
       *
       * 窗口没有开沉浸式（EntryAbility 里刻意没调 setWindowLayoutFullScreen），
       * 页面拿到的 100% 高度已经是「去掉状态栏与导航条」之后的内容区，
       * 底部本来就停在手势条上方。之前又按 TYPE_NAVIGATION_INDICATOR 减了一次，
       * 等于让了两遍：Dock 被顶上去一截、下面空出一条黑，
       * 播放页的页码点也跟着往上飘。
       *
       * 只有真正全屏时才需要这个值，所以这里固定 0，保留字段是为了以后开沉浸式时好用。
       */
      this.bottomInset = 0;
      try {
        const props = w.getWindowProperties();
        const ww = px2vp(props.windowRect.width);
        const hh = px2vp(props.windowRect.height);
        if (ww > 0) {
          this.winW = ww;
        }
        if (hh > 0) {
          this.winH = hh;
        }
      } catch (e) {
        // 拿不到宽度就沿用默认值 360，不阻塞启动
      }
    }).catch(() => {});
    this.cache.init(ctx).then(() => {
      this.refreshCacheStats();
      this.api.init(ctx, this.cache).then(() => {
        // 老用户存过的地址优先，没存过就是内置的公网地址
        if (this.api.base.length > 0) {
          this.serverInput = this.api.base;
        }
        this.syncDisplayName();
        this.store.init(ctx).then(() => {
          this.lyricOffset = this.store.lyricOffset;
          this.fxTheme = fxThemeOf(this.store.fxTheme);
          this.searchHist = this.store.searchHistory();
          this.rankBang = this.store.rankBang;
          this.onlineQuality = this.store.onlineQuality;
          this.syncPref();
          this.restoreQueue();
        });
        this.player.onPlayingChange = (p: boolean) => {
          this.playing = p;
        };
        this.player.onFinish = () => {
          this.onEnded();
        };
        this.player.onError = (m: string) => {
          // 音源 502、缓存文件损坏都走这里，别让用户以为「点了没反应」。
          // AVPlayer 分不清「源挂了」和「被反代认证拦了」，再探一次再说结论。
          const t = this.current;
          if (t === null) {
            promptAction.showToast({ message: '播放失败：' + m });
            return;
          }
          this.api.diagnoseStream(this.api.streamUrl(t)).then((hint: string) => {
            promptAction.showToast({ message: hint.length > 0 ? hint : '播放失败：' + m });
          }).catch(() => {
            promptAction.showToast({ message: '播放失败：' + m });
          });
        };
        // 桌面卡片 / 锁屏 / 耳机的上一首下一首，走和页面内一样的切歌逻辑
        this.player.onSkip = (forward: boolean) => {
          if (forward) {
            this.next(false);
          } else {
            this.prev();
          }
        };
        // 卡片上的心形按钮：和播放页那颗心是同一个收藏开关
        this.player.onToggleFavorite = (assetId: string) => {
          if (this.current !== null) {
            this.toggleFav(this.current);
          }
        };
        this.player.onProgress = (pos: number, dur: number) => {
          if (!this.dragging) {
            this.posMs = pos;
          }
          this.durMs = dur;
          this.syncLyric(pos);
          // 30 秒记一次位置：写的是整条队列（几十 KB），太频繁会卡
          if (Date.now() - this.lastPosSave > 30000) {
            this.lastPosSave = Date.now();
            this.store.savePosition(pos);
          }
        };
        this.player.init(ctx).then(() => {
          if (this.api.token.length > 0 && this.api.base.length > 0) {
            this.connected = true;
            this.loadAll();
            // 冷启动没连上就每分钟探一次，连上就停；只这一次，不做常驻轮询
            this.startReconnect();
          }
        });
      });
    });
    this.startSleepTick();
    this.startSpinTick();
  }

  /** 显示名：服务器设过就用它，没设过回退用户名（不显示服务器地址） */
  syncDisplayName(): void {
    const dn = this.api.displayName.length > 0 ? this.api.displayName : this.api.user;
    this.displayName = dn.length > 0 ? dn : '听歌的人';
  }

  /**
   * 唱片转动：40ms 累加 1.6°，正好 9 秒一圈。
   *
   * 用定时器而不是补间动画，是因为补间动画一旦被打断就读不回中间角度——
   * 暂停时停表，角度就停在最后那一帧；再按播放从原处接着转。
   * 也只在播放中才改 state，暂停时一次都不重绘。
   */
  startSpinTick(): void {
    if (this.spinTimer >= 0) {
      return;
    }
    this.spinTimer = setInterval(() => {
      if (this.playing && this.current !== null) {
        this.spinAngle = (this.spinAngle + 1.6) % 360;
      }
    }, 40);
  }

  aboutToDisappear(): void {
    if (this.searchTimer >= 0) clearTimeout(this.searchTimer);
    if (this.spinTimer >= 0) {
      clearInterval(this.spinTimer);
      this.spinTimer = -1;
    }
    if (this.retryTimer >= 0) {
      clearInterval(this.retryTimer);
      this.retryTimer = -1;
    }
    if (this.sleepTimer >= 0) clearInterval(this.sleepTimer);
    this.player.stop();
  }

  /**
   * 冷启动断网时的自动重连：本地缓存先顶上，每分钟探一次，
   * 连上就重新拉一遍数据并停表。不是常驻轮询，连上后不再重复。
   */
  private retryTimer: number = -1;

  startReconnect(): void {
    if (this.retryTimer >= 0) {
      return;
    }
    this.retryTimer = setInterval(async () => {
      if (this.retryTimer < 0) {
        return;
      }
      if (!this.offline) {
        clearInterval(this.retryTimer);
        this.retryTimer = -1;
        return;
      }
      const ms = await this.api.probe(this.api.base);
      if (ms >= 0) {
        clearInterval(this.retryTimer);
        this.retryTimer = -1;
        await this.loadAll();
      }
    }, 60000);
  }

  /** 系统返回键也走同一套逐层返回，不再一按就退出 */
  onBackPress(): boolean {
    return this.back();
  }

  // ================================================================ 数据

  /**
   * 统一的轻提示。
   * 直接用 promptAction.showToast 在部分机型/后台态会被静默丢弃，
   * 优先取组件自己的 UIContext 弹，取不到再退回全局。
   */
  toast(msg: string): void {
    if (msg.length === 0) return;
    try {
      this.getUIContext().getPromptAction().showToast({ message: msg, duration: 2000 });
      return;
    } catch (e) {
      // 组件还没挂到 UI 树上时走下面的兜底
    }
    try {
      promptAction.showToast({ message: msg, duration: 2000 });
    } catch (e) {
      // 真的弹不出来就算了，页面里另有 inline 提示
    }
  }

  refreshCacheStats(): void {
    this.snapCount = this.cache.count();
    this.snapBytes = this.cache.bytes();
    this.audioCount = this.cache.audioCount();
    this.audioBytes = this.cache.audioBytes();
  }

  /** 首屏：先把上次的快照铺上，再联网刷新；这样断网也有内容 */
  async loadAll(): Promise<void> {
    this.busy = true;
    this.paintSnapshot();

    /*
     * 榜单和猜你想听先各自发出去：它们不依赖曲库，
     * 也绝不能因为前面某个接口挂了就被跳过。
     * （之前这些是串行 await 的，中间任何一个报错都会跳到 catch，
     *  榜单请求压根没发出去，首页就一直显示「榜单还没拉到」。）
     */
    this.loadRank(false);
    this.loadGuess(false);
    this.loadOnlineFavs();

    /*
     * 先问一次权限：普通用户默认看不到本地曲库。
     * 这一步要在拉曲库之前，否则会先吃一串 403，页面上全是「加载失败」。
     * 猜你想听不用等这里 —— 它靠在线历史也能算。
     */
    let libOK = true;
    try {
      const acc = await this.api.libraryAccess();
      libOK = acc.canReadLibrary;
      this.libLocked = !libOK;
    } catch (e) {
      // 老服务端没有这个接口：按有权限处理，行为与升级前一致
      this.libLocked = false;
    }

    let firstErr = '';
    if (libOK) {
      try {
        this.tracks = await this.api.tracks(500);
      } catch (e) {
        if (firstErr.length === 0) firstErr = (e as Error).message;
      }
      try {
        this.daily = await this.api.daily(30);
      } catch (e) {
        if (firstErr.length === 0) firstErr = (e as Error).message;
      }
      try {
        this.favorites = await this.api.favorites(500);
      } catch (e) {
        if (firstErr.length === 0) firstErr = (e as Error).message;
      }
      try {
        this.favIds = await this.api.favoriteIds();
      } catch (e) {
        if (firstErr.length === 0) firstErr = (e as Error).message;
      }
      try {
        this.history = this.mergeHistory(await this.api.history(60));
      } catch (e) {
        if (firstErr.length === 0) firstErr = (e as Error).message;
      }
    } else {
      // 空间要清干净：快照里还留着上次（可能是管理员）看过的曲库
      this.tracks = [];
      this.daily = [];
      this.favorites = [];
      this.favIds = [];
      this.history = [];
    }

    this.msg = firstErr;
    this.offline = this.api.offline;
    this.loadPlaylists();
    this.refreshCacheStats();
    this.busy = false;
  }

  /** 手上有快照就先显示，避免"连不上 = 白屏" */
  paintSnapshot(): void {
    const t = this.cache.get('tracks');
    if (t.length > 0) {
      try {
        const r = JSON.parse(t) as Record<string, Object>;
        const items = r['items'] as Track[];
        if (items !== undefined && items !== null) this.tracks = items;
      } catch (e) { /* 快照损坏就跳过 */ }
    }
    const d = this.cache.get('daily');
    if (d.length > 0) {
      try {
        const r = JSON.parse(d) as Record<string, Object>;
        const items = r['items'] as Track[];
        if (items !== undefined && items !== null) this.daily = items;
      } catch (e) { /* ignore */ }
    }
    const h = this.cache.get('history');
    if (h.length > 0) {
      try {
        const r = JSON.parse(h) as Record<string, Object>;
        const items = r['items'] as Track[];
        if (items !== undefined && items !== null) this.history = this.mergeHistory(items);
      } catch (e) { /* ignore */ }
    }
    const f = this.cache.get('favorites');
    if (f.length > 0) {
      try {
        const r = JSON.parse(f) as Record<string, Object>;
        const items = r['items'] as Track[];
        if (items !== undefined && items !== null) this.favorites = items;
      } catch (e) { /* ignore */ }
    }
    const fi = this.cache.get('favids');
    if (fi.length > 0) {
      try {
        const r = JSON.parse(fi) as Record<string, Object>;
        const ids = r['ids'] as number[];
        if (ids !== undefined && ids !== null) this.favIds = ids;
      } catch (e) { /* ignore */ }
    }
    const pl = this.cache.get('playlists');
    if (pl.length > 0) {
      try {
        const r = JSON.parse(pl) as Record<string, Object>;
        const items = r['items'] as Playlist[];
        if (items !== undefined && items !== null) this.playlists = items;
      } catch (e) { /* ignore */ }
    }
  }

  async loadPlaylists(): Promise<void> {
    try {
      this.playlists = await this.api.playlists();
    } catch (e) {
      // 歌单拉不到不影响首页
    }
  }

  /** 打开歌单：本地曲目在前，在线曲目在后，统一成 Track 以便直接播 */
  async openPlaylist(p: Playlist): Promise<void> {
    this.plDetail = p;
    this.plTracks = [];
    this.plLoading = true;
    this.plSearch = false;
    this.plQuery = '';
    try {
      const d = await this.api.playlistDetail(p.id);
      this.plDetail = d.playlist;
      const merged: Track[] = [];
      const local: Track[] = d.items === undefined ? [] : d.items;
      for (let i = 0; i < local.length; i++) merged.push(local[i]);
      const onlines: PlaylistOnlineItem[] = d.onlineItems === undefined ? [] : d.onlineItems;
      for (let i = 0; i < onlines.length; i++) merged.push(fromPlaylistOnline(onlines[i]));
      this.plTracks = this.orderPlTracks(p.id, merged);
    } catch (e) {
      promptAction.showToast({ message: (e as Error).message });
    }
    this.plLoading = false;
  }

  /** 「我的」页歌单右侧那颗播放钮：直接开播，不跳进详情页 */
  async playPlaylist(p: Playlist): Promise<void> {
    try {
      const d = await this.api.playlistDetail(p.id);
      const merged: Track[] = [];
      const local: Track[] = d.items === undefined ? [] : d.items;
      for (let i = 0; i < local.length; i++) merged.push(local[i]);
      const onlines: PlaylistOnlineItem[] = d.onlineItems === undefined ? [] : d.onlineItems;
      for (let i = 0; i < onlines.length; i++) merged.push(fromPlaylistOnline(onlines[i]));
      if (merged.length === 0) {
        promptAction.showToast({ message: '这个歌单还没有歌' });
        return;
      }
      const ordered = this.orderPlTracks(p.id, merged);
      this.playTrack(ordered[0], ordered);
    } catch (e) {
      promptAction.showToast({ message: (e as Error).message });
    }
  }

  /**
   * 导入外部歌单：先预览（拿到歌单名和曲目数），再让服务端落库。
   * 预览失败就不建单，避免"导入成功但里面是空的"。
   */
  async doImport(): Promise<void> {
    const u = this.importUrl.trim();
    if (u.length === 0) {
      this.importHint = '先粘贴歌单分享链接';
      return;
    }
    this.importBusy = true;
    this.importHint = '';
    try {
      // 成功是静默的：直接进新歌单，看到歌就是成功了，不再弹顶部提示
      const created = await this.api.importPlaylist(u, '');
      await this.loadPlaylists();
      this.showImport = false;
      this.importUrl = '';
      this.openPlaylist(created);
    } catch (e) {
      this.importHint = (e as Error).message;
    }
    this.importBusy = false;
  }

  async loadOnlineFavs(): Promise<void> {
    try {
      const list = await this.api.onlineFavorites();
      this.onlineFavSongs = list;
    } catch (e) {
      // 在线收藏失败时保留旧值
    }
  }

  @State onlineFavSongs: OnlineSong[] = [];

  async connect(): Promise<void> {
    const raw = DEFAULT_SERVER;
    this.busy = true;
    this.msg = '探测中…';
    try {
      const list: string[] = raw.split(',');
      const best = await this.api.pick(list);
      await this.api.saveServer(best);
      this.msg = '登录中…';
      await this.api.login(this.userInput, this.passInput);
      this.syncDisplayName();
      this.connected = true;
      this.offline = false;
      this.msg = '';
      // 联网后先把断网期间攒下的写操作补传，再拉最新数据，
      // 这样 loadAll 拿到的就是补传后的状态，本地乐观改动和服务端一致。
      await this.api.flushPending();
      await this.loadAll();
      this.loadChangelog();
      this.checkUpdateNow();
    } catch (e) {
      this.msg = (e as Error).message;
    } finally {
      this.busy = false;
    }
  }

  async logout(): Promise<void> {
    await this.api.logout();
    this.connected = false;
    this.showSettings = false;
    this.showMenu = false;
    this.current = null;
    this.queue = [];
    this.page = 'home';
    this.showNow = false;
  }

  // ================================================================ 队列恢复

  restoreQueue(): void {
    const s: QueueState = this.store.loadQueue();
    if (s.queue.length === 0) return;
    this.queue = s.queue;
    let idx = -1;
    for (let i = 0; i < s.queue.length; i++) {
      if (trackKey(s.queue[i]) === s.currentKey) {
        idx = i;
        break;
      }
    }
    if (idx >= 0) {
      this.current = s.queue[idx];
      this.posMs = s.posMs;
      this.durMs = s.queue[idx].durationMs;
      this.resumePos = s.posMs;
      this.nowCoverUrl = this.coverOf(this.current);
      this.loadLyrics(s.queue[idx]);
      // 冷启动时也补一次封面：上一版没存过的在线歌要等播了才有图
      if (this.nowCoverUrl.length === 0) this.ensureCover(this.current);
    } else {
      this.current = s.queue[0];
      this.nowCoverUrl = this.coverOf(this.current);
    }
  }

  persistQueue(): void {
    const cur = this.current;
    this.store.saveQueue(this.queue, cur === null ? '' : trackKey(cur), this.posMs);
  }

  // ================================================================ 播放

  /** 有本地缓存就放本地，既省流量也保证断网可播 */
  urlOf(t: Track): string {
    // 本地给绝对路径（Player 内部会 open 成 fd），远程给 http 地址
    const p = this.cache.audioPath(t);
    if (p.length > 0) return p;
    return this.api.streamUrl(t);
  }

  /**
   * 收起软键盘。
   *
   * 曲库页那条筛选框、首页搜索页的输入框，在被点走之后**仍然挂在组件树上**
   * （只是被播放页盖住），焦点没丢，输入法就一直悬在播放页底下。
   * 歌单里那层搜索是整页关掉、组件被卸载，所以它自己会收——这也是为什么
   * 只有曲库和首页这两处看着像 bug。
   *
   * 两手都做：先把焦点从输入框上摘掉，再让输入法结束本次会话。
   * 单靠 clearFocus 在部分机型上只会让光标消失、键盘仍留在原地。
   */
  hideKeyboard(): void {
    try {
      this.getUIContext().getFocusController().clearFocus();
    } catch (e) {
      // 拿不到焦点控制器就跳过，下面还有输入法这一招
    }
    try {
      inputMethod.getController().stopInputSession().then(() => {}).catch(() => {});
    } catch (e) {
      // 外接键盘、无输入法框架时不该把起播打断
    }
  }

  async playTrack(t0: Track, list: Track[], startMs: number = 0): Promise<void> {
    // 点歌就走这里：先把键盘收了，再去切歌
    this.hideKeyboard();
    // 先按设置里的在线音质定档，否则搜索接口带回来的最高码率会盖过偏好
    this.syncPref();
    const t = this.prefQualityOf(t0);
    if (list.length > 0) {
      const q: Track[] = [];
      for (let i = 0; i < list.length; i++) q.push(this.prefQualityOf(list[i]));
      this.queue = q;
    } else if (this.queue.length === 0) {
      const q: Track[] = [];
      for (let i = 0; i < this.tracks.length; i++) q.push(this.prefQualityOf(this.tracks[i]));
      this.queue = q;
    } else {
      for (let i = 0; i < this.queue.length; i++) this.prefQualityOf(this.queue[i]);
    }
    this.current = t;
    // 换歌 = 换一张唱片，从 0 度重新转
    this.spinAngle = 0;
    this.coverTick++;
    this.coverFailed = '';
    // 队列里存过的封面直接用；空的话下面按需向服务端补
    this.nowCoverUrl = this.coverOf(t);
    this.playing = true;
    this.posMs = startMs;
    this.durMs = t.durationMs;
    this.activeLyric = -1;
    this.lyrics = [];
    this.loadLyrics(t);
    this.persistQueue();

    const local = this.cache.audioPath(t);
    // 本地文件传绝对路径，Player 里 open 成 fdSrc（AVPlayer 不认 file://）
    const url = local.length > 0 ? local : this.api.streamUrl(t);
    // 第 6 个参数是封面：桌面卡片 / 锁屏 / 灵动岛要用它转 PixelMap；第 7 个是专辑名（HiCar 必填）
    await this.player.play(url, t.title, t.artist, trackKey(t), startMs, this.coverFor(t), t.album);
    // 进度条上方那条技术信息：本地歌要读文件头才知道码率/采样率
    this.loadNowInfo(t);
    this.nowQuality = this.qualityTextOf(t);
    // 卡片的爱心要和页面上的收藏状态一致，否则点了看不出变化
    this.player.setFavoriteState(online(t) ? this.isOnlineFav(t) : this.isFav(t));
    this.afterPlay(t);
    // 没有海报就向服务端要一张，拿到后原地换上，不打断播放
    if (this.nowCoverUrl.length === 0) this.ensureCover(t);
  }

  /**
   * 进入曲库并记住来路：曲库不是 dock 上的 tab，而是从「我的」统计格、
   * 菜单、迷你封面等入口压进来的独立页。记下来路，返回时才能原路退回。
   */
  openLibrary(tab: number): void {
    if (this.page !== 'library') this.libraryFrom = this.page;
    this.page = 'library';
    this.tab = tab;
  }

  /**
   * 逐层返回：先关浮层，再关整页，最后落到首页。
   * 首页再滑也不会退到桌面，避免误触把应用划没了。
   */
  back(): boolean {
    if (this.showSleep) {
      this.showSleep = false;
      return true;
    }
    if (this.showMenu) {
      this.showMenu = false;
      return true;
    }
    // 歌单内搜索盖在详情上：先收搜索，再收详情
    if (this.plSearch) {
      this.plSearch = false;
      return true;
    }
    // 歌单详情叠在歌单列表之上：先收详情，再收列表，最后才退出
    if (this.plDetail !== null) {
      this.plDetail = null;
      return true;
    }
    if (this.showPlaylists || this.showAddTo) {
      this.closePlaylists();
      return true;
    }
    if (this.showSettings) {
      this.showSettings = false;
      return true;
    }
    if (this.showQueue) {
      this.showQueue = false;
      return true;
    }
    if (this.showNow) {
      this.showNow = false;
      this.nowTab = 0;
      return true;
    }
    if (this.showDetail) {
      this.showDetail = false;
      return true;
    }
    if (this.showSearch) {
      this.showSearch = false;
      return true;
    }
    // 浮层全关完，才轮到页面层级：曲库是压进来的独立页，原路退回。
    // 这一步之前是缺的，所以曲库页侧滑直接落到 false → 系统把应用弹栈到桌面。
    if (this.page === 'library') {
      this.page = this.libraryFrom === 'library' ? 'home' : this.libraryFrom;
      return true;
    }
    return false;
  }

  /** 播放时间（毫秒），旧记录没有 playedAt 时排到末尾 */
  private playTs(t: Track): number {
    const raw = Date.parse(str(t.playedAt));
    return isNaN(raw) ? 0 : raw;
  }

  /**
   * 服务端的 /history 只查 play_history JOIN tracks，在线歌没有曲库 id，
   * 所以「最近」里一直只有本地歌。这里把本机记下的在线播放记录并进来，
   * 去重后按播放时间倒序，两类歌都能出现。只改鸿蒙端，不动服务端。
   */
  private mergeHistory(local: Track[]): Track[] {
    const entries: HistSortEntry[] = [];
    const seen: string[] = [];
    for (let i = 0; i < local.length; i++) {
      const t = local[i];
      const key = 'lo:' + String(t.id);
      if (seen.indexOf(key) >= 0) continue;
      seen.push(key);
      entries.push({ t: t, ts: this.playTs(t) });
    }
    const onlineHist = this.store.onlineHistory();
    for (let i = 0; i < onlineHist.length; i++) {
      const t = onlineHist[i];
      const key = 'on:' + str(t.onlineSource) + ':' + str(t.onlineId);
      if (seen.indexOf(key) >= 0) continue;
      seen.push(key);
      entries.push({ t: t, ts: this.playTs(t) });
    }
    entries.sort((a: HistSortEntry, b: HistSortEntry) => b.ts - a.ts);
    const out: Track[] = [];
    for (let i = 0; i < entries.length && out.length < 60; i++) {
      out.push(entries[i].t);
    }
    return out;
  }

  afterPlay(t: Track): void {
    if (online(t)) {
      // 服务端 /history 只记曲库里的歌，在线歌先在本机落一笔，合并后「最近」里才看得到
      this.store.noteOnlinePlay(t);
      this.api.reportOnlinePlay(t).then(() => {
        this.api.history(60).then((h: Track[]) => {
          this.history = this.mergeHistory(h);
        }).catch(() => {});
      }).catch(() => {});
      // 边听边存：等 3 秒再下，别跟起播抢带宽
      setTimeout(() => {
        if (this.ctx !== null && !this.cache.isCached(t)) {
          this.cache.saveAudio(this.ctx, this.api.streamUrl(t), t).then(() => {
            this.refreshCacheStats();
          });
        }
      }, 3000);
    } else {
      this.api.reportPlay(t.id).then(() => {
        this.api.history(60).then((h: Track[]) => {
          this.history = this.mergeHistory(h);
        }).catch(() => {});
      }).catch(() => {});
    }
  }

  /**
   * 搜索点歌 = 插播，不是"换一整个队列"。
   *
   * 把这首塞到当前曲目前面一首，播完自动接回原来那首。
   * 之前传空列表会让队列只剩这一首，播完就停，用户还得回来重新点。
   */
  playInsert(t: Track): void {
    const anchor = this.current;
    const rest: Track[] = [];
    for (let i = 0; i < this.queue.length; i++) {
      if (trackKey(this.queue[i]) !== trackKey(t)) rest.push(this.queue[i]);
    }
    let at = -1;
    if (anchor !== null) {
      for (let i = 0; i < rest.length; i++) {
        if (trackKey(rest[i]) === trackKey(anchor)) {
          at = i;
          break;
        }
      }
    }
    const next: Track[] = rest.slice();
    if (at >= 0) {
      next.splice(at, 0, t);
    } else {
      next.push(t);
    }
    this.playTrack(t, next);
    this.showNow = true;
  }

  /**
   * 歌单里点歌：以这份歌单为队列播放，并直接进播放页。
   * 歌单这几层浮层叠在播放页之上，得先全收起来，否则播放页被盖住。
   */
  playFromPlaylist(t: Track, list: Track[]): void {
    this.playTrack(t, list);
    this.plSearch = false;
    this.plQuery = '';
    this.plDetail = null;
    this.closePlaylists();
    this.showNow = true;
  }

  /** 打开播放队列：顺便把正在播的那首滚到屏幕正中 */
  openQueue(): void {
    this.showQueue = true;
    if (this.current === null) {
      return;
    }
    let idx = -1;
    for (let i = 0; i < this.queue.length; i++) {
      if (trackKey(this.queue[i]) === trackKey(this.current)) {
        idx = i;
        break;
      }
    }
    if (idx < 0) {
      return;
    }
    // 等一帧让 List 先完成布局，否则 scrollToIndex 找不到这一项
    setTimeout(() => {
      try {
        this.queueScroller.scrollToIndex(idx, false, ScrollAlign.CENTER);
      } catch (e) {
        // 列表还没建好就下次打开再说，不影响播放
      }
    }, 80);
  }

  /**
   * 在线音质定档：把搜索 / 榜单带回来的最高码率压回设置里选的那一档。
   * 不这么做的话，接口给的 FLAC 会直接盖过「在线音质 = 320k」。
   */
  prefQualityOf(t: Track): Track {
    if (!online(t)) {
      return t;
    }
    const codes = this.qualityCodes(t);
    let i = -1;
    const p = this.onlineQuality;
    if (p === '128k') {
      i = 0;
    } else if (p === '320k') {
      i = 1;
    } else if (p === 'flac' || p === 'flac24bit') {
      i = 2;
    }
    if (i < 0 || i >= codes.length) {
      return t;
    }
    if (str(t.onlineQuality).toUpperCase() !== codes[i]) {
      t.onlineQuality = codes[i];
    }
    return t;
  }

  /**
   * 设置里的音质档位 → 服务端认的偏好枚举。
   *
   * 两套名字是历史原因：界面存的是 128k / 320k / flac，服务端认
   * standard / high / lossless。以前没做这层翻译、也没把 pref 发出去，
   * 服务端就按「客户端带来的最高码率」回源，设置里的开关形同虚设。
   */
  prefCode(q: string = this.onlineQuality): string {
    if (q === '128k') return 'standard';
    if (q === '320k') return 'high';
    if (q === 'flac' || q === 'flac24bit') return 'lossless';
    return 'auto';
  }

  /** 把偏好同步给 Api：取流、探测、下载入库都靠它定档 */
  syncPref(): void {
    this.api.pref = this.prefCode();
  }

  /** 长按歌单 → 改名或删除。删除只删歌单本身，曲库和本地文件都不动 */
  askPlaylistAction(p: Playlist): void {
    promptAction.showDialog({
      title: '歌单 · ' + p.name,
      message: '可以改个名字，或把这个歌单从列表里删掉。删除不会动曲库里的歌和手机上的文件。',
      buttons: [
        { text: '取消', color: '#8E8C85' },
        { text: '修改名字', color: '#D2482F' },
        { text: '删除', color: '#B83227' }
      ]
    }).then((r: promptAction.ShowDialogSuccessResponse) => {
      if (r.index === 1) {
        this.renameText = p.name;
        this.renameTarget = p;
      } else if (r.index === 2) {
        this.removePlaylist(p);
      }
    }).catch(() => {});
  }

  /** 改名：空名和原名直接关掉，服务端会拒重名并回错误信息 */
  submitRename(): void {
    const p = this.renameTarget;
    if (p === null) return;
    const name = this.renameText.trim();
    if (name.length === 0 || name === p.name) {
      this.renameTarget = null;
      return;
    }
    this.api.renamePlaylist(p.id, name).then((saved: string) => {
      this.renameTarget = null;
      this.loadPlaylists();
      if (this.plDetail !== null && this.plDetail.id === p.id) {
        this.plDetail.name = saved;
      }
      promptAction.showToast({ message: '已改名为《' + saved + '》' });
    }).catch((e: Error) => {
      promptAction.showToast({ message: '改名失败：' + e.message });
    });
  }

  removePlaylist(p: Playlist): void {
    this.api.deletePlaylist(p.id).then(() => {
      this.store.dropPlaylist(p.id);
      if (this.plDetail !== null && this.plDetail.id === p.id) {
        this.plDetail = null;
        this.plTracks = [];
      }
      this.loadPlaylists();
      promptAction.showToast({ message: '已删除歌单《' + p.name + '》' });
    }).catch((e: Error) => {
      promptAction.showToast({ message: '删除失败：' + e.message });
    });
  }

  playGuess(g: GuessSong, list: GuessSong[]): void {
    const q: Track[] = [];
    for (let i = 0; i < list.length; i++) {
      q.push(fromGuessSong(list[i]));
    }
    this.playTrack(fromGuessSong(g), q);
    this.showNow = true;
  }

  playRankSong(s: OnlineSong, list: OnlineSong[]): void {
    const q: Track[] = [];
    for (let i = 0; i < list.length; i++) {
      q.push(fromOnlineSong(list[i]));
    }
    this.playTrack(fromOnlineSong(s), q);
    this.showNow = true;
  }

  /**
   * 取词顺序：本地曲库的 lrc / 内嵌词 → 在线词库。
   * 只查本地 id 的话，在线歌（负 id）永远查不到词，
   * 本地歌没配 lrc 时也是空的。
   */
  async loadLyrics(t: Track): Promise<void> {
    const key = trackKey(t);
    this.lyricKey = key;
    this.lyricHint = '';
    let lines: LyricLine[] = [];

    /*
     * 取词顺序：本地快照 → 服务端（服务端没有会自己去网上找并存下来）
     *   → 在线词库直连（服务端够不着时的兜底）。
     *
     * 第一次遇到「本地文件没词」的歌，服务端要回源搜一次，会慢几秒，
     * 所以先把「正在联网找歌词」挂到 hint 上，别让用户以为卡死。
     * 拿到的词会写进 filesDir/offline/api/lyrics-*.json，下次断网也有。
     */
    const snap = this.cache.get('lyrics-' + key);
    if (snap.length > 0) {
      try {
        lines = JSON.parse(snap) as LyricLine[];
      } catch (e) {
        lines = [];
      }
    }

    if (lines.length === 0) {
      if (!online(t)) {
        this.lyricHint = '正在联网找歌词…';
        try {
          lines = await this.api.lyrics(t.id);
        } catch (e) {
          lines = [];
        }
      }
      if (lines.length === 0) {
        if (!online(t)) {
          this.lyricHint = '本地没有词，正在网上搜…';
        }
        try {
          lines = await this.api.onlineLyrics(t);
        } catch (e) {
          lines = [];
        }
      }
      if (lines.length > 0) {
        this.cache.put('lyrics-' + key, JSON.stringify(lines));
      }
    }

    // 期间又切歌了，别把上一首的词贴到这一首上
    if (this.lyricKey !== key) return;
    this.lyrics = this.sanitizeLyrics(lines);
    this.lyricHint = lines.length === 0 ? '这首暂时没有找到歌词' : '';
  }

  /**
   * 在线歌词常在正文前塞一堆没有时间轴的元信息行（词/曲/编曲/OP/SP、
   * 版权声明之类，timeMs=-1）。混进歌词里有两宗罪：
   *   1) 列表开头是 -1，syncLyric 会误判成「纯文本歌词」整首不高亮；
   *   2) 这些行不该当歌词显示，还把第一句挤到屏幕下缘。
   * 只要这份词里存在带时间轴的行，就丢掉所有 -1 行；
   * 整份都没有时间轴（真正的纯文本词）时保持原样。
   */
  private sanitizeLyrics(lines: LyricLine[]): LyricLine[] {
    let timed = false;
    for (let i = 0; i < lines.length; i++) {
      if (lines[i].timeMs >= 0) {
        timed = true;
        break;
      }
    }
    if (!timed) return lines.slice();
    const out: LyricLine[] = [];
    for (let i = 0; i < lines.length; i++) {
      if (lines[i].timeMs >= 0) out.push(lines[i]);
    }
    return out;
  }

  togglePlay(): void {
    if (this.current === null) return;
    /*
     * 冷启动第一下：只恢复了「上次听到哪首」，音频还没装进播放器，
     * 播放器停在 idle —— 此时 toggle() 没有任何可切换的状态，看起来就是
     * 「按了播放没反应，得按一下下一首才响」。所以先判断有没有音源，
     * 没有就把这首塞进去（能从落盘位置接上就接上）。
     */
    if (!this.player.hasSource) {
      const at = this.resumePos > 3000 ? this.resumePos : 0;
      this.resumePos = 0;
      this.playTrack(this.current, this.queue, at);
      return;
    }
    // 有音源但停在开头、上次听过一段：接着上次的位置放，而不是从 0 开始
    if (!this.player.isPlaying && this.player.position < 1000 && this.resumePos > 3000) {
      const at = this.resumePos;
      this.resumePos = 0;
      this.playTrack(this.current, this.queue, at);
      return;
    }
    this.player.toggle();
  }

  prev(): void {
    if (this.current === null) return;
    if (this.player.position > 3000) {
      this.player.seek(0);
      return;
    }
    const q = this.queue.length > 0 ? this.queue : this.tracks;
    const i = this.indexOf(q, this.current);
    if (i > 0) {
      this.playTrack(q[i - 1], q);
    }
  }

  next(auto: boolean): void {
    const cur = this.current;
    if (cur === null) return;
    const q = this.queue.length > 0 ? this.queue : this.tracks;
    if (q.length === 0) return;
    if (this.playMode === 2 && q.length > 1) {
      let idx = Math.floor(Math.random() * q.length);
      if (trackKey(q[idx]) === trackKey(cur)) {
        idx = (idx + 1) % q.length;
      }
      this.playTrack(q[idx], q);
      return;
    }
    const i = this.indexOf(q, cur);
    if (i >= 0 && i + 1 < q.length) {
      this.playTrack(q[i + 1], q);
      return;
    }
    if (auto && this.radio && i >= 0) {
      this.extendRadio();
      return;
    }
    if (this.playMode === 0 || !auto) {
      this.playTrack(q[0], q);
    }
  }

  onEnded(): void {
    if (this.sleepTrack) {
      this.sleepTrack = false;
      this.sleepUntil = 0;
      this.sleepLabel = '';
      return;
    }
    if (this.playMode === 1 && this.current !== null) {
      this.player.play(this.urlOf(this.current), this.current.title,
        this.current.artist, trackKey(this.current), 0, this.coverFor(this.current), this.current.album);
      return;
    }
    this.next(true);
  }

  async extendRadio(): Promise<void> {
    const cur = this.current;
    if (cur === null || this.extending || !this.radio) return;
    this.extending = true;
    try {
      const add = await this.api.similar(cur.id, 20);
      const known: string[] = [];
      for (let i = 0; i < this.queue.length; i++) {
        known.push(trackKey(this.queue[i]));
      }
      const merged = this.queue.slice();
      for (let i = 0; i < add.length && merged.length < this.queue.length + 20; i++) {
        const k = trackKey(add[i]);
        let dup = false;
        for (let j = 0; j < known.length; j++) {
          if (known[j] === k) { dup = true; break; }
        }
        if (!dup) {
          known.push(k);
          merged.push(add[i]);
        }
      }
      this.queue = merged;
      this.persistQueue();
      this.next(true);
    } catch (e) {
      promptAction.showToast({ message: '续播失败：' + (e as Error).message });
    } finally {
      this.extending = false;
    }
  }

  indexOf(list: Track[], t: Track): number {
    const k = trackKey(t);
    for (let i = 0; i < list.length; i++) {
      if (trackKey(list[i]) === k) return i;
    }
    return -1;
  }

  // ================================================================ 收藏

  isFav(t: Track): boolean {
    for (let i = 0; i < this.favIds.length; i++) {
      if (this.favIds[i] === t.id) return true;
    }
    return false;
  }

  isOnlineFav(t: Track): boolean {
    const k = str(t.onlineSource) + ':' + str(t.onlineId);
    for (let i = 0; i < this.onlineFavSongs.length; i++) {
      const s = this.onlineFavSongs[i];
      if (str(s.source) + ':' + str(s.id) === k) return true;
    }
    return false;
  }

  /**
   * 「喜欢」页签的完整列表 = 在线收藏 + 本地收藏，按收藏时间统一排序。
   *
   * 以前这里是「在线整段 + 本地整段」拼接：本地在服务端收藏的歌落在本地段、
   * 在线歌落在在线段，刚点的歌不在全局最前，看起来像分了两个队列。
   * 服务端两套接口其实都回了时间（本地 favoritedAt / 在线 createdAt），
   * 现在合并后用时间倒序统一排——无论在线还是本地，最新收藏的就是第 1 首，
   * 和安卓保持一致。用 trackKey 去重，时间缺失的排在后面、保持原顺序。
   */
  allFavorites(): Track[] {
    const merged: Track[] = [];
    for (let i = 0; i < this.onlineFavSongs.length; i++) {
      const t = fromOnlineSong(this.onlineFavSongs[i]);
      if (this.indexOf(merged, t) < 0) merged.push(t);
    }
    for (let i = 0; i < this.favorites.length; i++) {
      const t = this.favorites[i];
      if (this.indexOf(merged, t) < 0) merged.push(t);
    }
    // 稳定降序：时间新的在前；无时间的排末尾且不打乱相对顺序。
    // 索引作次级键可确保同时间不翻转。
    const entries: FavSortEntry[] = [];
    for (let i = 0; i < merged.length; i++) {
      const raw = Date.parse(str(merged[i].favoritedAt));
      entries.push({ t: merged[i], i: i, ts: isNaN(raw) ? -1 : raw });
    }
    entries.sort((a: FavSortEntry, b: FavSortEntry) => {
      if (a.ts !== b.ts) return a.ts > b.ts ? -1 : 1;
      return a.i - b.i;
    });
    const out: Track[] = [];
    for (let i = 0; i < entries.length; i++) out.push(entries[i].t);
    return out;
  }

  async toggleFav(t: Track): Promise<void> {
    if (online(t)) {
      const on = this.isOnlineFav(t);
      try {
        if (on) {
          await this.api.onlineFavRemove(str(t.onlineSource), str(t.onlineId));
        } else {
          await this.api.onlineFavAdd(t);
        }
        await this.loadOnlineFavs();
        if (this.current !== null && trackKey(this.current) === trackKey(t)) {
          this.player.setFavoriteState(!on);
        }
        this.toast(on ? '已取消收藏' : '已收藏');
      } catch (e) {
        this.toast((e as Error).message);
      }
      return;
    }
    const on = this.isFav(t);
    try {
      await this.api.setFavorite(t.id, !on);
      const next: number[] = [];
      if (on) {
        for (let i = 0; i < this.favIds.length; i++) {
          if (this.favIds[i] !== t.id) next.push(this.favIds[i]);
        }
      } else {
        for (let i = 0; i < this.favIds.length; i++) next.push(this.favIds[i]);
        next.push(t.id);
      }
      this.favIds = next;
      /*
       * 「喜欢」页签和首页计数读的是 this.favorites，不是 favIds。以前这里只更新
       * favIds（红心立刻亮），favorites 靠一次异步 favorites() 慢慢刷——那次请求
       * 一旦失败落到缓存快照，拿回来的还是旧列表，就成了「红心亮了、喜欢里却没
       * 这首歌」。现在按已知结果同步维护 favorites：新收藏插到最前（与服务端
       * ORDER BY created_at DESC 一致），取消则移除，红心和列表一次到位，不赌网络。
       */
      const favs: Track[] = [];
      if (on) {
        // on=true：当前已收藏，这一下是取消 → 从 favorites 移除
        for (let i = 0; i < this.favorites.length; i++) {
          if (this.favorites[i].id !== t.id) favs.push(this.favorites[i]);
        }
      } else {
        // on=false：当前未收藏，这一下是新增 → 打上收藏时间插到最前，
        // allFavorites() 才能把它排到全局第 1 首（时间格式与服务端 RFC3339 一致）
        const stamped: Track = withFavTime(t, new Date().toISOString());
        favs.push(stamped);
        for (let i = 0; i < this.favorites.length; i++) {
          if (this.favorites[i].id !== t.id) favs.push(this.favorites[i]);
        }
      }
      this.favorites = favs;
      if (this.current !== null && trackKey(this.current) === trackKey(t)) {
        this.player.setFavoriteState(!on);
      }
      this.toast(on ? '已取消收藏' : '已收藏');
    } catch (e) {
      this.toast((e as Error).message);
    }
  }

  // ================================================================ 榜单 / 猜你想听

  rankTitle(): string {
    if (this.rank !== null && this.rank.name.length > 0) return this.rank.name;
    return '热曲榜';
  }

  rankSub(): string {
    if (this.rank === null) {
      return this.rankLoading ? '正在从服务端取榜单…' : '榜单还没拉到，点右上角刷新';
    }
    const r = this.rank;
    if (r.stale === true && str(r.warning).length > 0) return str(r.warning);
    const pub = r.pub.length > 0 ? '榜单 ' + r.pub + ' · ' : '';
    return pub + '每周自动更新';
  }

  /** 时间戳，只到分钟，放在刷新反馈里给用户一个「确实动过」的证据 */
  hm(): string {
    const d = new Date();
    const hh = d.getHours() < 10 ? '0' + String(d.getHours()) : String(d.getHours());
    const mm = d.getMinutes() < 10 ? '0' + String(d.getMinutes()) : String(d.getMinutes());
    return hh + ':' + mm;
  }

  /**
   * 点「立即刷新」。
   * 三个要点：先给即时反馈、失败一定说话、成功带上时间戳。
   */
  refreshRank(): void {
    if (this.rankRefreshing) {
      this.toast('正在刷新，稍等一下');
      return;
    }
    this.rankMsg = '正在从服务端重新拉取榜单…';
    this.loadRank(true);
  }

  async loadRank(refresh: boolean): Promise<void> {
    if (refresh) {
      this.rankRefreshing = true;
    } else {
      this.rankLoading = true;
    }
    try {
      const data = await this.api.rank(this.rankBang, 30, refresh);
      this.rank = data;
      this.offline = this.api.offline;
      this.rankRetry = 0;
      const when = this.hm();
      this.rankMsg = refresh
        ? '已更新 · ' + when + ' · ' + String(data.items.length) + ' 首'
        : '';
      if (refresh) {
        this.toast('榜单已更新 · ' + when);
      }
      // 不 await：补图慢一点没关系，先把榜单画出来
      this.fillRankCovers();
    } catch (e) {
      const m = (e as Error).message;
      this.rankMsg = '拉取失败：' + m + ' · ' + this.hm() + ' 再点一次试试';
      this.toast('榜单拉取失败：' + m);
      // 首屏那次失败自动补一次：上游音源偶尔抽风，4 秒后重来往往就好了
      if (!refresh && this.rankRetry < 1) {
        this.rankRetry++;
        this.rankMsg = '首屏没拉到（' + m + '），4 秒后自动重试…';
        setTimeout(() => {
          this.loadRank(false);
        }, 4000);
      }
    } finally {
      this.rankLoading = false;
      this.rankRefreshing = false;
    }
  }

  async loadGuess(refresh: boolean): Promise<void> {
    if (refresh) {
      this.guessRefreshing = true;
    } else {
      this.guessLoading = true;
    }
    try {
      const data = await this.api.guess(40, refresh);
      this.guess = data;
      this.offline = this.api.offline;
    } catch (e) {
      if (this.guess === null) {
        promptAction.showToast({ message: '猜你想听：' + (e as Error).message });
      }
    } finally {
      this.guessLoading = false;
      this.guessRefreshing = false;
    }
  }

  switchBang(id: string): void {
    if (id === this.rankBang) return;
    this.rankBang = id;
    this.store.setRankBang(id);
    this.rank = null;
    this.rankRetry = 0;
    this.rankMsg = '';
    this.loadRank(false);
  }

  // ================================================================ 搜索

  onQueryChange(v: string): void {
    this.query = v;
    if (this.searchTimer >= 0) clearTimeout(this.searchTimer);
    const q = v.trim();
    if (q.length === 0) {
      this.results = [];
      this.onlineResults = [];
      this.searchNote = '';
      return;
    }
    this.searchTimer = setTimeout(() => {
      this.doSearch(q);
    }, 300);
  }

  async doSearch(q: string): Promise<void> {
    if (q.length === 0) return;
    this.searching = true;
    this.onlineResults = [];
    this.searchNote = '';
    try {
      this.results = await this.api.search(q, 50);
    } catch (e) {
      // 离线：在本地曲库里按名字/歌手过滤
      const hit: Track[] = [];
      const key = q.toLowerCase();
      for (let i = 0; i < this.tracks.length; i++) {
        const t = this.tracks[i];
        if (t.title.toLowerCase().indexOf(key) >= 0 ||
          t.artist.toLowerCase().indexOf(key) >= 0 ||
          t.album.toLowerCase().indexOf(key) >= 0) {
          hit.push(t);
        }
      }
      this.results = hit;
      this.searchNote = hit.length === 0 ? '离线，只能搜本地曲库' : '';
    } finally {
      this.searching = false;
    }
    this.store.addSearch(q).then((h: string[]) => {
      this.searchHist = h;
    });
    this.searchOnline(q);
  }

  async searchOnline(q: string): Promise<void> {
    try {
      const r: OnlineSearchResult = await this.api.onlineSearch(q, 20);
      // 本地已有的不重复列
      const out: OnlineSong[] = [];
      for (let i = 0; i < r.items.length; i++) {
        if (r.items[i].owned !== true) out.push(r.items[i]);
      }
      this.onlineResults = out;
      this.searchNote = r.note.length > 0 ? r.note : this.searchNote;
    } catch (e) {
      this.onlineResults = [];
    }
  }

  async downloadOnline(s: OnlineSong): Promise<void> {
    const key = str(s.source) + ':' + str(s.id);
    if (this.isBusy(key)) return;
    this.onlineBusy = this.onlineBusy.concat([key]);
    try {
      const q = await this.api.onlineDownload(fromOnlineSong(s));
      promptAction.showToast({ message: '已提交入库（' + qualityLabel(q) + '）' });
    } catch (e) {
      promptAction.showToast({ message: '入库失败：' + (e as Error).message });
    } finally {
      const next: string[] = [];
      for (let i = 0; i < this.onlineBusy.length; i++) {
        if (this.onlineBusy[i] !== key) next.push(this.onlineBusy[i]);
      }
      this.onlineBusy = next;
    }
  }

  isBusy(key: string): boolean {
    for (let i = 0; i < this.onlineBusy.length; i++) {
      if (this.onlineBusy[i] === key) return true;
    }
    return false;
  }

  // ================================================================ 详情

  openDetail(t: Track, list: Track[]): void {
    // 详情页会盖在筛选框上面，键盘不收就一起带过去了
    this.hideKeyboard();
    this.detailTrack = t;
    this.detailList = list;
    this.detailInfo = null;
    this.showDetail = true;
    if (!online(t)) {
      this.api.trackDetail(t.id).then((d: TrackDetail | null) => {
        if (d !== null) this.detailInfo = d;
      });
    }
  }

  /**
   * 歌单里认人的稳定 key：在线歌只用 source+songId，不带音质。
   * 服务端记的就是这两个字段，音质是后探测出来的，带进来会匹配不上。
   */
  private plKey(t: Track): string {
    if (online(t)) return 'on:' + str(t.onlineSource) + ':' + str(t.onlineId);
    return 'lo:' + t.id;
  }

  /**
   * 按客户端记下来的加入顺序重排歌单曲目：刚加的在最前，旧的往下叠。
   * 服务端 position 已经把每组的新歌排到第一，但鸿蒙端把「本地曲目」和
   * 「在线曲目」分两段拼，在线新歌会掉到本地那段的后面；这份本地顺序
   * 跨两段统一排序，补上这个缺口。别的端加的、导入的曲目（本地没记录）
   * 保持服务端返回顺序，排在后面。
   */
  private orderPlTracks(plId: number, merged: Track[]): Track[] {
    const ord = this.store.playlistOrder(plId);
    if (ord.length === 0) return merged;
    const out: Track[] = [];
    for (let i = 0; i < ord.length; i++) {
      for (let j = 0; j < merged.length; j++) {
        if (this.plKey(merged[j]) === ord[i] && out.indexOf(merged[j]) < 0) {
          out.push(merged[j]);
        }
      }
    }
    for (let j = 0; j < merged.length; j++) {
      if (out.indexOf(merged[j]) < 0) out.push(merged[j]);
    }
    return out;
  }

  /** 在线歌走 online-items，本地歌走 items：负 id 丢给本地接口只会回「trackId 必填」 */
  async putTrackInPlaylist(plId: number, t: Track): Promise<void> {
    if (online(t)) {
      const item: PlaylistOnlineItem = {
        source: str(t.onlineSource),
        songId: str(t.onlineId),
        title: t.title,
        artist: t.artist,
        album: t.album,
        cover: str(t.coverUrl),
        durationMs: t.durationMs,
        quality: str(t.onlineQuality)
      };
      await this.api.addOnlineToPlaylist(plId, item);
    } else {
      await this.api.addToPlaylist(plId, t.id);
    }
    // 记住「这首歌刚加进这个歌单」，打开歌单时据此把它排到最前
    this.store.notePlaylistAdd(plId, this.plKey(t));
  }

  async addToPlaylist(pl: Playlist): Promise<void> {
    const t = this.playlistTarget;
    if (t === null) return;
    try {
      await this.putTrackInPlaylist(pl.id, t);
      promptAction.showToast({ message: '已加入「' + pl.name + '」' });
      this.showAddTo = false;
      this.showPlaylists = false;
      this.loadPlaylists();
    } catch (e) {
      promptAction.showToast({ message: (e as Error).message });
    }
  }

  // ================================================================ 睡眠定时

  startSleepTick(): void {
    this.sleepTimer = setInterval(() => {
      if (this.sleepUntil > 0 && Date.now() >= this.sleepUntil) {
        this.sleepUntil = 0;
        this.sleepLabel = '';
        this.player.pause();
        promptAction.showToast({ message: '睡眠定时到点，已暂停' });
      }
    }, 1000);
  }

  setSleep(min: number, trackEnd: boolean): void {
    if (trackEnd) {
      this.sleepTrack = true;
      this.sleepUntil = 0;
      this.sleepLabel = '播完这首';
    } else if (min === 0) {
      this.sleepUntil = 0;
      this.sleepTrack = false;
      this.sleepLabel = '';
    } else {
      this.sleepUntil = Date.now() + min * 60000;
      this.sleepTrack = false;
      this.sleepLabel = min + ' 分钟后';
    }
    this.showSleep = false;
  }

  // ================================================================ 更新

  loadChangelog(): void {
    this.api.changelog().then((h: ChangelogEntry[]) => {
      this.clHistory = this.mergeChangelog(h);
    }).catch(() => {});
  }

  /** 版本号逐段按数字比：0.10.4 和 0.10.40 不能按字符串排 */
  cmpVersion(a: string, b: string): number {
    const sa: string[] = a.split('.');
    const sb: string[] = b.split('.');
    const n: number = Math.max(sa.length, sb.length);
    for (let i = 0; i < n; i++) {
      const x: number = i < sa.length ? (parseInt(sa[i], 10) || 0) : 0;
      const y: number = i < sb.length ? (parseInt(sb[i], 10) || 0) : 0;
      if (x !== y) return x - y;
    }
    return 0;
  }

  /**
   * 服务端与内置日志取并集：同版本以服务端为准（文案可能热修过），
   * 服务端缺的版本用内置那份补齐。
   * 自建部署常常只升客户端不升服务端，只认服务端会出现「37 之后再无更新内容」。
   */
  mergeChangelog(server: ChangelogEntry[]): ChangelogEntry[] {
    if (server.length === 0) return LOCAL_CHANGELOG;
    const map: Map<string, ChangelogEntry> = new Map<string, ChangelogEntry>();
    for (let i = 0; i < LOCAL_CHANGELOG.length; i++) {
      map.set(LOCAL_CHANGELOG[i].version, LOCAL_CHANGELOG[i]);
    }
    for (let i = 0; i < server.length; i++) {
      map.set(server[i].version, server[i]);
    }
    const out: ChangelogEntry[] = [];
    map.forEach((v: ChangelogEntry) => {
      out.push(v);
    });
    out.sort((x: ChangelogEntry, y: ChangelogEntry) => this.cmpVersion(y.version, x.version));
    return out;
  }

  async checkUpdateNow(): Promise<void> {
    this.checkingUpdate = true;
    this.updateTip = '检查中…';
    try {
      const info = await this.api.checkUpdate(APP_VERSION);
      this.updateHas = info.hasUpdate;
      if (info.hasUpdate) {
        this.updateTip = '有新版本 ' + info.latest;
        this.updateNotes = info.notes.length > 0 ? info.notes : '发现新版本，可到服务器页面下载安装包';
      } else {
        this.updateTip = '已是最新版本';
        this.updateNotes = '';
      }
    } catch (e) {
      this.updateTip = '检查失败：' + (e as Error).message;
    } finally {
      this.checkingUpdate = false;
    }
  }

  // ================================================================ 工具

  fmt(ms: number): string {
    return fmtDuration(ms);
  }

  coverOf(t: Track): string {
    return this.api.coverOf(t);
  }

  /**
   * 实际拿来画画的封面。
   *
   * 在线歌的专辑图经常缺（酷我尤甚：搜索结果只给词和码率），这时会向服务端
   * 补要一次，结果落在 nowCoverUrl。列表行、dock、播放页都走这里，
   * 保证同一首歌在三处显示的是同一张图，不会出现「dock 有、播放页没有」。
   */
  coverFor(t: Track): string {
    const own = this.coverOf(t);
    if (own.length > 0) return own;
    if (this.current !== null && trackKey(this.current) === trackKey(t)) {
      return this.nowCoverUrl;
    }
    return '';
  }

  /**
   * 没封面就向服务端要一次。
   *
   * 服务端会按「歌曲详情 → 同名重搜 → 换源」去捞原图，查到就回直链。
   * 客户端拿到后写回队列条目并持久化，下次起播不用再问；
   * 问不到就不记恨——缓存里存过一次失败，重启后还会再试。
   */
  ensureCover(t: Track): void {
    if (!online(t)) return;
    const k = trackKey(t);
    if (this.coverAsked.indexOf(k) >= 0) return;
    this.coverAsked.push(k);
    this.api.fetchOnlineCover(t).then((u: string) => {
      if (u.length === 0) return;
      t.coverUrl = u;
      t.hasCover = true;
      // 队列里同一条也补上：切回来的时候直接就有的画
      for (let i = 0; i < this.queue.length; i++) {
        if (trackKey(this.queue[i]) === k) {
          this.queue[i].coverUrl = u;
          this.queue[i].hasCover = true;
        }
      }
      if (this.current !== null && trackKey(this.current) === k) {
        this.nowCoverUrl = u;
        this.coverFailed = '';
        this.coverTick++;
        // 系统卡片 / 锁屏也要跟着换，否则桌面还挂着首字色块
        this.player.updateCover(u);
        this.persistQueue();
      }
    }).catch(() => {});
  }

  /**
   * 把第 idx 句歌词滚到可视区正中。
   *
   * 之前这里用的是 Scroll + scrollToIndex——那套组合根本不支持按索引滚
   * （scrollToIndex 只对 List / Grid / WaterFlow 生效，传给 Scroll 会被静默忽略），
   * 所以高亮一直在往下走、画面永远停在第 0 句，只能手动滑。
   * 现在容器换成 List，并给首尾留白，第一句和最后一句同样能停在中间。
   */
  followLyric(idx: number, animate: boolean): void {
    if (idx < 0 || this.lyrics.length === 0) return;
    // 用户正在拖：这一版先不动，免得手指底下内容乱跳
    if (this.lyricDragging) return;
    try {
      this.lyricScroller.scrollToIndex(idx, animate, ScrollAlign.CENTER);
    } catch (e) {
      // 列表还没完成布局，下一 tick 会再滚
    }
  }

  /** 首尾留白：让 0 号与最后一句也能滚到正中 */
  private lyricPad(): number {
    if (this.lyricH <= 0) return 120;
    return Math.max(48, this.lyricH / 2 - 13);
  }

  syncLyric(pos: number): void {
    if (this.lyrics.length === 0) return;
    // 判断「有没有时间轴」要扫全表，不能只看第 0 行：
    // 在线词库会把元信息行（timeMs=-1）排在正文前面，只看第 0 行会误判成
    // 纯文本歌词，导致整首不高亮、不滚动（0.10.72 就是这样全灰的）。
    // 注意 sanitizeLyrics 已经把「有时间轴的词」里的 -1 行剔掉了；
    // 这里再扫一遍，兼容缓存里还没经过清洗的旧歌词。
    let hasTime = false;
    for (let i = 0; i < this.lyrics.length; i++) {
      if (this.lyrics[i].timeMs >= 0) {
        hasTime = true;
        break;
      }
    }
    if (!hasTime) {
      this.activeLyric = -1;
      return;
    }
    const p = pos + this.lyricOffset;
    let idx = -1;
    for (let i = 0; i < this.lyrics.length; i++) {
      // 跳过没时间轴的元信息行，别让「词：xxx」被当成当前句
      if (this.lyrics[i].timeMs < 0) continue;
      if (this.lyrics[i].timeMs <= p) idx = i; else break;
    }
    if (idx !== this.activeLyric) {
      this.activeLyric = idx;
      // 歌词页开着的时候跟着走；没开就不折腾滚动容器
      if (this.showNow && this.nowTab === 1) {
        this.followLyric(idx, true);
      }
    }
  }

  progress(): number {
    if (this.durMs <= 0) return 0;
    return Math.min(1, this.posMs / this.durMs);
  }

  /** 播放页封面边长：占屏宽 60%，上限 300vp，小屏不溢出、宽屏不傻大 */
  // ---------------------------------------------------------------- 歌曲信息 / 音质

  /** 音源代号 → 平台中文名 */
  platformName(src: string): string {
    const s = src.toLowerCase();
    if (s === 'kw' || s === 'kuwo') return '酷我音乐';
    if (s === 'qq') return 'QQ 音乐';
    if (s === 'kg' || s === 'kugou') return '酷狗音乐';
    if (s === 'mg' || s === 'migu') return '咪咕音乐';
    if (s === 'wy' || s === 'netease') return '网易云音乐';
    return src.length > 0 ? src.toUpperCase() : '在线';
  }

  /** 把音源枚举名（KW_MP3_320 / kw_FLAC_2000）翻成能看的两个字 */
  qualityTextOf(t: Track): string {
    const q = str(t.onlineQuality).toUpperCase();
    if (q.indexOf('FLAC') >= 0 || q.indexOf('APE') >= 0) return '无损';
    if (q.indexOf('320') >= 0) return '320k';
    if (q.indexOf('128') >= 0) return '128k';
    // 榜单条目不一定带码率，退回设置里的偏好
    if (this.onlineQuality === 'flac' || this.onlineQuality === 'flac24bit') return '无损';
    if (this.onlineQuality === '320k') return '320k';
    return '128k';
  }

  qualityText(): string {
    if (this.nowQuality.length > 0) return this.nowQuality;
    return this.current === null ? '—' : this.qualityTextOf(this.current);
  }

  /** 音源对应的三档枚举名，顺序即点击顺序 */
  qualityCodes(t: Track): string[] {
    const src = str(t.onlineSource).length > 0 ? str(t.onlineSource).toUpperCase() : 'KW';
    return [src + '_MP3_128', src + '_MP3_320', src + '_FLAC_2000'];
  }

  /** 当前处在第几档：0=128k 1=320k 2=无损 */
  qualityStepOf(t: Track): number {
    const q = str(t.onlineQuality).toUpperCase();
    if (q.indexOf('FLAC') >= 0 || q.indexOf('APE') >= 0) return 2;
    if (q.indexOf('320') >= 0) return 1;
    if (q.indexOf('128') >= 0) return 0;
    if (this.onlineQuality === 'flac' || this.onlineQuality === 'flac24bit') return 2;
    if (this.onlineQuality === '320k') return 1;
    return 0;
  }

  /**
   * 用探测到的实际平均码率给个档位名。
   *
   * 上游经常「要无损给 320k」，只按枚举名显示就会写着「无损」却放着 320k，
   * 用户自然觉得设置没生效。体积÷时长算出来的码率不会撒谎。
   */
  bitrateLabel(kbps: number): string {
    if (kbps >= 800) return '无损';
    if (kbps >= 256) return '320k';
    if (kbps >= 96) return '128k';
    return String(kbps) + ' kbps';
  }

  /** 播放页标题下面那行：歌手 · 专辑（和安卓一致，专辑为空就只留歌手） */
  nowArtistLine(): string {
    const t = this.current;
    if (t === null) return '';
    const album = str(t.album);
    return album.length > 0 ? t.artist + ' · ' + album : t.artist;
  }

  infoLine(): string {
    const t = this.current;
    if (t === null) return '';
    if (online(t)) {
      // 在线歌：平台 + 在线流 + 当前音质 + 格式 + 体积
      const parts: string[] = [
        this.platformName(str(t.onlineSource)), '在线流', this.qualityText()
      ];
      const p = this.nowProbe;
      if (p !== null) {
        const f = str(p.format).toUpperCase();
        if (f.length > 0) parts.push(f);
        if (p.sizeBytes > 0) parts.push(fmtSize(p.sizeBytes));
      }
      return parts.join(' · ');
    }
    const parts: string[] = [];
    const fmt = t.format.length > 0 ? t.format.toUpperCase() : '';
    if (fmt.length > 0) parts.push(fmt);
    const d = this.nowInfo;
    if (d !== null) {
      if (d.bitrateKbps > 0) parts.push(String(d.bitrateKbps) + ' kbps');
      if (d.sampleRateHz > 0) parts.push(sampleRateLabel(d.sampleRateHz));
      if (d.bitDepth > 0) parts.push(String(d.bitDepth) + ' bit');
      if (d.sizeBytes > 0) parts.push(fmtSize(d.sizeBytes));
    }
    if (parts.length === 0) return '本地文件';
    return parts.join(' · ');
  }

  /**
   * 读这首歌的技术信息。
   * 本地歌读文件头；在线歌的格式和体积让服务端探一次直链响应头，
   * 探不到就少显示两段——这行是装饰信息，不能挡住播放。
   */
  loadNowInfo(t: Track): void {
    this.nowInfo = null;
    this.nowProbe = null;
    if (online(t)) {
      const key = trackKey(t) + '|' + str(t.onlineQuality);
      this.api.onlineMediaInfo(t, this.prefCode()).then((p: OnlineMediaInfo) => {
        if (this.current !== null && trackKey(this.current) + '|' + str(this.current.onlineQuality) === key) {
          this.nowProbe = p;
          // 实际码率和枚举名对不上时，以实际为准：宁可写 320k，也不写一个假的无损
          if (p.bitrateKbps > 0) {
            this.nowQuality = this.bitrateLabel(p.bitrateKbps);
          }
        }
      }).catch(() => {
        // 老服务端没有 probe 接口：只显示平台和码率，不影响播放
      });
      return;
    }
    const hit = this.infoCache.get(t.id);
    if (hit !== undefined) {
      this.nowInfo = hit;
      return;
    }
    const id = t.id;
    this.api.trackDetail(id).then((d: TrackDetail | null) => {
      if (d === null) return;
      this.infoCache.set(id, d);
      // 读文件期间可能已经换歌，只认当前这首
      if (this.current !== null && !online(this.current) && this.current.id === id) {
        this.nowInfo = d;
      }
    }).catch(() => {
      // 老服务端没有这个接口：少显示码率，不影响播放
    });
  }

  /**
   * 切换音质：128k → 320k → 无损 → 128k。
   * 在线歌换码率必须重新向服务端要流，所以直接起一次播放（不读本地缓存），
   * 从当前位置接着放，不打断听感。
   */
  async switchQuality(): Promise<void> {
    const t = this.current;
    if (t === null) return;
    if (!online(t)) {
      this.toast('本地文件的音质由源文件决定，无法切换');
      return;
    }
    if (this.offline) {
      this.toast('离线状态，切不了音质');
      return;
    }
    const codes = this.qualityCodes(t);
    const labels: string[] = ['128k', '320k', '无损'];
    const step = (this.qualityStepOf(t) + 1) % codes.length;
    const pos = this.posMs;
    t.onlineQuality = codes[step];
    this.current = t;
    this.nowQuality = labels[step];
    // 切档不再弹提示：信息条上的音质名会自己变，够用户看到了
    try {
      // 绕开本地缓存，否则会拿旧的码率文件顶上。
      // 这一次要「以手选的档为准」：临时把偏好让开，不然服务端会按设置那档回源。
      const keepPref = this.api.pref;
      this.api.pref = 'auto';
      const url = this.api.streamUrl(t);
      this.api.pref = keepPref;
      await this.player.play(url, t.title, t.artist, trackKey(t), pos, this.coverOf(t), t.album);
      this.persistQueue();
    } catch (e) {
      this.toast('切换失败：' + (e as Error).message);
    }
  }

  cw(): number {
    /*
     * 和安卓同一套尺子：窄屏取屏宽的 74%（上限 258），宽屏固定 266。
     * 以前按 60% + 高度反算，360 宽的手机上盘面只有 216，比安卓小一圈，
     * 下面歌名那块也被顶得偏高。
     */
    const side = this.winW < 380 ? Math.min(this.winW * 0.74, 258) : 266;
    // 特别矮的屏（横屏、折叠展开的一半）再让一步，别把控制区挤出屏幕
    const byH = this.winH - 54 - 216 - 70;
    return Math.max(120, Math.min(side, byH));
  }

  // ================================================================ 组件

  @Builder
  Cover(t: Track, size: number) {
    Stack() {
      if (this.coverFor(t).length > 0) {
        Image(this.coverFor(t))
          .width(size)
          .height(size)
          .objectFit(ImageFit.Cover)
          .borderRadius(size * 0.14)
      } else {
        Column() {
          Text(t.title.length > 0 ? t.title.substring(0, 1) : '♪')
            .fontSize(size * 0.34)
            .fontColor('#FFFFFF')
            .fontWeight(FontWeight.Bold)
        }
        .width(size)
        .height(size)
        .justifyContent(FlexAlign.Center)
        .borderRadius(size * 0.14)
        .linearGradient({
          angle: 135,
          colors: [['#C7775E', 0.0], ['#5A2A1E', 1.0]]
        })
      }
    }
    .width(size)
    .height(size)
  }

  // ---------------------------------------------------------------- 黑胶唱片

  /** 播放页唱片的直径：比原来的方形封面略大一圈，圆形视觉面积小，不补会显空 */
  discSize(): number {
    return this.cw() * 1.06;
  }

  /**
   * 黑胶盘面（不含唱臂）。
   *
   * 由外到内：暗色盘体 + 两层彩虹干涉带 → 左上柔光 → 边缘压暗 → 沟槽 → 扫光 → 中央圆标 → 轴孔。
   * 盘面按「彩色黑胶」做：整片盘面都被彩虹带染上色，底子仍是暗的，
   * 看起来像全息胶片，而不是一张色卡。
   * 有海报就把海报裁圆贴在中央；没有海报中央留黑圆标，盘面照样是彩色的，
   * 转起来颜色会流动，一眼能看出在放。
   *
   * 角度、海报都直接读页面上的状态，不走参数：
   * @Builder 的入参是按值传的，传进来就定死了，spinAngle 变了也不会重绘。
   */
  @Builder
  Vinyl(size: number, shadow: boolean) {
    Stack({ alignContent: Alignment.Center }) {
      // 1) 盘体：暗色径向底。颜色不靠它，靠上面两层彩虹带染出来，
      //    底子留暗，彩色才像"镀"在胶片上，而不是印在纸板上。
      Column()
        .width(size)
        .height(size)
        .borderRadius(size / 2)
        .radialGradient({
          center: [size * 0.32, size * 0.26],
          radius: size * 0.65,
          colors: [['#2B2B34', 0.0], ['#14141A', 0.42], ['#1B1B22', 0.66], ['#08080B', 1.0]]
        })

      // 2) 彩虹干涉带：两条方向不同的斜向渐变叠在盘面上，这是彩色的主要来源。
      //    整块跟着唱片一起转，色带就会流动。
      //    注意鸿蒙的 8 位色是 #AARRGGBB（alpha 在前），写成 #RRGGBBAA 会变成荧光怪色。
      Column()
        .width(size)
        .height(size)
        .borderRadius(size / 2)
        .linearGradient({
          angle: 35,
          colors: [['#00FF5C93', 0.0], ['#70FF5C93', 0.10], ['#00FF9650', 0.20],
            ['#6BF7FF5C', 0.30], ['#0038FFA8', 0.42], ['#7538C4FF', 0.54],
            ['#008A5CFF', 0.68], ['#70FF5CE0', 0.80], ['#00FF5C93', 1.0]]
        })

      Column()
        .width(size)
        .height(size)
        .borderRadius(size / 2)
        .linearGradient({
          angle: 330,
          colors: [['#0038C4FF', 0.0], ['#4238C4FF', 0.22], ['#00000000', 0.40],
            ['#3DFF783C', 0.66], ['#00000000', 0.88]]
        })

      // 3) 左上柔光：让盘面有层玻璃，不是一张平涂
      Column()
        .width(size)
        .height(size)
        .borderRadius(size / 2)
        .radialGradient({
          center: [size * 0.34, size * 0.26],
          radius: size * 0.55,
          colors: [['#24FFFFFF', 0.0], ['#00FFFFFF', 0.42]]
        })

      // 4) 外缘压暗：彩色收进边缘阴影里，看着才像唱片
      Column()
        .width(size)
        .height(size)
        .borderRadius(size / 2)
        .radialGradient({
          center: [size / 2, size / 2],
          radius: size / 2,
          colors: [['#00000000', 0.0], ['#00000000', 0.70], ['#57000000', 0.86],
            ['#9E000000', 0.95], ['#D1000000', 1.0]]
        })
        .border({ width: 1, color: '#0F17191D' })

      ForEach(GROOVES, (p: number) => {
        Circle()
          .width(size * p)
          .height(size * p)
          .fill('#00000000')
          .stroke('#38000000')
          .strokeWidth(1)
      }, (p: number) => 'g' + String(p))

      // 扫光：斜向亮带，压在彩色盘面上当反光
      Column()
        .width(size)
        .height(size)
        .borderRadius(size / 2)
        .linearGradient({
          angle: 118,
          colors: [['#00FFFFFF', 0.0], ['#1417191D', 0.24], ['#00FFFFFF', 0.42],
            ['#18FFFFFF', 0.62], ['#00FFFFFF', 0.82], ['#0817191D', 1.0]]
        })

      if (this.current !== null && this.coverFor(this.current).length > 0 &&
        this.coverFailed !== this.coverFor(this.current)) {
        Image(this.coverFor(this.current))
          .width(size * 0.47)
          .height(size * 0.47)
          .objectFit(ImageFit.Cover)
          .borderRadius(size * 0.235)
          .border({ width: 1, color: '#26FFFFFF' })
          .onError(() => {
            // 直链挂了也走一次服务端；问过还没有就退回黑标
            if (this.current !== null) {
              const k = trackKey(this.current);
              if (this.coverAsked.indexOf(k) < 0) {
                this.ensureCover(this.current);
              } else {
                this.coverFailed = this.coverFor(this.current);
              }
            }
          })
      } else {
        // 没海报：中央保留黑色圆标，盘面仍然是彩色的
        Column()
          .width(size * 0.47)
          .height(size * 0.47)
          .borderRadius(size * 0.235)
          .linearGradient({ angle: 135, colors: [['#17171F', 0.0], ['#08080C', 0.55], ['#020204', 1.0]] })
          .border({ width: 1, color: '#1F17191D' })
      }

      Column()
        .width(size * 0.042)
        .height(size * 0.042)
        .borderRadius(size * 0.021)
        .backgroundColor('#17171D')
        .border({ width: 1, color: '#2417191D' })
    }
    .width(size)
    .height(size)
    // 唱片背后那块「方板」就是这层投影：外层 Stack 是方的，鸿蒙的 shadow
    // 按矩形边界投，四角会从圆盘外露出来。这里直接去掉投影，只留圆盘本身。
    .borderRadius(size / 2)
    .rotate({ angle: this.spinAngle })
  }

  /**
   * 唱臂：轴座在盘外右上，针头落在盘面上。
   *
   * 杆和唱头放在同一个 Row 里整体旋转，轴心取左端中点——
   * 这样调"抬起 / 落下"只改一个角度，不用分别算两处坐标。
   * 暂停时退到最外圈（104°），播放时落到中间偏内（136°），中间带 0.4s 补间。
   */
  @Builder
  VinylArm(size: number) {
    Stack({ alignContent: Alignment.TopStart }) {
      Column()
        .width(size * 0.075)
        .height(size * 0.075)
        .borderRadius(size * 0.0375)
        .linearGradient({ angle: 135, colors: [['#33333E', 0.0], ['#16161C', 1.0]] })
        .border({ width: 1, color: '#1F17191D' })
        .position({ x: size * 0.912, y: size * 0.078 })

      Row() {
        Column()
          .layoutWeight(1)
          .height(2.2)
          .borderRadius(1.1)
          .linearGradient({
            angle: 90,
            colors: [['#EDEDF5', 0.0], ['#A8A8B8', 0.45], ['#5A5A67', 1.0]]
          })
        Column()
          .width(size * 0.044)
          .height(size * 0.054)
          .borderRadius(size * 0.011)
          .linearGradient({ angle: 135, colors: [['#8E8E9C', 0.0], ['#2A2A33', 1.0]] })
          .border({ width: 1, color: '#2617191D' })
      }
      .width(size * 0.355)
      .height(size * 0.06)
      .alignItems(VerticalAlign.Center)
      .position({ x: size * 0.948, y: size * 0.078 })
      .rotate({
        angle: this.playing ? 136 : 104,
        centerX: 0,
        centerY: size * 0.03
      })
      .animation({ duration: 420, curve: Curve.EaseInOut })
    }
    .width(size)
    .height(size)
  }

  /** 宽度自适应、1:1 的封面：给等分网格用，不写死像素。 */
  @Builder
  CoverFill(t: Track) {
    Stack() {
      if (this.coverOf(t).length > 0) {
        Image(this.coverOf(t))
          .width('100%')
          .height('100%')
          .objectFit(ImageFit.Cover)
      } else {
        Column() {
          Text(t.title.length > 0 ? t.title.substring(0, 1) : '♪')
            .fontSize(30)
            .fontColor('#FFFFFF')
            .fontWeight(FontWeight.Bold)
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
        .linearGradient({
          angle: 135,
          colors: [['#C7775E', 0.0], ['#5A2A1E', 1.0]]
        })
      }
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  FavButton(t: Track, size: number) {
    Text(online(t) ? (this.isOnlineFav(t) ? '♥' : '♡') : (this.isFavId(t.id) ? '♥' : '♡'))
      .fontSize(size)
      .fontColor((online(t) ? this.isOnlineFav(t) : this.isFavId(t.id)) ? '#D2482F' : '#8E8C85')
      .padding(6)
      .onClick(() => {
        this.toggleFav(t);
      })
  }

  isFavId(id: number): boolean {
    for (let i = 0; i < this.favIds.length; i++) {
      if (this.favIds[i] === id) return true;
    }
    return false;
  }

  @Builder
  SectionHead(title: string, sub: string, action: string, onAction: () => void) {
    Row() {
      Column({ space: 3 }) {
        Text(title)
          .fontSize(17)
          .fontWeight(FontWeight.Medium)
          .fontColor('#17191D')
        if (sub.length > 0) {
          Text(sub)
            .fontSize(11)
            .fontColor('#8E8C85')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
        }
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)
      if (action.length > 0) {
        Text(action)
          .fontSize(11.5)
          .fontColor('#D2482F')
          .padding({ left: 10, right: 4, top: 6, bottom: 6 })
          .onClick(() => {
            onAction();
          })
      }
    }
    .width('100%')
    .padding({ left: 20, right: 14, top: 22, bottom: 8 })
  }

  @Builder
  Empty(text: string) {
    Text(text)
      .fontSize(12)
      .fontColor('#8E8C85')
      .lineHeight(19)
      .width('100%')
      .padding({ left: 20, right: 20, top: 10, bottom: 14 })
  }

  // ---------------------------------------------------------------- 首页块

  @Builder
  GuessSection() {
    Column() {
      this.SectionHead('猜你想听',
        this.guess !== null && this.guess !== null && this.guessSeedText().length > 0
          ? '常听 ' + this.guessSeedText() : '本地曲库和在线收听一起算',
        this.guessRefreshing ? '正在重算' : '换一批',
        () => {
          if (!this.guessRefreshing) this.loadGuess(true);
        })

      if (this.guess === null && this.guessLoading) {
        Text('正在按你的口味挑歌…')
          .fontSize(12)
          .fontColor('#8E8C85')
          .padding({ left: 20, top: 6, bottom: 12 })
      } else if (this.guess === null || this.guess.items.length === 0) {
        Text(this.guess !== null && str(this.guess.note).length > 0
          ? str(this.guess.note) : '多听几首，这里就会按你的口味推荐')
          .fontSize(12)
          .fontColor('#8E8C85')
          .lineHeight(19)
          .padding({ left: 20, right: 20, top: 6, bottom: 12 })
      } else {
        List({ space: 12 }) {
          ForEach(this.guess.items, (g: GuessSong) => {
            ListItem() {
              this.GuessCard(g)
            }
          }, (g: GuessSong) => str(g.kind) + ':' + num(g.localId) + ':' + str(g.source) + ':' + str(g.songId))
        }
        .listDirection(Axis.Horizontal)
        .height(218)
        .width('100%')
        .contentStartOffset(16)
        .contentEndOffset(16)

        if (this.guess !== null && str(this.guess.warning).length > 0) {
          Text(str(this.guess.warning))
            .fontSize(10.5)
            .fontColor('#9A5B14')
            .padding({ left: 20, right: 20, top: 4 })
        }
      }
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
  }

  guessSeedText(): string {
    if (this.guess === null) return '';
    const parts: string[] = [];
    for (let i = 0; i < this.guess.artists.length && i < 3; i++) {
      parts.push(this.guess.artists[i].name);
    }
    return parts.join('、');
  }

  @Builder
  GuessCard(g: GuessSong) {
    Column({ space: 4 }) {
      Stack() {
        this.Cover(fromGuessSong(g), 128)
        if (num(g.localId) <= 0) {
          Text('在线')
            .fontSize(9)
            .fontColor(Color.White)
            .backgroundColor('#73000000')
            .borderRadius(20)
            .padding({ left: 6, right: 6, top: 1, bottom: 1 })
            .position({ x: 78, y: 8 })
        }
      }
      .width(128)
      .height(128)

      Text(str(g.title))
        .fontSize(12.5)
        .fontWeight(FontWeight.Medium)
        .fontColor('#17191D')
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .width(128)
      Text(str(g.artist).length > 0 ? str(g.artist) : '未知歌手')
        .fontSize(10.5)
        .fontColor('#8E8C85')
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .width(128)
      Text(str(g.reason))
        .fontSize(9.5)
        .fontColor('#D2482F')
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .width(128)
    }
    .width(128)
    .alignItems(HorizontalAlign.Start)
    .onClick(() => {
      this.playGuess(g, this.guess === null ? [g] : this.guess.items);
    })
  }

  @Builder
  DailySection() {
    Column() {
      this.SectionHead('每日推荐', '按你的口味重新排过', '换一批', () => {
        this.dailySeq = this.dailySeq + 1;
        this.api.daily(30, this.dailySeq).then((d: Track[]) => {
          this.daily = d;
        }).catch((e: Error) => {
          promptAction.showToast({ message: e.message });
        });
      })

      if (this.daily.length === 0) {
        this.Empty('推荐需要先有曲库\n扫描完成后这里会自动出现')
      } else {
        Column() {
          this.DailyHero(this.daily[0])
        }
        .width('100%')
        .padding({ left: 16, right: 16 })
        if (this.daily.length > 1) {
          Row({ space: 10 }) {
            ForEach(this.daily.slice(1, 3), (t: Track) => {
              Column() {
                this.DailyCard(t)
              }
              .layoutWeight(1)
            }, (t: Track) => trackKey(t))
            if (this.daily.length === 2) {
              Blank().layoutWeight(1)
            }
          }
          .width('100%')
          .padding({ left: 16, right: 16, top: 10 })
        }
        if (this.daily.length > 3) {
          Row({ space: 10 }) {
            Column() {
              this.DailyCard(this.daily[3])
            }
            .layoutWeight(1)
            Blank().layoutWeight(1)
          }
          .width('100%')
          .padding({ left: 16, right: 16, top: 10 })
        }
      }
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
  }

  @Builder
  DailyHero(t: Track) {
    Row({ space: 14 }) {
      this.Cover(t, 96)
      Column({ space: 4 }) {
        Text('今日首推')
          .fontSize(10.5)
          .fontWeight(FontWeight.Medium)
          .fontColor('#D2482F')
        Text(t.title)
          .fontSize(17)
          .fontWeight(FontWeight.Bold)
          .fontFamily('serif')
          .fontColor('#17191D')
          .maxLines(2)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
        Text(t.artist)
          .fontSize(11.5)
          .fontColor('#8E8C85')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
        Text('▶  播放全部')
          .fontSize(11.5)
          .fontColor('#FFFFFF')
          .backgroundColor('#D2482F')
          .borderRadius(20)
          .padding({ left: 12, right: 12, top: 5, bottom: 5 })
          .margin({ top: 4 })
          .onClick(() => {
            if (this.daily.length > 0) {
              this.playTrack(this.daily[0], this.daily);
              this.showNow = true;
            }
          })
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)
    }
    .padding(14)
    .width('100%')
    .backgroundColor('#FFFFFF')
    .borderRadius(22)
    .border({ width: 1, color: '#E5E0D6' })
    .onClick(() => {
      this.playTrack(t, this.daily);
      this.showNow = true;
    })
  }

  @Builder
  DailyCard(t: Track) {
    Stack({ alignContent: Alignment.BottomStart }) {
      if (this.coverOf(t).length > 0) {
        this.CoverFill(t)
        // 底部压一层渐变，浅色封面上的白字也看得清
        Column()
          .width('100%')
          .height('58%')
          .linearGradient({
            angle: 180,
            colors: [['#00000000', 0.0], ['#CC000000', 1.0]]
          })
      } else {
        // 无封面：纸白卡 + 淡墨音符占位，不再铺深色渐变块
        Column() {
          Text('♪')
            .fontSize(46)
            .fontFamily('serif')
            .fontColor('#1417191D')
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
      }
      Column({ space: 2 }) {
        Text(t.title)
          .fontSize(11.5)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.coverOf(t).length > 0 ? Color.White : '#17191D')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
        Text(t.artist)
          .fontSize(9.5)
          .fontColor(this.coverOf(t).length > 0 ? '#B3FFFFFF' : '#8E8C85')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
      }
      .width('100%')
      .padding({ left: 8, right: 8, bottom: 7 })
    }
    .width('100%')
    .aspectRatio(1)
    .borderRadius(16)
    .clip(true)
    .backgroundColor(this.coverOf(t).length > 0 ? '#00000000' : '#FFFFFF')
    .border({ width: this.coverOf(t).length > 0 ? 0 : 1, color: '#E5E0D6' })
    .onClick(() => {
      this.playTrack(t, this.daily);
      this.showNow = true;
    })
  }

  @Builder
  RankSection() {
    Column() {
      /*
       * 这块头部不用 SectionHead 了。
       * SectionHead 的按钮是把回调当参数传进 @Builder 的，
       * 参数按值传递时回调在部分版本上会丢，点了没有任何反应。
       * 这里直接在 @Builder 体内绑 onClick，命中率 100%。
       */
      Row() {
        Column({ space: 3 }) {
          Text(this.rankTitle())
            .fontSize(17)
            .fontWeight(FontWeight.Medium)
            .fontColor('#17191D')
          Text(this.rankSub())
            .fontSize(11)
            .fontColor('#8E8C85')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)

        Row({ space: 5 }) {
          if (this.rankRefreshing) {
            LoadingProgress()
              .width(13)
              .height(13)
              .color('#D2482F')
          }
          Text(this.rankRefreshing ? '刷新中' : '立即刷新')
            .fontSize(11.5)
            .fontColor(this.rankRefreshing ? '#8E8C85' : '#D2482F')
        }
        .padding({ left: 12, right: 12, top: 9, bottom: 9 })
        .borderRadius(18)
        .backgroundColor(this.rankRefreshing ? '#0817191D' : '#1417191D')
        .onClick(() => {
          this.refreshRank();
        })
      }
      .width('100%')
      .padding({ left: 20, right: 14, top: 20, bottom: 8 })

      if (this.rankMsg.length > 0) {
        Text(this.rankMsg)
          .fontSize(10.5)
          .fontColor('#9A93B8')
          .width('100%')
          .padding({ left: 20, right: 20, bottom: 2 })
      }

      // 榜单切换
      List({ space: 8 }) {
        ForEach(this.bangs(), (b: RankBoard) => {
          ListItem() {
            Row({ space: 6 }) {
              Circle()
                .width(6)
                .height(6)
                .fill(b.id.indexOf('qq') === 0 ? '#31C27C' : b.id.indexOf('kg') === 0 ? '#2A8BF2' : '#B83227')
              Text(b.name)
                .fontSize(11.5)
                .fontColor(b.id === this.rankBang ? Color.White : '#8E8C85')
                .fontWeight(b.id === this.rankBang ? FontWeight.Medium : FontWeight.Normal)
            }
            .padding({ left: 12, right: 12, top: 7, bottom: 7 })
            .borderRadius(20)
            .backgroundColor(b.id === this.rankBang ? '#1417191D' : '#0A17191D')
            .onClick(() => {
              this.switchBang(b.id);
            })
          }
        }, (b: RankBoard) => b.id)
      }
      .listDirection(Axis.Horizontal)
      .height(38)
      .width('100%')
      .contentStartOffset(16)
      .contentEndOffset(16)

      Column() {
        if (this.rank !== null && str(this.rank.warning).length > 0) {
          Text(str(this.rank.warning))
            .fontSize(10.5)
            .fontColor('#9A5B14')
            .width('100%')
            .padding({ left: 14, right: 14, top: 10 })
        }
        if (this.rank !== null && this.rank.items.length > 0) {
          ForEach(this.rank.items.slice(0, this.rankExpanded ? 30 : 8), (s: OnlineSong, i: number) => {
            this.RankRow(i, s)
          }, (s: OnlineSong, i: number) => str(s.source) + ':' + str(s.id))
          if (this.rank.items.length > 8) {
            Text(this.rankExpanded ? '收起' : '查看全部 ' + this.rank.items.length + ' 首')
              .fontSize(12)
              .fontColor('#D2482F')
              .width('100%')
              .textAlign(TextAlign.Center)
              .padding({ top: 10, bottom: 14 })
              .onClick(() => {
                this.rankExpanded = !this.rankExpanded;
                // 展开后多出 22 首要显示，顺手把它们的封面也补上
                if (this.rankExpanded) this.fillRankCovers();
              })
          }
        } else if (this.rankLoading) {
          LoadingProgress().width(26).height(26).color('#D2482F').margin({ top: 24, bottom: 24 })
        } else {
          this.Empty('还没拿到榜单数据\n服务端连不上音源时这里会是空的，稍后再试')
        }
      }
      .width('100%')
      .borderRadius(22)
      .backgroundColor('#FFFFFF')
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: 8 })
    .alignItems(HorizontalAlign.Start)
  }

  @State rankExpanded: boolean = false;

  bangs(): RankBoard[] {
    if (this.rank !== null && this.rank.bangs.length > 0) return this.rank.bangs;
    return FALLBACK_BANGS;
  }

  rankCoverOf(s: OnlineSong): string {
    const c = str(s.cover);
    if (c.length > 0) return c;
    const hit = this.rankCovers.get(str(s.source) + ':' + str(s.id));
    return hit === undefined ? '' : hit;
  }

  /**
   * 榜单行的封面：优先用接口给的，没有就用客户端搜出来的那张，
   * 都没有才退回「首字 + 渐变」的占位。
   */
  @Builder
  RankCover(s: OnlineSong, size: number) {
    Stack() {
      if (this.rankCoverOf(s).length > 0) {
        Image(this.rankCoverOf(s))
          .width(size)
          .height(size)
          .objectFit(ImageFit.Cover)
          .borderRadius(size * 0.14)
      } else {
        Column() {
          Text(str(s.title).length > 0 ? str(s.title).substring(0, 1) : '♪')
            .fontSize(size * 0.34)
            .fontColor('#FFFFFF')
            .fontWeight(FontWeight.Bold)
        }
        .width(size)
        .height(size)
        .justifyContent(FlexAlign.Center)
        .borderRadius(size * 0.14)
        .linearGradient({
          angle: 135,
          colors: [['#C7775E', 0.0], ['#5A2A1E', 1.0]]
        })
      }
    }
    .width(size)
    .height(size)
  }

  /**
   * 给榜单里没封面的歌补图。
   * 只处理当前会显示的那些（展开前 8，展开后 30），每轮最多 12 首，
   * 并发 3，搜不到就跳过——毕竟这只是封面，不该拖慢榜单。
   */
  async fillRankCovers(): Promise<void> {
    const r = this.rank;
    if (r === null) return;
    const show = r.items.slice(0, this.rankExpanded ? 30 : 8);
    const todo: OnlineSong[] = [];
    for (const s of show) {
      if (str(s.cover).length > 0) continue;
      if (this.rankCovers.has(str(s.source) + ':' + str(s.id))) continue;
      todo.push(s);
      if (todo.length >= 12) break;
    }
    let i = 0;
    const worker = async (): Promise<void> => {
      while (i < todo.length) {
        const s = todo[i];
        i++;
        try {
          const list = await this.api.search(str(s.title) + ' ' + str(s.artist), 1);
          if (list.length > 0) {
            const u = str(list[0].coverUrl);
            if (u.length > 0) {
              const m = new Map(this.rankCovers);
              m.set(str(s.source) + ':' + str(s.id), u);
              this.rankCovers = m;
            }
          }
        } catch (e) {
          // 搜不到就算了，占位图也能看
        }
      }
    };
    await Promise.all([worker(), worker(), worker()]);
  }

  @Builder
  RankRow(i: number, s: OnlineSong) {
    Row({ space: 10 }) {
      Text(String(i + 1))
        .fontSize(12)
        .fontColor(i < 3 ? '#D2482F' : '#8E8C85')
        .width(20)
        .textAlign(TextAlign.Center)
      this.RankCover(s, 42)
      Column({ space: 3 }) {
        Text(str(s.title))
          .fontSize(13.5)
          .fontColor('#17191D')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
        Text(str(s.artist) + (str(s.album).length > 0 ? ' · ' + str(s.album) : ''))
          .fontSize(10)
          .fontColor('#8E8C85')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)
      if (bool(s.owned)) {
        Text('已入库')
          .fontSize(9)
          .fontColor('#1E8E4E')
          .border({ width: 1, color: '#551E8E4E' })
          .borderRadius(4)
          .padding({ left: 4, right: 4, top: 1, bottom: 1 })
      }
      Text(fmtDuration(num(s.durationMs)))
        .fontSize(10)
        .fontColor('#8E8C85')
    }
    .width('100%')
    .padding({ left: 12, right: 14, top: 8, bottom: 8 })
    .onClick(() => {
      if (this.rank !== null) {
        this.playRankSong(s, this.rank.items);
      }
    })
  }

  @Builder
  HistorySection() {
    if (this.history.length > 0) {
      Column() {
        this.SectionHead('最近播放', '', '全部', () => {
          this.openLibrary(2);
        })
        List({ space: 12 }) {
          ForEach(this.history.slice(0, 10), (t: Track) => {
            ListItem() {
              Column({ space: 6 }) {
                this.Cover(t, 104)
                Text(t.title)
                  .fontSize(12)
                  .fontColor('#17191D')
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .width(104)
                Text(t.artist)
                  .fontSize(10)
                  .fontColor('#8E8C85')
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .width(104)
              }
              .width(104)
              .alignItems(HorizontalAlign.Start)
              .onClick(() => {
                this.playTrack(t, this.history);
                this.showNow = true;
              })
            }
          }, (t: Track) => trackKey(t))
        }
        .listDirection(Axis.Horizontal)
        .height(158)
        .width('100%')
        .contentStartOffset(16)
        .contentEndOffset(16)
      }
      .width('100%')
      .alignItems(HorizontalAlign.Start)
    }
  }

  @Builder
  QuickCards() {
    Column() {
      Text('我的收藏')
        .fontSize(17)
        .fontWeight(FontWeight.Medium)
        .fontColor('#17191D')
        .width('100%')
        .padding({ left: 20, top: 22, bottom: 10 })
      Row({ space: 10 }) {
        Row({ space: 10 }) {
          Text('♥').fontSize(18).fontColor('#D2482F')
          Column({ space: 2 }) {
            Text('喜欢').fontSize(13).fontColor('#17191D')
            Text(this.allFavorites().length + ' 首').fontSize(10).fontColor('#8E8C85')
          }
          .alignItems(HorizontalAlign.Start)
        }
        .layoutWeight(1)
        .padding(14)
        .borderRadius(18)
        .backgroundColor('#FFFFFF')
        .onClick(() => {
          this.openLibrary(1);
        })

        Row({ space: 10 }) {
          Text('♫').fontSize(18).fontColor('#D2482F')
          Column({ space: 2 }) {
            Text('歌单').fontSize(13).fontColor('#17191D')
            Text('我的歌单').fontSize(10).fontColor('#8E8C85')
          }
          .alignItems(HorizontalAlign.Start)
        }
        .layoutWeight(1)
        .padding(14)
        .borderRadius(18)
        .backgroundColor('#FFFFFF')
        .onClick(() => {
          this.showPlaylists = true;
        })
      }
      .width('100%')
      .padding({ left: 16, right: 16 })
    }
    .width('100%')
  }

  // ---------------------------------------------------------------- 首页

  @Builder
  HomePage() {
    Column() {
      // 顶栏：左菜单，右边问候语与统计
      Row() {
        Text('☰')
          .fontSize(19)
          .fontColor('#8E8C85')
          .padding(8)
          .onClick(() => {
            this.showMenu = true;
          })
        Column({ space: 2 }) {
          Text(greeting())
            .fontSize(19)
            .fontWeight(FontWeight.Medium)
            .fontColor('#17191D')
          Text('曲库 ' + this.tracks.length + ' 首 · 喜欢 ' + this.allFavorites().length + ' 首')
            .fontSize(11)
            .fontColor('#8E8C85')
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)
        if (this.offline) {
          Text('离线')
            .fontSize(10)
            .fontColor('#9A5B14')
            .border({ width: 1, color: '#66F0A35E' })
            .borderRadius(20)
            .padding({ left: 8, right: 8, top: 2, bottom: 2 })
        }
      }
      .width('100%')
      .padding({ left: 8, right: 16, top: 8, bottom: 4 })

      // 搜索胶囊：左右留白交给外层，内层才能老实铺满——
      // width('100%') 再叠左右 margin 会撑出屏幕右边
      Column() {
        Row({ space: 9 }) {
          Text('⌕').fontSize(17).fontColor('#8E8C85')
          Text('搜索曲目、歌手、专辑').fontSize(13).fontColor('#8E8C85')
        }
        .width('100%')
        .padding({ left: 16, right: 16, top: 11, bottom: 11 })
        .backgroundColor('#0B17191D')
        .borderRadius(24)
        .onClick(() => {
          this.showSearch = true;
        })
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 6 })

      Scroll() {
        Column() {
          this.GuessSection()
          this.DailySection()
          this.RankSection()
          this.HistorySection()
          this.QuickCards()
          Blank().height(20)
        }
        .width('100%')
      }
      .layoutWeight(1)
      .width('100%')
      .scrollBar(BarState.Off)
      .edgeEffect(EdgeEffect.Spring)
    }
    .width('100%')
    .layoutWeight(1)
  }

  // ---------------------------------------------------------------- 曲库

  /**
   * 曲库页：四个页签（曲库 / 喜欢 / 最近 / 推荐）+ 一个歌单目录，顶上一条搜索框。
   *
   * 搜索是本地过滤，只作用于当前页签，连在线搜索都不发——
   * 断网、离线快照、只有缓存文件时都还能找歌。
   * 点歌直接起播并打开播放页（以前要先弹一次歌曲详情，多按一下才听到）；
   * 想看成详情、加歌单、删文件，长按那一行。
   */
  @Builder
  LibraryPage() {
    Column() {
      this.PageTitle('曲库', this.libLocked ? '当前账号仅在线听歌' : this.tracks.length + ' 首曲目')

      if (this.libLocked) {
        Column({ space: 12 }) {
          Text('🔒').fontSize(30)
          Text('本地曲库未对本账号开放')
            .fontSize(14)
            .fontColor('#17191D')
          Text('管理员没有给这个账号开放服务器上的音乐文件。你仍然可以在搜索、榜单、猜你想听和导入的歌单里在线听歌，歌单、收藏与播放记录都记在你自己的账号下，缓存的歌曲只留在本机。')
            .fontSize(11.5)
            .fontColor('#8E8C85')
            .lineHeight(18)
            .textAlign(TextAlign.Center)
          Row({ space: 10 }) {
            Text('去搜歌')
              .fontSize(12)
              .fontColor('#FFFFFF')
              .backgroundColor('#D2482F')
              .borderRadius(16)
              .padding({ left: 16, right: 16, top: 8, bottom: 8 })
              .onClick(() => {
                this.showSearch = true;
              })
            Text('看榜单')
              .fontSize(12)
              .fontColor('#D2482F')
              .border({ width: 1, color: '#55C4B5FD' })
              .borderRadius(16)
              .padding({ left: 16, right: 16, top: 8, bottom: 8 })
              .onClick(() => {
                this.page = 'home';
              })
          }
          .margin({ top: 4 })
        }
        .width('100%')
        .padding({ left: 28, right: 28, top: 40 })
        .alignItems(HorizontalAlign.Center)
      } else {
        // 搜索框：一直摆在页签上面，不藏进图标里——
        // 曲库几百首，找一首不该要两步
        Row() {
          Row({ space: 8 }) {
            Image($rawfile('ic/search.svg'))
              .width(15)
              .height(15)
              .objectFit(ImageFit.Contain)
              .fillColor('#8E8C85')
            TextInput({ text: this.libQuery, placeholder: '在「' + this.libTabName() + '」里搜歌名 / 歌手 / 专辑' })
              .placeholderColor('#8E8C85')
              .fontColor('#17191D')
              .fontSize(12.5)
              .backgroundColor('#00000000')
              .padding(0)
              .layoutWeight(1)
              .onChange((v: string) => {
                this.libQuery = v;
              })
            if (this.libQuery.length > 0) {
              Text('×')
                .fontSize(15)
                .fontColor('#8E8C85')
                .padding(4)
                .onClick(() => {
                  this.libQuery = '';
                })
            }
          }
          .layoutWeight(1)
          .height(40)
          .padding({ left: 12, right: 8 })
          .backgroundColor('#0D17191D')
          .borderRadius(20)
        }
        .width('100%')
        .padding({ left: 16, right: 16, top: 2, bottom: 6 })

        Row({ space: 6 }) {
          this.TabChip('曲库', 0)
          this.TabChip('喜欢', 1)
          this.TabChip('最近', 2)
          this.TabChip('推荐', 3)
          this.TabChip('歌单', 4)
        }
        .width('100%')
        .padding({ left: 16, right: 16, bottom: 8 })

        // 页签内容包一层动画容器：切页签时整块淡入 + 轻微横向滑入，
        // 把列表重建那一帧的顿挫盖过去。属性挂在这一层，不碰内部列表逻辑。
        Column() {
        if (this.tab === 4) {
          this.LibraryPlaylists()
        } else {
          // 用 List + 单个 ListItem 而不是 Scroll：Scroll 在内容比屏幕短时会把内容
          // 垂直居中，歌少的时候列表会从半屏开始，看着像页面空了。List 永远从顶部排。
          //
          // 重要：这段必须内联在 build 里，不能抽成 @Builder(hits: Track[]) 按值传参。
          // ArkUI 对按值传参的 Builder 不建立响应式依赖，tab/favIds/favorites 变化后
          // 列表不会重绘——0.10.67 踩过这个坑：页签切不动、红心不亮不灭、喜欢不刷新。
          // libHits() 无搜索词时直接返回数组引用（O(1)），多次调用并不卡，先保证正确。
          List() {
            ListItem() {
              Column() {
                if (this.libQuery.trim().length > 0) {
                  Text(this.libHits().length === 0 ? '没有匹配的歌' : this.libHits().length + ' 首匹配')
                    .fontSize(10.5)
                    .fontColor('#8E8C85')
                    .width('100%')
                    .padding({ left: 20, right: 20, top: 2, bottom: 6 })
                }
                if (this.libHits().length === 0 && this.libQuery.trim().length === 0) {
                  if (this.tab === 1) {
                    this.Empty('还没有喜欢的歌\n在播放页点 ♡ 就能收藏')
                  } else if (this.tab === 2) {
                    this.Empty('还没有播放记录\n随便放一首就有了')
                  } else if (this.tab === 3) {
                    this.Empty('推荐要先有曲库\n管理后台扫描完这里就有了')
                  } else {
                    this.Empty('曲库还是空的\n先去管理后台扫描一次')
                  }
                } else if (this.libHits().length === 0) {
                  this.Empty('「' + this.libQuery.trim() + '」不在' + this.libTabName() + '里\n换个词，或切到别的页签')
                }
                ForEach(this.libHits(), (t: Track) => {
                  this.TrackRow(t, this.libHits())
                }, (t: Track) => trackKey(t))
                Blank().height(16)
              }
              .width('100%')
            }
          }
          .layoutWeight(1)
          .width('100%')
          .scrollBar(BarState.Off)
        }
        }
        .layoutWeight(1)
        .width('100%')
        .opacity(this.libAnimOpacity)
        .translate({ x: this.libAnimX, y: 0 })
      }
    }
    .width('100%')
    .layoutWeight(1)
  }

  /**
   * 切曲库页签：先就地换数据，再把内容区从「淡出 + 轻微偏位」补间回正常，
   * 用一段短过渡盖住列表重建的顿挫。位移方向跟随页签序号——往右切就从右滑入，
   * 往左切从左滑入，像翻页。纯视觉，不碰 libSource / libHits / 收藏 / 缓存。
   */
  switchLibTab(idx: number): void {
    if (idx === this.tab) return;
    const dir: number = idx > this.tab ? 1 : -1;
    // 先落到动画起点（无动画），紧接着 animateTo 补回终点
    this.tab = idx;
    this.libAnimOpacity = 0.35;
    this.libAnimX = 14 * dir;
    animateTo({ duration: 220, curve: Curve.EaseOut }, () => {
      this.libAnimOpacity = 1;
      this.libAnimX = 0;
    });
  }

  /** 当前页签的名字，搜索框的提示语要用 */
  libTabName(): string {
    if (this.tab === 1) return '喜欢';
    if (this.tab === 2) return '最近';
    if (this.tab === 3) return '推荐';
    if (this.tab === 4) return '歌单';
    return '曲库';
  }

  /** 当前页签的全部曲目（未过滤） */
  libSource(): Track[] {
    // 「喜欢」= 在线收藏 + 本地收藏。在线收藏只点亮过红心，以前从没进过列表。
    if (this.tab === 1) return this.allFavorites();
    if (this.tab === 2) return this.history;
    if (this.tab === 3) return this.daily;
    return this.tracks;
  }

  /** 按搜索词过滤后的曲目；没输入就是整份列表 */
  libHits(): Track[] {
    const all = this.libSource();
    const key = this.libQuery.trim().toLowerCase();
    if (key.length === 0) return all;
    const out: Track[] = [];
    for (let i = 0; i < all.length; i++) {
      const t = all[i];
      const album = t.album === undefined ? '' : t.album;
      if (t.title.toLowerCase().indexOf(key) >= 0 ||
        t.artist.toLowerCase().indexOf(key) >= 0 ||
        album.toLowerCase().indexOf(key) >= 0) {
        out.push(t);
      }
    }
    return out;
  }

  /** 歌单目录：按搜索词过滤（只匹配歌单名） */
  libPlaylists(): Playlist[] {
    const key = this.libQuery.trim().toLowerCase();
    if (key.length === 0) return this.playlists;
    const out: Playlist[] = [];
    for (let i = 0; i < this.playlists.length; i++) {
      if (this.playlists[i].name.toLowerCase().indexOf(key) >= 0) {
        out.push(this.playlists[i]);
      }
    }
    return out;
  }

  /**
   * 曲库页的「歌单」页签：所有歌单的目录。
   * 点一个歌单才进它的曲目（PlaylistDetailSheet），和「我的」页看到的是同一份数据。
   */
  @Builder
  LibraryPlaylists() {
    Column() {
      Row() {
        Column({ space: 2 }) {
          Text('我的歌单')
            .fontSize(14)
            .fontWeight(FontWeight.Medium)
            .fontColor('#17191D')
            .width('100%')
            .textAlign(TextAlign.Start)
          Text(this.playlists.length === 0 ? '还没有歌单' : this.playlists.length + ' 个歌单 · 点名字进入')
            .fontSize(10.5)
            .fontColor('#8E8C85')
            .width('100%')
            .textAlign(TextAlign.Start)
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)

        Text('新建')
          .fontSize(11.5)
          .fontColor('#8E8C85')
          .padding({ left: 9, right: 9, top: 5, bottom: 5 })
          .onClick(() => {
            this.showPlaylists = true;
          })
        Text('导入')
          .fontSize(11.5)
          .fontColor('#D2482F')
          .padding({ left: 10, right: 10, top: 5, bottom: 5 })
          .borderRadius(14)
          .backgroundColor('#16D2482F')
          .margin({ left: 6 })
          .onClick(() => {
            this.showImport = true;
            this.showPlaylists = true;
          })
      }
      .width('100%')
      .padding({ left: 20, right: 16, top: 2, bottom: 10 })

      if (this.libPlaylists().length === 0) {
        Column({ space: 6 }) {
          Text(this.libQuery.trim().length > 0 ? '没有叫「' + this.libQuery.trim() + '」的歌单'
            : '还没有歌单')
            .fontSize(13)
            .fontColor('#9917191D')
          Text('点右上「新建」起一个，或「导入」粘贴 QQ / 酷狗 / 酷我 / 网易云的分享链接')
            .fontSize(10.5)
            .fontColor('#8E8C85')
            .lineHeight(16)
            .textAlign(TextAlign.Center)
            .padding({ left: 30, right: 30 })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ space: 0 }) {
          ForEach(this.libPlaylists(), (p: Playlist) => {
            ListItem() {
              Row({ space: 12 }) {
                this.PlCover(p, 46)
                Column({ space: 2 }) {
                  Text(p.name)
                    .fontSize(13.5)
                    .fontColor('#17191D')
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                    .width('100%')
                    .textAlign(TextAlign.Start)
                  Text(p.trackCount + ' 首' + (p.origin !== undefined && p.origin.length > 0 ? ' · 外部导入' : ''))
                    .fontSize(10.5)
                    .fontColor('#8E8C85')
                    .width('100%')
                    .textAlign(TextAlign.Start)
                }
                .layoutWeight(1)
                .alignItems(HorizontalAlign.Start)

                Text('›').fontSize(15).fontColor('#B0ABA0')
              }
              .width('100%')
              .padding({ left: 16, right: 16, top: 9, bottom: 9 })
              .onClick(() => {
                this.openPlaylist(p);
              })
            }
          }, (p: Playlist) => String(p.id))
          ListItem() {
            // Blank 只能挂在 Row/Column/Flex 下，ListItem 里直接给个空 Row 收尾
            Row().width('100%').height(16)
          }
        }
        .layoutWeight(1)
        .width('100%')
        .scrollBar(BarState.Off)
      }
    }
    .width('100%')
    .layoutWeight(1)
  }

  @Builder
  TabChip(label: string, idx: number) {
    Text(label)
      .fontSize(12)
      .fontColor(this.tab === idx ? '#FFFFFF' : '#5E5B54')
      .backgroundColor(this.tab === idx ? '#D2482F' : '#0D17191D')
      .borderRadius(20)
      .padding({ left: 12, right: 12, top: 6, bottom: 6 })
      .onClick(() => {
        this.switchLibTab(idx);
      })
  }

  @Builder
  PageTitle(title: string, sub: string) {
    Column({ space: 3 }) {
      Text(title)
        .fontSize(22)
        .fontWeight(FontWeight.Medium)
        .fontColor('#17191D')
      if (sub.length > 0) {
        Text(sub)
          .fontSize(11)
          .fontColor('#8E8C85')
      }
    }
    .width('100%')
    .padding({ left: 20, right: 16, top: 14, bottom: 12 })
    .alignItems(HorizontalAlign.Start)
  }

  /**
   * 曲目行：点一下直接播并进播放页，长按才开详情。
   *
   * 以前点行是「先开详情、再点播放」，听一首歌要两次点击，搜索结果里尤其别扭。
   * 详情页的内容（码率、文件信息、加入歌单、删文件）都是低频操作，长按更合适。
   */
  @Builder
  TrackRow(t: Track, list: Track[]) {
    Row({ space: 12 }) {
      this.Cover(t, 46)
      Column({ space: 3 }) {
        Row({ space: 5 }) {
          Text(t.title)
            .fontSize(14.5)
            .fontColor(this.current !== null && trackKey(this.current) === trackKey(t) ? '#D2482F' : '#17191D')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
          if (this.cache.isCached(t)) {
            Text('已缓存')
              .fontSize(8.5)
              .fontColor('#67E8F9')
              .border({ width: 1, color: '#5567E8F9' })
              .borderRadius(3)
              .padding({ left: 3, right: 3 })
          }
        }
        Text(t.artist + (t.album.length > 0 ? ' · ' + t.album : ''))
          .fontSize(10.5)
          .fontColor('#8E8C85')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)

      Text(this.fmt(t.durationMs))
        .fontSize(10)
        .fontColor('#8E8C85')
      this.FavButton(t, 16)
    }
    .width('100%')
    .padding({ left: 16, right: 12, top: 9, bottom: 9 })
    .gesture(
      LongPressGesture({ repeat: false, duration: 420 })
        .onAction(() => {
          // 挂个标记：长按松手有时还会补一个 onClick，别顺手把这首又播了
          this.rowLongPressed = true;
          setTimeout(() => {
            this.rowLongPressed = false;
          }, 600);
          this.openDetail(t, list);
        })
    )
    .onClick(() => {
      if (this.rowLongPressed) {
        this.rowLongPressed = false;
        return;
      }
      this.playFromList(t, list);
    })
  }

  /**
   * 列表里点歌：以这份列表为队列直接起播，并打开播放页。
   * 不经过歌曲详情——多那一步只会让人多点一次。
   */
  playFromList(t: Track, list: Track[]): void {
    const q = list.length > 0 ? list : [t];
    this.playTrack(t, q);
    this.showNow = true;
  }

  // ---------------------------------------------------------------- 我的

  /**
   * 「我的」页：只放「我」的东西。
   * 欢迎卡（问候语 + 显示名）→ 曲库/喜欢/最近 三个数字格 → 我的歌单。
   * 不显示用户名和服务器地址；设置、日志、退出都在右滑菜单和设置页里。
   */
  @Builder
  MinePage() {
    Column() {
      this.PageTitle('我的', '')
      Column() {
        List() {
          ListItem() {
            Column() {
            /* ---------------- 欢迎卡 ---------------- */
            Row({ space: 14 }) {
              Text(this.displayName.slice(0, 1).toUpperCase())
                .fontSize(22)
                .fontWeight(FontWeight.Bold)
                .fontColor(Color.White)
                .width(56)
                .height(56)
                .textAlign(TextAlign.Center)
                .borderRadius(28)
                .linearGradient({ angle: 135, colors: [['#B33A23', 0.0], ['#4C3A9E', 1.0]] })
              Column({ space: 3 }) {
                Text(greeting())
                  .fontSize(12)
                  .fontColor('#D2482F')
                Text(this.displayName)
                  .fontSize(19)
                  .fontWeight(FontWeight.Bold)
                  .fontColor('#17191D')
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .width('100%')
                  .textAlign(TextAlign.Start)
                Text('今天想听点什么？')
                  .fontSize(10.5)
                  .fontColor('#57FFFFFF')
                  .width('100%')
                  .textAlign(TextAlign.Start)
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)
            }
            .width('100%')
            .padding(18)
            .borderRadius(22)
            .linearGradient({ angle: 135, colors: [['#251C46', 0.0], ['#14131C', 1.0]] })

            /* ---------------- 三个数字格 ---------------- */
            Row({ space: 8 }) {
              this.StatCell('♫', '曲库', this.tracks.length, () => {
                this.openLibrary(0);
              })
              this.StatCell('♥', '喜欢', this.allFavorites().length, () => {
                this.openLibrary(1);
              })
              this.StatCell('◷', '最近', this.history.length, () => {
                this.openLibrary(2);
              })
            }
            .width('100%')
            .padding({ top: 12, bottom: 2 })

            /* ---------------- 我的歌单 ---------------- */
            Row() {
              Column({ space: 2 }) {
                Text('我的歌单')
                  .fontSize(16)
                  .fontWeight(FontWeight.Medium)
                  .fontColor('#17191D')
                  .width('100%')
                  .textAlign(TextAlign.Start)
                Text(this.playlists.length === 0 ? '还没有歌单' : this.playlists.length + ' 个歌单')
                  .fontSize(10.5)
                  .fontColor('#8E8C85')
                  .width('100%')
                  .textAlign(TextAlign.Start)
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)

              Text('新建')
                .fontSize(11.5)
                .fontColor('#8E8C85')
                .padding({ left: 9, right: 9, top: 5, bottom: 5 })
                .onClick(() => {
                  this.showPlaylists = true;
                })
              Text('导入')
                .fontSize(11.5)
                .fontColor('#D2482F')
                .padding({ left: 10, right: 10, top: 5, bottom: 5 })
                .borderRadius(14)
                .backgroundColor('#16D2482F')
                .margin({ left: 6 })
                .onClick(() => {
                  this.showImport = true;
                  this.showPlaylists = true;
                })
            }
            .width('100%')
            .padding({ left: 4, top: 18, bottom: 8 })

            if (this.playlists.length === 0) {
              Column({ space: 4 }) {
                Text('还没有歌单').fontSize(13).fontColor('#9917191D')
                Text('点「新建」起一个，或「导入」粘贴 QQ / 酷狗 / 酷我 / 网易云的分享链接')
                  .fontSize(10.5)
                  .fontColor('#8E8C85')
                  .lineHeight(16)
                  .textAlign(TextAlign.Center)
                  .padding({ left: 18, right: 18 })
              }
              .width('100%')
              .padding({ top: 22, bottom: 22 })
              .borderRadius(16)
              .backgroundColor('#0817191D')
            } else {
              ForEach(this.playlists, (p: Playlist) => {
                this.MinePlaylistRow(p)
              }, (p: Playlist) => String(p.id))
            }

            Blank().height(14)
            }
            .width('100%')
            .padding({ left: 16, right: 16 })
          }
        }
        .layoutWeight(1)
        .width('100%')
        .scrollBar(BarState.Off)

        Text('GY Music · 自托管音乐库')
          .fontSize(10)
          .fontColor('#8E8C85')
          .width('100%')
          .textAlign(TextAlign.Center)
          .padding({ top: 8, bottom: 14 })
      }
      .layoutWeight(1)
      .width('100%')
    }
    .width('100%')
    .layoutWeight(1)
  }

  /** 「我的」歌单行：封面 + 名 + 首数 + 播放圆钮；长按确认后删除 */
  @Builder
  MinePlaylistRow(p: Playlist) {
    Row({ space: 12 }) {
      this.PlCover(p, 52)
      Column({ space: 2 }) {
        Text(p.name)
          .fontSize(13.5)
          .fontColor('#17191D')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')
          .textAlign(TextAlign.Start)
        Text(p.trackCount + ' 首' + (p.origin !== undefined && p.origin.length > 0 ? ' · 外部导入' : ''))
          .fontSize(10.5)
          .fontColor('#8E8C85')
          .width('100%')
          .textAlign(TextAlign.Start)
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)

      Stack() {
        Image($rawfile('ic/play.svg'))
          .width(14)
          .height(14)
          .fillColor('#D2482F')
          .objectFit(ImageFit.Contain)
      }
      .width(34)
      .height(34)
      .borderRadius(17)
      .backgroundColor('#22C4B5FD')
      .onClick(() => {
        this.playPlaylist(p);
      })
    }
    .width('100%')
    .padding({ left: 8, right: 8, top: 8, bottom: 8 })
    .borderRadius(16)
    .onClick(() => {
      this.openPlaylist(p);
    })
    .gesture(LongPressGesture({ repeat: false, duration: 450 })
      .onAction(() => {
        this.askPlaylistAction(p);
      }))
  }

  /** 歌单封面：有图用图，没有就用歌单名首字做底 */
  @Builder
  PlCover(p: Playlist, size: number) {
    Stack() {
      if (this.playlistCover(p).length > 0) {
        Image(this.playlistCover(p))
          .width(size)
          .height(size)
          .objectFit(ImageFit.Cover)
      } else {
        Text(p.name.length > 0 ? p.name.slice(0, 1) : '♫')
          .fontSize(size * 0.38)
          .fontColor('#D8CCFF')
      }
    }
    .width(size)
    .height(size)
    .borderRadius(size * 0.25)
    .clip(true)
    .backgroundColor('#241C3E')
  }

  playlistCover(p: Playlist): string {
    const c = p.cover === undefined ? '' : p.cover;
    if (c.length > 0) {
      return c;
    }
    const cid = p.coverTrackId === undefined ? 0 : p.coverTrackId;
    return cid > 0 ? this.api.coverUrl(cid) : '';
  }

  /** 我的页数字格：小图标 + 大数字 + 标签，整格可点 */
  @Builder
  StatCell(icon: string, label: string, n: number, onTap: () => void) {
    Column({ space: 2 }) {
      Text(icon)
        .fontSize(15)
        .fontColor('#D9C9FF')
      Text(String(n))
        .fontSize(16)
        .fontWeight(FontWeight.Medium)
        .fontColor('#17191D')
      Text(label)
        .fontSize(10)
        .fontColor('#8E8C85')
    }
    .layoutWeight(1)
    .padding({ top: 12, bottom: 12 })
    .borderRadius(16)
    .backgroundColor('#0817191D')
    .onClick(() => {
      onTap();
    })
  }

  // ---------------------------------------------------------------- Dock

  /**
   * 底部导航。
   *
   * 正在播的那颗圆钮独立站最左边、比胶囊大一圈；首页 / 我的 收进右边一颗胶囊。
   * 曲库不再占 tab（从「我的」的曲库数字格仍然能进）。
   * 圆钮里是正在播的封面，播放时像唱片一样慢慢转、暂停就停在当前角度——
   * 一眼分出"在响"和"按了暂停"，不用再找一个三角形图标。
   */
  @Builder
  Dock() {
    Row({ space: 10 }) {
      this.PlayOrb()
      Row() {
        this.DockItem('首页', 'home', $rawfile('ic/home.svg'))
        this.DockItem('我的', 'mine', $rawfile('ic/mine.svg'))
      }
      .layoutWeight(1)
      .height(58)
      .borderRadius(29)
      .linearGradient({ angle: 180, colors: [['#1B1B24', 0.0], ['#0C0C11', 1.0]] })
      .border({ width: 1, color: '#0D17191D' })
    }
    .width('100%')
    .height(64)
    .padding({ left: 14, right: 14, top: 4, bottom: 6 })
    .alignItems(VerticalAlign.Center)
  }

  /** 最左边那颗播放钮：64dp 盘底 + 52dp 封面 + 进度环 */
  @Builder
  PlayOrb() {
    Stack() {
      Column()
        .width(64)
        .height(64)
        .borderRadius(32)
        .backgroundColor('#12121A')
        .border({ width: 1, color: '#0F17191D' })

      if (this.current !== null) {
        Progress({ value: Math.round(this.progress() * 100), total: 100, type: ProgressType.Ring })
          .width(64)
          .height(64)
          .color(this.playing ? '#D2482F' : '#6E5AA8')
          .backgroundColor('#17FFFFFF')
          .style({ strokeWidth: 2.4 })

        Stack({ alignContent: Alignment.Center }) {
          if (this.coverFor(this.current).length > 0 &&
            this.coverFailed !== this.coverFor(this.current)) {
            Image(this.coverFor(this.current))
              .width(52)
              .height(52)
              .objectFit(ImageFit.Cover)
              .borderRadius(26)
              .onError(() => {
                if (this.current !== null) this.coverFailed = this.coverFor(this.current);
              })
          } else {
            // 没海报：同一张光谱黑胶缩小版，不带唱臂
            Column()
              .width(52)
              .height(52)
              .borderRadius(26)
              .linearGradient({
                angle: 150,
                colors: [['#26262E', 0.0], ['#111116', 0.45], ['#08080B', 1.0]]
              })
            Column()
              .width(52)
              .height(52)
              .borderRadius(26)
              .linearGradient({
                angle: 32,
                colors: [['#00FF5C93', 0.0], ['#4DFF5C93', 0.12], ['#00FFB35C', 0.24],
                  ['#4DF7FF5C', 0.36], ['#0038FFA8', 0.48], ['#4D38C4FF', 0.60],
                  ['#008A5CFF', 0.72], ['#4DFF5CE0', 0.84], ['#00FF5C93', 1.0]]
              })
              .opacity(0.62)
            ForEach(GROOVES_SM, (p: number) => {
              Circle()
                .width(52 * p)
                .height(52 * p)
                .fill('#00000000')
                .stroke('#16FFFFFF')
                .strokeWidth(0.6)
            }, (p: number) => 'sg' + String(p))
            Column()
              .width(24)
              .height(24)
              .borderRadius(12)
              .backgroundColor('#0A0A0D')
              .border({ width: 1, color: '#1017191D' })
            Column()
              .width(2.4)
              .height(2.4)
              .borderRadius(1.2)
              .backgroundColor('#17171D')
              .border({ width: 0.6, color: '#2417191D' })
          }
          // 一圈扫光：圆形封面本身对称，光靠它转很难看出在转还是停住了
          Column()
            .width(52)
            .height(52)
            .borderRadius(26)
            .linearGradient({
              angle: 45,
              colors: [['#2617191D', 0.0], ['#00FFFFFF', 0.45], ['#3D000000', 1.0]]
            })
        }
        .width(52)
        .height(52)
        .borderRadius(26)
        .clip(true)
        .rotate({ angle: this.spinAngle })
      } else {
        Text('♪')
          .fontSize(22)
          .fontColor(Color.White)
      }
    }
    .width(64)
    .height(64)
    .onClick(() => {
      if (this.current !== null) {
        this.showNow = true;
      } else {
        this.openLibrary(0);
      }
    })
  }

  @Builder
  DockItem(label: string, key: string, icon: Resource) {
    Column({ space: 3 }) {
      Image(icon)
        .width(21)
        .height(21)
        .objectFit(ImageFit.Contain)
        .fillColor(this.page === key ? '#D2482F' : '#8E8C85')
      Text(label)
        .fontSize(9.5)
        .fontColor(this.page === key ? '#D2482F' : '#8E8C85')
    }
    .layoutWeight(1)
    .height(58)
    .justifyContent(FlexAlign.Center)
    .onClick(() => {
      this.page = key;
    })
  }

  // ---------------------------------------------------------------- 搜索页

  @Builder
  SearchPage() {
    Column() {
      Row({ space: 10 }) {
        Text('‹')
          .fontSize(24)
          .fontColor('#17191D')
          .padding({ left: 6, right: 6 })
          .onClick(() => {
            this.showSearch = false;
          })
        Row({ space: 8 }) {
          Text('⌕').fontSize(15).fontColor('#8E8C85')
          TextInput({ text: this.query, placeholder: '搜索曲目、歌手、专辑' })
            .placeholderColor('#8E8C85')
            .fontColor('#17191D')
            .fontSize(13.5)
            .backgroundColor('#00000000')
            .padding(0)
            .layoutWeight(1)
            .onChange((v: string) => {
              this.onQueryChange(v);
            })
          if (this.query.length > 0) {
            Text('×')
              .fontSize(15)
              .fontColor('#8E8C85')
              .padding(4)
              .onClick(() => {
                this.onQueryChange('');
              })
          }
        }
        .layoutWeight(1)
        .padding({ left: 12, right: 12, top: 4, bottom: 4 })
        .backgroundColor('#0D17191D')
        .borderRadius(20)
      }
      .width('100%')
      .padding({ left: 8, right: 16, top: 10, bottom: 8 })

      List() {
        ListItem() {
          Column() {
          if (this.query.trim().length === 0) {
            if (this.searchHist.length > 0) {
              Row() {
                Text('搜索历史')
                  .fontSize(13)
                  .fontColor('#17191D')
                  .layoutWeight(1)
                Text('清空')
                  .fontSize(11)
                  .fontColor('#8E8C85')
                  .onClick(() => {
                    this.store.clearSearch().then(() => {
                      this.searchHist = [];
                    });
                  })
              }
              .width('100%')
              .padding({ left: 20, right: 20, top: 10, bottom: 8 })
              Flex({ wrap: FlexWrap.Wrap }) {
                ForEach(this.searchHist, (h: string) => {
                  Text(h)
                    .fontSize(12)
                    .fontColor('#5E5B54')
                    .backgroundColor('#0C17191D')
                    .borderRadius(16)
                    .padding({ left: 12, right: 12, top: 6, bottom: 6 })
                    .margin(4)
                    .onClick(() => {
                      this.query = h;
                      this.doSearch(h);
                    })
                }, (h: string) => h)
              }
              .padding({ left: 16, right: 16 })
            } else {
              this.Empty('搜歌名、歌手、专辑\n本地没有的会自动去在线音源找')
            }
          } else {
            if (this.results.length > 0) {
              Text('本地曲库')
                .fontSize(13)
                .fontColor('#17191D')
                .width('100%')
                .padding({ left: 20, top: 10, bottom: 4 })
              ForEach(this.results, (t: Track) => {
                this.TrackRow(t, this.results)
              }, (t: Track) => trackKey(t))
            }
            if (this.onlineResults.length > 0) {
              Text('在线音源')
                .fontSize(13)
                .fontColor('#17191D')
                .width('100%')
                .padding({ left: 20, top: 16, bottom: 4 })
              ForEach(this.onlineResults, (s: OnlineSong) => {
                this.OnlineRow(s)
              }, (s: OnlineSong) => str(s.source) + ':' + str(s.id))
            }
            if (this.results.length === 0 && this.onlineResults.length === 0) {
              if (this.searching) {
                Text('搜索中…').fontSize(12).fontColor('#8E8C85').padding(20)
              } else {
                this.Empty('没有找到「' + this.query.trim() + '」\n换个关键词试试')
              }
            }
            if (this.searchNote.length > 0) {
              Text(this.searchNote)
                .fontSize(10.5)
                .fontColor('#8E8C85')
                .padding({ left: 20, right: 20, top: 8 })
            }
            Blank().height(20)
          }
          }
          .width('100%')
        }
      }
      .layoutWeight(1)
      .width('100%')
      .scrollBar(BarState.Off)
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F4F1EB')
    .gesture(
      PanGesture({ direction: PanDirection.Right, distance: 14 })
        .onActionStart((e: GestureEvent) => {
          this.edgeStartX = e.fingerList.length > 0 ? e.fingerList[0].localX : 9999;
        })
        .onActionEnd((e: GestureEvent) => {
          if (this.edgeStartX < 64 && e.offsetX > 48 && Math.abs(e.offsetY) < 130) {
            this.back();
          }
        })
    )
  }

  @Builder
  OnlineRow(s: OnlineSong) {
    Row({ space: 12 }) {
      this.Cover(fromOnlineSong(s), 46)
      Column({ space: 3 }) {
        Row({ space: 5 }) {
          Text(str(s.title))
            .fontSize(14)
            .fontColor('#17191D')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
          if (bool(s.owned)) {
            Text('已入库')
              .fontSize(8.5)
              .fontColor('#1E8E4E')
              .border({ width: 1, color: '#551E8E4E' })
              .borderRadius(3)
              .padding({ left: 3, right: 3 })
          }
        }
        Text(str(s.artist) + (str(s.album).length > 0 ? ' · ' + str(s.album) : ''))
          .fontSize(10)
          .fontColor('#8E8C85')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)

      Text(qualityLabel(str(s.quality)))
        .fontSize(9.5)
        .fontColor('#8E8C85')
      Text(this.isBusy(str(s.source) + ':' + str(s.id)) ? '提交中' : '入库')
        .fontSize(11)
        .fontColor('#D2482F')
        .padding({ left: 8, right: 6, top: 6, bottom: 6 })
        .onClick(() => {
          this.downloadOnline(s);
        })
    }
    .width('100%')
    .padding({ left: 16, right: 12, top: 8, bottom: 8 })
    .onClick(() => {
      // 插到当前曲目前面，播完接着放原来那首，不打断正在听的队列
      this.playInsert(fromOnlineSong(s));
    })
  }

  // ---------------------------------------------------------------- 详情页

  @Builder
  DetailPage() {
    Column() {
      Row() {
        Text('‹')
          .fontSize(24)
          .fontColor('#17191D')
          .padding({ left: 12, right: 12 })
          .onClick(() => {
            this.showDetail = false;
          })
        Text('歌曲信息')
          .fontSize(17)
          .fontWeight(FontWeight.Medium)
          .fontColor('#17191D')
          .layoutWeight(1)
        if (this.detailTrack !== null) {
          this.FavButton(this.detailTrack, 20)
        }
      }
      .width('100%')
      .height(52)

      if (this.detailTrack !== null) {
        Scroll() {
          Column({ space: 14 }) {
            Row({ space: 16 }) {
              this.Cover(this.detailTrack, 110)
              Column({ space: 6 }) {
                Text(this.detailTrack.title)
                  .fontSize(18)
                  .fontWeight(FontWeight.Medium)
                  .fontColor('#17191D')
                  .maxLines(2)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                Text(this.detailTrack.artist)
                  .fontSize(12.5)
                  .fontColor('#D2482F')
                Text(this.detailTrack.album.length > 0 ? this.detailTrack.album : '未知专辑')
                  .fontSize(11)
                  .fontColor('#8E8C85')
                  .maxLines(1)
                Row({ space: 6 }) {
                  this.Badge(this.detailTrack.format.length > 0 ? this.detailTrack.format : '本地')
                  if (this.detailTrack.durationMs > 0) {
                    this.Badge(this.fmt(this.detailTrack.durationMs))
                  }
                  if (online(this.detailTrack)) {
                    this.Badge('在线')
                  }
                }
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)
            }
            .width('100%')

            Row({ space: 10 }) {
              Text('▶  播放')
                .fontSize(13)
                .fontColor('#FFFFFF')
                .backgroundColor('#D2482F')
                .borderRadius(22)
                .padding({ left: 22, right: 22, top: 10, bottom: 10 })
                .onClick(() => {
                  if (this.detailTrack !== null) {
                    this.playTrack(this.detailTrack, this.detailList.length > 0 ? this.detailList : this.tracks);
                    this.showNow = true;
                  }
                })
              Text(this.detailTrack !== null && (online(this.detailTrack) ? this.isOnlineFav(this.detailTrack) : this.isFavId(this.detailTrack.id)) ? '已收藏' : '收藏')
                .fontSize(12.5)
                .fontColor('#5E5B54')
                .backgroundColor('#0D17191D')
                .borderRadius(22)
                .padding({ left: 16, right: 16, top: 10, bottom: 10 })
                .onClick(() => {
                  if (this.detailTrack !== null) this.toggleFav(this.detailTrack);
                })
              Text('加入歌单')
                .fontSize(12.5)
                .fontColor('#5E5B54')
                .backgroundColor('#0D17191D')
                .borderRadius(22)
                .padding({ left: 16, right: 16, top: 10, bottom: 10 })
                .onClick(() => {
                  this.playlistTarget = this.detailTrack;
                  this.showAddTo = true;
                })
            }
            .width('100%')

            Column() {
              this.InfoRow('格式', this.detailTrack.format.length > 0 ? this.detailTrack.format : '—')
              this.InfoRow('时长', this.detailTrack.durationMs > 0 ? this.fmt(this.detailTrack.durationMs) : '—')
              if (this.detailInfo !== null) {
                if (this.detailInfo.sizeBytes > 0) {
                  this.InfoRow('文件大小', fmtSize(this.detailInfo.sizeBytes))
                }
                if (this.detailInfo.bitrateKbps > 0) {
                  this.InfoRow('平均码率', this.detailInfo.bitrateKbps + ' kbps')
                }
                if (this.detailInfo.sampleRateHz > 0) {
                  this.InfoRow('采样率', sampleRateLabel(this.detailInfo.sampleRateHz))
                }
                if (this.detailInfo.bitDepth > 0) {
                  this.InfoRow('位深', this.detailInfo.bitDepth + ' bit')
                }
                if (this.detailInfo.channels > 0) {
                  this.InfoRow('声道', String(this.detailInfo.channels))
                }
                if (this.detailInfo.year > 0) {
                  this.InfoRow('年份', String(this.detailInfo.year))
                }
                if (str(this.detailInfo.genre).length > 0) {
                  this.InfoRow('流派', str(this.detailInfo.genre))
                }
                if (this.detailInfo.fileName.length > 0) {
                  this.InfoRow('文件名', this.detailInfo.fileName)
                }
                if (this.detailInfo.filePath.length > 0) {
                  this.InfoRow('路径', this.detailInfo.filePath)
                }
              } else if (online(this.detailTrack)) {
                this.InfoRow('音质', qualityLabel(str(this.detailTrack.onlineQuality)))
                this.InfoRow('来源', str(this.detailTrack.onlineSource))
                this.InfoRow('说明', '在线歌曲，播放时由服务端代理音源')
              }
              if (this.cache.isCached(this.detailTrack)) {
                this.InfoRow('本地缓存', '已缓存，断网可播')
              }
            }
            .width('100%')
            .borderRadius(18)
            .backgroundColor('#FFFFFF')

            if (online(this.detailTrack)) {
              Text('入库到服务器')
                .fontSize(13)
                .fontColor('#D2482F')
                .width('100%')
                .textAlign(TextAlign.Center)
                .padding({ top: 12, bottom: 12 })
                .borderRadius(16)
                .backgroundColor('#0A17191D')
                .onClick(() => {
                  if (this.detailTrack !== null) {
                    const s = fromGuessSong({
                      kind: 'online',
                      title: this.detailTrack.title,
                      artist: this.detailTrack.artist,
                      album: this.detailTrack.album,
                      reason: '',
                      source: str(this.detailTrack.onlineSource),
                      songId: str(this.detailTrack.onlineId),
                      quality: str(this.detailTrack.onlineQuality),
                      cover: str(this.detailTrack.coverUrl),
                      durationMs: this.detailTrack.durationMs
                    });
                    const o: OnlineSong = {
                      id: str(this.detailTrack.onlineId),
                      source: str(this.detailTrack.onlineSource),
                      title: this.detailTrack.title,
                      artist: this.detailTrack.artist,
                      album: this.detailTrack.album,
                      quality: str(this.detailTrack.onlineQuality)
                    };
                    this.downloadOnline(o);
                  }
                })
            }
            Blank().height(30)
          }
          .width('100%')
          .padding({ left: 16, right: 16, top: 6 })
        }
        .layoutWeight(1)
        .scrollBar(BarState.Off)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F4F1EB')
    .gesture(
      PanGesture({ direction: PanDirection.Right, distance: 14 })
        .onActionStart((e: GestureEvent) => {
          this.edgeStartX = e.fingerList.length > 0 ? e.fingerList[0].localX : 9999;
        })
        .onActionEnd((e: GestureEvent) => {
          if (this.edgeStartX < 64 && e.offsetX > 48 && Math.abs(e.offsetY) < 130) {
            this.back();
          }
        })
    )
  }

  @Builder
  Badge(text: string) {
    Text(text)
      .fontSize(9.5)
      .fontColor('#5E5B54')
      .backgroundColor('#0D17191D')
      .borderRadius(10)
      .padding({ left: 8, right: 8, top: 3, bottom: 3 })
  }

  @Builder
  InfoRow(label: string, value: string) {
    Row() {
      Text(label)
        .fontSize(12)
        .fontColor('#8E8C85')
        .width(72)
      Text(value)
        .fontSize(12)
        .fontColor('#D5D5DE')
        .layoutWeight(1)
        .maxLines(2)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
    }
    .width('100%')
    .padding({ left: 14, right: 14, top: 11, bottom: 11 })
    .border({ width: { bottom: 1 }, color: '#08FFFFFF' })
  }

  // ---------------------------------------------------------------- 播放页

  // ---------------------------------------------------------------- 动效歌词（方案 D · 云阶 / 心象）

  private fxFavNow(): boolean {
    const t: Track | null = this.current;
    if (t === null) return false;
    return online(t) ? this.isOnlineFav(t) : this.isFavId(t.id);
  }

  private fxSetBars(dark: boolean): void {
    const c = this.ctx;
    if (c === null) return;
    window.getLastWindow(c).then((w: window.Window) => {
      const bg: string = dark ? '#07090F' : '#F4F1EB';
      const fg: string = dark ? '#FFFFFF' : '#17191D';
      w.setWindowSystemBarProperties({
        statusBarColor: bg,
        statusBarContentColor: fg,
        navigationBarColor: bg,
        navigationBarContentColor: fg
      }).catch(() => {});
    }).catch(() => {});
  }

  private openFx(): void {
    this.fxOpen = true;
    this.fxSetBars(true);
    this.fxCanvasReady = false;
    this.fxBoard = fxEmptyBoard();
    this.fxPos = this.player.position;
    if (this.fxTimer >= 0) {
      clearInterval(this.fxTimer);
      this.fxTimer = -1;
    }
    this.fxSync();
    this.fxTimer = setInterval(() => {
      this.fxSync();
    }, 50);
  }

  private closeFx(): void {
    this.fxOpen = false;
    this.fxShowPicker = false;
    this.fxSetBars(false);
    if (this.fxTimer >= 0) {
      clearInterval(this.fxTimer);
      this.fxTimer = -1;
    }
    this.fxBoard = fxEmptyBoard();
    this.fxCanvasReady = false;
  }

  private toggleFxTheme(): void {
    this.fxTheme = fxNextTheme(this.fxTheme);
    this.store.setFxTheme(fxThemeKey(this.fxTheme));
    this.fxSync();
  }

  private fxSync(): void {
    if (!this.fxOpen) return;
    if (this.current === null) {
      this.fxBoard = fxEmptyBoard();
      return;
    }
    const pos: number = this.player.position;
    this.fxPos = pos;
    const b: FxBoard | null = fxBuildBoard(this.fxTheme, this.lyrics, pos, this.lyricOffset * 1000);
    this.fxBoard = b === null ? fxEmptyBoard() : b;
    this.fxDraw();
  }

  private fxPlus(c: CanvasRenderingContext2D, x: number, y: number, s: number, color: string, k: number, rot45: boolean): void {
    c.strokeStyle = color;
    c.lineWidth = Math.max(1, k);
    c.beginPath();
    if (rot45) {
      const d: number = s * 0.3535;
      c.moveTo(x - d, y - d);
      c.lineTo(x + d, y + d);
      c.moveTo(x - d, y + d);
      c.lineTo(x + d, y - d);
    } else {
      c.moveTo(x - s / 2, y);
      c.lineTo(x + s / 2, y);
      c.moveTo(x, y - s / 2);
      c.lineTo(x, y + s / 2);
    }
    c.stroke();
  }

  /* ---------- 8 套 Folia 动态歌词：背景绘制（372x520 画布，k 为缩放） ---------- */

  private fxRoundPath(c: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, r: number): void {
    const rr: number = Math.min(r, w / 2, h / 2);
    c.beginPath();
    c.moveTo(x + rr, y);
    c.arcTo(x + w, y, x + w, y + h, rr);
    c.arcTo(x + w, y + h, x, y + h, rr);
    c.arcTo(x, y + h, x, y, rr);
    c.arcTo(x, y, x + w, y, rr);
    c.closePath();
  }

  private fxCrossShape(c: CanvasRenderingContext2D, x: number, y: number, size: number, rot: number,
    thick: number, color: string): void {
    c.save();
    c.translate(x, y);
    c.rotate(rot * Math.PI / 180);
    c.strokeStyle = color;
    c.lineWidth = thick;
    c.beginPath();
    c.moveTo(-size / 2, 0);
    c.lineTo(size / 2, 0);
    c.moveTo(0, -size / 2);
    c.lineTo(0, size / 2);
    c.stroke();
    c.restore();
  }

  private fxStarPath(c: CanvasRenderingContext2D, cx: number, cy: number, big: number, small: number, phase: number): void {
    c.beginPath();
    for (let i = 0; i < 10; i++) {
      const a: number = -Math.PI / 2 + i * Math.PI / 5 + phase;
      const rr: number = i % 2 === 0 ? big : small;
      const x: number = cx + Math.cos(a) * rr;
      const y: number = cy + Math.sin(a) * rr;
      if (i === 0) c.moveTo(x, y);
      else c.lineTo(x, y);
    }
    c.closePath();
  }

  private fxGearPath(c: CanvasRenderingContext2D, cx: number, cy: number, r: number, teeth: number): void {
    const steps: number = teeth * 2;
    c.beginPath();
    for (let i = 0; i < steps; i++) {
      const a: number = i * Math.PI * 2 / steps;
      const rr: number = i % 2 === 0 ? r : r * 0.86;
      const x: number = cx + Math.cos(a) * rr;
      const y: number = cy + Math.sin(a) * rr;
      if (i === 0) c.moveTo(x, y);
      else c.lineTo(x, y);
    }
    c.closePath();
  }

  private fxFumeBack(c: CanvasRenderingContext2D, k: number, time: number): void {
    c.save();
    c.font = 'bold ' + Math.round(420 * k) + 'px serif';
    c.fillStyle = 'rgba(245,240,230,0.032)';
    c.textAlign = 'left';
    c.textBaseline = 'alphabetic';
    c.fillText('G', -26 * k, 500 * k);
    c.restore();
    // 右上描边五角星
    c.strokeStyle = 'rgba(242,199,119,0.36)';
    c.lineWidth = Math.max(1, 1.2 * k);
    this.fxStarPath(c, 304 * k, 92 * k, 30 * k, 12 * k, Math.sin(time / 2800) * 0.05);
    c.stroke();
    // 当前字金色方块
    const b: FxBoard = this.fxBoard;
    for (let i = 0; i < b.glyphs.length; i++) {
      const g: FxGlyph = b.glyphs[i];
      if (g.phase === 1) {
        this.fxRoundPath(c, (g.x - 3) * k, (g.y + g.size * 0.06) * k, g.size * 1.02 * k, g.size * 0.9 * k, 3 * k);
        c.fillStyle = 'rgba(232,180,85,0.16)';
        c.fill();
        c.strokeStyle = 'rgba(242,199,119,0.45)';
        c.lineWidth = Math.max(1, k);
        c.stroke();
        break;
      }
    }
    c.strokeStyle = 'rgba(245,240,230,0.09)';
    c.lineWidth = Math.max(1, k);
    c.beginPath(); c.moveTo(26 * k, 44 * k); c.lineTo(346 * k, 44 * k); c.stroke();
    c.beginPath(); c.moveTo(26 * k, 482 * k); c.lineTo(346 * k, 482 * k); c.stroke();
    for (let i = 0; i < 8; i++) {
      const on: boolean = i / 8 < b.progress;
      c.fillStyle = on ? 'rgba(242,199,119,0.7)' : 'rgba(245,240,230,0.14)';
      c.fillRect((28 + i * 10) * k, 490 * k, 6 * k, 3 * k);
    }
  }

  private fxLumiBack(c: CanvasRenderingContext2D, k: number, time: number): void {
    let g: CanvasGradient = c.createRadialGradient(88 * k, 74 * k, 0, 88 * k, 74 * k, 132 * k);
    g.addColorStop(0, 'rgba(94,164,205,0.32)');
    g.addColorStop(0.5, 'rgba(70,120,160,0.14)');
    g.addColorStop(1, 'rgba(70,120,160,0)');
    c.fillStyle = g;
    c.fillRect(0, 0, 372 * k, 520 * k);
    g = c.createRadialGradient(310 * k, 210 * k, 0, 310 * k, 210 * k, 160 * k);
    g.addColorStop(0, 'rgba(242,180,104,0.14)');
    g.addColorStop(1, 'rgba(242,180,104,0)');
    c.fillStyle = g;
    c.fillRect(0, 0, 372 * k, 520 * k);
    c.save();
    c.globalAlpha = 0.5;
    c.beginPath();
    c.moveTo(118 * k, 196 * k); c.lineTo(176 * k, 140 * k); c.lineTo(196 * k, 214 * k); c.closePath();
    c.fillStyle = 'rgba(90,150,190,0.12)';
    c.fill();
    c.restore();
    // 底部小胶囊
    const cx: number = 186;
    this.fxRoundPath(c, (cx - 88) * k, 452 * k, 176 * k, 34 * k, 17 * k);
    c.fillStyle = 'rgba(242,199,119,0.12)';
    c.fill();
    c.strokeStyle = 'rgba(242,199,119,0.34)';
    c.lineWidth = Math.max(1, k);
    c.stroke();
    c.beginPath();
    c.arc((cx - 70) * k, 469 * k, 6 * k, 0, Math.PI * 2);
    c.fillStyle = 'rgba(245,240,230,0.9)';
    c.fill();
    c.beginPath();
    c.moveTo((cx - 69) * k, 466 * k); c.lineTo((cx - 63) * k, 466 * k); c.lineTo((cx - 66) * k, 472 * k); c.closePath();
    c.fillStyle = '#0A0D14';
    c.fill();
    this.fxRoundPath(c, (cx - 30) * k, 468 * k, 88 * k, 3 * k, 2 * k);
    c.fillStyle = 'rgba(245,240,230,0.14)';
    c.fill();
    const pw: number = Math.max(3, 88 * this.fxBoard.progress);
    this.fxRoundPath(c, (cx - 30) * k, 468 * k, pw * k, 3 * k, 2 * k);
    c.fillStyle = 'rgba(242,199,119,0.85)';
    c.fill();
  }

  private fxCappellaBack(c: CanvasRenderingContext2D, k: number, time: number): void {
    // 大幅淡色符号
    this.fxCrossShape(c, 58 * k, 120 * k, 96 * k, 18, 20 * k, 'rgba(245,240,230,0.035)');
    this.fxCrossShape(c, 306 * k, 164 * k, 82 * k, 42, 18 * k, 'rgba(245,240,230,0.045)');
    this.fxCrossShape(c, 292 * k, 380 * k, 104 * k, 28, 22 * k, 'rgba(245,240,230,0.05)');
    c.save();
    c.beginPath();
    c.moveTo(30 * k, 300 * k); c.lineTo(120 * k, 240 * k); c.lineTo(78 * k, 344 * k); c.closePath();
    c.fillStyle = 'rgba(245,240,230,0.03)';
    c.fill();
    c.restore();
    const b: FxBoard = this.fxBoard;
    for (let i = 0; i < b.bubbles.length; i++) {
      const bb: FxBubble = b.bubbles[i];
      this.fxRoundPath(c, bb.x * k, bb.y * k, bb.w * k, bb.h * k, 18 * k);
      if (bb.phase === 1) {
        const g: CanvasGradient = c.createLinearGradient(bb.x * k, bb.y * k, (bb.x + bb.w) * k, (bb.y + bb.h) * k);
        g.addColorStop(0, '#8FD8FF');
        g.addColorStop(1, '#49B6F2');
        c.fillStyle = g;
        c.fill();
        c.beginPath();
        c.moveTo((bb.x + bb.w - 12) * k, (bb.y + bb.h - 2) * k);
        c.lineTo((bb.x + bb.w + 2) * k, (bb.y + bb.h + 6) * k);
        c.lineTo((bb.x + bb.w - 24) * k, (bb.y + bb.h - 1) * k);
        c.closePath();
        c.fillStyle = '#49B6F2';
        c.fill();
      } else {
        c.fillStyle = bb.phase === 0 ? 'rgba(245,240,230,0.15)' : 'rgba(245,240,230,0.1)';
        c.fill();
        c.strokeStyle = 'rgba(245,240,230,0.08)';
        c.lineWidth = Math.max(1, k);
        c.stroke();
      }
    }
    // 头像
    for (let i = 0; i < b.bubbles.length; i++) {
      const bb: FxBubble = b.bubbles[i];
      const r: number = 16;
      const ax: number = bb.side === 0 ? bb.x - 26 : bb.x + bb.w + 26;
      const ay: number = bb.y + bb.h / 2;
      const g: CanvasGradient = c.createRadialGradient((ax - 5) * k, (ay - 6) * k, 1 * k, ax * k, ay * k, r * k);
      if (bb.phase === 1) {
        g.addColorStop(0, '#F0C48A'); g.addColorStop(1, '#8A5A34');
      } else {
        g.addColorStop(0, '#C9B79A'); g.addColorStop(1, '#6B5A45');
      }
      c.beginPath();
      c.arc(ax * k, ay * k, r * k, 0, Math.PI * 2);
      c.fillStyle = g;
      c.fill();
      c.strokeStyle = 'rgba(255,255,255,0.2)';
      c.lineWidth = Math.max(1, k);
      c.stroke();
      c.save();
      c.font = '600 ' + Math.round(12 * k) + 'px sans-serif';
      c.fillStyle = 'rgba(255,255,255,0.85)';
      c.textAlign = 'center';
      c.textBaseline = 'middle';
      c.fillText(bb.phase === 1 ? '♪' : '♫', ax * k, (ay + 1) * k);
      c.restore();
    }
  }

  private fxTiltBack(c: CanvasRenderingContext2D, k: number, time: number): void {
    // 蒸汽线
    c.save();
    c.strokeStyle = 'rgba(245,240,230,0.16)';
    c.lineWidth = Math.max(1, 1.2 * k);
    c.lineCap = 'round';
    for (let j = 0; j < 3; j++) {
      const bx: number = 138 + j * 46;
      c.beginPath();
      for (let y = 0; y <= 34; y += 2) {
        const x: number = bx + Math.sin(y * 0.28 + time / 900 + j) * 4;
        if (y === 0) c.moveTo(x * k, (216 + y) * k);
        else c.lineTo(x * k, (216 + y) * k);
      }
      c.stroke();
    }
    c.restore();
    // 线稿涂鸦
    c.save();
    c.strokeStyle = 'rgba(245,240,230,0.13)';
    c.lineWidth = Math.max(1, 1.1 * k);
    this.fxRoundPath(c, 28 * k, 402 * k, 62 * k, 46 * k, 16 * k);
    c.stroke();
    c.beginPath();
    c.moveTo(42 * k, 446 * k); c.lineTo(36 * k, 458 * k); c.lineTo(54 * k, 447 * k);
    c.stroke();
    c.beginPath();
    c.moveTo(40 * k, 420 * k); c.lineTo(56 * k, 420 * k);
    c.moveTo(40 * k, 430 * k); c.lineTo(50 * k, 430 * k);
    c.stroke();
    this.fxCrossShape(c, 324 * k, 96 * k, 32 * k, 45, 7 * k, 'rgba(245,240,230,0.14)');
    this.fxStarPath(c, 332 * k, 428 * k, 14 * k, 6 * k, 0);
    c.stroke();
    c.beginPath();
    c.moveTo(246 * k, 472 * k); c.lineTo(318 * k, 472 * k); c.lineTo(296 * k, 418 * k); c.closePath();
    c.fillStyle = 'rgba(245,240,230,0.035)';
    c.fill();
    c.restore();
  }

  private fxDioramaBack(c: CanvasRenderingContext2D, k: number, time: number): void {
    const objs: FxDioObj[] = [
      { x: 54, y: 112, w: 46, h: 78, rot: -7 },
      { x: 244, y: 120, w: 54, h: 88, rot: 8 },
      { x: 288, y: 312, w: 58, h: 96, rot: 7 },
      { x: 120, y: 388, w: 32, h: 54, rot: -5 },
      { x: 28, y: 292, w: 36, h: 62, rot: 4 },
      { x: 356, y: 212, w: 30, h: 48, rot: -10 }
    ];
    c.save();
    for (let oi = 0; oi < objs.length; oi++) {
      const o: FxDioObj = objs[oi];
      const drift: number = Math.sin(time / 2600 + oi * 1.7) * 4;
      const cols: number = Math.max(5, Math.floor(o.w / 6));
      const rows: number = Math.max(6, Math.floor(o.h / 6));
      const rot: number = o.rot * Math.PI / 180;
      const cr: number = Math.cos(rot);
      const sr: number = Math.sin(rot);
      for (let r = 0; r < rows; r++) {
        for (let col = 0; col < cols; col++) {
          const lx: number = (col + 0.5) / cols * o.w - o.w / 2;
          const ly: number = (r + 0.5) / rows * o.h - o.h / 2;
          const px: number = o.x + lx * cr - ly * sr;
          const py: number = o.y + drift + lx * sr + ly * cr;
          const edge: number = Math.min(col, cols - 1 - col) / (cols * 0.5);
          const a: number = 0.10 + 0.36 * edge + 0.12 * (1 - r / rows);
          c.beginPath();
          c.arc(px * k, py * k, Math.max(0.6, 1.0 * k), 0, Math.PI * 2);
          c.fillStyle = 'rgba(205,225,250,' + a.toFixed(3) + ')';
          c.fill();
        }
      }
      // 发光体
      const gx: number = o.x + o.w * 0.16;
      const gy: number = o.y + o.h * 0.3 + drift;
      const gr: number = o.w * 0.6;
      const og: CanvasGradient = c.createRadialGradient(gx * k, gy * k, 1 * k, gx * k, gy * k, gr * k);
      og.addColorStop(0, 'rgba(255,255,255,0.95)');
      og.addColorStop(0.35, 'rgba(210,232,255,0.6)');
      og.addColorStop(1, 'rgba(160,200,255,0)');
      c.beginPath();
      c.arc(gx * k, gy * k, gr * k, 0, Math.PI * 2);
      c.fillStyle = og;
      c.fill();
    }
    // 漂浮钥匙
    c.save();
    c.translate(196 * k, (214 + Math.sin(time / 2200) * 3) * k);
    c.strokeStyle = 'rgba(240,248,255,0.85)';
    c.lineWidth = Math.max(1, 2 * k);
    c.beginPath(); c.arc(0, 0, 4.5 * k, 0, Math.PI * 2); c.stroke();
    c.beginPath(); c.moveTo(5 * k, 0); c.lineTo(24 * k, 0); c.stroke();
    c.beginPath();
    c.moveTo(20 * k, 0); c.lineTo(20 * k, 5 * k);
    c.moveTo(15 * k, 0); c.lineTo(15 * k, 4 * k);
    c.stroke();
    c.restore();
    // 星点
    for (let i = 0; i < 22; i++) {
      const x: number = (i * 97 + 31) % 372;
      const y: number = (i * 53 + 17) % 520;
      const tw: number = 0.25 + 0.45 * (0.5 + 0.5 * Math.sin(time / 1400 + i));
      c.beginPath();
      c.arc(x * k, y * k, Math.max(0.5, (0.8 + (i % 3) * 0.3) * k), 0, Math.PI * 2);
      c.fillStyle = 'rgba(215,232,255,' + (tw * 0.5).toFixed(3) + ')';
      c.fill();
    }
    c.restore();
  }

  private fxPendoloBack(c: CanvasRenderingContext2D, k: number, time: number): void {
    // 星空
    c.save();
    for (let i = 0; i < 44; i++) {
      const x: number = (i * 83 + 11) % 372;
      const y: number = (i * 47 + 29) % 520;
      const tw: number = 0.2 + 0.5 * (0.5 + 0.5 * Math.sin(time / 1700 + i * 1.3));
      c.beginPath();
      c.arc(x * k, y * k, Math.max(0.4, (0.6 + (i % 4) * 0.25) * k), 0, Math.PI * 2);
      c.fillStyle = 'rgba(210,225,245,' + tw.toFixed(3) + ')';
      c.fill();
    }
    c.restore();
    const cx: number = 96;
    const cy: number = 180;
    const R: number = 126;
    c.save();
    c.strokeStyle = 'rgba(180,205,230,0.12)';
    c.lineWidth = Math.max(1, k);
    c.beginPath(); c.arc(cx * k, cy * k, (R + 14) * k, 0, Math.PI * 2); c.stroke();
    for (let i = 0; i < 60; i++) {
      const a: number = i * Math.PI * 2 / 60;
      const r0: number = R + 10;
      const r1: number = R + (i % 5 === 0 ? 20 : 15);
      c.beginPath();
      c.moveTo((cx + Math.cos(a) * r0) * k, (cy + Math.sin(a) * r0) * k);
      c.lineTo((cx + Math.cos(a) * r1) * k, (cy + Math.sin(a) * r1) * k);
      c.stroke();
    }
    // 外齿环（正转）
    c.save();
    c.translate(cx * k, cy * k);
    c.rotate(time / 24000);
    this.fxGearPath(c, 0, 0, (R + 4) * k, 40);
    c.fillStyle = 'rgba(150,180,210,0.1)';
    c.fill();
    c.strokeStyle = 'rgba(190,215,240,0.34)';
    c.lineWidth = Math.max(1, 1.4 * k);
    c.stroke();
    c.restore();
    // 盘面
    c.save();
    c.beginPath();
    c.arc(cx * k, cy * k, R * k, 0, Math.PI * 2);
    c.clip();
    const g: CanvasGradient = c.createRadialGradient((cx - 30) * k, (cy - 40) * k, 10 * k, cx * k, cy * k, R * k);
    g.addColorStop(0, '#7089A4');
    g.addColorStop(0.45, '#3D5672');
    g.addColorStop(0.8, '#17283C');
    g.addColorStop(1, '#0A1320');
    c.fillStyle = g;
    c.fillRect((cx - R) * k, (cy - R) * k, R * 2 * k, R * 2 * k);
    c.globalAlpha = 0.22;
    for (let q = 0; q < 3; q++) {
      c.beginPath();
      for (let x = cx - R; x <= cx + R; x += 6) {
        const yy: number = cy + 38 + q * 22 + Math.sin((x + time / 30) * 0.045 + q) * 5;
        if (x === cx - R) c.moveTo(x * k, yy * k);
        else c.lineTo(x * k, yy * k);
      }
      c.strokeStyle = q === 1 ? '#CFE4E0' : '#A8C7CF';
      c.lineWidth = Math.max(1, k);
      c.stroke();
    }
    c.globalAlpha = 1;
    c.strokeStyle = 'rgba(210,230,250,0.12)';
    c.lineWidth = Math.max(1, k);
    for (let i = 0; i < 8; i++) {
      const a: number = i * Math.PI / 8;
      c.beginPath();
      c.moveTo((cx + Math.cos(a) * R) * k, (cy + Math.sin(a) * R) * k);
      c.lineTo((cx - Math.cos(a) * R) * k, (cy - Math.sin(a) * R) * k);
      c.stroke();
    }
    c.restore();
    // 大齿轮（随进度转）
    c.save();
    c.translate((cx + 18) * k, (cy - 18) * k);
    c.rotate(time / 9000);
    this.fxGearPath(c, 0, 0, 62 * k, 18);
    c.fillStyle = 'rgba(20,38,58,0.72)';
    c.fill();
    c.strokeStyle = 'rgba(200,222,246,0.55)';
    c.lineWidth = Math.max(1, 1.6 * k);
    c.stroke();
    c.beginPath(); c.arc(0, 0, 40 * k, 0, Math.PI * 2);
    c.strokeStyle = 'rgba(200,222,246,0.4)';
    c.stroke();
    c.beginPath(); c.arc(0, 0, 12 * k, 0, Math.PI * 2);
    c.fillStyle = 'rgba(180,210,240,0.85)';
    c.fill();
    c.strokeStyle = 'rgba(200,222,246,0.34)';
    c.lineWidth = Math.max(1, 2 * k);
    for (let i = 0; i < 6; i++) {
      const a: number = i * Math.PI / 3;
      c.beginPath();
      c.moveTo(Math.cos(a) * 14 * k, Math.sin(a) * 14 * k);
      c.lineTo(Math.cos(a) * 38 * k, Math.sin(a) * 38 * k);
      c.stroke();
    }
    c.restore();
    // 小齿轮（反向转）
    c.save();
    c.translate((cx + 68) * k, (cy + 42) * k);
    c.rotate(-time / 6000);
    this.fxGearPath(c, 0, 0, 28 * k, 12);
    c.fillStyle = 'rgba(16,32,50,0.8)';
    c.fill();
    c.strokeStyle = 'rgba(190,216,245,0.5)';
    c.lineWidth = Math.max(1, 1.2 * k);
    c.stroke();
    c.beginPath(); c.arc(0, 0, 6 * k, 0, Math.PI * 2);
    c.fillStyle = 'rgba(190,216,245,0.8)';
    c.fill();
    c.restore();
    // 进度弧
    c.beginPath();
    c.arc(cx * k, cy * k, (R + 8) * k, -Math.PI / 2, -Math.PI / 2 + Math.PI * 2 * this.fxBoard.progress);
    c.strokeStyle = 'rgba(242,199,119,0.7)';
    c.lineWidth = Math.max(1, 2 * k);
    c.lineCap = 'round';
    c.stroke();
    // 中心轴点
    c.beginPath(); c.arc(cx * k, cy * k, 5 * k, 0, Math.PI * 2);
    c.fillStyle = 'rgba(230,240,255,0.9)';
    c.fill();
  }

  private fxXinxiangBack(c: CanvasRenderingContext2D, k: number, time: number): void {
    this.fxCrossShape(c, 300 * k, 62 * k, 42 * k, 0, 1.2 * k, 'rgba(245,240,230,0.1)');
    this.fxCrossShape(c, 44 * k, 420 * k, 22 * k, 45, 1.2 * k, 'rgba(245,240,230,0.09)');
    c.save();
    c.setLineDash([2 * k, 6 * k]);
    c.strokeStyle = 'rgba(245,240,230,0.08)';
    c.lineWidth = Math.max(1, k);
    c.beginPath(); c.arc(-36 * k, 330 * k, 128 * k, 0, Math.PI * 2); c.stroke();
    c.restore();
  }

  private fxYunjieBack(c: CanvasRenderingContext2D, k: number, time: number): void {
    this.fxCrossShape(c, 300 * k, 62 * k, 42 * k, 0, 1.2 * k, 'rgba(245,240,230,0.1)');
    this.fxCrossShape(c, 44 * k, 420 * k, 22 * k, 45, 1.2 * k, 'rgba(245,240,230,0.09)');
    c.save();
    c.setLineDash([2 * k, 6 * k]);
    c.strokeStyle = 'rgba(245,240,230,0.07)';
    c.lineWidth = Math.max(1, k);
    c.beginPath(); c.arc(-36 * k, 330 * k, 128 * k, 0, Math.PI * 2); c.stroke();
    c.restore();
    const ax = this.fxBoard.axis;
    if (ax.label.length > 0) {
      c.save();
      const g: CanvasGradient = c.createLinearGradient(ax.x0 * k, 0, ax.x1 * k, 0);
      g.addColorStop(0, 'rgba(242,199,119,0.9)');
      g.addColorStop(0.6, 'rgba(242,199,119,0.42)');
      g.addColorStop(1, 'rgba(242,199,119,0)');
      c.strokeStyle = g;
      c.lineWidth = Math.max(1, k);
      c.beginPath(); c.moveTo(ax.x0 * k, ax.y * k); c.lineTo(ax.x1 * k, ax.y * k); c.stroke();
      const vg: CanvasGradient = c.createLinearGradient(0, (ax.y - 11) * k, 0, (ax.y + 11) * k);
      vg.addColorStop(0, 'rgba(242,199,119,0)');
      vg.addColorStop(0.5, 'rgba(242,199,119,0.85)');
      vg.addColorStop(1, 'rgba(242,199,119,0)');
      c.strokeStyle = vg;
      c.beginPath();
      c.moveTo(ax.x0 * k, (ax.y - 11) * k); c.lineTo(ax.x0 * k, (ax.y + 11) * k);
      c.stroke();
      c.beginPath(); c.arc(ax.x0 * k, ax.y * k, 3 * k, 0, Math.PI * 2);
      c.fillStyle = '#FFE4AD';
      c.fill();
      c.restore();
    }
  }

  private fxDraw(): void {
    if (!this.fxCanvasReady) return;
    const c: CanvasRenderingContext2D = this.fxCanvasCtx;
    const w: number = this.fxBoardW;
    const h: number = this.fxBoardH;
    if (w <= 0 || h <= 0) return;
    c.clearRect(0, 0, w, h);
    const k: number = w / 372;
    const time: number = Date.now();
    // 背景渐变 + 主题装饰
    const bg: string[] = fxBgColors(this.fxTheme);
    const bgg: CanvasGradient = c.createLinearGradient(0, 0, 0, h);
    bgg.addColorStop(0, bg[0]);
    bgg.addColorStop(0.55, bg[1]);
    bgg.addColorStop(1, bg[2]);
    c.fillStyle = bgg;
    c.fillRect(0, 0, w, h);
    if (this.fxTheme === FX_FUME) this.fxFumeBack(c, k, time);
    else if (this.fxTheme === FX_LUMI) this.fxLumiBack(c, k, time);
    else if (this.fxTheme === FX_XINXIANG) this.fxXinxiangBack(c, k, time);
    else if (this.fxTheme === FX_YUNJIE) this.fxYunjieBack(c, k, time);
    else if (this.fxTheme === FX_CAPPELLA) this.fxCappellaBack(c, k, time);
    else if (this.fxTheme === FX_TILT) this.fxTiltBack(c, k, time);
    else if (this.fxTheme === FX_DIORAMA) this.fxDioramaBack(c, k, time);
    else if (this.fxTheme === FX_PENDOLO) this.fxPendoloBack(c, k, time);

    const b: FxBoard = this.fxBoard;
    if (b.glyphs.length === 0) return;
    if (b.hasGlow) {
      const rgb: string = fxGlowRgb(this.fxTheme);
      const gx: number = b.gx * k;
      const gy: number = b.gy * k;
      const r: number = 132 * k;
      const grad: CanvasGradient = c.createRadialGradient(gx, gy, 0, gx, gy, r);
      grad.addColorStop(0, 'rgba(' + rgb + ',0.30)');
      grad.addColorStop(0.4, 'rgba(' + rgb + ',0.13)');
      grad.addColorStop(1, 'rgba(' + rgb + ',0)');
      c.fillStyle = grad;
      c.beginPath();
      c.arc(gx, gy, r, 0, Math.PI * 2);
      c.fill();
    }
    if (b.net.length > 1) {
      const rgb: string = fxGlowRgb(this.fxTheme);
      c.save();
      c.strokeStyle = 'rgba(' + rgb + ',0.22)';
      c.lineWidth = Math.max(1, k);
      c.beginPath();
      for (let i = 0; i < b.net.length; i++) {
        const p: FxPoint = b.net[i];
        if (i === 0) c.moveTo(p.x * k, p.y * k);
        else c.lineTo(p.x * k, p.y * k);
      }
      c.stroke();
      c.strokeStyle = 'rgba(' + rgb + ',0.26)';
      c.setLineDash([2 * k, 5 * k]);
      for (let i = 0; i < b.netLinks.length; i++) {
        const l: FxLink = b.netLinks[i];
        if (l.a >= 0 && l.a < b.net.length && l.b >= 0 && l.b < b.net.length) {
          const pa: FxPoint = b.net[l.a];
          const pb: FxPoint = b.net[l.b];
          c.beginPath();
          c.moveTo(pa.x * k, pa.y * k);
          c.lineTo(pb.x * k, pb.y * k);
          c.stroke();
        }
      }
      c.setLineDash([]);
      c.fillStyle = 'rgba(' + rgb + ',0.55)';
      for (let i = 0; i < b.net.length; i++) {
        const p: FxPoint = b.net[i];
        c.beginPath();
        c.arc(p.x * k, p.y * k, 2.2 * k, 0, Math.PI * 2);
        c.fill();
      }
      c.restore();
    }
  }

  /**
   * 播放页：照主流播放器的做法重排成两页——
   *   第 1 页 封面 + 歌名 + 进度 + 控制键（点封面进歌词）
   *   第 2 页 滚动歌词（当前行放大高亮，点某行跳转）
   * 图标全部换成 SVG 矢量图，不再用 emoji（emoji 会被系统渲染成彩色方块，
   * 就是之前「上一首下一首特别别扭」的原因）。
   */
  @Builder
  NowPage() {
    Stack() {
      if (this.fxOpen) {
        this.FxPlayerView()
      } else {
      // 底：不透明深色，先把下层页面挡住（之前半透明会透出首页的文字）
      Column()
        .width('100%')
        .height('100%')
        .backgroundColor('#F4F1EB')
      // 中：一层淡紫径向光做氛围。
      // 以前这里铺的是整屏封面（objectFit Cover），方形封面在长屏上会被裁成
      // 一块带直角边的板子，压在唱片后面四角露边，看着像张"方纸"贴着；
      // 换成纯光晕，唱片周围干净，也不再跟着封面分辨率糊成一片。
      Column()
        .width('100%')
        .height('100%')
        .radialGradient({
          center: [this.winW * 0.5, this.winH * 0.3],
          radius: this.winW * 0.95,
          colors: [['#2EC4B5FD', 0.0], ['#1A7C5CF5', 0.42], ['#00000000', 0.92]]
        })
      // 上：竖向压暗，保证文字可读
      Column()
        .width('100%')
        .height('100%')
        .linearGradient({
          angle: 180,
          colors: [['#CC07070A', 0.0], ['#E607070A', 0.45], ['#FF07070A', 1.0]]
        })

      Column() {
        // 顶栏
        Row() {
          Stack() {
            Image($rawfile('ic/down.svg'))
              .width(22)
              .height(22)
              .objectFit(ImageFit.Contain)
          }
          .width(44)
          .height(44)
          .onClick(() => {
            this.showNow = false;
            this.nowTab = 0;
          })

          Column({ space: 3 }) {
            Text(this.current !== null ? this.current.title : '')
              .fontSize(13)
              .fontWeight(FontWeight.Medium)
              .fontColor('#17191D')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .width('100%')
              .textAlign(TextAlign.Center)
            Text(this.current !== null ? this.current.artist : '')
              .fontSize(10)
              .fontColor('#8E8C85')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .width('100%')
              .textAlign(TextAlign.Center)
          }
          .layoutWeight(1)
          .alignItems(HorizontalAlign.Center)

          // 右上角不再放播放列表（已挪到控制行最右边），留等宽空位让歌名真正居中
          Row()
            .width(44)
            .height(44)
        }
        .width('100%')
        .height(54)
        .padding({ left: 4, right: 4 })

        if (this.current === null) {
          Column() {
            Text('还没有正在播放的歌')
              .fontSize(13)
              .fontColor('#8E8C85')
          }
          .layoutWeight(1)
          .width('100%')
          .justifyContent(FlexAlign.Center)
        } else {
          // 左右各留 18vp：这段留给根层的边缘返回手势，Swiper 不抢
          Column() {
            /*
             * 换歌要连 Swiper 一起重建。
             *
             * 只换 current 时，Swiper 会复用旧的子页，里面的 Image 抱着
             * 上一首的地址不放——底部 dock 已经是新海报，播放页还停在旧图/空白。
             * 让 if 读一下 coverTick，每次起播逼着这块重建一次。
             */
            if (this.coverTick >= 0) {
              Swiper() {
                this.NowCoverView()
                this.NowLyricView()
              }
              .index(this.nowTab)
              .indicator(false)
              .loop(false)
              .duration(240)
              .curve(Curve.EaseOut)
              .width('100%')
              .height('100%')
              .onChange((idx: number) => {
                this.nowTab = idx;
              })
            }
          }
          .width('100%')
          .layoutWeight(1)
          .padding({ left: 18, right: 18 })
        }

        // 两页指示器
        Row({ space: 6 }) {
          Row()
            .width(this.nowTab === 0 ? 16 : 6)
            .height(6)
            .borderRadius(3)
            .backgroundColor(this.nowTab === 0 ? '#D2482F' : '#383842')
          Row()
            .width(this.nowTab === 1 ? 16 : 6)
            .height(6)
            .borderRadius(3)
            .backgroundColor(this.nowTab === 1 ? '#D2482F' : '#383842')
        }
        .height(20)
        .margin({ bottom: 4 })
      }
      .width('100%')
      .height('100%')
      // 底部多留一截：把进度条/控制键整排往屏幕中间抬，别贴着手势条。
      // Swiper 因此变矮，唱片与标题也跟着上移，标题到进度条那段割裂空白被压掉。
      .padding({ bottom: this.bottomInset + 30 })
      }
    }
    .width('100%')
    .height('100%')
    // 手势：边缘右滑返回上一级；往下拉超过 90vp 收起播放页（和安卓一致）
    /*
     * 用 parallelGesture 而不是 gesture：播放页里套着 Swiper 和 Scroll，
     * 子组件的滑动识别器会先抢走纵向手势，挂在上层的普通 gesture 基本收不到
     * 回调——所以之前「往下拉」像没加一样。并行识别没有这个竞争。
     * 歌词页本身要上下滚，下拉返回只在封面页生效。
     */
    .parallelGesture(
      GestureGroup(GestureMode.Parallel,
        PanGesture({ direction: PanDirection.Right, distance: 14 })
          .onActionStart((e: GestureEvent) => {
            this.edgeStartX = e.fingerList.length > 0 ? e.fingerList[0].localX : 9999;
          })
          .onActionEnd((e: GestureEvent) => {
            if (this.edgeStartX < 64 && e.offsetX > 48 && Math.abs(e.offsetY) < 130) {
              if (this.fxOpen) {
                this.closeFx();
              } else {
                this.back();
              }
            }
          }),
        PanGesture({ direction: PanDirection.Vertical, distance: 20 })
          .onActionEnd((e: GestureEvent) => {
            // 动效歌词页：往下拉收起的是动效页，不是整个播放页
            if (this.fxOpen) {
              if (e.offsetY > 100) this.closeFx();
              return;
            }
            // 封面页往下拉是「收起」；歌词页那是滚歌词，不能退
            if (this.nowTab !== 0) return;
            if (Math.abs(e.offsetX) > 70) return;
            if (e.offsetY > 100) {
              this.showNow = false;
              this.nowTab = 0;
            }
          })
      )
    )
  }

  /** 播放页第 1 页：封面 + 信息 + 进度 + 控制 */
  @Builder
  NowCoverView() {
    /*
     * 上下两段：封面区占满剩余空间（矮屏可滚），进度与控制固定在底部。
     * 之前整块内容都塞进一个居中的 Scroll，内容比视口短的时候
     * 上下各留一半空白，播放键就被顶到屏幕中间去了。
     */
    Column() {
      Scroll() {
        Column() {
        Stack({ alignContent: Alignment.Center }) {
          // 盘面：有海报就贴中央圆标，没有就是光谱黑胶
          this.Vinyl(this.discSize(), true)
          // 唱臂压在最上层，不跟着转
          this.VinylArm(this.discSize())
        }
        .width(this.discSize())
        .height(this.discSize())
        .margin({ top: 4, bottom: 18 })
        .onClick(() => {
          this.nowTab = 1;
          // 切过来时高度没变，onAreaChange 不会触发：这里补一次对齐
          setTimeout(() => {
            this.followLyric(this.activeLyric, false);
          }, 60);
        })

        // 标题行：左边歌名 + 歌手/专辑，右边收藏（和安卓同一版式）
        Row() {
          Column({ space: 4 }) {
            Text(this.current !== null ? this.current.title : '')
              .fontSize(21)
              .fontWeight(FontWeight.Bold)
              .fontColor('#F4F2FA')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .width('100%')
              .textAlign(TextAlign.Start)
            Text(this.nowArtistLine())
              .fontSize(11)
              .fontColor('#8E8C85')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .width('100%')
              .textAlign(TextAlign.Start)
          }
          .layoutWeight(1)
          .alignItems(HorizontalAlign.Start)

          // 加入歌单：原来在底部那排胶囊里，和收藏并排更像一组操作
          Stack() {
            Image($rawfile('ic/playlist_add.svg'))
              .width(21)
              .height(21)
              .objectFit(ImageFit.Contain)
              .fillColor('#7A7A86')
          }
          .width(40)
          .height(44)
          .onClick(() => {
            this.playlistTarget = this.current;
            this.showAddTo = true;
          })

          Stack() {
            Image($rawfile('ic/heart.svg'))
              .width(22)
              .height(22)
              .objectFit(ImageFit.Contain)
              .fillColor((this.current !== null &&
                (online(this.current) ? this.isOnlineFav(this.current) : this.isFavId(this.current.id)))
                ? '#D2482F' : '#7A7A86')
          }
          .width(44)
          .height(44)
          .onClick(() => {
            if (this.current !== null) this.toggleFav(this.current);
          })
        }
        .width('100%')
        .padding({ left: 22, right: 10 })
        .alignItems(VerticalAlign.Center)

        // 动效歌词入口（方案 D · 云阶 / 心象）
        Row({ space: 6 }) {
          Text('✦')
            .fontSize(9)
            .fontColor('#D2482F')
          Text('动效歌词 · ' + fxThemeName(this.fxTheme))
            .fontSize(11.5)
            .fontColor('#17191D')
          Text('进入')
            .fontSize(9.5)
            .fontColor('#8E8C85')
            .margin({ left: 2 })
        }
        .padding({ left: 14, right: 14, top: 7, bottom: 7 })
        .borderRadius(16)
        .backgroundColor('#14D2482F')
        .border({ width: 1, color: '#33D2482F' })
        .margin({ top: 2 })
        .onClick(() => {
          this.openFx();
        })
        }
        .width('100%')
        .padding({ top: 2, bottom: 6 })
        // 内容比视口矮时整体居中（安卓也是居中的），高了才从顶部开始滚
        .constraintSize({ minHeight: '100%' })
        .justifyContent(FlexAlign.Center)
      }
      .layoutWeight(1)
      .width('100%')
      .scrollBar(BarState.Off)
      .edgeEffect(EdgeEffect.Spring)

      Column() {
        // 技术信息 + 音质切换：唯一要挪到进度条上方的那一行。
        // 用户反馈鸿蒙这行字偏小，从 11vp 放大到 13vp；其余（时间、控制键）保持原位。
        Row() {
          Text(this.infoLine())
            .fontSize(13)
            .fontColor('#9A9AA8')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .layoutWeight(1)

          if (this.current !== null && online(this.current)) {
            Text('音质 ' + this.qualityText() + '  ⇄')
              .fontSize(13)
              .fontColor('#D2482F')
              .padding({ left: 9, right: 9, top: 4, bottom: 4 })
              .borderRadius(10)
              .backgroundColor('#24C4B5FD')
              .margin({ left: 8 })
              .onClick(() => {
                this.switchQuality();
              })
          } else if (this.current !== null) {
            Text('本地')
              .fontSize(9)
              .fontColor('#8E8C85')
              .padding({ left: 8, right: 8, top: 3, bottom: 3 })
              .borderRadius(9)
              .backgroundColor('#0A17191D')
              .margin({ left: 8 })
              .onClick(() => {
                this.openDetail(this.current as Track, this.queue);
              })
          }
        }
        .width('100%')
        .padding({ left: 26, right: 22, top: 6, bottom: 2 })
        .justifyContent(FlexAlign.Center)

        // 进度条 + 时间行：只挪了上面那行技术信息到进度条上方，进度条和时间留在原位
        Column() {
          Slider({
            value: this.dragging ? this.dragMs : this.posMs,
            min: 0,
            max: this.durMs > 0 ? this.durMs : 1,
            step: 1,
            style: SliderStyle.OutSet
          })
            .selectedColor('#D2482F')
            .trackColor('#20FFFFFF')
            .blockColor('#F4F2FA')
            .blockSize({ width: 14, height: 14 })
            .width('100%')
            .onChange((v: number, mode: SliderChangeMode) => {
              if (mode === SliderChangeMode.Begin || mode === SliderChangeMode.Moving) {
                this.dragging = true;
                this.dragMs = v;
              } else {
                this.dragging = false;
                this.posMs = v;
                this.player.seek(v);
              }
            })
          Row() {
            Text(this.fmt(this.dragging ? this.dragMs : this.posMs))
              .fontSize(11.5)
              .fontColor('#8E8C85')
            Blank()
            Text(this.fmt(this.durMs))
              .fontSize(11.5)
              .fontColor('#8E8C85')
          }
          .width('100%')
          .padding({ left: 4, right: 4, top: 3 })
        }
        .width('100%')
        .padding({ left: 18, right: 18, top: 6 })

        // 主控制：播放模式 / 上一首 / 播放 / 下一首 / 当前播放列表
        // 整排比之前大一号：点击区 54（原来是 46），播放键 68。
        Row() {
          // 播放模式三态合一：列表循环 → 单曲循环 → 随机。
          // 图标统一画在淡紫圆底上，切换时骨架不变。之前是「循环图标 + 右下角一个小 1」，
          // 靠 margin 硬凑位置，字号一变数字就漂，看着很脏。
          Stack({ alignContent: Alignment.Center }) {
            Column()
              .width(38)
              .height(38)
              .borderRadius(19)
              // 默认的列表循环低调处理，用户主动切到单曲/随机才亮起来
              .backgroundColor(this.playMode === 0 ? '#0817191D' : '#26C4B5FD')
            Image(this.playMode === 0 ? $rawfile('ic/repeat_off.svg') :
              (this.playMode === 1 ? $rawfile('ic/repeat_one.svg') : $rawfile('ic/shuffle_on.svg')))
              .width(24)
              .height(24)
              .objectFit(ImageFit.Contain)
              .opacity(this.playMode === 0 ? 0.9 : 1)
          }
          .width(54)
          .height(54)
          .onClick(() => {
            // 三态循环；底色和图标亮度走 200ms 过渡，不再"啪"一下跳变
            animateTo({ duration: 200, curve: Curve.EaseOut }, () => {
              this.playMode = (this.playMode + 1) % 3;
            });
          })

          Stack() {
            Image($rawfile('ic/prev.svg'))
              .width(26)
              .height(26)
              .objectFit(ImageFit.Contain)
              .fillColor('#17191D')
          }
          .width(54)
          .height(54)
          .onClick(() => {
            this.prev();
          })

          Stack({ alignContent: Alignment.Center }) {
            Column()
              .width(78)
              .height(78)
              .borderRadius(39)
              .linearGradient({
                angle: 135,
                colors: [['#D2482F', 0.0], ['#7C5CF5', 1.0]]
              })
            Image(this.playing ? $rawfile('ic/pause.svg') : $rawfile('ic/play.svg'))
              .width(36)
              .height(36)
              .objectFit(ImageFit.Contain)
              .fillColor('#FFFFFF')
          }
          .width(78)
          .height(78)
          .margin({ left: 2, right: 2 })
          .onClick(() => {
            this.togglePlay();
          })

          Stack() {
            Image($rawfile('ic/next.svg'))
              .width(26)
              .height(26)
              .objectFit(ImageFit.Contain)
              .fillColor('#17191D')
          }
          .width(54)
          .height(54)
          .onClick(() => {
            this.next(false);
          })

          Stack() {
            Image($rawfile('ic/list.svg'))
              .width(24)
              .height(24)
              .objectFit(ImageFit.Contain)
              .fillColor('#8E8C85')
          }
          .width(54)
          .height(54)
          .onClick(() => {
            this.openQueue();
          })
        }
        .width('100%')
        .justifyContent(FlexAlign.SpaceEvenly)
        .padding({ left: 4, right: 4, top: 2 })

        Blank().height(8)
      }
      .width('100%')
    }
    .width('100%')
    .height('100%')
  }

  /** 播放页第 2 页：歌词 */
  @Builder
  NowLyricView() {
    Column() {
      if (this.lyrics.length === 0) {
        Column({ space: 12 }) {
          Image($rawfile('ic/lyric.svg'))
            .width(30)
            .height(30)
            .objectFit(ImageFit.Contain)
            .fillColor('#33333D')
          Text(this.lyricHint.length > 0 ? this.lyricHint : '正在找歌词…')
            .fontSize(12)
            .fontColor('#5C5C6A')
            .textAlign(TextAlign.Center)
            .padding({ left: 40, right: 40 })
          Text('重新取词')
            .fontSize(12)
            .fontColor('#D2482F')
            .padding({ left: 16, right: 16, top: 6, bottom: 6 })
            .borderRadius(14)
            .backgroundColor('#1017191D')
            .onClick(() => {
              // 手动重取：先把本地那份删掉，否则会原样读回旧结果
              if (this.current !== null) {
                this.cache.put('lyrics-' + trackKey(this.current), '');
                this.loadLyrics(this.current);
              }
            })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        // 用 List 而不是 Scroll：scrollToIndex 只认 List/Grid/WaterFlow，
        // 绑在 Scroll 上会被静默忽略（这正是高亮往下走、画面不动的根因）。
        List({ scroller: this.lyricScroller, space: 12 }) {
          ForEach(this.lyrics, (l: LyricLine, i: number) => {
            ListItem() {
              // 字号与行距对齐安卓：当前行 16 Medium（主色），其余 13.5 暗色
              Text(l.text.length > 0 ? l.text : '♪')
                .fontSize(i === this.activeLyric ? 16 : 13.5)
                .fontWeight(i === this.activeLyric ? FontWeight.Medium : FontWeight.Normal)
                .fontColor(i === this.activeLyric ? '#D2482F' : '#57575F')
                .lineHeight(i === this.activeLyric ? 26 : 21)
                .width('100%')
                .textAlign(TextAlign.Center)
                .padding({ left: 26, right: 26 })
                .onClick(() => {
                  if (l.timeMs >= 0) {
                    this.player.seek(l.timeMs);
                    // 点哪句就把它摆到正中，别等下一句才跟上
                    this.followLyric(i, true);
                  }
                })
            }
            .width('100%')
          }, (l: LyricLine, i: number) => String(i))
        }
        .layoutWeight(1)
        .width('100%')
        .scrollBar(BarState.Off)
        .edgeEffect(EdgeEffect.Spring)
        // 首尾留白 = 半个视口，第一句和最后一句也能滚到正中
        .contentStartOffset(this.lyricPad())
        .contentEndOffset(this.lyricPad())
        .onAreaChange((o: Area, n: Area) => {
          const h: number = Number(n.height);
          if (h > 0 && Math.abs(h - this.lyricH) > 1) {
            this.lyricH = h;
            // 高度定了才能算留白，等一帧再对齐当前句
            setTimeout(() => {
              this.followLyric(this.activeLyric, false);
            }, 30);
          }
        })
        .onTouch((e: TouchEvent) => {
          if (e.type === TouchType.Down) {
            // 手指按下去就先交出控制权，别跟用户抢
            this.lyricDragging = true;
            if (this.lyricLockTimer >= 0) {
              clearTimeout(this.lyricLockTimer);
              this.lyricLockTimer = -1;
            }
          } else if (e.type === TouchType.Up || e.type === TouchType.Cancel) {
            // 松手后先停在用户看的位置，2.5 秒不动再回到当前句
            if (this.lyricLockTimer >= 0) {
              clearTimeout(this.lyricLockTimer);
            }
            this.lyricLockTimer = setTimeout(() => {
              this.lyricLockTimer = -1;
              this.lyricDragging = false;
              this.followLyric(this.activeLyric, true);
            }, 2500);
          }
        })
      }

      Row() {
        Text('点击任意一行可跳到该句')
          .fontSize(10)
          .fontColor('#8E8C85')
        Blank()
        Text('✦ 动效歌词')
          .fontSize(11)
          .fontColor('#D8B878')
          .padding({ left: 10, right: 10, top: 6, bottom: 6 })
          .onClick(() => {
            this.openFx();
          })
        Text('封面')
          .fontSize(11)
          .fontColor('#8E8C85')
          .padding({ left: 10, right: 10, top: 6, bottom: 6 })
          .onClick(() => {
            this.nowTab = 0;
          })
      }
      .width('100%')
      .padding({ left: 20, right: 16, bottom: 6 })
    }
    .width('100%')
    .height('100%')
  }

  // ---------------------------------------------------------------- 动效歌词页（方案 D · 云阶 / 心象）

  /**
   * 整屏动效歌词：墨夜底 + 暖金焦点，顶部收起/封面/队列，中间主题胶囊，
   * 舞台是逐字排版的歌词（云阶 / 心象），底部玻璃控制面板。
   */
  @Builder
  FxPlayerView() {
    Stack() {
      // 墨夜底 + 两团氛围光（暖金主光 / 封面色副光）
      Column()
        .width('100%')
        .height('100%')
        .backgroundColor('#080B12')
      Column()
        .width('100%')
        .height('100%')
        .linearGradient({
          angle: 180,
          colors: [['#0B1119', 0.0], ['#080B12', 0.55], ['#05070B', 1.0]]
        })
      Column()
        .width(360)
        .height(360)
        .position({ x: this.winW - 276, y: -96 })
        .radialGradient({
          center: [180, 180],
          radius: 180,
          colors: [['#66C68C3A', 0.0], ['#00C68C3A', 1.0]]
        })
      Column()
        .width(340)
        .height(340)
        .position({ x: -104, y: this.winH - 430 })
        .radialGradient({
          center: [170, 170],
          radius: 170,
          colors: [['#33546EA8', 0.0], ['#00546EA8', 1.0]]
        })

      Column() {
        // 顶栏：收起 + 封面 + 歌名/歌手 + 队列
        Row() {
          Stack() {
            Image($rawfile('ic/down.svg'))
              .width(19)
              .height(19)
              .objectFit(ImageFit.Contain)
              .fillColor('#E6F5F0E6')
          }
          .width(34)
          .height(34)
          .borderRadius(17)
          .backgroundColor('#12F5F0E6')
          .border({ width: 1, color: '#22F5F0E6' })
          .onClick(() => {
            this.closeFx();
          })

          if (this.current !== null) {
            Row() {
              this.Cover(this.current as Track, 34)
              Column({ space: 2 }) {
                Text(this.current !== null ? this.current.title : '')
                  .fontSize(13)
                  .fontWeight(FontWeight.Medium)
                  .fontColor('#F5F0E6')
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .width('100%')
                Text(this.current !== null ? this.current.artist : '')
                  .fontSize(10)
                  .fontColor('#80F5F0E6')
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .width('100%')
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)
              .margin({ left: 10 })
            }
            .layoutWeight(1)
            .margin({ left: 10 })
            .alignItems(VerticalAlign.Center)
          } else {
            Blank().layoutWeight(1)
          }

          Stack() {
            Image($rawfile('ic/list.svg'))
              .width(19)
              .height(19)
              .objectFit(ImageFit.Contain)
              .fillColor('#CCF5F0E6')
          }
          .width(34)
          .height(34)
          .borderRadius(17)
          .backgroundColor('#12F5F0E6')
          .border({ width: 1, color: '#22F5F0E6' })
          .onClick(() => {
            this.openQueue();
          })
        }
        .width('100%')
        .height(54)
        .padding({ left: 16, right: 16 })
        .alignItems(VerticalAlign.Center)

        // 主题胶囊：点一下在 云阶 / 心象 之间切
        Row() {
          Row({ space: 6 }) {
            Text('✦')
              .fontSize(9)
              .fontColor('#F2C777')
            Text('歌词动效 · ' + fxThemeName(this.fxTheme))
              .fontSize(9.5)
              .fontColor('#B8F5F0E6')
              .letterSpacing(1.6)
            Text('⇄')
              .fontSize(10)
              .fontColor('#B3F2C777')
              .margin({ left: 2 })
          }
          .height(26)
          .padding({ left: 12, right: 12 })
          .borderRadius(13)
          .backgroundColor('#10F5F0E6')
          .border({ width: 1, color: '#22F5F0E6' })
          .alignItems(VerticalAlign.Center)
          .onClick(() => {
            this.fxShowPicker = true;
          })
        }
        .width('100%')
        .justifyContent(FlexAlign.Center)
        .margin({ top: 2 })

        // 歌词舞台
        Stack({ alignContent: Alignment.Center }) {
          if (this.fxBoard.glyphs.length === 0) {
            Column({ space: 12 }) {
              Text(this.lyricHint.length > 0 ? this.lyricHint :
                (this.lyrics.length === 0 ? '正在找歌词…' : '这首歌还没有匹配到歌词'))
                .fontSize(12)
                .fontColor('#8AF5F0E6')
                .textAlign(TextAlign.Center)
                .padding({ left: 36, right: 36 })
              Text('返回经典播放页')
                .fontSize(11.5)
                .fontColor('#F2C777')
                .padding({ left: 14, right: 14, top: 7, bottom: 7 })
                .borderRadius(16)
                .backgroundColor('#1AF2C777')
                .onClick(() => {
                  this.closeFx();
                })
            }
            .justifyContent(FlexAlign.Center)
          } else {
            Stack() {
              Canvas(this.fxCanvasCtx)
                .width(this.fxBoardW)
                .height(this.fxBoardH)
                .onReady(() => {
                  this.fxCanvasReady = true;
                  this.fxDraw();
                })

              ForEach(this.fxBoard.glyphs, (g: FxGlyph, idx: number) => {
                Text(g.ch)
                  .fontSize((g.size * this.fxScale) + 'vp')
                  .fontWeight(g.phase === 1 ? FontWeight.Bold : FontWeight.Medium)
                  .fontFamily('serif')
                  .fontColor(fxGlyphColor(this.fxTheme, g.phase, g.tone))
                  .textShadow({
                    radius: g.phase === 1 ? Math.max(2, (this.fxTheme === FX_LUMI ? 26 : 16) * this.fxScale) : 0,
                    color: fxGlyphShadow(this.fxTheme, g.phase, g.tone),
                    offsetX: 0,
                    offsetY: 0
                  })
                  .rotate({ angle: g.rot })
                  .position({ x: g.x * this.fxScale, y: g.y * this.fxScale })
                  .zIndex(g.phase === 1 ? 2 : 1)
              }, (g: FxGlyph, idx: number) => this.fxTheme + ':' + idx + ':' + g.ch + ':' + g.phase + ':' + g.tone + ':' +
                Math.round(g.x) + ',' + Math.round(g.y) + ',' + Math.round(g.size))

              ForEach(this.fxBoard.labels, (l: FxLabel, idx: number) => {
                Text(l.text)
                  .fontSize((l.size * this.fxScale) + 'vp')
                  .fontFamily(l.serif ? 'serif' : 'sans-serif')
                  .fontColor(l.color)
                  .maxLines(l.text.length > 18 ? 2 : 1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .width(l.w * this.fxScale)
                  .textAlign(l.align === 1 ? TextAlign.Center : (l.align === 2 ? TextAlign.End : TextAlign.Start))
                  .position({ x: l.x * this.fxScale, y: l.y * this.fxScale })
                  .zIndex(3)
              }, (l: FxLabel, idx: number) => this.fxTheme + ':' + idx + ':' + l.text + ':' + Math.round(l.x) + ',' + Math.round(l.y))
            }
            .width(this.fxBoardW)
            .height(this.fxBoardH)
          }
        }
        .width('100%')
        .layoutWeight(1)
        .onAreaChange((o: Area, n: Area) => {
          const w: number = Number(n.width);
          const h: number = Number(n.height);
          if (w <= 0 || h <= 0) return;
          const s: number = Math.min(w / 372, h / 520);
          if (s > 0 && Math.abs(s - this.fxScale) > 0.002) {
            this.fxScale = s;
            this.fxBoardW = 372 * s;
            this.fxBoardH = 520 * s;
            setTimeout(() => {
              this.fxDraw();
            }, 30);
          }
        })

        // 玻璃底栏
        Column() {
          Slider({
            value: this.fxDragging ? this.fxDragMs : this.fxPos,
            min: 0,
            max: this.durMs > 0 ? this.durMs : 1,
            step: 1,
            style: SliderStyle.OutSet
          })
            .trackThickness(3)
            .trackColor('#26F5F0E6')
            .selectedColor('#F2C777')
            .blockColor('#FFF7E6')
            .blockSize({ width: 9, height: 9 })
            .width('100%')
            .onChange((v: number, mode: SliderChangeMode) => {
              if (mode === SliderChangeMode.Begin || mode === SliderChangeMode.Moving) {
                this.fxDragging = true;
                this.fxDragMs = v;
              } else {
                this.fxDragging = false;
                this.fxPos = v;
                this.player.seek(v);
              }
            })
          Row() {
            Text(fxFmtTime(this.fxDragging ? this.fxDragMs : this.fxPos))
              .fontSize(9.5)
              .fontColor('#75F5F0E6')
            Blank()
            Text(fxFmtTime(this.durMs))
              .fontSize(9.5)
              .fontColor('#75F5F0E6')
          }
          .width('100%')
          .margin({ top: 1 })

          Row() {
            Stack() {
              Image($rawfile('ic/heart.svg'))
                .width(20)
                .height(20)
                .objectFit(ImageFit.Contain)
                .fillColor(this.fxFavNow() ? '#F2C777' : '#8CF5F0E6')
            }
            .width(36)
            .height(46)
            .onClick(() => {
              if (this.current !== null) this.toggleFav(this.current as Track);
            })

            Stack() {
              Image($rawfile('ic/prev.svg'))
                .width(25)
                .height(25)
                .objectFit(ImageFit.Contain)
                .fillColor('#F5F0E6')
            }
            .width(40)
            .height(46)
            .onClick(() => {
              this.prev();
            })

            Stack({ alignContent: Alignment.Center }) {
              Column()
                .width(60)
                .height(60)
                .borderRadius(30)
                .linearGradient({
                  angle: 180,
                  colors: [['#FFFAF0', 0.0], ['#EFE3CE', 1.0]]
                })
              Image(this.playing ? $rawfile('ic/pause.svg') : $rawfile('ic/play.svg'))
                .width(23)
                .height(23)
                .objectFit(ImageFit.Contain)
                .fillColor('#0A0D14')
            }
            .width(60)
            .height(60)
            .onClick(() => {
              this.togglePlay();
            })

            Stack() {
              Image($rawfile('ic/next.svg'))
                .width(25)
                .height(25)
                .objectFit(ImageFit.Contain)
                .fillColor('#F5F0E6')
            }
            .width(40)
            .height(46)
            .onClick(() => {
              this.next(false);
            })

            Stack() {
              Image($rawfile('ic/list.svg'))
                .width(20)
                .height(20)
                .objectFit(ImageFit.Contain)
                .fillColor('#8CF5F0E6')
            }
            .width(36)
            .height(46)
            .onClick(() => {
              this.openQueue();
            })
          }
          .width('100%')
          .justifyContent(FlexAlign.SpaceBetween)
          .alignItems(VerticalAlign.Center)
          .margin({ top: 2 })
        }
        .width('93%')
        .padding({ left: 16, right: 16, top: 12, bottom: 10 })
        .margin({ bottom: 14, top: 4 })
        .borderRadius(30)
        .linearGradient({
          angle: 180,
          colors: [['#17F5F0E6', 0.0], ['#09F5F0E6', 1.0]]
        })
        .border({ width: 1, color: '#22F5F0E6' })
      }
      .width('100%')
      .height('100%')
      .padding({ bottom: this.bottomInset })

      if (this.fxShowPicker) {
        Column() {
          Column({ space: 12 }) {
            Row() {
              Text('歌词主题')
                .fontSize(15)
                .fontWeight(FontWeight.Medium)
                .fontColor('#F5F0E6')
                .fontFamily('serif')
              Blank()
              Text('FOLIA · 8 THEMES')
                .fontSize(9)
                .fontColor('#80F5F0E6')
                .letterSpacing(1.5)
            }
            .width('100%')

            Grid() {
              ForEach(fxThemeOrder(), (t: number) => {
                GridItem() {
                  Column({ space: 4 }) {
                    Text(fxThemeName(t))
                      .fontSize(14)
                      .fontFamily('serif')
                      .fontColor(this.fxTheme === t ? '#FFE7C2' : '#D9F5F0E6')
                    Text(fxThemeEn(t).toUpperCase())
                      .fontSize(8.5)
                      .fontColor(this.fxTheme === t ? '#CCF2C777' : '#66F5F0E6')
                      .letterSpacing(1)
                  }
                  .width('100%')
                  .height(58)
                  .justifyContent(FlexAlign.Center)
                  .borderRadius(14)
                  .backgroundColor(this.fxTheme === t ? '#24F2C777' : '#0FF5F0E6')
                  .border({ width: 1, color: this.fxTheme === t ? '#AAF2C777' : '#22F5F0E6' })
                  .onClick(() => {
                    this.fxTheme = t;
                    this.store.setFxTheme(fxThemeKey(t));
                    this.fxShowPicker = false;
                    this.fxSync();
                  })
                }
              }, (t: number) => String(t))
            }
            .columnsTemplate('1fr 1fr 1fr 1fr')
            .rowsGap(8)
            .columnsGap(8)
            .height(132)
          }
          .width('92%')
          .padding(16)
          .borderRadius(22)
          .backgroundColor('#F20A0E16')
          .border({ width: 1, color: '#26F5F0E6' })
          .onClick(() => {
          })
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
        .backgroundColor('#99000000')
        .onClick(() => {
          this.fxShowPicker = false;
        })
      }
    }
    .width('100%')
    .height('100%')
  }

  /** 播放队列页：打开就把正在播的那首滚到屏幕正中 */
  @Builder
  QueuePage() {
    Column() {
      Row({ space: 8 }) {
        Stack() {
          Image($rawfile('ic/down.svg'))
            .width(22)
            .height(22)
            .objectFit(ImageFit.Contain)
        }
        .width(44)
        .height(44)
        .onClick(() => {
          this.showQueue = false;
        })

        Column({ space: 2 }) {
          Text('播放队列')
            .fontSize(15)
            .fontColor('#17191D')
          Text(String(this.queue.length) + ' 首')
            .fontSize(10)
            .fontColor('#8E8C85')
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)

        Text('清空')
          .fontSize(12)
          .fontColor('#8E8C85')
          .padding({ left: 10, right: 10, top: 8, bottom: 8 })
          .onClick(() => {
            this.player.pause();
            this.queue = [];
            this.current = null;
            this.persistQueue();
          })
      }
      .width('100%')
      .height(56)
      .padding({ left: 4, right: 12 })

      List({ scroller: this.queueScroller }) {
        ForEach(this.queue, (t: Track, i: number) => {
          ListItem() {
            Row({ space: 10 }) {
              Text(String(i + 1))
                .fontSize(10.5)
                .fontColor(this.current !== null && trackKey(this.current) === trackKey(t) ? '#D2482F' : '#B0ABA0')
                .width(22)
                .textAlign(TextAlign.Center)
              // 队列里也带封面：只给歌名太难认，尤其一堆同名翻唱
              this.Cover(t, 40)
              Column({ space: 2 }) {
                Text(t.title)
                  .fontSize(13)
                  .fontColor(this.current !== null && trackKey(this.current) === trackKey(t) ? '#D2482F' : '#17191D')
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .width('100%')
                  .textAlign(TextAlign.Start)
                Text(t.artist)
                  .fontSize(10)
                  .fontColor('#8E8C85')
                  .maxLines(1)
                  .width('100%')
                  .textAlign(TextAlign.Start)
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)
              Text(this.fmt(t.durationMs))
                .fontSize(9.5)
                .fontColor('#8E8C85')
            }
            .width('100%')
            .height(60)
            .padding({ left: 14, right: 14 })
            .backgroundColor(this.current !== null && trackKey(this.current) === trackKey(t) ? '#0C17191D' : '#00000000')
            .onClick(() => {
              /*
               * 队列页是盖在播放页之上的一层，点歌只换歌不收队列的话，
               * 用户看到的还是这份列表——像是「点了没反应」。
               * 这里明确换成这一首，然后把队列收起、直接把播放页翻上来。
               */
              this.playTrack(t, this.queue.slice());
              this.showQueue = false;
              this.showNow = true;
            })
          }
        }, (t: Track, i: number) => trackKey(t) + ':' + String(i))
      }
      .layoutWeight(1)
      .width('100%')
      .scrollBar(BarState.Off)
    }
    .width('100%')
    .height('100%')
    .padding({ bottom: this.bottomInset })
    .backgroundColor('#F4F1EB')
    .gesture(
      PanGesture({ direction: PanDirection.Right, distance: 14 })
        .onActionStart((e: GestureEvent) => {
          this.edgeStartX = e.fingerList.length > 0 ? e.fingerList[0].localX : 9999;
        })
        .onActionEnd((e: GestureEvent) => {
          if (this.edgeStartX < 64 && e.offsetX > 48 && Math.abs(e.offsetY) < 130) {
            this.back();
          }
        })
    )
  }

  @Builder
  TabText(label: string, idx: number) {
    Text(label)
      .fontSize(this.nowTab === idx ? 14 : 12.5)
      .fontWeight(this.nowTab === idx ? FontWeight.Medium : FontWeight.Normal)
      .fontColor(this.nowTab === idx ? '#17191D' : '#8E8C85')
      .padding({ right: 14, top: 6, bottom: 6 })
      .onClick(() => {
        this.nowTab = idx;
      })
  }

  // ---------------------------------------------------------------- 右滑菜单

  @Builder
  MenuDrawer() {
    Stack() {
      // 遮罩
      Column()
        .width('100%')
        .height('100%')
        .backgroundColor('#8C000000')
        .onClick(() => {
          this.showMenu = false;
        })
      Column() {
        Row({ space: 12 }) {
          if (this.current !== null) {
            this.Cover(this.current, 54)
          } else {
            Text('♪')
              .fontSize(20)
              .fontColor('#8E8C85')
              .width(54)
              .height(54)
              .textAlign(TextAlign.Center)
              .borderRadius(14)
              .backgroundColor('#0A17191D')
          }
          Column({ space: 3 }) {
            Text(this.current !== null ? this.current.title : '还没有在放歌')
              .fontSize(13.5)
              .fontColor('#17191D')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
            Text(this.playing ? '正在播放' : (this.current !== null ? '已暂停' : '点下面的入口挑一首'))
              .fontSize(10.5)
              .fontColor('#8E8C85')
          }
          .layoutWeight(1)
          .alignItems(HorizontalAlign.Start)
          Text(this.playing ? '❚❚' : '▶')
            .fontSize(15)
            .fontColor('#D2482F')
            .padding(8)
            .onClick(() => {
              this.togglePlay();
            })
        }
        .width('100%')
        .padding(14)
        .borderRadius(18)
        .backgroundColor('#0A17191D')
        .onClick(() => {
          if (this.current !== null) {
            this.showMenu = false;
            this.showNow = true;
          }
        })

        Column() {
          this.MenuItem('⌕', '搜索', () => {
            this.showMenu = false;
            this.showSearch = true;
          })
          this.MenuItem('♫', '我的歌单', () => {
            this.showMenu = false;
            this.showPlaylists = true;
          })
          this.MenuItem('◷', '最近播放', () => {
            this.showMenu = false;
            this.openLibrary(2);
          })
          this.MenuItem('⇩', '下载与缓存', () => {
            this.showMenu = false;
            this.showSettings = true;
          })
          this.MenuItem('⚙', '设置', () => {
            this.showMenu = false;
            this.showSettings = true;
          })
          this.MenuItem('ⓘ', '关于与更新', () => {
            this.showMenu = false;
            this.showSettings = true;
          })
        }
        .width('100%')
        .borderRadius(18)
        .backgroundColor('#FFFFFF')
        .margin({ top: 14 })

        Blank()

        Text('退出登录')
          .fontSize(12.5)
          .fontColor('#B83227')
          .width('100%')
          .textAlign(TextAlign.Center)
          .padding({ top: 14, bottom: 14 })
          .borderRadius(16)
          .backgroundColor('#14F2657A')
          .onClick(() => {
            this.logout();
          })
      }
      .width('76%')
      .height('100%')
      .padding({ left: 16, right: 16, top: 54, bottom: 20 })
      .backgroundColor('#0D0D13')
      .position({ x: '24%', y: 0 })
      .shadow({ radius: 30, color: '#AA000000' })
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  MenuItem(icon: string, label: string, onTap: () => void) {
    Row({ space: 12 }) {
      Text(icon).fontSize(14).fontColor('#D2482F').width(20).textAlign(TextAlign.Center)
      Text(label).fontSize(13).fontColor('#D5D5DE').layoutWeight(1)
      Text('›').fontSize(14).fontColor('#B0ABA0')
    }
    .width('100%')
    .padding({ left: 14, right: 14, top: 14, bottom: 14 })
    .onClick(() => {
      onTap();
    })
  }

  // ---------------------------------------------------------------- 歌单

  /** 关闭整屏歌单页（三个状态一起收，避免下次打开还停在导入态） */
  closePlaylists(): void {
    this.showPlaylists = false;
    this.showAddTo = false;
    this.showImport = false;
    this.importHint = '';
  }

  /**
   * 歌单页：整屏，和播放队列、歌单详情一个样子。
   * 半屏弹窗里输入框和列表挤在一起，导入还得跟键盘抢地方；整屏之后列表能多露好几行。
   * 收起方式：顶部箭头、往下拖把手、从左右边缘侧滑。
   */
  @Builder
  PlaylistsSheet() {
    Column() {
      /* ---------------- 顶栏 ---------------- */
      Row() {
        Stack() {
          Image($rawfile('ic/down.svg'))
            .width(22)
            .height(22)
            .objectFit(ImageFit.Contain)
        }
        .width(44)
        .height(44)
        .onClick(() => {
          this.closePlaylists();
        })

        Column({ space: 2 }) {
          Text(this.showAddTo ? '加入歌单' : '歌单')
            .fontSize(15)
            .fontWeight(FontWeight.Medium)
            .fontColor('#17191D')
            .width('100%')
            .textAlign(TextAlign.Start)
          Text(this.showAddTo && this.playlistTarget !== null
            ? '当前歌曲：' + this.playlistTarget.title
            : (this.playlists.length === 0 ? '还没有歌单' : this.playlists.length + ' 个歌单'))
            .fontSize(10)
            .fontColor('#8E8C85')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width('100%')
            .textAlign(TextAlign.Start)
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)

        if (!this.showAddTo) {
          // 导入按钮任何时候都在：之前只在某些状态显示，正在放歌就找不到入口
          Text(this.showImport ? '收起导入' : '⤓ 导入')
            .fontSize(12.5)
            .fontColor('#D2482F')
            .padding({ left: 10, right: 10, top: 6, bottom: 6 })
            .onClick(() => {
              this.showImport = !this.showImport;
              this.importHint = '';
            })
        }
      }
      .width('100%')
      .height(58)
      .padding({ left: 4, right: 10 })

      /* ---------------- 拖拽把手：往下拖也能收起 ---------------- */
      Row() {
        Row()
          .width(36)
          .height(4)
          .borderRadius(2)
          .backgroundColor('#2EFFFFFF')
      }
      .width('100%')
      .height(18)
      .justifyContent(FlexAlign.Center)
      .gesture(
        PanGesture({ direction: PanDirection.Vertical, distance: 8 })
          .onActionEnd((e: GestureEvent) => {
            if (e.offsetY > 70) {
              this.closePlaylists();
            }
          })
      )

      /* ---------------- 导入外部歌单 ---------------- */
      if (this.showImport && !this.showAddTo) {
        Row({ space: 8 }) {
          TextInput({ text: this.importUrl, placeholder: '粘贴歌单分享链接' })
            .placeholderColor('#8E8C85')
            .fontColor('#17191D')
            .fontSize(12)
            .height(38)
            .backgroundColor('#1A1A22')
            .borderRadius(10)
            .layoutWeight(1)
            .onChange((v: string) => {
              this.importUrl = v;
            })
          Text(this.importBusy ? '…' : '导入')
            .fontSize(12.5)
            .fontColor('#D2482F')
            .padding({ left: 10, right: 10, top: 8, bottom: 8 })
            .onClick(() => {
              if (!this.importBusy) {
                this.doImport();
              }
            })
        }
        .width('100%')
        .padding({ left: 16, right: 10, bottom: 6 })

        // 成功是静默的（直接进歌单），只有失败才写一行原因
        if (this.importHint.length > 0) {
          Text(this.importHint)
            .fontSize(11)
            .fontColor('#FCA5A5')
            .lineHeight(16)
            .width('100%')
            .padding({ left: 16, right: 16, bottom: 4 })
        }
      }

      /* ---------------- 新建歌单 ---------------- */
      if (!this.showAddTo) {
        Row({ space: 8 }) {
          TextInput({ text: this.newPlName, placeholder: '新歌单名' })
            .placeholderColor('#8E8C85')
            .fontColor('#17191D')
            .fontSize(12)
            .height(38)
            .backgroundColor('#1A1A22')
            .borderRadius(10)
            .layoutWeight(1)
            .onChange((v: string) => {
              this.newPlName = v;
            })
          Text('新建')
            .fontSize(12.5)
            .fontColor('#D2482F')
            .padding({ left: 10, right: 10, top: 8, bottom: 8 })
            .onClick(() => {
              this.createPlaylistFromInput();
            })
        }
        .width('100%')
        .padding({ left: 16, right: 10, top: 2, bottom: 6 })
      }

      /* ---------------- 歌单列表 ---------------- */
      if (this.playlists.length === 0) {
        Column({ space: 4 }) {
          Text('还没有歌单').fontSize(13).fontColor('#9917191D')
          Text('在上面输入名字就能建一个，或点右上角「导入」粘贴分享链接')
            .fontSize(10.5)
            .fontColor('#8E8C85')
            .lineHeight(16)
            .textAlign(TextAlign.Center)
            .padding({ left: 30, right: 30 })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ space: 0 }) {
          ForEach(this.playlists, (p: Playlist) => {
            ListItem() {
              Row({ space: 12 }) {
                this.PlCover(p, 46)
                Column({ space: 2 }) {
                  Text(p.name)
                    .fontSize(13.5)
                    .fontColor('#17191D')
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                    .width('100%')
                    .textAlign(TextAlign.Start)
                  Text(p.trackCount + ' 首' + (p.origin !== undefined && p.origin.length > 0 ? ' · 外部导入' : ''))
                    .fontSize(10.5)
                    .fontColor('#8E8C85')
                    .width('100%')
                    .textAlign(TextAlign.Start)
                }
                .layoutWeight(1)
                .alignItems(HorizontalAlign.Start)

                if (this.showAddTo) {
                  Text('加入')
                    .fontSize(12)
                    .fontColor('#D2482F')
                    .padding({ left: 8, right: 8, top: 6, bottom: 6 })
                } else {
                  Text('›').fontSize(15).fontColor('#B0ABA0')
                }
              }
              .width('100%')
              .height(62)
              .padding({ left: 14, right: 14 })
              .onClick(() => {
                if (this.showAddTo) {
                  this.addToPlaylist(p);
                } else {
                  // 不关列表：详情是叠在列表之上的整屏页，收起后回到「我的歌单」
                  this.openPlaylist(p);
                }
              })
              .gesture(LongPressGesture({ repeat: false, duration: 500 })
                .onAction(() => {
                  if (!this.showAddTo) {
                    this.askPlaylistAction(p);
                  }
                }))
            }
          }, (p: Playlist) => String(p.id))
        }
        .layoutWeight(1)
        .width('100%')
        .scrollBar(BarState.Off)
        .contentStartOffset(2)
      }

      Blank().height(12)
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F4F1EB')
    .gesture(
      PanGesture({ direction: PanDirection.Right, distance: 14 })
        .onActionStart((e: GestureEvent) => {
          this.edgeStartX = e.fingerList.length > 0 ? e.fingerList[0].localX : 9999;
        })
        .onActionEnd((e: GestureEvent) => {
          if (this.edgeStartX < 64 && e.offsetX > 48 && Math.abs(e.offsetY) < 130) {
            this.closePlaylists();
          }
        })
    )
  }

  createPlaylistFromInput(): void {
    const name = this.newPlName.trim();
    if (name.length === 0) {
      promptAction.showToast({ message: '先输入歌单名' });
      return;
    }
    this.api.createPlaylist(name).then((created: Playlist) => {
      this.newPlName = '';
      // 在「加入歌单」里新建，意图就是收进这个新歌单，建完顺手加进去
      if (this.showAddTo && this.playlistTarget !== null) {
        this.putTrackInPlaylist(created.id, this.playlistTarget).then(() => {
          promptAction.showToast({ message: '已加入「' + created.name + '」' });
          this.showAddTo = false;
          this.showPlaylists = false;
          this.loadPlaylists();
        }).catch((e: Error) => {
          promptAction.showToast({ message: e.message });
        });
      } else {
        this.loadPlaylists();
      }
    }).catch((e: Error) => {
      promptAction.showToast({ message: e.message });
    });
  }

  // ---------------------------------------------------------------- 歌单详情

  /**
   * 歌单详情：整屏，不是半屏弹窗。
   * 只留一个向下箭头，收起方式和队列一致——箭头 / 下拉把手 / 边缘侧滑。
   */
  @Builder
  PlaylistDetailSheet() {
    Column() {
      /* ---------------- 顶栏 ---------------- */
      Row() {
        Stack() {
          Image($rawfile('ic/down.svg'))
            .width(22)
            .height(22)
            .objectFit(ImageFit.Contain)
        }
        .width(44)
        .height(44)
        .onClick(() => {
          this.plDetail = null;
        })

        Column({ space: 2 }) {
          Text(this.plDetail !== null ? this.plDetail.name : '')
            .fontSize(15)
            .fontWeight(FontWeight.Medium)
            .fontColor('#17191D')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width('100%')
            .textAlign(TextAlign.Start)
          Text(this.plTracks.length + ' 首' +
            (this.plDetail !== null && this.plDetail.origin !== undefined &&
              this.plDetail.origin.length > 0 ? ' · 外部导入' : ''))
            .fontSize(10)
            .fontColor('#8E8C85')
            .width('100%')
            .textAlign(TextAlign.Start)
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)

        // 歌单内搜索入口：只搜这个歌单，不动全局搜索。
        // 做成 44×44 的圆形按钮——之前是一个细字符，点起来太吃力
        Stack() {
          Image($rawfile('ic/search.svg'))
            .width(19)
            .height(19)
            .objectFit(ImageFit.Contain)
            .fillColor('#E6FFFFFF')
        }
        .width(40)
        .height(40)
        .borderRadius(20)
        .backgroundColor('#1017191D')
        .margin({ left: 4, right: 6 })
        .onClick(() => {
          this.plQuery = '';
          this.plSearch = true;
        })

        if (this.plTracks.length > 0) {
          // 8 位色是 #AARRGGBB（alpha 在前），写成 #RRGGBBAA 会被当成
          // alpha=0xC4 + 色值 #B5FD1F，渲染成一块荧光黄绿
          Text('▶ 全部')
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor('#D2482F')
            .height(34)
            .padding({ left: 13, right: 13 })
            .borderRadius(17)
            .backgroundColor('#2EC4B5FD')
            .onClick(() => {
              this.playFromPlaylist(this.plTracks[0], this.plTracks);
            })
        }
      }
      .width('100%')
      .height(58)
      .padding({ left: 4, right: 10 })

      /* ---------------- 拖拽把手 ---------------- */
      Row() {
        Row()
          .width(36)
          .height(4)
          .borderRadius(2)
          .backgroundColor('#2EFFFFFF')
      }
      .width('100%')
      .height(16)
      .justifyContent(FlexAlign.Center)
      .gesture(
        PanGesture({ direction: PanDirection.Vertical, distance: 8 })
          .onActionEnd((e: GestureEvent) => {
            if (e.offsetY > 70) {
              this.plDetail = null;
            }
          })
      )

      /* ---------------- 曲目 ---------------- */
      if (this.plLoading) {
        Column() {
          LoadingProgress().width(24).height(24).color('#D2482F')
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.plTracks.length === 0) {
        Column() {
          Text('这个歌单还没有歌').fontSize(13).fontColor('#8E8C85')
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ scroller: this.plScroller }) {
          ForEach(this.plTracks, (t: Track, i: number) => {
            ListItem() {
              Row({ space: 10 }) {
                if (this.current !== null && trackKey(this.current) === trackKey(t)) {
                  // 正在播的这首用两道竖条代替序号，扫一眼就知道放到哪
                  Text('▮▮')
                    .fontSize(10)
                    .fontColor('#D2482F')
                    .width(26)
                    .textAlign(TextAlign.Center)
                } else {
                  Text(String(i + 1))
                    .fontSize(10.5)
                    .fontColor('#B0ABA0')
                    .width(26)
                    .textAlign(TextAlign.Center)
                }
                this.Cover(t, 40)
                Column({ space: 2 }) {
                  Text(t.title)
                    .fontSize(13.5)
                    .fontColor(this.current !== null && trackKey(this.current) === trackKey(t) ? '#D2482F' : '#17191D')
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                    .width('100%')
                    .textAlign(TextAlign.Start)
                  Text(t.artist)
                    .fontSize(10)
                    .fontColor('#8E8C85')
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                    .width('100%')
                    .textAlign(TextAlign.Start)
                }
                .layoutWeight(1)
                .alignItems(HorizontalAlign.Start)
                Text(this.fmt(t.durationMs))
                  .fontSize(9.5)
                  .fontColor('#8E8C85')
              }
              .width('100%')
              .height(56)
              .padding({ left: 10, right: 14 })
              .onClick(() => {
                // 歌单里点一首就直接放，并直接进播放页
                this.playFromPlaylist(t, this.plTracks);
              })
            }
          }, (t: Track) => trackKey(t))
        }
        .layoutWeight(1)
        .width('100%')
        .scrollBar(BarState.Off)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F4F1EB')
    .gesture(
      PanGesture({ direction: PanDirection.Right, distance: 14 })
        .onActionStart((e: GestureEvent) => {
          this.edgeStartX = e.fingerList.length > 0 ? e.fingerList[0].localX : 9999;
        })
        .onActionEnd((e: GestureEvent) => {
          if (this.edgeStartX < 64 && e.offsetX > 48 && Math.abs(e.offsetY) < 130) {
            this.plDetail = null;
          }
        })
    )
  }

  /** 歌单内搜索：只过滤当前歌单，不发请求，断网也能用 */
  plSearchResults(): Track[] {
    const key = this.plQuery.trim().toLowerCase();
    const out: Track[] = [];
    if (key.length === 0) return out;
    for (let i = 0; i < this.plTracks.length; i++) {
      const t = this.plTracks[i];
      const album = t.album === undefined ? '' : t.album;
      if (t.title.toLowerCase().indexOf(key) >= 0 ||
        t.artist.toLowerCase().indexOf(key) >= 0 ||
        album.toLowerCase().indexOf(key) >= 0) {
        out.push(t);
      }
    }
    return out;
  }

  /**
   * 歌单内搜索整屏页。
   * 点结果和首页搜在线歌一样：插播进现有队列（播完接回原来那首）并打开播放页。
   */
  @Builder
  PlaylistSearchPage() {
    Column() {
      Row() {
        Stack() {
          Image($rawfile('ic/down.svg'))
            .width(22)
            .height(22)
            .objectFit(ImageFit.Contain)
        }
        .width(44)
        .height(44)
        .onClick(() => {
          this.plSearch = false;
        })

        Column({ space: 2 }) {
          Text('搜索')
            .fontSize(15)
            .fontWeight(FontWeight.Medium)
            .fontColor('#17191D')
            .width('100%')
            .textAlign(TextAlign.Start)
          Text('歌单 · ' + (this.plDetail !== null ? this.plDetail.name : ''))
            .fontSize(10)
            .fontColor('#8E8C85')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width('100%')
            .textAlign(TextAlign.Start)
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)
      }
      .width('100%')
      .height(58)
      .padding({ left: 4, right: 12 })

      Row({ space: 6 }) {
        Image($rawfile('ic/search.svg'))
          .width(16)
          .height(16)
          .objectFit(ImageFit.Contain)
          .fillColor('#8E8C85')
          .margin({ left: 2 })
        TextInput({ text: this.plQuery, placeholder: '歌名、歌手、专辑' })
          .placeholderColor('#8E8C85')
          .fontColor('#17191D')
          .fontSize(13.5)
          .backgroundColor('#00000000')
          .padding(0)
          .layoutWeight(1)
          .defaultFocus(true)
          .onChange((v: string) => {
            this.plQuery = v;
          })
        if (this.plQuery.length > 0) {
          Text('×')
            .fontSize(15)
            .fontColor('#8E8C85')
            .padding(4)
            .onClick(() => {
              this.plQuery = '';
            })
        }
      }
      .width('100%')
      .height(44)
      .padding({ left: 14, right: 12 })
      .margin({ left: 14, right: 14, top: 2 })
      .borderRadius(22)
      .backgroundColor('#0FFFFFFF')

      if (this.plQuery.trim().length === 0) {
        Column() {
          Text('输入关键词，只搜这个歌单里的 ' + this.plTracks.length + ' 首')
            .fontSize(12.5)
            .fontColor('#8E8C85')
            .textAlign(TextAlign.Center)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.plSearchResults().length === 0) {
        Column() {
          Text('这个歌单里没有匹配的歌')
            .fontSize(12.5)
            .fontColor('#8E8C85')
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        Text(this.plSearchResults().length + ' 首匹配')
          .fontSize(10.5)
          .fontColor('#8E8C85')
          .width('100%')
          .padding({ left: 22, top: 10, bottom: 4 })
          .textAlign(TextAlign.Start)
        List() {
          ForEach(this.plSearchResults(), (t: Track, i: number) => {
            ListItem() {
              Row({ space: 10 }) {
                if (this.current !== null && trackKey(this.current) === trackKey(t)) {
                  Text('▮▮')
                    .fontSize(10)
                    .fontColor('#D2482F')
                    .width(26)
                    .textAlign(TextAlign.Center)
                } else {
                  Text(String(i + 1))
                    .fontSize(10.5)
                    .fontColor('#B0ABA0')
                    .width(26)
                    .textAlign(TextAlign.Center)
                }
                this.Cover(t, 40)
                Column({ space: 2 }) {
                  Text(t.title)
                    .fontSize(13.5)
                    .fontColor(this.current !== null && trackKey(this.current) === trackKey(t) ? '#D2482F' : '#17191D')
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                    .width('100%')
                    .textAlign(TextAlign.Start)
                  Text(t.artist)
                    .fontSize(10)
                    .fontColor('#8E8C85')
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                    .width('100%')
                    .textAlign(TextAlign.Start)
                }
                .layoutWeight(1)
                .alignItems(HorizontalAlign.Start)
                Text(this.fmt(t.durationMs))
                  .fontSize(9.5)
                  .fontColor('#8E8C85')
              }
              .width('100%')
              .height(56)
              .padding({ left: 10, right: 14 })
              .onClick(() => {
                // 和首页搜在线歌完全一致：插播进现有队列（播完接回原来那首），
                // 不新起队列；playInsert 内部会打开播放页。
                // 歌单这几层浮层叠在播放页之上，得先全收起来，否则播放页被盖住。
                this.playInsert(t);
                this.plSearch = false;
                this.plQuery = '';
                this.plDetail = null;
                this.closePlaylists();
              })
            }
          }, (t: Track) => trackKey(t))
        }
        .layoutWeight(1)
        .width('100%')
        .scrollBar(BarState.Off)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F4F1EB')
  }

  // ---------------------------------------------------------------- 设置

  @Builder
  SettingsPage() {
    Column() {
      Row() {
        Text('‹')
          .fontSize(24)
          .fontColor('#17191D')
          .padding({ left: 12, right: 12 })
          .onClick(() => {
            this.showSettings = false;
          })
        Text('设置')
          .fontSize(18)
          .fontWeight(FontWeight.Medium)
          .fontColor('#17191D')
          .layoutWeight(1)
        Text('GY Music')
          .fontSize(11)
          .fontColor('#8E8C85')
          .padding({ right: 16 })
      }
      .width('100%')
      .height(52)

      Scroll() {
        Column({ space: 12 }) {
          // 版本
          Column({ space: 4 }) {
            Row({ space: 12 }) {
              Text('GY')
                .fontSize(16)
                .fontWeight(FontWeight.Bold)
                .fontColor(Color.White)
                .width(42)
                .height(42)
                .textAlign(TextAlign.Center)
                .borderRadius(21)
                .linearGradient({ angle: 135, colors: [['#B33A23', 0.0], ['#3B2E6E', 1.0]] })
              Column({ space: 3 }) {
                Text('GY Music').fontSize(15).fontColor('#17191D').fontWeight(FontWeight.Medium)
                Text('版本 ' + APP_VERSION).fontSize(11).fontColor('#8E8C85')
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)
              Text(this.checkingUpdate ? '检查中…' : '检查更新')
                .fontSize(11.5)
                .fontColor('#D2482F')
                .onClick(() => {
                  if (!this.checkingUpdate) this.checkUpdateNow();
                })
            }
            .width('100%')
            if (this.updateTip.length > 0) {
              Text(this.updateTip)
                .fontSize(11)
                .fontColor(this.updateHas ? '#9A5B14' : '#8E8C85')
                .width('100%')
                .padding({ top: 4 })
            }
            if (this.updateHas && this.updateNotes.length > 0) {
              Text(this.updateNotes)
                .fontSize(11)
                .fontColor('#D2482F')
                .lineHeight(17)
                .width('100%')
            }
          }
          .width('100%')
          .padding(16)
          .borderRadius(18)
          .backgroundColor('#FFFFFF')

          // 连接
          this.SettingsCard('连接', [
            '账号：' + (this.api.user.length > 0 ? this.api.user : '—'),
            '状态：' + (this.offline ? '离线（用缓存）' : '在线')
          ])

          // 歌单：和「我的」页同一组入口，从设置里也能直接进
          Column() {
            Text('歌单').fontSize(12).fontColor('#8E8C85').width('100%').padding({ bottom: 4 })
            Row({ space: 12 }) {
              Text('♫').fontSize(15).fontColor('#D2482F').width(22).textAlign(TextAlign.Center)
              Column({ space: 2 }) {
                Text('我的歌单').fontSize(13).fontColor('#17191D')
                  .width('100%').textAlign(TextAlign.Start)
                Text('查看、播放、新建歌单').fontSize(10).fontColor('#8E8C85')
                  .width('100%').textAlign(TextAlign.Start)
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)
              Text('›').fontSize(15).fontColor('#B0ABA0')
            }
            .width('100%')
            .padding({ top: 10, bottom: 10 })
            .onClick(() => {
              this.showSettings = false;
              this.showPlaylists = true;
            })

            Row().width('100%').height(1).backgroundColor('#0B17191D')

            Row({ space: 12 }) {
              Text('⤓').fontSize(15).fontColor('#D2482F').width(22).textAlign(TextAlign.Center)
              Column({ space: 2 }) {
                Text('导入外部歌单').fontSize(13).fontColor('#17191D')
                  .width('100%').textAlign(TextAlign.Start)
                Text('QQ / 酷狗 / 酷我 / 网易云的分享链接').fontSize(10).fontColor('#8E8C85')
                  .width('100%').textAlign(TextAlign.Start)
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)
              Text('›').fontSize(15).fontColor('#B0ABA0')
            }
            .width('100%')
            .padding({ top: 10, bottom: 10 })
            .onClick(() => {
              this.showSettings = false;
              this.showPlaylists = true;
              this.showImport = true;
            })
          }
          .width('100%')
          .padding(16)
          .borderRadius(18)
          .backgroundColor('#FFFFFF')
          .alignItems(HorizontalAlign.Start)

          // 音质
          Column({ space: 8 }) {
            Text('在线音质').fontSize(12).fontColor('#8E8C85').width('100%')
            Row({ space: 6 }) {
              ForEach(QUALITIES, (q: string, i: number) => {
                Text(q)
                  .fontSize(11)
                  .fontColor(this.qualityIndex() === i ? '#FFFFFF' : '#5E5B54')
                  .backgroundColor(this.qualityIndex() === i ? '#D2482F' : '#0D17191D')
                  .borderRadius(16)
                  .padding({ left: 10, right: 10, top: 6, bottom: 6 })
                  .onClick(() => {
                    this.setQuality(i);
                  })
              }, (q: string, i: number) => q)
            }
            .width('100%')
            Text('播放页信息条上的音质，是按文件体积算出来的实际档位')
              .fontSize(9.5)
              .fontColor('#8E8C85')
              .width('100%')
          }
          .width('100%')
          .padding(16)
          .borderRadius(18)
          .backgroundColor('#FFFFFF')
          .alignItems(HorizontalAlign.Start)

          // 缓存
          Column({ space: 6 }) {
            Text('缓存与下载').fontSize(12).fontColor('#8E8C85').width('100%')
            Row() {
              Column({ space: 3 }) {
                Text('界面数据快照').fontSize(13).fontColor('#17191D')
                Text(this.snapCount + ' 份 · ' + fmtSize(this.snapBytes) + '（清缓存时保留）')
                  .fontSize(10)
                  .fontColor('#8E8C85')
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)
              Text('清理')
                .fontSize(11)
                .fontColor('#8E8C85')
                .onClick(() => {
                  this.cache.clearSnapshots();
                  this.refreshCacheStats();
                  promptAction.showToast({ message: '快照已清理，下次联网会重建' });
                })
            }
            .width('100%')
            .padding({ top: 10, bottom: 10 })

            Row() {
              Column({ space: 3 }) {
                Text('音频缓存').fontSize(13).fontColor('#17191D')
                Text(fmtSize(this.audioBytes) + '（断网可播）')
                  .fontSize(10)
                  .fontColor('#8E8C85')
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)
              Text('清空')
                .fontSize(11)
                .fontColor('#B83227')
                .onClick(() => {
                  this.cache.clearAudio();
                  this.refreshCacheStats();
                  promptAction.showToast({ message: '音频缓存已清空' });
                })
            }
            .width('100%')
            .padding({ top: 10, bottom: 10 })

            Text('清理更新包与临时文件')
              .fontSize(12)
              .fontColor('#5E5B54')
              .width('100%')
              .padding({ top: 8 })
              .onClick(() => {
                promptAction.showToast({ message: '鸿蒙端更新走应用市场或本地安装包，没有临时包需要清理' });
              })
          }
          .width('100%')
          .padding(16)
          .borderRadius(18)
          .backgroundColor('#FFFFFF')
          .alignItems(HorizontalAlign.Start)

          // 更新内容
          Column({ space: 10 }) {
            Row() {
              Text('更新内容').fontSize(12).fontColor('#8E8C85')
              Blank()
              if (this.clHistory.length > 1) {
                Text(this.logOpen ? '收起' : '全部 ' + this.clHistory.length + ' 个版本')
                  .fontSize(11)
                  .fontColor('#8E8C85')
                  .onClick(() => {
                    this.logOpen = !this.logOpen;
                  })
              }
            }
            .width('100%')
            ForEach(this.logOpen ? this.clHistory : this.clHistory.slice(0, 1), (c: ChangelogEntry) => {
              Column({ space: 4 }) {
                Row({ space: 8 }) {
                  Text('v' + c.version).fontSize(12).fontColor('#D2482F')
                  Text(c.title).fontSize(12).fontColor('#17191D').layoutWeight(1)
                  Text(c.date).fontSize(9.5).fontColor('#8E8C85')
                }
                .width('100%')
                ForEach(c.notes, (n: string) => {
                  Row({ space: 6 }) {
                    Text('·').fontSize(11).fontColor('#D2482F')
                    Text(n).fontSize(11).fontColor('#8E8C85').layoutWeight(1).lineHeight(16)
                  }
                  .width('100%')
                }, (n: string, i: number) => String(i))
              }
              .width('100%')
              .alignItems(HorizontalAlign.Start)
              .padding({ top: 6, bottom: 6 })
            }, (c: ChangelogEntry) => c.version)
          }
          .width('100%')
          .padding(16)
          .borderRadius(18)
          .backgroundColor('#FFFFFF')
          .alignItems(HorizontalAlign.Start)

          Text('退出登录')
            .fontSize(12.5)
            .fontColor('#B83227')
            .width('100%')
            .textAlign(TextAlign.Center)
            .padding({ top: 14, bottom: 14 })
            .borderRadius(16)
            .backgroundColor('#14F2657A')
            .onClick(() => {
              this.logout();
            })

          Text('GY Music · 自托管音乐库\n版本 ' + APP_VERSION)
            .fontSize(10)
            .fontColor('#3C3C48')
            .width('100%')
            .textAlign(TextAlign.Center)
            .padding({ top: 8, bottom: 30 })
        }
        .width('100%')
        .padding({ left: 16, right: 16 })
      }
      .layoutWeight(1)
      .scrollBar(BarState.Off)
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F4F1EB')
    .gesture(
      PanGesture({ direction: PanDirection.Right, distance: 14 })
        .onActionStart((e: GestureEvent) => {
          this.edgeStartX = e.fingerList.length > 0 ? e.fingerList[0].localX : 9999;
        })
        .onActionEnd((e: GestureEvent) => {
          if (this.edgeStartX < 64 && e.offsetX > 48 && Math.abs(e.offsetY) < 130) {
            this.back();
          }
        })
    )
  }

  @Builder
  SettingsCard(title: string, lines: string[]) {
    Column({ space: 6 }) {
      Text(title).fontSize(12).fontColor('#8E8C85').width('100%')
      ForEach(lines, (l: string) => {
        Text(l)
          .fontSize(11.5)
          .fontColor('#5E5B54')
          .width('100%')
          .maxLines(2)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
      }, (l: string, i: number) => String(i))
    }
    .width('100%')
    .padding(16)
    .borderRadius(18)
    .backgroundColor('#FFFFFF')
    .alignItems(HorizontalAlign.Start)
  }

  qualityIndex(): number {
    const q = this.onlineQuality;
    if (q === '128k') return 1;
    if (q === '320k') return 2;
    if (q === 'flac') return 3;
    if (q === 'flac24bit') return 4;
    // 没设过 = 自动；别让四个按钮全灰着，看着像坏了
    return 0;
  }

  setQuality(i: number): void {
    const vals: string[] = QUALITY_VALS;
    this.onlineQuality = vals[i];
    this.store.setOnlineQuality(vals[i]);
    this.syncPref();
    // 队列里那些带着旧码率的条目也一起改掉，否则往下播还是旧的一档
    for (let k = 0; k < this.queue.length; k++) {
      this.prefQualityOf(this.queue[k]);
    }
    promptAction.showToast({
      message: '在线音质：' + QUALITIES[i] + '（' + QUALITY_HINTS[i] + '）'
    });
    /*
     * 正在放的这首也当场换档：不换的话要等下一首才听得出差别，
     * 用户会当成「开关没生效」。从当前位置接着放，不打断听感。
     */
    const t = this.current;
    if (t === null || !online(t)) return;
    const pos = this.posMs;
    this.prefQualityOf(t);
    try {
      const url = this.api.streamUrl(t);
      this.player.play(url, t.title, t.artist, trackKey(t), pos, this.coverOf(t), t.album).then(() => {
        this.nowQuality = this.qualityTextOf(t);
        this.loadNowInfo(t);
      }).catch(() => {});
    } catch (e) {
      // 换档失败就继续放原来那条流，不动播放状态
    }
  }

  // ---------------------------------------------------------------- 改名

  /** 改名面板：居中的小卡片，和系统弹窗的层级保持一致 */
  @Builder
  RenameSheet() {
    Column({ space: 12 }) {
      Text('修改歌单名')
        .fontSize(15)
        .fontWeight(FontWeight.Medium)
        .fontColor('#17191D')
        .width('100%')
        .textAlign(TextAlign.Start)
      TextInput({ text: this.renameText, placeholder: '歌单名' })
        .fontSize(13)
        .fontColor('#17191D')
        .placeholderColor('#8E8C85')
        .backgroundColor('#0C17191D')
        .borderRadius(12)
        .maxLength(40)
        .onChange((v: string) => {
          this.renameText = v;
        })
      Text('最多 40 个字，重名会提示')
        .fontSize(10)
        .fontColor('#8E8C85')
        .width('100%')
        .textAlign(TextAlign.Start)
      Row({ space: 10 }) {
        Text('取消')
          .fontSize(13)
          .fontColor('#8E8C85')
          .layoutWeight(1)
          .height(38)
          .textAlign(TextAlign.Center)
          .borderRadius(19)
          .backgroundColor('#0C17191D')
          .onClick(() => {
            this.renameTarget = null;
          })
        Text('保存')
          .fontSize(13)
          .fontColor(this.renameText.trim().length > 0 ? '#FFFFFF' : '#8E8C85')
          .layoutWeight(1)
          .height(38)
          .textAlign(TextAlign.Center)
          .borderRadius(19)
          .backgroundColor(this.renameText.trim().length > 0 ? '#B33A23' : '#22FFFFFF')
          .onClick(() => {
            this.submitRename();
          })
      }
      .width('100%')
      .padding({ top: 2 })
    }
    .width('86%')
    .padding(18)
    .backgroundColor('#16161E')
    .borderRadius(20)
  }

  // ---------------------------------------------------------------- 睡眠

  @Builder
  SleepSheet() {
    Column({ space: 6 }) {
      Text('睡眠定时').fontSize(15).fontWeight(FontWeight.Medium).fontColor('#17191D')
        .width('100%').padding({ bottom: 6 })
      Row({ space: 10 }) {
        ForEach([15, 30, 60, 90], (m: number) => {
          Text(m + ' 分钟')
            .fontSize(12)
            .fontColor('#5E5B54')
            .backgroundColor('#0C17191D')
            .borderRadius(16)
            .padding({ left: 12, right: 12, top: 8, bottom: 8 })
            .onClick(() => {
              this.setSleep(m, false);
            })
        }, (m: number) => String(m))
      }
      .width('100%')
      Text('播完当前这首')
        .fontSize(12)
        .fontColor('#5E5B54')
        .width('100%')
        .textAlign(TextAlign.Center)
        .padding({ top: 10, bottom: 10 })
        .onClick(() => {
          this.setSleep(0, true);
        })
      Text('关闭定时')
        .fontSize(12)
        .fontColor('#8E8C85')
        .width('100%')
        .textAlign(TextAlign.Center)
        .padding({ top: 6, bottom: 6 })
        .onClick(() => {
          this.setSleep(0, false);
        })
    }
    .width('100%')
    .padding(20)
    .backgroundColor('#FFFFFF')
    .borderRadius({ topLeft: 24, topRight: 24 })
  }

  // ---------------------------------------------------------------- 登录

  @Builder
  ConnectPanel() {
    Column({ space: 14 }) {
      Text('GY').fontSize(30).fontWeight(FontWeight.Bold).fontColor(Color.White)
        .width(74).height(74).textAlign(TextAlign.Center).borderRadius(37)
        .linearGradient({ angle: 135, colors: [['#B33A23', 0.0], ['#3B2E6E', 1.0]] })
      Text('GY Music').fontSize(22).fontWeight(FontWeight.Medium).fontColor('#17191D')
      Text('连上你自己的音乐库').fontSize(11.5).fontColor('#8E8C85')

      Column({ space: 10 }) {
        TextInput({ text: this.userInput, placeholder: '用户名' })
          .placeholderColor('#8E8C85')
          .fontColor('#17191D')
          .fontSize(13)
          .backgroundColor('#0A17191D')
          .borderRadius(14)
          .padding(14)
          .onChange((v: string) => {
            this.userInput = v;
          })
        TextInput({ text: this.passInput, placeholder: '密码' })
          .type(InputType.Password)
          .placeholderColor('#8E8C85')
          .fontColor('#17191D')
          .fontSize(13)
          .backgroundColor('#0A17191D')
          .borderRadius(14)
          .padding(14)
          .onChange((v: string) => {
            this.passInput = v;
          })
      }
      .width('100%')
      .padding({ top: 10 })

      Text(this.busy ? '连接中…' : '连接')
        .fontSize(14)
        .fontColor('#FFFFFF')
        .width('100%')
        .textAlign(TextAlign.Center)
        .padding({ top: 14, bottom: 14 })
        .borderRadius(16)
        .backgroundColor(this.busy ? '#C9634E' : '#D2482F')
        .onClick(() => {
          if (!this.busy) this.connect();
        })

      if (this.msg.length > 0) {
        Text(this.msg)
          .fontSize(11.5)
          .fontColor('#9A5B14')
          .width('100%')
          .textAlign(TextAlign.Center)
      }
      Text('多个地址用英文逗号分隔，会自动选最快的一条')
        .fontSize(10)
        .fontColor('#B0ABA0')
        .textAlign(TextAlign.Center)
        .width('100%')
    }
    .width('100%')
    .height('100%')
    .padding({ left: 28, right: 28 })
    .justifyContent(FlexAlign.Center)
  }

  // ================================================================ 顶层

  build() {
    Stack() {
      if (!this.connected) {
        this.ConnectPanel()
      } else {
        Stack() {
          Column() {
            if (this.page === 'home') {
              this.HomePage()
            } else if (this.page === 'library') {
              this.LibraryPage()
            } else {
              this.MinePage()
            }
            this.Dock()
          }
          .width('100%')
          .height('100%')

        }
        .width('100%')
        .height('100%')

        if (this.showSearch) {
          this.SearchPage()
        }
        if (this.showDetail) {
          this.DetailPage()
        }
        if (this.showNow) {
          this.NowPage()
        }
        if (this.showQueue) {
          this.QueuePage()
        }
        if (this.showSettings) {
          this.SettingsPage()
        }
        if (this.showPlaylists || this.showAddTo) {
          this.PlaylistsSheet()
        }
        if (this.plDetail !== null) {
          this.PlaylistDetailSheet()
        }
        if (this.plSearch) {
          this.PlaylistSearchPage()
        }
        if (this.showMenu) {
          this.MenuDrawer()
        }

        if (this.renameTarget !== null) {
          Column() {
            Blank().layoutWeight(1).onClick(() => {
              this.renameTarget = null;
            })
            this.RenameSheet()
            Blank().layoutWeight(1).onClick(() => {
              this.renameTarget = null;
            })
          }
          .width('100%')
          .height('100%')
          .backgroundColor('#99000000')
        }

      }

      if (this.showSleep) {
        Column() {
          Blank().layoutWeight(1)
          this.SleepSheet()
          Blank().layoutWeight(1)
        }
        .width('100%')
        .height('100%')
        .backgroundColor('#99000000')
        .onClick(() => {
          this.showSleep = false;
        })
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#F4F1EB')
  }
}
