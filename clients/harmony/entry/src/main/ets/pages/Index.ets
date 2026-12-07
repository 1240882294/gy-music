import { common } from '@kit.AbilityKit';
import { promptAction } from '@kit.ArkUI';
import { Api, Track, LyricLine, ChangelogEntry, UpdateInfo } from '../common/Api';
import { Player } from '../common/Player';
import { Store } from '../common/Store';

const SPEEDS: number[] = [1, 1.25, 1.5, 2, 0.75];

const APP_VERSION: string = '0.9.0';

// 服务端拿不到更新历史时用这份兜底：至少让用户知道这一版改了什么
const LOCAL_CHANGELOG: ChangelogEntry[] = [
  {
    version: '0.9.0',
    date: '2026-12-07',
    title: '设置中心与应用内更新',
    notes: [
      '新增设置页：版本号、服务器、更新内容一屏可见',
      '应用内检查更新，发现新版本直接给出下载入口',
      '网页 / 桌面 / 手机三端共用同一份更新历史',
      '修复手机端当前版本误显示为服务端版本的问题'
    ]
  }
];

/**
 * GY Music · 鸿蒙端
 *
 * 与 Web / Android 共用同一套服务端接口，界面按鸿蒙的设计习惯重画：
 * 底部三个入口、全屏播放页、歌词与队列双页签。
 * 播放页是整页跳转，不是弹窗——这样进度条、歌词、队列才有足够空间。
 */
@Entry
@Component
struct Index {
  // ---------------- 连接与数据 ----------------
  @State connected: boolean = false;
  @State tracks: Track[] = [];
  @State daily: Track[] = [];
  @State favorites: Track[] = [];
  @State history: Track[] = [];
  @State favIds: number[] = [];
  @State busy: boolean = false;
  @State msg: string = '';

  @State serverInput: string = '';
  @State userInput: string = 'admin';
  @State passInput: string = '';

  // ---------------- 页面 ----------------
  @State page: string = 'home';        // home | search | mine
  @State showNow: boolean = false;     // 全屏播放页
  @State nowTab: number = 0;           // 0 歌词 1 队列

  // ---------------- 播放 ----------------
  @State queue: Track[] = [];
  @State current: Track | null = null;
  @State playing: boolean = false;
  @State posMs: number = 0;
  @State durMs: number = 0;
  @State dragging: boolean = false;
  @State dragMs: number = 0;
  @State lyrics: LyricLine[] = [];
  @State activeLyric: number = -1;
  @State lyricOffset: number = 0;
  @State shuffle: boolean = false;
  @State repeatMode: number = 0;       // 0 列表 / 1 单曲 / 2 关
  @State radio: boolean = true;
  @State speedIdx: number = 0;
  @State extending: boolean = false;

  // ---------------- 睡眠定时 ----------------
  @State sleepUntil: number = 0;
  @State sleepTrack: boolean = false;
  @State sleepLabel: string = '';
  @State showSleep: boolean = false;

  // ---------------- 搜索 ----------------
  @State query: string = '';
  @State results: Track[] = [];
  @State searching: boolean = false;
  @State searchHist: string[] = [];
  @State mineTab: number = 0;          // 0 喜欢 1 最近 2 推荐

  // ---------------- 设置与更新 ----------------
  @State showSettings: boolean = false;
  @State clHistory: ChangelogEntry[] = LOCAL_CHANGELOG;
  @State checkingUpdate: boolean = false;
  @State updateHas: boolean = false;
  @State updateTip: string = '尚未检查';
  @State updateNotes: string = '';

  private api: Api = new Api();
  private player: Player = new Player();
  private store: Store = new Store();
  private lyricScroller: Scroller = new Scroller();
  private searchTimer: number = -1;
  private sleepTimer: number = -1;
  private dailySeq: number = 0;

  aboutToAppear(): void {
    const ctx = getContext(this) as common.UIAbilityContext;
    this.api.init(ctx).then(() => {
      this.store.init(ctx).then(() => {
        this.lyricOffset = this.store.lyricOffset;
        this.searchHist = this.store.searchHistory();
      });
      this.player.onPlayingChange = (p: boolean) => {
        this.playing = p;
      };
      this.player.onFinish = () => {
        this.onEnded();
      };
      this.player.onProgress = (pos: number, dur: number) => {
        if (!this.dragging) {
          this.posMs = pos;
        }
        this.durMs = dur;
        this.syncLyric(pos);
      };
      this.player.init(ctx).then(() => {
        if (this.api.token.length > 0 && this.api.base.length > 0) {
          this.connected = true;
          this.loadAll();
        }
      });
    });
    this.startSleepTick();
  }

  aboutToDisappear(): void {
    if (this.searchTimer >= 0) clearTimeout(this.searchTimer);
    if (this.sleepTimer >= 0) clearInterval(this.sleepTimer);
    this.player.stop();
  }

  // ================================================================ 数据

  async loadAll(): Promise<void> {
    this.busy = true;
    try {
      const all = await this.api.tracks(500);
      this.tracks = all;
      const daily = await this.api.daily(30);
      this.daily = daily;
      const favs = await this.api.favorites(500);
      this.favorites = favs;
      const ids = await this.api.favoriteIds();
      this.favIds = ids;
      const hist = await this.api.history(60);
      this.history = hist;
      this.msg = '';
    } catch (e) {
      this.msg = (e as Error).message;
    } finally {
      this.busy = false;
    }
  }

