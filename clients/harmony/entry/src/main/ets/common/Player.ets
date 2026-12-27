import { media } from '@kit.MediaKit';
import { avSession } from '@kit.AVSessionKit';
import { common, wantAgent } from '@kit.AbilityKit';
import { backgroundTaskManager } from '@kit.BackgroundTasksKit';
import { image } from '@kit.ImageKit';
import { http } from '@kit.NetworkKit';
import { fileIo } from '@kit.CoreFileKit';
import { hilog } from '@kit.PerformanceAnalysisKit';

const TAG = 'GYPlayer';

/** 冷启动期间点下的播放请求，等 AVPlayer 建好后再执行 */
interface PendingPlay {
  url: string;
  title: string;
  artist: string;
  album: string;
  id: string;
  startMs: number;
  coverUrl: string;
}

/**
 * 播放内核。
 *
 * AVPlayer 是严格的状态机：idle → initialized → prepared → playing。
 * 换歌时只能「reset 回 idle → 设 url → 等 initialized 自动 prepare →
 * 等 prepared 再 play」，任何一步早调都会抛
 * “The current state is idle. Play operation only supports prepared/paused/completed”，
 * 结果就是 UI 换了歌名、声音还在放上一首。
 *
 * 所以这里把所有异步动作都挂到 stateChange 上，外部只表达意图（wantPlay / wantSeek）。
 *
 * 另外三件事决定「能不能在后台放、锁屏/桌面卡片好不好看」：
 *   1. 长时任务（backgroundTaskManager.AUDIO_PLAYBACK）—— 不做的话切后台很快被冻结；
 *   2. AVSession 的 setAVPlaybackState —— 不做的话灵动岛/锁屏没有进度、播放键不联动；
 *   3. AVMetadata.mediaImage —— 不做的话桌面播放卡片的封面是个黑方块。
 */
export class Player {
  private player: media.AVPlayer | null = null;
  private session: avSession.AVSession | null = null;
  private ctx: common.UIAbilityContext | null = null;
  private ready: boolean = false;
  private bgStarted: boolean = false;
  private tick: number = -1;
  private tickCount: number = 0;
  private speedValue: number = 1;

  /** 已请求播放：等 prepared 后自动起播 */
  private wantPlay: boolean = false;
  /**
   * 播放器里是否已经装着一个音源。
   *
   * 冷启动时只恢复了「上次听到哪首」，没有真的把音频塞进 AVPlayer（也不该自动播）。
   * 这时播放器还停在 idle，切歌/停表这类动作一个都执行不了——
   * 用户按播放就是「点了没反应」，按下一首反而正常。页面靠这个标识判断要不要先加载。
   */
  private loaded: boolean = false;
  /** 冷启动时 init 还没回来就点了播放：先记下意图，init 完成后再补一次 */
  private pending: PendingPlay | null = null;
  /** 起播后要跳到的位置（断点续播、恢复进度） */
  private wantSeek: number = 0;
  private metaTitle: string = '';
  private metaArtist: string = '';
  private metaAlbum: string = '';
  private metaId: string = '';
  private coverUrl: string = '';
  private coverPix: image.PixelMap | null = null;
  /** 已推给系统的时长，变了才重推元数据，避免每首都打一次 */
  private metaDuration: number = 0;
  /**
   * 当前这首在系统卡片上是不是「已收藏」。
   * 卡片的爱心是双向的：不推 isFavorite，系统就一直画空心，
   * 用户点了明明收藏成功了，界面却没变化，看起来就是「点了没反应」。
   */
  private favState: boolean = false;
  /** 当前音源（http 地址或本地绝对路径），用于判断「是不是同一首」 */
  private curSource: string = '';
  /** 本地播放时打开的 fd，换歌前必须关掉，否则泄漏 */
  private curFd: number = -1;

  onPlayingChange: (playing: boolean) => void = (playing: boolean) => {};
  onFinish: () => void = () => {};
  onProgress: (posMs: number, durMs: number) => void = (posMs: number, durMs: number) => {};
  /** 起播失败（文件损坏、音源 502 等），给页面一个提示的机会 */
  onError: (message: string) => void = (message: string) => {};
  /** 桌面卡片 / 锁屏 / 耳机线控上的「上一首」「下一首」 */
  onSkip: (forward: boolean) => void = (forward: boolean) => {};
  /** 卡片上点了「喜欢」，交给页面去改收藏 */
  onToggleFavorite: (assetId: string) => void = (assetId: string) => {};

