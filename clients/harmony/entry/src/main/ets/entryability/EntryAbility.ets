import { AbilityConstant, UIAbility, Want } from '@kit.AbilityKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { window } from '@kit.ArkUI';

const TAG = 'GYMusic';
const BG = '#F4F1EB';

export default class EntryAbility extends UIAbility {
  onCreate(want: Want, launchParam: AbilityConstant.LaunchParam): void {
    hilog.info(0x0000, TAG, 'Ability onCreate');
    this.paintSystemBars();
  }

  onWindowStageCreate(windowStage: window.WindowStage): void {
    // 主窗口上再设一次：onCreate 阶段拿到的窗口有时还不是最终窗口，
    // 只在 onCreate 里设会出现「状态栏还是白色」的情况
    try {
      const w = windowStage.getMainWindowSync();
      this.applyBars(w);
    } catch (e) {
      hilog.warn(0x0000, TAG, 'main window not ready: %{public}s', (e as Error).message);
    }

    windowStage.loadContent('pages/Index', (err) => {
      if (err.code) {
        hilog.error(0x0000, TAG, 'loadContent failed: %{public}s', JSON.stringify(err));
        return;
      }
      // 页面加载完再刷一次，避免启动瞬间闪白条
      this.paintSystemBars();
      hilog.info(0x0000, TAG, 'loadContent ok');
    });
  }

  private paintSystemBars(): void {
    window.getLastWindow(this.context).then((w: window.Window) => {
      this.applyBars(w);
    }).catch((e: Error) => {
      hilog.warn(0x0000, TAG, 'get last window failed: %{public}s', e.message);
    });
  }

  /**
   * 状态栏 / 导航条跟页面同一个底色（暖纸）、深色图标。
   * 不用 setWindowLayoutFullScreen：全屏后页面要自己算安全区，
   * 各机型状态栏高度不一致，容易出现内容被状态栏压住。
   */
  private applyBars(w: window.Window): void {
    /*
     * 窗口自身底色。HarmonyOS 的窗口默认背景是白色，页面只铺满「内容区」，
     * 于是分屏 / 悬浮窗 / 多任务卡片这些「窗口被缩小」的场景里，
     * 圆角与四周会露出一圈白边。把窗口底色刷成同一个纸色即可。
     * 注意它和 statusBarColor 是两码事，必须单独设。
     */
    try {
      w.setWindowBackgroundColor(BG);
    } catch (e) {
      hilog.warn(0x0000, TAG, 'set window background failed: %{public}s', (e as Error).message);
    }
    w.setWindowSystemBarProperties({
      statusBarColor: BG,
      statusBarContentColor: '#17191D',
      navigationBarColor: BG,
      navigationBarContentColor: '#17191D'
    }).catch((e: Error) => {
      hilog.warn(0x0000, TAG, 'set system bar failed: %{public}s', e.message);
    });
  }

  onDestroy(): void {
    hilog.info(0x0000, TAG, 'Ability onDestroy');
  }
}
