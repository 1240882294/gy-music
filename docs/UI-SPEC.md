# Lyra · 客户端 UI 规范

参考 LyraNest 的设计语言，为手机（Android / HarmonyOS）、桌面（Windows）统一的一套视觉与交互规则。
原型：`clients/prototype/index.html`（可直接双击打开，纯静态无依赖）。

---

## 1. 设计基调

| 维度 | 取值 | 说明 |
|---|---|---|
| 背景 | `#07070a` / `#0b0b11` | 近黑，不用纯黑（纯黑在 OLED 上边缘发灰） |
| 卡片 | `rgba(255,255,255,.045)` | 靠亮度而非描边区分层级 |
| 描边 | `rgba(255,255,255,.06~.08)` | 只在需要分隔时出现 |
| 主色 | `#a78bfa` → `#7c5cf5` | 紫，只用于强调：播放按钮、当前项、进度条 |
| 正文 | `#f0f1f6` | 不用纯白，降低夜间刺眼 |
| 次要文字 | `#8b8b98` | 副标题、歌手名、说明 |
| 圆角 | 26 / 20 / 14 | 大卡 / 中卡 / 小控件 |

**一条原则**：界面里 90% 是灰阶，颜色只在"要你点"和"正在播"的地方出现。这是这类播放器高级感的来源。

---

## 2. 毛玻璃（Dock 与播放条）

```css
background: linear-gradient(180deg, rgba(38,38,48,.58), rgba(18,18,24,.78));
backdrop-filter: blur(34px) saturate(180%);
-webkit-backdrop-filter: blur(34px) saturate(180%);
border: 1px solid rgba(255,255,255,.1);
box-shadow:
  0 16px 44px -12px rgba(0,0,0,.85),      /* 外投影，浮起来 */
  inset 0 1px 0 rgba(255,255,255,.12);    /* 顶部内高光，玻璃边缘 */
```

三个细节决定成败：

1. **必须加 `inset 0 1px 0 rgba(255,255,255,.12)`**。没有这行内高光，毛玻璃会变成"半透明塑料"。
2. **`saturate(180%)` 不能省**。只 blur 不饱和，底色会发灰。
3. **背景必须是渐变不是纯色**。纯色 + blur 看不出玻璃厚度。

性能提醒：`backdrop-filter` 在低端安卓机上是 GPU 大户。列表滚动时给 dock 加 `will-change: transform`，或者滚动期间临时降级为 `rgba(18,18,24,.92)` 无 blur。

---

## 3. 歌词页

### 3.1 渐变文字

```css
.lyric-line.cur {
  background: linear-gradient(92deg, #ddd6fe 0%, #a78bfa 38%, #7dd3fc 78%, #f0abfc 100%);
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
  filter: drop-shadow(0 4px 18px rgba(167,139,250,.45));
}
```

- 渐变角度 **92deg**（接近水平但略微上扬），纯 90deg 会显得死板。
- 四个色停：淡紫 → 紫 → 天蓝 → 粉。两端浅、中间饱和，文字收缩时仍有层次。
- `drop-shadow` 用主色而不是黑色，制造"发光"而不是"投影"。

### 3.2 背景光晕

```css
background:
  radial-gradient(90% 55% at 50% 0%,  rgba(124,92,245,.42), transparent 62%),
  radial-gradient(70% 45% at 15% 45%, rgba(56,189,248,.16), transparent 65%),
  radial-gradient(80% 50% at 90% 70%, rgba(236,72,153,.14), transparent 65%),
  #08080c;
```

正式实现时应取**当前专辑封面主色**动态生成这三个 radial-gradient，而不是写死。取色用 Android `Palette` / 鸿蒙 `image.getColorSpace` 或服务端预计算，把色值随曲目下发。

### 3.3 歌词滚动

- 上下用 `mask-image` 渐隐，不要用遮罩 div（遮罩会挡住点击）。
- 当前行 `scrollIntoView({ block: 'center', behavior: 'smooth' })`。
- 未播放行 `rgba(255,255,255,.34)`，不要低于 .3，否则在户外看不清。

---