  async init(ctx: common.UIAbilityContext): Promise<void> {
    this.ctx = ctx;
    try {
      this.player = await media.createAVPlayer();
      this.session = await avSession.createAVSession(ctx, 'gymusic', 'audio');
      /*
       * 激活必须放在「控制命令注册完、回跳入口设好」之后。
       * 系统播控中心 / HiCar 是在会话激活那一刻读取能力集的：
       * 若先 activate 再注册命令，车机侧会把它当成不完整的会话，
       * 媒体信息整块留空（或只显示应用名）。见文件末尾 activate 调用。
       */
      /*
       * 车机（HiCar）/ 控制中心的「回到应用」入口来自 AVSession 的 launchAbility。
       * 不设的话，手机上锁屏卡片还能显示个标题，车机侧却经常整块留空——
       * 因为它在拿不到回跳目标时会把媒体信息降级成占位。
       */
      try {
        const launchInfo: wantAgent.WantAgentInfo = {
          wants: [{
            bundleName: ctx.abilityInfo.bundleName,
            abilityName: ctx.abilityInfo.name
          }],
          actionType: wantAgent.OperationType.START_ABILITY,
          requestCode: 200,
          actionFlags: [wantAgent.WantAgentFlags.UPDATE_PRESENT_FLAG]
        };
        const launchAgent = await wantAgent.getWantAgent(launchInfo);
        await this.session.setLaunchAbility(launchAgent);
      } catch (e) {
        hilog.warn(0x0000, TAG, 'set launchAbility failed: %{public}s', (e as Error).message);
      }

      this.player.on('stateChange', (state: media.AVPlayerState) => {
        this.handleState(state);
      });

      this.player.on('error', (err: Error) => {
        /*
         * 换档 / 起播时的 seek 竞争会被 AVPlayer 报成 error，但它并不是
         * 「这首歌放不了」——播放器还停在可恢复状态。这类错误只记日志，
         * 不弹「播放失败」，否则用户切个音质就挨一记红字。
         */
        const m = err.message === undefined ? '' : err.message;
        if (m.indexOf('Operate Not Permit') >= 0 || m.indexOf('seek operation') >= 0 ||
          m.indexOf('current state is idle') >= 0) {
          hilog.warn(0x0000, TAG, 'ignored transient error: %{public}s', m);
          this.pushState();
          return;
        }
        hilog.error(0x0000, TAG, 'player error: %{public}s', m);
        this.wantPlay = false;
        this.onPlayingChange(false);
        this.pushState();
        this.onError(m);
      });

      // 锁屏 / 耳机 / 桌面卡片
      this.session.on('play', () => {
        const p = this.player;
        if (p !== null && (p.state === 'paused' || p.state === 'prepared' || p.state === 'completed')) {
          p.play().catch((e: Error) => {
            hilog.warn(0x0000, TAG, 'session play failed: %{public}s', e.message);
          });
        }
      });
      this.session.on('pause', () => {
        const p = this.player;
        if (p !== null && p.state === 'playing') {
          p.pause().catch((e: Error) => {
            hilog.warn(0x0000, TAG, 'session pause failed: %{public}s', e.message);
          });
        }
      });
      this.session.on('playNext', () => {
        this.onSkip(true);
      });
      this.session.on('playPrevious', () => {
        this.onSkip(false);
      });
      this.session.on('seek', (time: number) => {
        this.seek(time);
      });
      this.session.on('stop', () => {
        this.pause();
      });
      // 桌面/锁屏卡片上的心形按钮：注册了这个回调，系统才会把「喜欢」画出来
      this.session.on('toggleFavorite', (assetId: string) => {
        this.onToggleFavorite(assetId);
      });

      // 控制命令、launchAbility 都注册完了，最后激活会话，播控中心/HiCar 才能拿到完整能力集
      await this.session.activate();

      this.ready = true;
      this.startTick();
      /*
       * init 是异步的（createAVPlayer / createAVSession 都要等），冷启动后
       * 用户可能在它完成之前就按了播放。请求不能丢，建好立刻补执行，
       * 否则就是「第一次按播放没动静，按下一首才响」。
       */
      const pend = this.pending;
      this.pending = null;
      if (pend !== null) {
        this.play(pend.url, pend.title, pend.artist, pend.id, pend.startMs, pend.coverUrl, pend.album);
      }
    } catch (e) {
      hilog.error(0x0000, TAG, 'init failed: %{public}s', (e as Error).message);
      this.ready = false;
    }
  }