  async connect(): Promise<void> {
    if (this.serverInput.trim().length === 0) {
      this.msg = '请填写服务器地址';
      return;
    }
    this.busy = true;
    this.msg = '探测中…';
    try {
      const list: string[] = this.serverInput.split(',');
      const best = await this.api.pick(list);
      await this.api.saveServer(best);
      this.msg = '登录中…';
      await this.api.login(this.userInput, this.passInput);
      this.connected = true;
      this.msg = '';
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
    this.current = null;
    this.queue = [];
    this.page = 'home';
    this.showNow = false;
  }

  // ================================================================ 播放

  async playTrack(t: Track, list: Track[]): Promise<void> {
    if (list.length > 0) {
      this.queue = list.slice();
    } else if (this.queue.length === 0) {
      this.queue = this.tracks.slice();
    }
    this.current = t;
    this.playing = true;
    this.posMs = 0;
    this.durMs = t.durationMs;
    this.activeLyric = -1;
    this.lyrics = [];
    this.loadLyrics(t.id);
    try {
      await this.player.play(this.api.streamUrl(t.id), t.title, t.artist, String(t.id));
      this.api.reportPlay(t.id).then(() => {
        this.api.history(60).then((h: Track[]) => {
          this.history = h;
        });
      }).catch(() => {});
    } catch (e) {
      promptAction.showToast({ message: (e as Error).message });
    }
  }

  async loadLyrics(id: number): Promise<void> {
    try {
      const lines = await this.api.lyrics(id);
      // 用新数组赋值，@State 才会刷新
      this.lyrics = lines.slice();
    } catch (e) {
      this.lyrics = [];
    }
  }

  togglePlay(): void {
    if (this.current === null) return;
    this.player.toggle();
  }

  prev(): void {
    if (this.current === null) return;
    if (this.player.position > 3000) {
      this.player.seek(0);
      return;
    }
    const q = this.queue.length > 0 ? this.queue : this.tracks;
    const i = this.indexOf(q, this.current.id);
    if (i > 0) {
      this.playTrack(q[i - 1], q);
    }
  }

  next(auto: boolean): void {
    if (this.current === null) return;
    const q = this.queue.length > 0 ? this.queue : this.tracks;
    if (q.length === 0) return;
    if (this.shuffle && q.length > 1) {
      let idx = Math.floor(Math.random() * q.length);
      if (q[idx].id === this.current.id) {
        idx = (idx + 1) % q.length;
      }
      this.playTrack(q[idx], q);
      return;
    }
    const i = this.indexOf(q, this.current.id);
    if (i >= 0 && i + 1 < q.length) {
      this.playTrack(q[i + 1], q);
      return;
    }
    if (auto && this.radio) {
      this.extendRadio();
      return;
    }
    if (this.repeatMode === 0 || !auto) {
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
    if (this.repeatMode === 1 && this.current !== null) {
      // 单曲循环：从头再放一次
      this.player.seek(0);
      this.player.play(this.api.streamUrl(this.current.id), this.current.title,
        this.current.artist, String(this.current.id));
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
      const known: number[] = [];
      for (let i = 0; i < this.queue.length; i++) {
        known.push(this.queue[i].id);
      }
      const fresh: Track[] = [];
      for (let i = 0; i < add.length; i++) {
        if (known.indexOf(add[i].id) < 0) fresh.push(add[i]);
      }
      if (fresh.length === 0) {
        if (this.repeatMode === 0 && this.queue.length > 0) {
          this.playTrack(this.queue[0], this.queue);
        }
        return;
      }
      const merged = this.queue.concat(fresh);
      this.queue = merged;
      this.playTrack(fresh[0], merged);
    } catch (e) {
      promptAction.showToast({ message: '续播失败：' + (e as Error).message });
    } finally {
      this.extending = false;
    }
  }

  indexOf(list: Track[], id: number): number {
    for (let i = 0; i < list.length; i++) {
      if (list[i].id === id) return i;
    }
    return -1;
  }

  isFav(id: number): boolean {
    return this.favIds.indexOf(id) >= 0;
  }

  async toggleFav(t: Track): Promise<void> {
    const on = !this.isFav(t.id);
    if (on) {
      this.favIds = this.favIds.concat([t.id]);
      if (this.indexOf(this.favorites, t.id) < 0) {
        this.favorites = [t].concat(this.favorites);
      }
    } else {
      this.favIds = this.favIds.filter((x: number) => x !== t.id);
      this.favorites = this.favorites.filter((x: Track) => x.id !== t.id);
    }
    try {
      await this.api.setFavorite(t.id, on);
      promptAction.showToast({ message: on ? '已加入喜欢' : '已取消喜欢' });
    } catch (e) {
      // 回滚
      if (on) {
        this.favIds = this.favIds.filter((x: number) => x !== t.id);
      } else {
        this.favIds = this.favIds.concat([t.id]);
      }
      promptAction.showToast({ message: '操作失败：' + (e as Error).message });
    }
  }

  async refreshDaily(): Promise<void> {
    this.dailySeq += 1;
    try {
      const list = await this.api.daily(30, this.dailySeq);
      this.daily = list;
      promptAction.showToast({ message: '已换一批：' + list.length + ' 首' });
    } catch (e) {
      promptAction.showToast({ message: '换一批失败：' + (e as Error).message });
    }
  }

  // ================================================================ 搜索

  onQuery(v: string): void {
    this.query = v;
    if (this.searchTimer >= 0) clearTimeout(this.searchTimer);
    if (v.trim().length === 0) {
      this.results = [];
      return;
    }
    this.searchTimer = setTimeout(() => {
      this.runSearch(v.trim(), false);
    }, 300);
  }

  async runSearch(q: string, remember: boolean): Promise<void> {
    if (q.length === 0) return;
    this.searching = true;
    if (remember) {
      this.searchHist = await this.store.addSearch(q);
    }
    try {
      const list = await this.api.search(q, 50);
      this.results = list;
    } catch (e) {
      promptAction.showToast({ message: '搜索失败：' + (e as Error).message });
    } finally {
      this.searching = false;
    }
  }

  // ================================================================ 歌词 / 进度

  syncLyric(pos: number): void {
    if (this.lyrics.length === 0) return;
    const ms = pos - this.lyricOffset * 1000;
    let idx = 0;
    for (let i = 0; i < this.lyrics.length; i++) {
      if (this.lyrics[i].timeMs >= 0 && this.lyrics[i].timeMs <= ms) {
        idx = i;
      } else if (this.lyrics[i].timeMs > ms) {
        break;
      }
    }
    if (idx !== this.activeLyric) {
      this.activeLyric = idx;
      if (this.nowTab === 0) {
        this.lyricScroller.scrollToIndex(idx, true, ScrollAlign.CENTER);
      }
    }
  }

  setOffset(delta: number): void {
    let v = this.lyricOffset + delta;
    if (v > 5) v = 5;
    if (v < -5) v = -5;
    this.lyricOffset = Math.round(v * 10) / 10;
    this.store.setLyricOffset(this.lyricOffset);
    this.syncLyric(this.posMs);
  }

  // ================================================================ 睡眠

  startSleepTick(): void {
    this.sleepTimer = setInterval(() => {
      if (this.sleepUntil <= 0) {
        this.sleepLabel = '';
        return;
      }
      const left = this.sleepUntil - Date.now();
      if (left <= 0) {
        this.player.pause();
        this.sleepUntil = 0;
        this.sleepLabel = '';
        promptAction.showToast({ message: '睡眠定时到点，已暂停' });
        return;
      }
      const s = Math.ceil(left / 1000);
      this.sleepLabel = Math.floor(s / 60) + ':' + (s % 60 < 10 ? '0' : '') + (s % 60);
    }, 1000);
  }

  pickSleep(minutes: number): void {
    this.showSleep = false;
    if (minutes === 0) {
      this.sleepUntil = 0;
      this.sleepTrack = false;
      this.sleepLabel = '';
      return;
    }
    if (minutes < 0) {
      this.sleepUntil = 0;
      this.sleepTrack = true;
      this.sleepLabel = '本曲';
      return;
    }
    this.sleepTrack = false;
    this.sleepUntil = Date.now() + minutes * 60000;
    this.sleepLabel = minutes + ':00';
  }

  // ================================================================ 格式化

  fmt(ms: number): string {
    const total = Math.floor(Math.max(0, ms) / 1000);
    const m = Math.floor(total / 60);
    const s = total % 60;
    return m + ':' + (s < 10 ? '0' : '') + s;
  }

  speedLabel(): string {
    const v = SPEEDS[this.speedIdx];
    return v.toFixed(2).replace('0', '') + '×';
  }

  cycleSpeed(): void {
    this.speedIdx = (this.speedIdx + 1) % SPEEDS.length;
    this.player.setSpeed(SPEEDS[this.speedIdx]);
  }

  cycleRepeat(): void {
    this.repeatMode = (this.repeatMode + 1) % 3;
  }

  nextTitle(): string {
    const cur = this.current;
    if (cur === null) return '';
    const q = this.queue.length > 0 ? this.queue : this.tracks;
    const i = this.indexOf(q, cur.id);
    if (i >= 0 && i + 1 < q.length) return q[i + 1].title;
    return this.radio ? '队列已到末尾，将自动续播相似歌曲' : '队列已到末尾';
  }

  // ================================================================ 组件

  @Builder
  Cover(t: Track, size: number) {
    Stack() {
      if (t.hasCover) {
        Image(this.api.coverUrl(t.id))
          .width(size)
          .height(size)
          .objectFit(ImageFit.Cover)
          .borderRadius(size * 0.12)
      } else {
        Column() {
          Text(t.title.length > 0 ? t.title.substring(0, 1) : '♪')
            .fontSize(size * 0.34)
            .fontColor('#ECE8FF')
            .fontWeight(FontWeight.Bold)
        }
        .width(size)
        .height(size)
        .justifyContent(FlexAlign.Center)
        .borderRadius(size * 0.12)
        .linearGradient({
          angle: 135,
          colors: [['#4B3E8A', 0.0], ['#1D1A2E', 1.0]]
        })
      }
    }
    .width(size)
    .height(size)
  }

  @Builder
  FavButton(t: Track, size: number) {
    Text(this.isFav(t.id) ? '♥' : '♡')
      .fontSize(size)
      .fontColor(this.isFav(t.id) ? '#F472B6' : '#8B8B98')
      .padding(6)
      .onClick(() => {
        this.toggleFav(t);
      })
  }

  @Builder
  TrackRow(t: Track, list: Track[]) {
    Row({ space: 12 }) {
      this.Cover(t, 46)
      Column({ space: 3 }) {
        Text(t.title)
          .fontSize(14.5)
          .fontColor(this.current !== null && this.current.id === t.id ? '#A78BFA' : '#ECECF1')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
        Text(t.artist + (t.album.length > 0 ? ' · ' + t.album : ''))
          .fontSize(10.5)
          .fontColor('#8B8B98')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)

      Text(this.fmt(t.durationMs))
        .fontSize(10)
        .fontColor('#6B6B78')
      this.FavButton(t, 17)
    }
    .width('100%')
    .padding({ left: 16, right: 12, top: 9, bottom: 9 })
    .onClick(() => {
      this.playTrack(t, list);
      this.showNow = true;
    })
  }

  @Builder
  MiniBar() {
    Row({ space: 12 }) {
      if (this.current !== null) {
        this.Cover(this.current, 40)
        Column({ space: 2 }) {
          Text(this.current.title)
            .fontSize(13)
            .fontColor('#ECECF1')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
          Text(this.current.artist)
            .fontSize(10)
            .fontColor('#8B8B98')
            .maxLines(1)
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Start)

        Text(this.playing ? '❚❚' : '▶')
          .fontSize(16)
          .fontColor('#C4B5FD')
          .padding(8)
          .onClick(() => {
            this.togglePlay();
          })
        Text('⏭')
          .fontSize(16)
          .fontColor('#8B8B98')
          .padding(8)
          .onClick(() => {
            this.next(false);
          })
      }
    }
    .width('100%')
    .height(62)
    .padding({ left: 12, right: 10 })
    .backgroundColor('#121218')
    .border({ width: { top: 1 }, color: '#1E1E28' })
    .onClick(() => {
      if (this.current !== null) this.showNow = true;
    })
  }

  @Builder
  Dock() {
    Row() {
      this.DockItem('首页', 'home')
      this.DockItem('搜索', 'search')
      this.DockItem('我的', 'mine')
    }
    .width('100%')
    .height(60)
    .backgroundColor('#0C0C12')
    .border({ width: { top: 1 }, color: '#1A1A22' })
  }

  @Builder
  DockItem(label: string, key: string) {
    Column({ space: 3 }) {
      Text(key === 'home' ? '⌂' : key === 'search' ? '⌕' : '☺')
        .fontSize(19)
        .fontColor(this.page === key ? '#C4B5FD' : '#6B6B78')
      Text(label)
        .fontSize(9.5)
        .fontColor(this.page === key ? '#C4B5FD' : '#6B6B78')
    }
    .layoutWeight(1)
    .height('100%')
    .justifyContent(FlexAlign.Center)
    .onClick(() => {
      this.page = key;
    })
  }

  @Builder
  SectionHead(title: string, action: string, onTap: () => void) {
    Row() {
      Text(title)
        .fontSize(16)
        .fontWeight(FontWeight.Bold)
        .fontColor('#ECECF1')
      Blank()
      if (action.length > 0) {
        Text(action)
          .fontSize(11)
          .fontColor('#8B8B98')
          .onClick(onTap)
      }
    }
    .width('100%')
    .padding({ left: 18, right: 18, top: 16, bottom: 8 })
  }

  @Builder
  RailRow(list: Track[]) {
    List({ space: 12 }) {
      ForEach(list, (t: Track) => {
        ListItem() {
          Column({ space: 6 }) {
            Stack() {
              this.Cover(t, 106)
              Text(this.isFav(t.id) ? '♥' : '♡')
                .fontSize(13)
                .fontColor(this.isFav(t.id) ? '#F472B6' : '#FFFFFF')
                .padding(5)
                .borderRadius(50)
                .backgroundColor('#66000000')
                .position({ x: 76, y: 6 })
                .onClick(() => {
                  this.toggleFav(t);
                })
            }
            .width(106)
            .height(106)

            Text(t.title)
              .fontSize(11.5)
              .fontColor('#ECECF1')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .width(106)
            Text(t.artist)
              .fontSize(10)
              .fontColor('#8B8B98')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .width(106)
          }
          .width(106)
          .onClick(() => {
            this.playTrack(t, list);
            this.showNow = true;
          })
        }
      }, (t: Track) => t.id.toString())
    }
    .listDirection(Axis.Horizontal)
    .scrollBar(BarState.Off)
    .width('100%')
    .padding({ left: 18, right: 18 })
  }

  // ================================================================ 首页

  @Builder
  HomePage() {
    Column() {
      Row() {
        Column({ space: 2 }) {
          Text('GY Music')
            .fontSize(23)
            .fontWeight(FontWeight.Bold)
            .fontColor('#ECECF1')
          Text(this.tracks.length + ' 首 · 每日推荐已更新')
            .fontSize(10.5)
            .fontColor('#8B8B98')
        }
        .alignItems(HorizontalAlign.Start)
        .layoutWeight(1)

        Text('我的')
          .fontSize(12)
          .fontColor('#8B8B98')
          .padding(8)
          .onClick(() => {
            this.page = 'mine';
          })
      }
      .width('100%')
      .padding({ left: 18, right: 12, top: 18, bottom: 6 })

      Scroll() {
        Column() {
          // 每日推荐
          Row() {
            Column({ space: 3 }) {
              Text('每日推荐')
                .fontSize(17)
                .fontWeight(FontWeight.Bold)
                .fontColor('#ECECF1')
              Text(this.daily.length + ' 首 · 根据你的收藏与最近播放')
                .fontSize(10.5)
                .fontColor('#B9A8F5')
            }
            .alignItems(HorizontalAlign.Start)
            .layoutWeight(1)

            Text('换一批')
              .fontSize(11)
              .fontColor('#C4B5FD')
              .padding({ left: 10, right: 8, top: 6, bottom: 6 })
              .onClick(() => {
                this.refreshDaily();
              })
            Text('▶')
              .fontSize(14)
              .fontColor('#0B0B10')
              .width(34)
              .height(34)
              .textAlign(TextAlign.Center)
              .borderRadius(50)
              .backgroundColor('#A78BFA')
              .onClick(() => {
                if (this.daily.length > 0) {
                  this.playTrack(this.daily[0], this.daily);
                  this.showNow = true;
                }
              })
          }
          .width('100%')
          .padding(16)
          .borderRadius(22)
          .linearGradient({
            angle: 135,
            colors: [['#3A2E6E', 0.0], ['#171327', 1.0]]
          })
          .margin({ left: 16, right: 16, top: 6 })

          if (this.daily.length > 0) {
            Column() {
              ForEach(this.daily.slice(0, 4), (t: Track, i: number) => {
                Row({ space: 10 }) {
                  Text((i + 1).toString())
                    .fontSize(10)
                    .fontColor('#8B8B98')
                    .width(14)
                  this.Cover(t, 38)
                  Column({ space: 2 }) {
                    Text(t.title)
                      .fontSize(12.5)
                      .fontColor('#ECECF1')
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                    Text(t.artist)
                      .fontSize(9.5)
                      .fontColor('#8B8B98')
                      .maxLines(1)
                  }
                  .layoutWeight(1)
                  .alignItems(HorizontalAlign.Start)
                  this.FavButton(t, 14)
                }
                .width('100%')
                .padding({ top: 7, bottom: 7 })
                .onClick(() => {
                  this.playTrack(t, this.daily);
                  this.showNow = true;
                })
              }, (t: Track, i: number) => t.id.toString() + '-' + i)
            }
            .padding({ left: 14, right: 10 })
          }

          // 最近播放
          if (this.history.length > 0) {
            this.SectionHead('最近播放', '全部', () => {
              this.mineTab = 1;
              this.page = 'mine';
            })
            this.RailRow(this.history)
          }

          // 我喜欢的音乐
          this.SectionHead('我喜欢的音乐', this.favorites.length.toString() + ' 首', () => {
            this.mineTab = 0;
            this.page = 'mine';
          })
          if (this.favorites.length > 0) {
            this.RailRow(this.favorites)
          } else {
            Text('点歌曲右侧的 ♡ 收藏，这里就会出现。')
              .fontSize(11)
              .fontColor('#6B6B78')
              .padding({ left: 18, right: 18, top: 4, bottom: 8 })
          }

          // 曲库
          this.SectionHead('曲库', this.tracks.length.toString() + ' 首', () => {
            this.page = 'search';
          })
          Column() {
            ForEach(this.tracks.slice(0, 8), (t: Track) => {
              this.TrackRow(t, this.tracks)
            }, (t: Track) => t.id.toString())
          }

          Blank().height(20)
        }
        .width('100%')
      }
      .layoutWeight(1)
      .scrollBar(BarState.Off)
    }
    .width('100%')
    .height('100%')
  }

  // ================================================================ 搜索

  @Builder
  SearchPage() {
    Column() {
      Row({ space: 10 }) {
        Text('⌕')
          .fontSize(16)
          .fontColor('#8B8B98')
        TextInput({ text: this.query, placeholder: '曲目、歌手、专辑、流派' })
          .layoutWeight(1)
          .height(40)
          .fontSize(13)
          .fontColor('#ECECF1')
          .placeholderColor('#6B6B78')
          .backgroundColor(Color.Transparent)
          .padding(0)
          .onChange((v: string) => {
            this.onQuery(v);
          })
          .onSubmit(() => {
            this.runSearch(this.query.trim(), true);
            this.store.addSearch(this.query.trim()).then((h: string[]) => {
              this.searchHist = h;
            });
          })
        if (this.query.length > 0) {
          Text('×')
            .fontSize(16)
            .fontColor('#8B8B98')
            .padding(6)
            .onClick(() => {
              this.query = '';
              this.results = [];
            })
        }
      }
      .width('100%')
      .padding({ left: 14, right: 10 })
      .margin({ left: 16, right: 16, top: 12 })
      .borderRadius(14)
      .backgroundColor('#16161E')

      // 历史：没有输入时才出现
      if (this.query.length === 0 && this.searchHist.length > 0) {
        Row() {
          Text('最近搜索')
            .fontSize(10)
            .fontColor('#6B6B78')
          Blank()
          Text('清空')
            .fontSize(10)
            .fontColor('#6B6B78')
            .onClick(() => {
              this.store.clearSearch();
              this.searchHist = [];
            })
        }
        .width('100%')
        .padding({ left: 18, right: 18, top: 14, bottom: 6 })

        Flex({ wrap: FlexWrap.Wrap }) {
          ForEach(this.searchHist, (h: string) => {
            Text(h)
              .fontSize(11)
              .fontColor('#B9B9C6')
              .padding({ left: 12, right: 12, top: 6, bottom: 6 })
              .margin({ right: 7, bottom: 7 })
              .borderRadius(50)
              .backgroundColor('#12121A')
              .onClick(() => {
                this.query = h;
                this.runSearch(h, true);
              })
          }, (h: string) => h)
        }
        .width('100%')
        .padding({ left: 18, right: 18 })
      }

      if (this.searching) {
        LoadingProgress()
          .width(28)
          .height(28)
          .color('#A78BFA')
          .margin({ top: 24 })
      }

      if (this.results.length > 0) {
        List() {
          ForEach(this.results, (t: Track) => {
            ListItem() {
              this.TrackRow(t, this.results)
            }
          }, (t: Track) => t.id.toString())
        }
        .layoutWeight(1)
        .divider({ strokeWidth: 0.5, color: '#15151D' })
        .scrollBar(BarState.Off)
      } else if (this.query.length > 0 && !this.searching) {
        Text('没有找到「' + this.query + '」\n换个关键词，或者先把音乐放进曲库。')
          .fontSize(12)
          .fontColor('#6B6B78')
          .textAlign(TextAlign.Center)
          .width('100%')
          .margin({ top: 40 })
      } else if (this.query.length === 0) {
        Text('标题、歌手、专辑、流派都能搜。')
          .fontSize(11)
          .fontColor('#5C5C68')
          .width('100%')
          .padding({ left: 18, top: 22 })
      }

      Blank()
    }
    .width('100%')
    .height('100%')
  }


  // ================================================================ 设置与更新

  async loadChangelog(): Promise<void> {
    try {
      const list = await this.api.changelog();
      if (list.length > 0) {
        this.clHistory = list;
      }
    } catch (e) {
      // 断网就保留本地兜底，不打断页面
    }
  }

  async checkUpdateNow(): Promise<void> {
    if (this.checkingUpdate) {
      return;
    }
    this.checkingUpdate = true;
    this.updateTip = '检查中…';
    try {
      const u: UpdateInfo = await this.api.checkUpdate(APP_VERSION);
      if (u.error !== undefined && u.error.length > 0) {
        this.updateHas = false;
        this.updateTip = '无法获取版本信息，稍后再试';
      } else if (u.hasUpdate) {
        this.updateHas = true;
        this.updateTip = '发现新版本 ' + u.latest + '，可到下载页获取';
        this.updateNotes = u.notes;
      } else {
        this.updateHas = false;
        this.updateTip = '已是最新版本';
      }
    } catch (e) {
      this.updateHas = false;
      this.updateTip = '检查失败，稍后再试';
    }
    this.checkingUpdate = false;
  }

  @Builder
  SettingRow(label: string, value: string) {
    Row() {
      Text(label).fontSize(12.5).fontColor('#ECECF1')
      Text(value)
        .fontSize(12)
        .fontColor('#8B8B98')
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .layoutWeight(1)
        .textAlign(TextAlign.End)
    }
    .width('100%')
    .padding({ left: 14, right: 14, top: 13, bottom: 13 })
  }

  @Builder
  SettingsPage() {
    Column() {
      Row() {
        Text('‹')
          .fontSize(26)
          .fontColor('#ECECF1')
          .padding({ left: 12, right: 14, top: 2, bottom: 2 })
          .onClick(() => {
            this.showSettings = false;
          })
        Text('设置').fontSize(17).fontWeight(FontWeight.Medium).fontColor('#ECECF1')
        Blank()
        Text('GY Music').fontSize(11).fontColor('#8B8B98')
      }
      .width('100%')
      .padding({ top: 12, bottom: 8, right: 16 })

      Scroll() {
        Column({ space: 12 }) {
          // 应用信息
          Row() {
            Stack() {
              Text('GY').fontSize(17).fontColor('#FFFFFF').fontWeight(FontWeight.Bold)
            }
            .width(52)
            .height(52)
            .borderRadius(15)
            .linearGradient({
              angle: 135,
              colors: [['#6D5EF0', 0.0], ['#A78BFA', 1.0]]
            })

            Column({ space: 3 }) {
              Text('GY Music').fontSize(16).fontColor('#ECECF1').fontWeight(FontWeight.Medium)
              Text('版本 ' + APP_VERSION).fontSize(11.5).fontColor('#8B8B98')
            }
            .alignItems(HorizontalAlign.Start)
            .layoutWeight(1)
            .margin({ left: 12 })

            if (this.updateHas) {
              Text('有新版本')
                .fontSize(10.5)
                .fontColor('#C4B5FD')
                .backgroundColor('#2A2350')
                .borderRadius(20)
                .padding({ left: 9, right: 9, top: 4, bottom: 4 })
            }
          }
          .width('100%')
          .padding(14)
          .backgroundColor('#131319')
          .borderRadius(16)

          // 检查更新
          Column({ space: 8 }) {
            Row() {
              Text('版本更新').fontSize(13).fontColor('#ECECF1').fontWeight(FontWeight.Medium)
              Blank()
              Text(this.checkingUpdate ? '检查中…' : '检查更新')
                .fontSize(11.5)
                .fontColor('#A78BFA')
                .onClick(() => {
                  this.checkUpdateNow();
                })
            }
            .width('100%')

            Text(this.updateTip).fontSize(11.5).fontColor('#8B8B98').width('100%')

            if (this.updateNotes.length > 0) {
              Text(this.updateNotes).fontSize(11).fontColor('#6B6B78').width('100%')
            }
          }
          .width('100%')
          .alignItems(HorizontalAlign.Start)
          .padding(14)
          .backgroundColor('#131319')
          .borderRadius(16)

          // 更新内容
          Text('更新内容')
            .fontSize(14)
            .fontColor('#ECECF1')
            .fontWeight(FontWeight.Medium)
            .width('100%')
            .margin({ top: 4 })

          ForEach(this.clHistory, (h: ChangelogEntry) => {
            Column({ space: 6 }) {
              Row({ space: 8 }) {
                Text('v' + h.version)
                  .fontSize(11)
                  .fontColor('#C4B5FD')
                  .backgroundColor('#241E3C')
                  .borderRadius(7)
                  .padding({ left: 7, right: 7, top: 2, bottom: 2 })
                Text(h.title).fontSize(12.5).fontColor('#ECECF1').layoutWeight(1)
              }
              .width('100%')

              ForEach(h.notes, (n: string) => {
                Text('· ' + n).fontSize(11.5).fontColor('#8B8B98').width('100%')
              }, (n: string, i: number) => h.version + '-' + i)
            }
            .width('100%')
            .alignItems(HorizontalAlign.Start)
            .padding(13)
            .backgroundColor('#131319')
            .borderRadius(14)
          }, (h: ChangelogEntry) => h.version)

          // 连接信息
          Text('连接')
            .fontSize(14)
            .fontColor('#ECECF1')
            .fontWeight(FontWeight.Medium)
            .width('100%')
            .margin({ top: 4 })

          Column() {
            this.SettingRow('服务器',
              this.api.base.replace('http://', '').replace('https://', ''))
            Divider().color('#FFFFFF12')
            this.SettingRow('账号', this.api.user.length > 0 ? this.api.user : '未登录')
          }
          .width('100%')
          .backgroundColor('#131319')
          .borderRadius(14)

          Row() {
            Text('退出登录').fontSize(13).fontColor('#F2657A')
          }
          .width('100%')
          .justifyContent(FlexAlign.Center)
          .padding(14)
          .backgroundColor('#131319')
          .borderRadius(14)
          .onClick(() => {
            this.showSettings = false;
            this.logout();
          })

          Text('GY Music · 自托管音乐库')
            .fontSize(10.5)
            .fontColor('#4A4A55')
            .margin({ top: 4, bottom: 18 })
        }
        .width('100%')
        .padding({ left: 14, right: 14 })
      }
      .layoutWeight(1)
      .scrollBar(BarState.Off)
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#07070A')
  }

  // ================================================================ 我的

  @Builder
  MinePage() {
    Column() {
      Row() {
        Column({ space: 2 }) {
          Text('我的音乐')
            .fontSize(11)
            .fontColor('#8B8B98')
          Text(this.mineTab === 0 ? '我喜欢的音乐' : this.mineTab === 1 ? '最近播放' : '每日推荐')
            .fontSize(22)
            .fontWeight(FontWeight.Bold)
            .fontColor('#ECECF1')
        }
        .alignItems(HorizontalAlign.Start)
        .layoutWeight(1)

        Text('设置')
          .fontSize(11)
          .fontColor('#C4B5FD')
          .padding(8)
          .onClick(() => {
            this.showSettings = true;
          })

        Text('退出')
          .fontSize(11)
          .fontColor('#6B6B78')
          .padding(8)
          .onClick(() => {
            this.logout();
          })
      }
      .width('100%')
      .padding({ left: 18, right: 12, top: 18, bottom: 8 })

      Row({ space: 8 }) {
        this.MineTab('喜欢', 0)
        this.MineTab('最近', 1)
        this.MineTab('推荐', 2)
      }
      .width('100%')
      .padding({ left: 16, right: 16, bottom: 6 })

      List() {
        ForEach(this.mineList(), (t: Track, i: number) => {
          ListItem() {
            Row({ space: 10 }) {
              Text((i + 1).toString())
                .fontSize(10)
                .fontColor('#6B6B78')
                .width(16)
                .textAlign(TextAlign.End)
              this.Cover(t, 42)
              Column({ space: 2 }) {
                Text(t.title)
                  .fontSize(13.5)
                  .fontColor('#ECECF1')
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                Text(t.artist + (t.album.length > 0 ? ' · ' + t.album : ''))
                  .fontSize(10)
                  .fontColor('#8B8B98')
                  .maxLines(1)
              }
              .layoutWeight(1)
              .alignItems(HorizontalAlign.Start)
              Text(this.fmt(t.durationMs))
                .fontSize(10)
                .fontColor('#6B6B78')
              this.FavButton(t, 15)
            }
            .width('100%')
            .padding({ left: 14, right: 10, top: 8, bottom: 8 })
            .onClick(() => {
              this.playTrack(t, this.mineList());
              this.showNow = true;
            })
          }
        }, (t: Track, i: number) => t.id.toString() + '-' + i)

        if (this.mineList().length === 0) {
          ListItem() {
            Text(this.mineTab === 0 ? '还没有喜欢的歌\n点歌曲右侧的 ♡ 收藏一下' :
              this.mineTab === 1 ? '还没有播放记录\n随便放一首就有了' : '推荐需要先连上服务器')
              .fontSize(12)
              .fontColor('#6B6B78')
              .textAlign(TextAlign.Center)
              .width('100%')
              .padding(40)
          }
        }
      }
      .layoutWeight(1)
      .scrollBar(BarState.Off)
    }
    .width('100%')
    .height('100%')
  }

  mineList(): Track[] {
    if (this.mineTab === 0) return this.favorites;
    if (this.mineTab === 1) return this.history;
    return this.daily;
  }

  @Builder
  MineTab(label: string, idx: number) {
    Text(label)
      .fontSize(12)
      .fontColor(this.mineTab === idx ? '#C4B5FD' : '#8B8B98')
      .padding({ left: 14, right: 14, top: 6, bottom: 6 })
      .borderRadius(50)
      .backgroundColor(this.mineTab === idx ? '#241E3C' : '#131319')
      .onClick(() => {
        this.mineTab = idx;
      })
  }

  // ================================================================ 全屏播放页

  @Builder
  NowPage() {
    Column() {
      // 顶栏
      Row() {
        Text('⌄')
          .fontSize(22)
          .fontColor('#FFFFFFB3')
          .width(44)
          .height(40)
          .textAlign(TextAlign.Center)
          .onClick(() => {
            this.showNow = false;
          })
        Column({ space: 1 }) {
          Text('正在播放')
            .fontSize(9)
            .fontColor('#FFFFFF6B')
            .letterSpacing(1.2)
          Text(this.nowTab === 0 ? '歌词' : '播放队列 · ' + this.queue.length)
            .fontSize(11.5)
            .fontColor('#FFFFFFD9')
        }
        .layoutWeight(1)
        .alignItems(HorizontalAlign.Center)

        Text('☰')
          .fontSize(17)
          .fontColor(this.nowTab === 1 ? '#A78BFA' : '#FFFFFF99')
          .width(44)
          .height(40)
          .textAlign(TextAlign.Center)
          .onClick(() => {
            this.nowTab = this.nowTab === 1 ? 0 : 1;
          })
      }
      .width('100%')
      .padding({ left: 6, right: 6, top: 6 })

      if (this.current !== null) {
        // 封面
        Column() {
          this.Cover(this.current, 236)
        }
        .width('100%')
        .layoutWeight(3)
        .justifyContent(FlexAlign.Center)

        // 标题 / 歌手 / 喜欢
        Row({ space: 8 }) {
          Column({ space: 3 }) {
            Text(this.current.title)
              .fontSize(20)
              .fontWeight(FontWeight.Bold)
              .fontColor('#ECECF1')
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
            Text(this.current.artist + (this.current.album.length > 0 ? ' · ' + this.current.album : ''))
              .fontSize(11)
              .fontColor('#8B8B98')
              .maxLines(1)
          }
          .layoutWeight(1)
          .alignItems(HorizontalAlign.Start)

          this.FavButton(this.current, 21)
        }
        .width('100%')
        .padding({ left: 22, right: 16, top: 14, bottom: 4 })

        // 进度条
        Slider({
          value: this.dragging ? this.dragMs : this.posMs,
          min: 0,
          max: this.durMs > 0 ? this.durMs : 1,
          style: SliderStyle.OutSet
        })
          .blockColor('#FFFFFF')
          .selectedColor('#A78BFA')
          .trackColor('#FFFFFF29')
          .trackThickness(3)
          .width('100%')
          .padding({ left: 14, right: 14 })
          .onChange((value: number, mode: SliderChangeMode) => {
            if (mode === SliderChangeMode.Begin || mode === SliderChangeMode.Moving) {
              this.dragging = true;
              this.dragMs = value;
            } else {
              this.dragging = false;
              this.posMs = value;
              this.player.seek(value);
            }
          })

        Row() {
          Text(this.fmt(this.dragging ? this.dragMs : this.posMs))
            .fontSize(9.5)
            .fontColor('#FFFFFF8A')
          Blank()
          Text(this.fmt(this.durMs))
            .fontSize(9.5)
            .fontColor('#FFFFFF8A')
        }
        .width('100%')
        .padding({ left: 22, right: 22, top: 2 })

        // 主控制
        Row() {
          Text('⤨')
            .fontSize(19)
            .fontColor(this.shuffle ? '#A78BFA' : '#FFFFFFB3')
            .width(46)
            .height(46)
            .textAlign(TextAlign.Center)
            .onClick(() => {
              this.shuffle = !this.shuffle;
            })
          Text('⏮')
            .fontSize(24)
            .fontColor('#FFFFFFE6')
            .width(52)
            .height(52)
            .textAlign(TextAlign.Center)
            .onClick(() => {
              this.prev();
            })
          Text(this.playing ? '❚❚' : '▶')
            .fontSize(26)
            .fontColor('#0B0B10')
            .width(66)
            .height(66)
            .textAlign(TextAlign.Center)
            .borderRadius(50)
            .linearGradient({
              angle: 135,
              colors: [['#C4B5FD', 0.0], ['#7C5CF5', 1.0]]
            })
            .shadow({ radius: 24, color: '#7C5CF5AA', offsetY: 8 })
            .onClick(() => {
              this.togglePlay();
            })
          Text('⏭')
            .fontSize(24)
            .fontColor('#FFFFFFE6')
            .width(52)
            .height(52)
            .textAlign(TextAlign.Center)
            .onClick(() => {
              this.next(false);
            })
          Text(this.repeatMode === 1 ? '🔂' : '🔁')
            .fontSize(17)
            .fontColor(this.repeatMode === 0 ? '#FFFFFFB3' : this.repeatMode === 1 ? '#A78BFA' : '#FFFFFF4D')
            .width(46)
            .height(46)
            .textAlign(TextAlign.Center)
            .onClick(() => {
              this.cycleRepeat();
            })
        }
        .width('100%')
        .justifyContent(FlexAlign.SpaceEvenly)
        .padding({ top: 2 })

        // 工具行
        Row({ space: 7 }) {
          Text('● 电台续播')
            .fontSize(10.5)
            .fontColor(this.radio ? '#DDD6FE' : '#B7B7C4')
            .padding({ left: 10, right: 10, top: 5, bottom: 5 })
            .borderRadius(50)
            .backgroundColor(this.radio ? '#A78BFA26' : '#FFFFFF0E')
            .onClick(() => {
              this.radio = !this.radio;
            })
          Text(this.speedLabel())
            .fontSize(10.5)
            .fontColor('#B7B7C4')
            .padding({ left: 10, right: 10, top: 5, bottom: 5 })
            .borderRadius(50)
            .backgroundColor('#FFFFFF0E')
            .onClick(() => {
              this.cycleSpeed();
            })
          Text('⏱ ' + (this.sleepLabel.length > 0 ? this.sleepLabel : '定时'))
            .fontSize(10.5)
            .fontColor(this.sleepLabel.length > 0 ? '#DDD6FE' : '#B7B7C4')
            .padding({ left: 10, right: 10, top: 5, bottom: 5 })
            .borderRadius(50)
            .backgroundColor(this.sleepLabel.length > 0 ? '#A78BFA26' : '#FFFFFF0E')
            .onClick(() => {
              this.showSleep = true;
            })
        }
        .width('100%')
        .justifyContent(FlexAlign.Center)
        .padding({ top: 12 })

        // 接下来
        Text(this.nextTitle())
          .fontSize(10)
          .fontColor('#FFFFFF57')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')
          .textAlign(TextAlign.Center)
          .padding({ top: 8, bottom: 2, left: 22, right: 22 })

        // 页签
        Row({ space: 20 }) {
          Text('歌词')
            .fontSize(12.5)
            .fontColor(this.nowTab === 0 ? '#FFFFFF' : '#FFFFFF73')
            .fontWeight(this.nowTab === 0 ? FontWeight.Bold : FontWeight.Normal)
            .padding({ top: 8, bottom: 8 })
            .onClick(() => {
              this.nowTab = 0;
            })
          Text('播放队列 ' + this.queue.length)
            .fontSize(12.5)
            .fontColor(this.nowTab === 1 ? '#FFFFFF' : '#FFFFFF73')
            .fontWeight(this.nowTab === 1 ? FontWeight.Bold : FontWeight.Normal)
            .padding({ top: 8, bottom: 8 })
            .onClick(() => {
              this.nowTab = 1;
            })
        }
        .width('100%')
        .padding({ left: 22 })
        .border({ width: { bottom: 1 }, color: '#FFFFFF12' })

        if (this.nowTab === 0) {
          // 歌词偏移
          Row({ space: 10 }) {
            Text('−0.5s')
              .fontSize(10)
              .fontColor('#FFFFFF73')
              .padding({ left: 9, right: 9, top: 2, bottom: 2 })
              .borderRadius(50)
              .backgroundColor('#FFFFFF0A')
              .onClick(() => {
                this.setOffset(-0.5);
              })
            Text(this.lyricOffset === 0 ? '偏移 0.0s' :
              '偏移 ' + (this.lyricOffset > 0 ? '+' : '') + this.lyricOffset.toFixed(1) + 's')
              .fontSize(10)
              .fontColor(this.lyricOffset === 0 ? '#FFFFFF4D' : '#A78BFA')
            Text('+0.5s')
              .fontSize(10)
              .fontColor('#FFFFFF73')
              .padding({ left: 9, right: 9, top: 2, bottom: 2 })
              .borderRadius(50)
              .backgroundColor('#FFFFFF0A')
              .onClick(() => {
                this.setOffset(0.5);
              })
          }
          .width('100%')
          .justifyContent(FlexAlign.Center)
          .padding({ top: 4 })

          if (this.lyrics.length > 0) {
            List({ scroller: this.lyricScroller }) {
              ForEach(this.lyrics, (l: LyricLine, i: number) => {
                ListItem() {
                  Text(l.text.length > 0 ? l.text : '·')
                    .fontSize(this.activeLyric === i ? 16 : 13.5)
                    .fontColor(this.activeLyric === i ? '#C4B5FD' : '#FFFFFF57')
                    .fontWeight(this.activeLyric === i ? FontWeight.Bold : FontWeight.Normal)
                    .textAlign(TextAlign.Center)
                    .width('100%')
                    .padding({ top: 7, bottom: 7, left: 26, right: 26 })
                }
              }, (l: LyricLine, i: number) => i.toString())
            }
            .layoutWeight(1)
            .scrollBar(BarState.Off)
          } else {
            Column() {
              Text('这首歌还没有歌词\n把同名 .lrc 放到歌曲目录即可')
                .fontSize(12)
                .fontColor('#6B6B78')
                .textAlign(TextAlign.Center)
            }
            .layoutWeight(1)
            .width('100%')
            .justifyContent(FlexAlign.Center)
          }
        } else {
          List() {
            ForEach(this.queue, (t: Track, i: number) => {
              ListItem() {
                Row({ space: 10 }) {
                  Text(this.current !== null && this.current.id === t.id ? '▮▮' : (i + 1).toString())
                    .fontSize(9.5)
                    .fontColor(this.current !== null && this.current.id === t.id ? '#A78BFA' : '#6B6B78')
                    .width(20)
                    .textAlign(TextAlign.Center)
                  this.Cover(t, 34)
                  Column({ space: 1 }) {
                    Text(t.title)
                      .fontSize(12)
                      .fontColor(this.current !== null && this.current.id === t.id ? '#A78BFA' : '#ECECF1')
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                    Text(t.artist)
                      .fontSize(9.5)
                      .fontColor('#8B8B98')
                      .maxLines(1)
                  }
                  .layoutWeight(1)
                  .alignItems(HorizontalAlign.Start)
                  Text(this.fmt(t.durationMs))
                    .fontSize(9.5)
                    .fontColor('#6B6B78')
                }
                .width('100%')
                .padding({ left: 14, right: 14, top: 6, bottom: 6 })
                .onClick(() => {
                  this.playTrack(t, this.queue);
                })
              }
            }, (t: Track, i: number) => t.id.toString() + '-' + i)
          }
          .layoutWeight(1)
          .scrollBar(BarState.Off)
        }
      } else {
        Column() {
          Text('选一首歌开始')
            .fontSize(14)
            .fontColor('#6B6B78')
        }
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#07070A')
  }

  // ================================================================ 连接

  @Builder
  ConnectPanel() {
    Column({ space: 14 }) {
      Text('GY Music')
        .fontSize(34)
        .fontWeight(FontWeight.Bold)
        .fontColor('#ECECF1')
      Text('连接你的自托管音乐库')
        .fontSize(12)
        .fontColor('#8B8B98')
        .margin({ bottom: 10 })

      TextInput({ placeholder: 'http://192.168.1.20:8080', text: this.serverInput })
        .onChange((v: string) => {
          this.serverInput = v;
        })
        .height(46)
        .backgroundColor('#16161E')
        .fontColor('#ECECF1')
        .placeholderColor('#5C5C68')
        .borderRadius(13)

      TextInput({ placeholder: '用户名', text: this.userInput })
        .onChange((v: string) => {
          this.userInput = v;
        })
        .height(46)
        .backgroundColor('#16161E')
        .fontColor('#ECECF1')
        .placeholderColor('#5C5C68')
        .borderRadius(13)

      TextInput({ placeholder: '密码', text: this.passInput })
        .type(InputType.Password)
        .onChange((v: string) => {
          this.passInput = v;
        })
        .height(46)
        .backgroundColor('#16161E')
        .fontColor('#ECECF1')
        .placeholderColor('#5C5C68')
        .borderRadius(13)

      if (this.msg.length > 0) {
        Text(this.msg)
          .fontSize(11.5)
          .fontColor('#F2657A')
      }

      Button(this.busy ? '连接中…' : '连接')
        .width('100%')
        .height(48)
        .backgroundColor('#A78BFA')
        .fontColor('#0B0B10')
        .fontSize(15)
        .borderRadius(14)
        .enabled(!this.busy)
        .onClick(() => {
          this.connect();
        })
    }
    .width('100%')
    .height('100%')
    .padding(28)
    .justifyContent(FlexAlign.Center)
  }

  // ================================================================ 睡眠面板

  @Builder
  SleepSheet() {
    Column() {
      Text('睡眠定时')
        .fontSize(16)
        .fontWeight(FontWeight.Bold)
        .fontColor('#ECECF1')
      Text('到点自动暂停，不清空队列，也不丢播放位置。')
        .fontSize(10.5)
        .fontColor('#8B8B98')
        .margin({ top: 4, bottom: 14 })

      Flex({ wrap: FlexWrap.Wrap, justifyContent: FlexAlign.SpaceBetween }) {
        this.SleepOption('15 分钟', 15)
        this.SleepOption('30 分钟', 30)
        this.SleepOption('45 分钟', 45)
        this.SleepOption('60 分钟', 60)
      }
      .width('100%')

      Text('播完当前这首就停')
        .fontSize(13)
        .fontColor('#ECECF1')
        .width('100%')
        .textAlign(TextAlign.Center)
        .padding(12)
        .margin({ top: 8 })
        .borderRadius(13)
        .backgroundColor('#FFFFFF0D')
        .onClick(() => {
          this.pickSleep(-1);
        })
      Text('关闭定时')
        .fontSize(13)
        .fontColor('#FCA5A5')
        .width('100%')
        .textAlign(TextAlign.Center)
        .padding(12)
        .margin({ top: 8 })
        .borderRadius(13)
        .backgroundColor('#FFFFFF0D')
        .onClick(() => {
          this.pickSleep(0);
        })
      Text('取消')
        .fontSize(12)
        .fontColor('#6B6B78')
        .width('100%')
        .textAlign(TextAlign.Center)
        .padding(10)
        .margin({ top: 6 })
        .onClick(() => {
          this.showSleep = false;
        })
    }
    .width('86%')
    .padding(20)
    .borderRadius(24)
    .backgroundColor('#16161F')
  }

  @Builder
  SleepOption(label: string, minutes: number) {
    Text(label)
      .fontSize(13)
      .fontColor('#E7E7EF')
      .width('48%')
      .textAlign(TextAlign.Center)
      .padding(12)
      .margin({ bottom: 8 })
      .borderRadius(13)
      .backgroundColor('#FFFFFF0D')
      .onClick(() => {
        this.pickSleep(minutes);
      })
  }

  // ================================================================ 顶层

  build() {
    Stack() {
      if (!this.connected) {
        this.ConnectPanel()
      } else {
        Column() {
          if (this.page === 'home') {
            this.HomePage()
          } else if (this.page === 'search') {
            this.SearchPage()
          } else {
            this.MinePage()
          }
          if (this.current !== null) {
            this.MiniBar()
          }
          this.Dock()
        }
        .width('100%')
        .height('100%')

        if (this.showNow) {
          this.NowPage()
        }

        if (this.showSettings) {
          this.SettingsPage()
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
        .backgroundColor('#00000099')
        .onClick(() => {
          this.showSleep = false;
        })
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#07070A')
  }
}
