import { AbilityConstant, UIAbility, Want } from '@kit.AbilityKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { window } from '@kit.ArkUI';

const TAG = 'GYMusic';

export default class EntryAbility extends UIAbility {
  onCreate(want: Want, launchParam: AbilityConstant.LaunchParam): void {
    hilog.info(0x0000, TAG, 'Ability onCreate');
    // 沉浸式：音乐 App 必须让内容铺到状态栏下面，否则顶栏会有一条黑边
    let win = window.getLastWindow(this.context);
    win.then((w: window.Window) => {
      w.setWindowLayoutFullScreen(true);
      w.setWindowSystemBarProperties({
        statusBarContentColor: '#ECECF1',
        navigationBarContentColor: '#ECECF1'
      });
    }).catch((e: Error) => {
      hilog.warn(0x0000, TAG, 'set full screen failed: %{public}s', e.message);
    });
  }

  onWindowStageCreate(windowStage: window.WindowStage): void {
    windowStage.loadContent('pages/Index', (err) => {
      if (err.code) {
        hilog.error(0x0000, TAG, 'loadContent failed: %{public}s', JSON.stringify(err));
        return;
      }
      hilog.info(0x0000, TAG, 'loadContent ok');
    });
  }

  onDestroy(): void {
    hilog.info(0x0000, TAG, 'Ability onDestroy');
  }
}