  /** 页面收藏成功/取消后同步过来，卡片上的心才会跟着亮或灭 */
  setFavoriteState(v: boolean): void {
    if (this.favState === v) return;
    this.favState = v;
    this.pushState();
  }

  private closeFd(): void {
    if (this.curFd >= 0) {
      try {
        fileIo.closeSync(this.curFd);
      } catch (e) {
        hilog.warn(0x0000, TAG, 'close fd failed');
      }
      this.curFd = -1;
    }
  }

  /**
   * 申请音频长时任务：没有它，应用退到后台很快就会被系统冻结，歌跟着断。
   * 失败不阻塞播放，只是后台存活时间会短。
   */
  private async ensureBackground(): Promise<void> {
    if (this.bgStarted || this.ctx === null) return;
    try {
      const info: wantAgent.WantAgentInfo = {
        wants: [{
          bundleName: this.ctx.abilityInfo.bundleName,
          abilityName: this.ctx.abilityInfo.name
        }],
        actionType: wantAgent.OperationType.START_ABILITY,
        requestCode: 100,
        actionFlags: [wantAgent.WantAgentFlags.UPDATE_PRESENT_FLAG]
      };
      const agent = await wantAgent.getWantAgent(info);
      await backgroundTaskManager.startBackgroundRunning(
        this.ctx, backgroundTaskManager.BackgroundMode.AUDIO_PLAYBACK, agent);
      this.bgStarted = true;
      hilog.info(0x0000, TAG, 'audio background task started');
    } catch (e) {
      hilog.error(0x0000, TAG, 'start background failed: %{public}s', (e as Error).message);
    }
  }

  private handleState(state: media.AVPlayerState): void {
    const p = this.player;
    if (p === null) return;

    if (state === 'initialized') {
      // 设完 url 才进这里，此时 prepare 才合法
      p.prepare().then(() => {
        // prepared 由 stateChange 统一处理，这里只兜住异常
      }).catch((e: Error) => {
        hilog.error(0x0000, TAG, 'prepare failed: %{public}s', e.message);
        this.wantPlay = false;
        this.onError(e.message);
      });
    } else if (state === 'prepared') {
      if (this.speedValue !== 1) {
        try {
          p.setSpeed(this.speedValue);
        } catch (e) {
          hilog.warn(0x0000, TAG, 'setSpeed failed');
        }
      }
      this.applyMeta();
      this.pushState();
      if (this.wantPlay) {
        this.wantPlay = false;
        const at = this.wantSeek;
        this.wantSeek = 0;
        /*
         * 先 seek 再 play。prepared 是唯一能保证 seek 合法的状态；
         * 以前是先 play()（异步）再立刻 seek，状态已经切走时系统会抛
         * 「Operate Not Permit: The current state is idle, seek operation…」，
         * 用户看到的就是一条「播放失败」。
         */
        const start = (): void => {
          p.play().then(() => {}).catch((e: Error) => {
            hilog.error(0x0000, TAG, 'play failed: %{public}s', e.message);
            this.onError(e.message);
          });
        };
        if (at > 0) {
          // AVPlayer.seek 是同步接口：放在 play 之前调，状态一定还是 prepared
          try {
            p.seek(at);
          } catch (e) {
            hilog.warn(0x0000, TAG, 'seek after prepare failed: %{public}s', (e as Error).message);
          }
        }
        start();
      }
    } else if (state === 'playing') {
      this.onPlayingChange(true);
      this.pushState();
    } else if (state === 'paused') {
      this.onPlayingChange(false);
      this.pushState();
    } else if (state === 'completed') {
      this.onPlayingChange(false);
      this.pushState();
      this.onFinish();
    } else if (state === 'stopped' || state === 'idle') {
      this.pushState();
    }
  }

