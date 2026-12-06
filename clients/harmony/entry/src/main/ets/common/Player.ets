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
 */
export class Player {
  private player: media.AVPlayer | null = null;
  private session: avSession.AVSession | null = null;
  private ready: boolean = false;

  onPlayingChange: (playing: boolean) => void = (playing: boolean) => {};
  onFinish: () => void = () => {};

  async init(ctx: common.UIAbilityContext): Promise<void> {
    try {
      this.player = await media.createAVPlayer();
      this.session = await avSession.createAVSession(ctx, 'gymusic', 'audio');
      await this.session.activate();

      this.player.on('stateChange', (state: media.AVPlayerState) => {
        if (state === 'initialized') {
          this.player?.prepare();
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
    } catch (e) {
      hilog.error(0x0000, TAG, 'init failed: %{public}s', (e as Error).message);
      this.ready = false;
    }
  }

  get isReady(): boolean {
    return this.ready;
  }

  async play(url: string, title: string, artist: string, id: string): Promise<void> {
    if (this.player === null) return;
    // 同一首重复点：直接续播，不要重新 prepare（会从 0 开始，体验很差）
    if (this.player.url === url && this.player.state === 'paused') {
      await this.player.play();
      return;
    }
    this.player.url = url;
    await this.player.prepare();
    await this.player.play();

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

  async stop(): Promise<void> {
    if (this.player === null) return;
    await this.player.stop();
    await this.session?.destroy();
    await this.player.release();
    this.player = null;
    this.session = null;
  }
}
