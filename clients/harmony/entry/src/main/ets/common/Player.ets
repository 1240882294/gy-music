import { media } from '@kit.MediaKit';
import { avSession } from '@kit.AVSessionKit';
import { common } from '@kit.AbilityKit';
import { hilog } from '@kit.PerformanceAnalysisKit';

const TAG = 'GYPlayer';

/**
 * 播放内核。
 *
 * AVPlayer 负责解码，AVSession 负责「系统层面认得你在放音乐」——
 * 有了它才有锁屏卡片、耳机线控、播放控制中心；
 * 没有它，应用一进后台就会被挂起，声音直接断。
 *
 * 进度条用 500ms 轮询读 currentTime：比 timeUpdate 回调更可控，
 * 暂停、拖动、切歌时都不会残留一个跑飞的位置。
 */
export class Player {
  private player: media.AVPlayer | null = null;
  private session: avSession.AVSession | null = null;
  private ready: boolean = false;
  private tick: number = -1;
  private speedValue: number = 1;

  onPlayingChange: (playing: boolean) => void = (playing: boolean) => {};
  onFinish: () => void = () => {};
  onProgress: (posMs: number, durMs: number) => void = (posMs: number, durMs: number) => {};

  async init(ctx: common.UIAbilityContext): Promise<void> {
    try {
      this.player = await media.createAVPlayer();
      this.session = await avSession.createAVSession(ctx, 'gymusic', 'audio');
      await this.session.activate();

      this.player.on('stateChange', (state: media.AVPlayerState) => {
        if (state === 'initialized') {
          this.player?.prepare();
        } else if (state === 'prepared') {
          // 换曲后把倍速补回去，否则第二首开始又变回 1.0
          if (this.speedValue !== 1) {
            this.player?.setSpeed(this.speedValue);
          }
        } else if (state === 'playing') {
          this.onPlayingChange(true);
        } else if (state === 'paused') {
          this.onPlayingChange(false);
        } else if (state === 'completed') {
          this.onPlayingChange(false);
          this.onFinish();
        }
      });

      this.player.on('error', (err: Error) => {
        hilog.error(0x0000, TAG, 'player error: %{public}s', err.message);
        this.onPlayingChange(false);
      });

      // 锁屏 / 耳机按键
      this.session.on('play', () => {
        this.player?.play();
      });
      this.session.on('pause', () => {
        this.player?.pause();
      });

      this.ready = true;
      this.startTick();
    } catch (e) {
      hilog.error(0x0000, TAG, 'init failed: %{public}s', (e as Error).message);
      this.ready = false;
    }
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
      }
    }, 500);
  }

  get isReady(): boolean {
    return this.ready;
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

  async play(url: string, title: string, artist: string, id: string): Promise<void> {
    if (this.player === null) return;
    // 同一首重复点：直接续播，不要重新 prepare（会从 0 开始，体验很差）
    if (this.player.url === url && this.player.state === 'paused') {
      await this.player.play();
      return;
    }
    if (this.player.url === url && this.player.state === 'playing') {
      return;
    }
    this.player.url = url;
    try {
      await this.player.prepare();
    } catch (e) {
      // stateChange 里的 prepare 可能已经先跑过，重复调用会报错，忽略即可
    }
    await this.player.play();
    if (this.speedValue !== 1) {
      try {
        this.player.setSpeed(this.speedValue);
      } catch (e) {
        hilog.warn(0x0000, TAG, 'setSpeed failed: %{public}s', (e as Error).message);
      }
    }

    if (this.session !== null) {
      const meta: avSession.AVMetadata = {
        assetId: id,
        title: title,
        artist: artist,
        album: 'GY Music'
      };
      await this.session.setAVMetadata(meta);
    }
  }

  async toggle(): Promise<void> {
    if (this.player === null) return;
    if (this.player.state === 'playing') {
      await this.player.pause();
    } else if (this.player.state === 'paused') {
      await this.player.play();
    }
  }

  async pause(): Promise<void> {
    if (this.player !== null && this.player.state === 'playing') {
      await this.player.pause();
    }
  }

  seek(ms: number): void {
    if (this.player === null) return;
    const target = Math.max(0, Math.min(ms, this.player.duration));
    this.player.seek(target);
  }

  setSpeed(speed: number): void {
    this.speedValue = speed;
    if (this.player === null) return;
    try {
      this.player.setSpeed(speed);
    } catch (e) {
      hilog.warn(0x0000, TAG, 'setSpeed failed: %{public}s', (e as Error).message);
    }
  }

  async stop(): Promise<void> {
    if (this.tick >= 0) {
      clearInterval(this.tick);
      this.tick = -1;
    }
    if (this.player === null) return;
    await this.player.stop();
    await this.session?.destroy();
    await this.player.release();
    this.player = null;
    this.session = null;
  }
}