  /**
   * 推送媒体元数据（含封面），让锁屏 / 灵动岛 / 桌面卡片 / HiCar 车机有画面。
   *
   * HiCar 的音频元数据（歌名/歌手/专辑/时长）只在「音频播放状态发生变化」时
   * 由手机 HiCar App 转发给车机，而且依赖播控中心里 assetId 对应的 AVMetadata。
   * 所以：切歌第一时刻就要把新歌元数据推下去，并配合一次 BUFFERING 状态变化，
   * 不能等到 prepared 才推——否则车机一直认为「状态没变」，仍显示上一首或空白。
   */
  private applyMeta(): void {
    if (this.session === null) return;
    const meta: avSession.AVMetadata = {
      assetId: this.metaId,
      title: this.metaTitle,
      artist: this.metaArtist,
      album: this.metaAlbum.length > 0 ? this.metaAlbum : 'GY Music'
    };
    /*
     * duration 必须给，单位毫秒。卡片上的「03:45」总时长就是从这里取的；
     * 不给的话有些机型会把进度条画成一条空槽，或者干脆把整块控制区收起来，
     * 只留封面和歌名（上一版就是这样退化的）。
     */
    if (this.metaDuration > 0) {
      meta.duration = this.metaDuration;
    }
    if (this.coverPix !== null) {
      meta.mediaImage = this.coverPix;
    }
    this.session.setAVMetadata(meta).then(() => {}).catch(() => {});
  }

  /**
   * 推送播放状态与进度。
   *
   * position / bufferedTime 一定要给：系统卡片只有在拿到进度数据时
   * 才会展开成「封面 + 歌名 + 歌手 + 进度条 + 时间 + 控制键」的完整形态。
   * 光给 state 时卡片会退化成只剩标题的一小块，连播放键都没有。
   */
  private pushState(buffering: boolean = false): void {
    if (this.session === null) return;
    const p = this.player;
    if (p === null) return;
    let st: avSession.PlaybackState = avSession.PlaybackState.PLAYBACK_STATE_PREPARE;
    if (buffering) {
      // 切歌/起播瞬间主动报一次 BUFFERING：制造一次播放状态变化，
      // HiCar 才会重新向车机推送新这首歌的元数据（否则状态没变、车机不刷新）
      st = avSession.PlaybackState.PLAYBACK_STATE_BUFFERING;
    } else if (p.state === 'playing') {
      st = avSession.PlaybackState.PLAYBACK_STATE_PLAY;
    } else if (p.state === 'paused') {
      st = avSession.PlaybackState.PLAYBACK_STATE_PAUSE;
    } else if (p.state === 'completed') {
      st = avSession.PlaybackState.PLAYBACK_STATE_COMPLETED;
    }
    // 时长刚拿到（prepared 之后才有）时补推一次元数据，卡片才会显示总时长
    if (p.duration > 0 && p.duration !== this.metaDuration) {
      this.metaDuration = p.duration;
      this.applyMeta();
    }
    const state: avSession.AVPlaybackState = {
      state: st,
      speed: this.speedValue,
      position: {
        elapsedTime: p.currentTime,
        updateTime: Date.now()
      },
      bufferedTime: p.duration,
      // 爱心状态：卡片靠它决定画空心还是实心
      isFavorite: this.favState
    };
    this.session.setAVPlaybackState(state).then(() => {}).catch(() => {});
  }

