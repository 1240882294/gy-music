import { common } from '@kit.AbilityKit';
import { promptAction } from '@kit.ArkUI';
import { Api, Track } from '../common/Api';
import { Player } from '../common/Player';

@Entry
@Component
struct Index {
  @State connected: boolean = false;
  @State tracks: Track[] = [];
  @State current: Track | null = null;
  @State playing: boolean = false;
  @State busy: boolean = false;
  @State msg: string = '';

  @State serverInput: string = '';
  @State userInput: string = 'admin';
  @State passInput: string = '';

  private api: Api = new Api();
  private player: Player = new Player();

  aboutToAppear(): void {
    const ctx = getContext(this) as common.UIAbilityContext;
    this.api.init(ctx).then(() => {
      this.player.onPlayingChange = (p: boolean) => {
        this.playing = p;
      };
      this.player.onFinish = () => {
        this.playNext();
      };
      this.player.init(ctx).then(() => {
        if (this.api.token.length > 0 && this.api.base.length > 0) {
          this.connected = true;
          this.loadTracks();
        }
      });
    });
  }

  aboutToDisappear(): void {
    this.player.stop();
  }

  async loadTracks(): Promise<void> {
    try {
      const list = await this.api.tracks(100);
      this.tracks = list;
    } catch (e) {
      this.msg = (e as Error).message;
    }
  }

  async connect(): Promise<void> {
    if (this.serverInput.length === 0) {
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
      await this.loadTracks();
    } catch (e) {
      this.msg = (e as Error).message;
    } finally {
      this.busy = false;
    }
  }

  async playTrack(t: Track): Promise<void> {
    this.current = t;
    try {
      await this.player.play(this.api.streamUrl(t.id), t.title, t.artist, String(t.id));
    } catch (e) {
      promptAction.showToast({ message: (e as Error).message });
    }
  }

  playNext(): void {
    if (this.current === null) return;
    const i = this.tracks.findIndex((x: Track) => x.id === this.current?.id);
    const next = this.tracks.length > i + 1 ? this.tracks[i + 1] : null;
    if (next !== null) {
      this.playTrack(next);
    }
  }

  @Builder
  TrackRow(t: Track) {
    Row({ space: 12 }) {
      // 封面占位：首字 + 渐变
      Stack() {
        Text(t.title.length > 0 ? t.title.substring(0, 1) : '♪')
          .fontSize(18)
          .fontColor('#ECE8FF')
      }
      .width(48)
      .height(48)
      .borderRadius(12)
      .linearGradient({
        angle: 135,
        colors: [['#4B3E8A', 0.0], ['#1D1A2E', 1.0]]
      })

      Column({ space: 3 }) {
        Text(t.title)
          .fontSize(15)
          .fontColor(this.current !== null && this.current.id === t.id ? '#A78BFA' : '#ECECF1')
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
        Text(t.artist + (t.album.length > 0 ? ' · ' + t.album : ''))
          .fontSize(11)
          .fontColor('#8B8B98')
          .maxLines(1)
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start)

      Text(t.format.toUpperCase())
        .fontSize(10)
        .fontColor('#6B6B78')
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: 8, bottom: 8 })
    .onClick(() => {
      this.playTrack(t);
    })
  }

  @Builder
  ConnectPanel() {
    Column({ space: 14 }) {
      Text('GY Music')
        .fontSize(32)
        .fontWeight(FontWeight.Bold)
        .fontColor('#ECECF1')
      Text('连接你的自托管音乐库')
        .fontSize(13)
        .fontColor('#8B8B98')

      TextInput({ placeholder: 'http://192.168.1.20:8080', text: this.serverInput })
        .onChange((v: string) => { this.serverInput = v; })
        .height(46)
        .backgroundColor('#16161E')
        .fontColor('#ECECF1')
        .borderRadius(12)

      TextInput({ placeholder: '用户名', text: this.userInput })
        .onChange((v: string) => { this.userInput = v; })
        .height(46)
        .backgroundColor('#16161E')
        .fontColor('#ECECF1')
        .borderRadius(12)

      TextInput({ placeholder: '密码', text: this.passInput })
        .type(InputType.Password)
        .onChange((v: string) => { this.passInput = v; })
        .height(46)
        .backgroundColor('#16161E')
        .fontColor('#ECECF1')
        .borderRadius(12)

      if (this.msg.length > 0) {
        Text(this.msg).fontSize(12).fontColor('#F2657A')
      }

      Button(this.busy ? '连接中…' : '连接')
        .width('100%')
        .height(48)
        .backgroundColor('#A78BFA')
        .fontColor('#0B0B10')
        .borderRadius(14)
        .enabled(!this.busy)
        .onClick(() => { this.connect(); })
    }
    .width('100%')
    .height('100%')
    .padding(28)
    .justifyContent(FlexAlign.Center)
  }

  build() {
    Column() {
      if (!this.connected) {
        this.ConnectPanel()
      } else {
        // 顶栏
        Row() {
          Column({ space: 4 }) {
            Text('GY Music')
              .fontSize(24)
              .fontWeight(FontWeight.Bold)
              .fontColor('#ECECF1')
            Text(this.tracks.length.toString() + ' 首')
              .fontSize(11)
              .fontColor('#8B8B98')
          }
          .alignItems(HorizontalAlign.Start)
          .layoutWeight(1)

          Text('退出')
            .fontSize(13)
            .fontColor('#8B8B98')
            .onClick(() => {
              this.connected = false;
              this.api.token = '';
            })
        }
        .width('100%')
        .padding({ left: 20, right: 20, top: 14, bottom: 10 })

        List({ space: 2 }) {
          ForEach(this.tracks, (t: Track) => {
            ListItem() {
              this.TrackRow(t)
            }
          }, (t: Track) => t.id.toString())
        }
        .layoutWeight(1)
        .scrollBar(BarState.Off)

        // 迷你播放条
        if (this.current !== null) {
          Row({ space: 12 }) {
            Column({ space: 3 }) {
              Text(this.current.title)
                .fontSize(14)
                .fontColor('#ECECF1')
                .maxLines(1)
              Text(this.current.artist)
                .fontSize(11)
                .fontColor('#8B8B98')
                .maxLines(1)
            }
            .alignItems(HorizontalAlign.Start)
            .layoutWeight(1)

            Button(this.playing ? '暂停' : '播放')
              .height(34)
              .fontSize(13)
              .backgroundColor('#2A2440')
              .fontColor('#C4B5FD')
              .borderRadius(17)
              .onClick(() => { this.player.toggle(); })

            Button('下一首')
              .height(34)
              .fontSize(13)
              .backgroundColor('#1A1A24')
              .fontColor('#8B8B98')
              .borderRadius(17)
              .onClick(() => { this.playNext(); })
          }
          .width('100%')
          .padding({ left: 16, right: 16, top: 12, bottom: 12 })
          .backgroundColor('#121218')
          .borderRadius({ topLeft: 22, topRight: 22 })
        }
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor('#07070A')
  }
}