## 4. 布局差异

| | 手机（390×844） | 桌面（≥1200） |
|---|---|---|
| 导航 | 底部 Dock，5 项，中间圆形凸起 | 左侧竖栏 216px |
| 播放 | 底部 mini bar + 全屏歌词页 | 右侧栏常驻 + 底部通栏播放条 |
| 列表 | 横滑 | 网格 `auto-fill minmax(112px, 1fr)` |
| 信息密度 | 一屏 2.5 个区块 | 一屏 5 个区块 |

**同一套 DOM，靠 `.device.phone / .device.desktop` 两个类切换 grid areas**，不做两套页面。这样客户端可以用同一份 Web 技术栈（Tauri / Flutter Web / ArkWeb）复用。

---

## 5. 内外网自动探测（客户端逻辑）

服务端提供 `GET /api/v1/system/network` 返回候选地址，客户端按下面算法选路：

```
1. 读本地缓存的"上次成功地址"，优先直连（跳过探测，最快）
2. 同时（并发）对候选地址发 GET /healthz，超时 800ms
   候选来源：服务端返回的 lanUrls + publicUrl + 用户手填
3. 取第一个成功且 RTT 最小的
4. 连续 2 次请求失败 → 标记该地址失效，自动切下一条
5. 网络变化（WiFi↔蜂窝、切换 SSID）→ 清空缓存重探
```

**关键约束：**

- 探测必须**并发**。串行在公网慢链路上会卡 3 秒以上，用户直接感知为"App 打不开"。
- 超时 **800ms**。内网正常 <50ms，超过 800ms 说明这条路不通，不值得等。
- **不要在 UI 上暴露"正在探测"**。静默完成，只在设置页显示结果。
- 探测失败时回退到"上次可用地址"，哪怕它可能已经不通——比直接报错体验好。

界面上用一个状态点表达，不打扰用户：

| 状态 | 显示 |
|---|---|
| 内网 | 绿点 + "内网直连 · 12ms" |
| 公网 | 黄点 + "公网 · 86ms" |
| 全失败 | 红点 + "连接失败，点击重试" |

---

## 6. 各端落地建议

| 端 | 实现 | 毛玻璃 | 渐变文字 | 备注 |
|---|---|---|---|---|
| Android | Compose | `Modifier.blur()` + 半透明 Surface | `Brush.linearGradient` + `TextStyle(brush)` | Compose 1.7+ 原生支持 brush 文字 |
| HarmonyOS | ArkTS + ArkUI | `backdropBlur(34)` | `linearGradient` + `Text().fontColor()` 不支持渐变 → 用 `Span` + 自定义绘制或 `Canvas` | 鸿蒙渐变文字要自己画，或退化为纯色 + 发光 |
| Windows | Tauri + 同一套 CSS | 原生 `backdrop-filter` | 原生支持 | WebView2 对 backdrop-filter 支持良好 |
| Web | 同 Tauri | 原生 | 原生 | 低端设备降级 |

**鸿蒙的坑**：ArkUI 的 `Text` 组件不支持 `background-clip: text`，渐变歌词需要：
1. 用 `Canvas` + `drawTextBlob` 配合 `LinearGradient` shader 绘制，或
2. 用 `Stack` 叠两层文字：底层渐变矩形 + `blendMode: SRC_IN` 的文字遮罩。

方案 2 更简单，推荐先用它。

---

## 7. 组件清单（M1 要做的）

- [ ] `Cover` — 支持真实图片 + 无图时的渐变占位（取标题首字）
- [ ] `MiniPlayer` — 毛玻璃，点击展开全屏
- [ ] `Dock` — 5 项 + 中间凸起，切换时图标轻微上移 2px
- [ ] `LyricView` — 自动滚动、点击跳转、当前行渐变
- [ ] `TrackRow` — 列表项，长按出菜单（下一首播放/加入歌单/下载）
- [ ] `DailyCard` — 每日推荐，带"为什么推这首"的说明入口
- [ ] `NetworkBadge` — 三态状态点
- [ ] `Skeleton` — 首屏骨架屏（比转圈体面）