  /**
   * 取封面并转成 PixelMap。桌面卡片的封面只认 PixelMap，
   * 直接给 URL 是不生效的，所以这里自己下载一次（400px 足够，别太大）。
   */
  private async refreshCover(url: string, id: string): Promise<void> {
    if (this.session === null || url.length === 0) return;
    if (url === this.coverUrl && this.coverPix !== null) return;
    const req = http.createHttp();
    try {
      const resp = await req.request(url, {
        method: http.RequestMethod.GET,
        expectDataType: http.HttpDataType.ARRAY_BUFFER,
        connectTimeout: 6000,
        readTimeout: 6000
      });
      if (resp.responseCode !== 200) return;
      const buf = resp.result as ArrayBuffer;
      if (buf === undefined || buf.byteLength === 0) return;
      const src = image.createImageSource(buf);
      const pix = await src.createPixelMap({ desiredSize: { width: 400, height: 400 } });
      await src.release();
      // 下载期间已经切歌了：这张图属于上一首，丢掉，别把旧封面贴到新歌上
      if (this.metaId !== id) {
        return;
      }
      this.coverPix = pix;
      this.coverUrl = url;
      this.applyMeta();
      hilog.info(0x0000, TAG, 'cover ready');
    } catch (e) {
      hilog.warn(0x0000, TAG, 'load cover failed: %{public}s', (e as Error).message);
    } finally {
      req.destroy();
    }
  }

  /**
   * 封面晚一步才到手时单独补一次。
   *
   * 起播那一刻还没有专辑图（在线歌很常见），服务端补回来之后只需要
   * 更新卡片和锁屏，不能为了换张图把整条流重开——那会断掉正在听的歌。
   */
  updateCover(url: string): void {
    if (url.length === 0) return;
    this.refreshCover(url, this.metaId);
  }

  private startTick(): void {
    if (this.tick >= 0) {
      clearInterval(this.tick);
    }
    this.tick = setInterval(() => {
      const p = this.player;
      if (p === null) return;
      const st = p.state;
      if (st === 'playing' || st === 'paused' || st === 'prepared') {
        this.onProgress(p.currentTime, p.duration);
        this.tickCount++;
        // 每 1s 给系统卡片推一次进度，卡片上的时间才会走
        if (this.tickCount % 2 === 0) {
          this.pushState();
        }
      }
    }, 500);
  }

  get isReady(): boolean {
    return this.ready;
  }

  /** 是否已经有音源装进播放器（冷启动只恢复队列，音频是懒加载的） */
  get hasSource(): boolean {
    return this.player !== null && this.loaded;
  }

  get isPlaying(): boolean {
    return this.player !== null && this.player.state === 'playing';
  }

  get position(): number {
    return this.player === null ? 0 : this.player.currentTime;
  }

  get duration(): number {
    return this.player === null ? 0 : this.player.duration;
  }

  get currentUrl(): string {
    if (this.player === null) return '';
    const u = this.player.url;
    return u === undefined ? '' : u;
  }

  /**
   * 切歌 / 起播。方法本身不等真正出声——出声由 prepared 回调触发，
   * 这样既不会在 idle 状态调 play 报错，也不会因为网络慢卡住 UI。
   */
  async play(url: string, title: string, artist: string, id: string,
             startMs: number = 0, coverUrl: string = '', album: string = ''): Promise<void> {
    const p = this.player;
    if (p === null) {
      /*
       * 播放器还没建好（冷启动最常见的时序）：不能直接 return，
       * 那样这次点击就凭空消失了。记下来，init 完成后自动补放。
       */
      if (url.length > 0) {
        this.pending = { url, title, artist, album, id, startMs, coverUrl };
      }
      return;
    }
    if (url.length === 0) {
      this.onError('播放地址为空');
      return;
    }

    this.metaTitle = title;
    this.metaArtist = artist;
    this.metaAlbum = album;
    this.metaId = id;
    // 时长是上一首的，先清零；prepared 之后拿到新时长再补推
    this.metaDuration = 0;
    // 爱心也先灭掉，页面 play 之后会按真实收藏状态再推一次
    this.favState = false;
    if (coverUrl !== this.coverUrl) {
      // 换歌先清掉旧封面，避免卡片上出现上一首的脸
      this.coverPix = null;
      this.coverUrl = '';
    }
    this.ensureBackground();
    /*
     * 切歌第一时间推新歌元数据 + BUFFERING 状态。
     * HiCar 车机侧的歌名/歌手/专辑是在「播放状态变化时」由手机 HiCar App
     * 从播控中心取走转发的；等到 prepared 才推、且中间没有状态变化的话，
     * 车机不会重新拉，就会一直停在上一首或空白。
     */
    this.applyMeta();
    this.pushState(true);

    const isRemote = url.startsWith('http://') || url.startsWith('https://');
    const same = this.curSource === url;
    if (same) {
      if (p.state === 'playing') return;
      if (p.state === 'paused') {
        await p.play();
        return;
      }
      if (p.state === 'prepared') {
        try {
          if (startMs > 0) await p.seek(startMs);
          await p.play();
        } catch (e) {
          hilog.warn(0x0000, TAG, 'resume failed: %{public}s', (e as Error).message);
        }
        return;
      }
      if (p.state === 'completed') {
        try {
          await p.seek(0);
          await p.play();
        } catch (e) {
          hilog.warn(0x0000, TAG, 'replay failed: %{public}s', (e as Error).message);
        }
        return;
      }
      if (p.state === 'initialized') {
        // 正在准备同一首：只补一个意图，别重置
        this.wantPlay = true;
        if (startMs > 0) this.wantSeek = startMs;
        return;
      }
    }

    this.wantPlay = true;
    this.wantSeek = startMs;
    this.loaded = false;
    if (p.state !== 'idle') {
      try {
        await p.reset();
      } catch (e) {
        hilog.warn(0x0000, TAG, 'reset failed: %{public}s', (e as Error).message);
      }
    }
    // reset 之后播放器已释放上一个源，这时才能安全关 fd
    this.closeFd();

    /**
     * 设源必须在 idle 状态。远程直接给 url；
     * 本地文件不能用 file://（AVPlayer 只认 fd:// 和网络地址，
     * 传 file:// 会报 "The input parameter is not fd:// or network address"），
     * 必须自己 open 出 fd 再给 fdSrc。
     */
    try {
      if (isRemote) {
        p.url = url;
      } else {
        const f = fileIo.openSync(url, fileIo.OpenMode.READ_ONLY);
        this.curFd = f.fd;
        p.fdSrc = {
          fd: f.fd,
          offset: 0,
          length: fileIo.statSync(url).size
        };
      }
      this.curSource = url;
      this.loaded = true;
      this.refreshCover(coverUrl, this.metaId);
    } catch (e) {
      this.onError('切换音源失败：' + (e as Error).message);
    }
  }

  async toggle(): Promise<void> {
    const p = this.player;
    if (p === null) return;
    if (p.state === 'playing') {
      await p.pause();
    } else if (p.state === 'paused' || p.state === 'prepared' || p.state === 'completed') {
      if (p.state === 'completed') await p.seek(0);
      await p.play();
    } else if (p.state === 'initialized') {
      /*
       * 正在加载（点了播放但还没 prepared）：这里只能改「起播意图」。
       * 再点一次是撤掉（缓冲时按暂停要真的停），再点回来就恢复：
       * prepared 之后按 wantPlay 决定是否出声。
       */
      this.wantPlay = !this.wantPlay;
      this.onPlayingChange(this.wantPlay);
    }
  }

  async pause(): Promise<void> {
    const p = this.player;
    if (p !== null && p.state === 'playing') {
      await p.pause();
    }
  }

  seek(ms: number): void {
    const p = this.player;
    if (p === null) return;
    if (p.state !== 'prepared' && p.state !== 'playing' && p.state !== 'paused' && p.state !== 'completed') {
      this.wantSeek = ms;
      return;
    }
    const target = Math.max(0, Math.min(ms, p.duration));
    try {
      p.seek(target);
    } catch (e) {
      hilog.warn(0x0000, TAG, 'seek failed');
    }
  }

  setSpeed(speed: number): void {
    this.speedValue = speed;
    const p = this.player;
    if (p === null) return;
    if (p.state === 'prepared' || p.state === 'playing' || p.state === 'paused') {
      try {
        p.setSpeed(speed);
        this.pushState();
      } catch (e) {
        hilog.warn(0x0000, TAG, 'setSpeed failed');
      }
    }
  }

  async stop(): Promise<void> {
    this.loaded = false;
    this.pending = null;
    if (this.tick >= 0) {
      clearInterval(this.tick);
      this.tick = -1;
    }
    if (this.player === null) return;
    try {
      await this.player.stop();
    } catch (e) {
      hilog.warn(0x0000, TAG, 'stop failed');
    }
    this.closeFd();
    await this.session?.destroy();
    await this.player.release();
    this.player = null;
    this.session = null;
  }
}
