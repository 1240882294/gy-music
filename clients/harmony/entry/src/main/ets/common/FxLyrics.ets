import { LyricLine } from './Models';

/**
 * Folia 8 套动态歌词主题 —— 排版计算与逐字状态。
 *
 * 纯算法模块，不碰 UI：安卓端 FxLyrics.kt / Web 端 fxlyrics.js 是同一套公式
 * （372x520 设计画布），三端共用一份坐标表，改版式时一起改，保证观感一致。
 *
 * 主题编号沿用「云阶=0 / 心象=1」的旧编号，避免已保存的主题 key 失效，
 * 其余六套依次排在后面；循环切换顺序按 FOLIA 顺序走（见 FX_ORDER）。
 */

export const FX_YUNJIE: number = 0;
export const FX_XINXIANG: number = 1;
export const FX_FUME: number = 2;
export const FX_LUMI: number = 3;
export const FX_CAPPELLA: number = 4;
export const FX_TILT: number = 5;
export const FX_DIORAMA: number = 6;
export const FX_PENDOLO: number = 7;

const FX_KEYS: string[] = ['yunjie', 'xinxiang', 'fume', 'lumi', 'cappella', 'tilt', 'diorama', 'pendolo'];
const FX_NAMES: string[] = ['云阶', '心象', '浮名', '流光', '群唱', '倾诉', '镜台', '时计'];
const FX_EN: string[] = ['Yunjie', 'Xinxiang', 'Fume', 'Lumi', 'Cappella', 'Tilt', 'Diorama', 'Pendolo'];
const FX_ORDER: number[] = [2, 3, 1, 0, 4, 5, 6, 7];

export interface FxGlyph {
  ch: string;
  x: number;
  y: number;
  size: number;
  rot: number;
  /** 0 未唱 / 1 当前字 / 2 已唱 */
  phase: number;
  /** 当前字内进度 0~1 */
  p: number;
  /** 倾诉主题：0 默认行 / 1 第二行（蓝色高亮） */
  tone: number;
}

export interface FxAxis {
  x0: number;
  x1: number;
  y: number;
  labelX: number;
  labelY: number;
  label: string;
}

export interface FxPoint {
  x: number;
  y: number;
}

export interface FxLink {
  a: number;
  b: number;
}

export interface FxBubble {
  x: number;
  y: number;
  w: number;
  h: number;
  /** 1 当前句（亮蓝气泡） */
  phase: number;
  /** 0 左侧 / 1 右侧 */
  side: number;
  /** 0 上一句 / 1 当前句 / 2 下一句 */
  kind: number;
}

export interface FxLabel {
  text: string;
  /** 首行左上 x / y（画布坐标） */
  x: number;
  y: number;
  w: number;
  size: number;
  /** 0 左 / 1 中 / 2 右 */
  align: number;
  color: string;
  serif: boolean;
  /** 行高倍率，1 表示默认 */
  lh: number;
}

export interface FxBoard {
  glyphs: FxGlyph[];
  net: FxPoint[];
  netLinks: FxLink[];
  hasGlow: boolean;
  gx: number;
  gy: number;
  /** 无金轴时 label 为空字符串 */
  axis: FxAxis;
  prev: string;
  next: string;
  timecode: string;
  bubbles: FxBubble[];
  /** 当前句进度 0~1（底部进度条/弧） */
  progress: number;
  labels: FxLabel[];
}

interface FxSeed {
  ch: string;
  phase: number;
  p: number;
}

interface FxClause {
  text: string;
  start: number;
  end: number;
}

interface FxChunk {
  text: string;
  start: number;
}

const FX_W: number = 372;
const FX_H: number = 520;
const FX_SEP: string = '，。！？；：、,.!?;:…—·～~"\'“”‘’（）()《》<>【】[]-';

export function fxThemeCount(): number {
  return FX_KEYS.length;
}

export function fxThemeName(t: number): string {
  return t >= 0 && t < FX_NAMES.length ? FX_NAMES[t] : '云阶';
}

export function fxThemeEn(t: number): string {
  return t >= 0 && t < FX_EN.length ? FX_EN[t] : 'Yunjie';
}

export function fxThemeKey(t: number): string {
  return t >= 0 && t < FX_KEYS.length ? FX_KEYS[t] : 'yunjie';
}

export function fxThemeOf(key: string): number {
  const i: number = FX_KEYS.indexOf(key);
  return i >= 0 ? i : FX_YUNJIE;
}

export function fxThemeOrder(): number[] {
  return FX_ORDER;
}

export function fxNextTheme(t: number): number {
  const i: number = FX_ORDER.indexOf(t);
  if (i < 0) return FX_YUNJIE;
  return FX_ORDER[(i + 1) % FX_ORDER.length];
}

/** 逐字颜色（phase / tone 按主题取色，对应三端同一张色表） */
export function fxGlyphColor(theme: number, phase: number, tone: number): string {
  if (phase === 1) {
    if (theme === FX_FUME) return '#FFD58A';
    if (theme === FX_LUMI) return '#FFE0A6';
    if (theme === FX_CAPPELLA) return '#FFFFFF';
    if (theme === FX_TILT) return tone === 1 ? '#9ED8FF' : '#FFD58A';
    if (theme === FX_DIORAMA || theme === FX_PENDOLO) return '#F4FBFF';
    return '#F7CE82';
  }
  if (theme === FX_CAPPELLA) return phase === 2 ? '#B8D2E8' : '#5E7C99';
  if (theme === FX_TILT) {
    if (tone === 1) return phase === 2 ? '#7FCAFF' : '#3D9DF5';
    return phase === 2 ? '#9BE8D8' : '#3F8C7C';
  }
  if (theme === FX_DIORAMA) return phase === 2 ? '#A8C8E8' : '#4E6A85';
  if (theme === FX_PENDOLO) return phase === 2 ? '#B8D2E8' : '#5E7C99';
  return phase === 2 ? '#99F5F0E6' : '#4DF5F0E6';
}

/** 逐字辉光颜色（当前字），从未唱/已唱返回全透明 */
export function fxGlyphShadow(theme: number, phase: number, tone: number): string {
  if (phase !== 1) return '#00000000';
  if (theme === FX_LUMI) return '#FF50B4FF';
  if (theme === FX_CAPPELLA) return '#CC64D2FF';
  if (theme === FX_TILT) return tone === 1 ? '#DD50B4FF' : '#CCF9C871';
  if (theme === FX_DIORAMA || theme === FX_PENDOLO) return '#DDBEE1FF';
  if (theme === FX_FUME) return '#CCF0BE60';
  return '#CCF5BE70';
}

/** 放射辉光的 RGB 分量字符串（传给 rgba(...)） */
export function fxGlowRgb(theme: number): string {
  if (theme === FX_CAPPELLA || theme === FX_TILT) return '95,184,255';
  if (theme === FX_DIORAMA || theme === FX_PENDOLO) return '190,225,255';
  return '242,199,119';
}

/** 主题背景渐变三色（顶 / 中 / 底） */
export function fxBgColors(theme: number): string[] {
  if (theme === FX_DIORAMA) return ['#0A1120', '#070D18', '#050A13'];
  if (theme === FX_TILT) return ['#0D1224', '#0A0F1C', '#070B16'];
  if (theme === FX_CAPPELLA) return ['#0B0E14', '#090C11', '#07090D'];
  if (theme === FX_PENDOLO) return ['#060A11', '#05080E', '#04070C'];
  return ['#0B1119', '#080B12', '#05070B'];
}

function pad2(n: number): string {
  return n < 10 ? '0' + n : '' + n;
}

export function fxFmtTime(ms: number): string {
  const total: number = Math.floor(Math.max(0, ms) / 1000);
  return pad2(Math.floor(total / 60)) + ':' + pad2(total % 60);
}

export function fxHasTimed(lines: LyricLine[]): boolean {
  for (let i = 0; i < lines.length; i++) {
    if (lines[i].timeMs >= 0 && lines[i].text.trim().length > 0) return true;
  }
  return false;
}

function isSep(c: string): boolean {
  return c.trim().length === 0 || FX_SEP.indexOf(c) >= 0;
}

function fxClauses(text: string): FxClause[] {
  const out: FxClause[] = [];
  let cur: string = '';
  let start: number = 0;
  for (let i = 0; i < text.length; i++) {
    const c: string = text.substring(i, i + 1);
    if (isSep(c)) {
      if (cur.length > 0) {
        const cl: FxClause = { text: cur, start: start, end: start + cur.length };
        out.push(cl);
        start += cur.length;
        cur = '';
      }
    } else {
      cur += c;
    }
  }
  if (cur.length > 0) {
    const cl: FxClause = { text: cur, start: start, end: start + cur.length };
    out.push(cl);
  }
  return out;
}

/** 只取当前字所在分句；分句超过 7 字时按 7 字切段（与安卓/Web 一致） */
function fxChunkOf(text: string, lit: number, preRoll: boolean): FxChunk {
  const cls: FxClause[] = fxClauses(text);
  if (cls.length === 0) return { text: '', start: 0 };
  const total: number = cls[cls.length - 1].end;
  let g: number = preRoll ? 0 : Math.floor(lit);
  if (g < 0) g = 0;
  if (g > total - 1) g = total - 1;
  let cl: FxClause = cls[cls.length - 1];
  for (let i = 0; i < cls.length; i++) {
    if (g >= cls[i].start && g < cls[i].end) {
      cl = cls[i];
      break;
    }
  }
  const rel: number = g - cl.start;
  const maxN: number = 7;
  if (cl.text.length <= maxN) return { text: cl.text, start: cl.start };
  const cs: number = Math.floor(rel / maxN) * maxN;
  let ce: number = cs + maxN;
  if (ce > cl.text.length) ce = cl.text.length;
  return { text: cl.text.substring(cs, ce), start: cl.start + cs };
}

function emptyAxis(): FxAxis {
  return { x0: 0, x1: 0, y: 0, labelX: 0, labelY: 0, label: '' };
}

function mkLabel(text: string, x: number, y: number, w: number, size: number, align: number,
  color: string, serif: boolean, lh: number = 1): FxLabel {
  return { text: text, x: x, y: y, w: w, size: size, align: align, color: color, serif: serif, lh: lh };
}

export function fxEmptyBoard(): FxBoard {
  return {
    glyphs: [], net: [], netLinks: [], hasGlow: false, gx: 0, gy: 0,
    axis: emptyAxis(), prev: '', next: '', timecode: '', bubbles: [], progress: 0, labels: []
  };
}

function mkBoard(theme: number, s: FxSeed[], glyphs: FxGlyph[], prev: string, next: string,
  tc: string, prog: number): FxBoard {
  let ai: number = -1;
  for (let i = 0; i < glyphs.length; i++) {
    if (glyphs[i].phase === 1) ai = i;
  }
  let hasGlow: boolean = false;
  let gx: number = 0;
  let gy: number = 0;
  if (ai >= 0) {
    hasGlow = true;
    gx = glyphs[ai].x + glyphs[ai].size * 0.5;
    gy = glyphs[ai].y + glyphs[ai].size * 0.54;
  }
  return {
    glyphs: glyphs, net: [], netLinks: [], hasGlow: hasGlow, gx: gx, gy: gy,
    axis: emptyAxis(), prev: prev, next: next, timecode: tc, bubbles: [], progress: prog, labels: []
  };
}

/* ---------------- 排版：372×520 ---------------- */

function layoutYunjie(seeds: FxSeed[], tc: string, prev: string, next: string, prog: number): FxBoard {
  const n: number = seeds.length;
  let base: number = 40;
  if (n === 1) base = 58;
  else if (n === 2) base = 52;
  else if (n === 3) base = 50;
  else if (n === 4) base = 48;
  else if (n === 5) base = 46;
  else if (n === 6) base = 44;
  let activeSize: number = 86;
  if (n <= 3) activeSize = 104;
  else if (n <= 5) activeSize = 100;
  let preDx: number = 42;
  if (n <= 4) preDx = 56;
  else if (n === 5) preDx = 54;
  else if (n === 6) preDx = 48;
  const preDy: number = n <= 5 ? 44 : 38;
  let activeLocal: number = -1;
  for (let i = 0; i < n; i++) {
    if (seeds[i].phase === 1) activeLocal = i;
  }
  const glyphs: FxGlyph[] = [];
  let axis: FxAxis = emptyAxis();
  if (activeLocal < 0) {
    let x: number = 44;
    let y: number = 96;
    for (let i = 0; i < n; i++) {
      glyphs.push({
        ch: seeds[i].ch, x: x, y: y, size: base, rot: -1.5 + (i % 2) * 3,
        phase: seeds[i].phase, p: seeds[i].p, tone: 0
      });
      x += preDx;
      y += preDy;
    }
  } else {
    let cx: number = 36;
    let cy: number = 68;
    for (let i = 0; i < activeLocal; i++) {
      glyphs.push({
        ch: seeds[i].ch, x: cx, y: cy, size: base, rot: 0,
        phase: seeds[i].phase, p: seeds[i].p, tone: 0
      });
      cx += preDx;
      cy += preDy;
    }
    let maxAx: number = FX_W - activeSize - 98;
    if (maxAx < 20) maxAx = 20;
    let ax: number = cx - base * 1.15;
    if (ax < 22) ax = 22;
    if (ax > maxAx) ax = maxAx;
    let ay: number = cy + base * 0.45;
    if (ay < 30) ay = 30;
    if (ay > 382) ay = 382;
    glyphs.push({
      ch: seeds[activeLocal].ch, x: ax, y: ay, size: activeSize, rot: 0,
      phase: 1, p: seeds[activeLocal].p, tone: 0
    });
    const x0: number = ax + activeSize + 14;
    let x1: number = x0 + 86;
    if (x1 > FX_W - 18) x1 = FX_W - 18;
    const ayLine: number = ay + activeSize * 0.52;
    let labelX: number = x1 - 34;
    if (labelX < x0 + 2) labelX = x0 + 2;
    axis = { x0: x0, x1: x1, y: ayLine, labelX: labelX, labelY: ayLine - 22, label: tc };
    const fx0: number = ax + activeSize * 0.74;
    const fy0: number = ay + activeSize * 1.15;
    for (let j = activeLocal + 1; j < n; j++) {
      const k: number = j - activeLocal - 1;
      let x: number = fx0 + k * base * 0.76;
      if (x > FX_W - base - 12) x = FX_W - base - 12;
      let y: number = fy0 + k * base * 0.96;
      if (y > FX_H - 44 - base) y = FX_H - 44 - base;
      glyphs.push({
        ch: seeds[j].ch, x: x, y: y, size: base, rot: 0,
        phase: seeds[j].phase, p: seeds[j].p, tone: 0
      });
    }
  }
  const b: FxBoard = mkBoard(FX_YUNJIE, seeds, glyphs, prev, next, tc, prog);
  b.axis = axis;
  if (prev.length > 0) b.labels.push(mkLabel(prev, 34, 12, FX_W - 68, 12.5, 1, '#3DF5F0E6', true));
  if (next.length > 0) b.labels.push(mkLabel(next, 34, 488, FX_W - 68, 12.5, 1, '#3DF5F0E6', true));
  if (axis.label.length > 0) b.labels.push(mkLabel(tc, axis.labelX, axis.labelY, 60, 9, 0, '#9EF2C777', false));
  return b;
}

function layoutXinxiang(seeds: FxSeed[], tc: string, prev: string, next: string, prog: number): FxBoard {
  const n: number = seeds.length;
  let base: number = 40;
  if (n === 1) base = 58;
  else if (n === 2) base = 52;
  else if (n === 3) base = 48;
  else if (n === 4) base = 46;
  else if (n === 5) base = 44;
  else if (n === 6) base = 42;
  const activeSize: number = n <= 4 ? 96 : 88;
  const rots: number[] = [-9, 7, -5, 11, 6, -4, 9, -7];
  let activeLocal: number = -1;
  for (let i = 0; i < n; i++) {
    if (seeds[i].phase === 1) activeLocal = i;
  }
  const topN: number = Math.floor((n + 1) / 2);
  const bottomN: number = n - topN;
  const cxArr: number[] = [];
  const cyArr: number[] = [];
  const sizeArr: number[] = [];
  if (n === 1) {
    cxArr.push(FX_W / 2);
    cyArr.push(activeLocal === 0 ? 236 : 222);
    sizeArr.push(activeLocal === 0 ? activeSize : base);
  } else {
    for (let i = 0; i < n; i++) {
      const top: boolean = i < topN;
      const k: number = top ? i : i - topN;
      const count: number = top ? topN : bottomN;
      let cx: number = 0;
      let cy: number = 0;
      if (top) {
        cx = count === 1 ? FX_W / 2 : 62 + (FX_W - 68 - 62) * k / (count - 1);
        cy = 130 + (k % 2 === 0 ? -16 : 16);
      } else {
        cx = count === 1 ? FX_W / 2 + 8 : 88 + (FX_W - 92 - 88) * k / (count - 1);
        cy = 338 + (k % 2 === 0 ? -22 : 22);
      }
      let sz: number = base;
      let fy: number = cy;
      if (i === activeLocal) {
        sz = activeSize;
        const lo: number = activeSize / 2 + 30;
        const hi: number = FX_W - activeSize / 2 - 30;
        if (cx < lo) cx = lo;
        if (cx > hi) cx = hi;
        fy = top ? 152 : 320;
      }
      cxArr.push(cx);
      cyArr.push(fy);
      sizeArr.push(sz);
    }
  }
  const glyphs: FxGlyph[] = [];
  for (let i = 0; i < n; i++) {
    const sz: number = sizeArr[i];
    glyphs.push({
      ch: seeds[i].ch, x: cxArr[i] - sz / 2, y: cyArr[i] - sz / 2,
      size: sz, rot: i === activeLocal ? 3 : rots[i % rots.length],
      phase: seeds[i].phase, p: seeds[i].p, tone: 0
    });
  }
  const net: FxPoint[] = [];
  for (let i = 0; i < n; i++) {
    const p: FxPoint = { x: cxArr[i], y: cyArr[i] };
    net.push(p);
  }
  const links: FxLink[] = [];
  if (n >= 4 && activeLocal >= 0) {
    const a: number = 2;
    if (a !== activeLocal && Math.abs(a - activeLocal) > 1) {
      const l1: FxLink = { a: a, b: activeLocal };
      links.push(l1);
    }
    let b: number = topN - 1;
    if (b < 0) b = 0;
    if (b > n - 1) b = n - 1;
    if (b !== n - 1 && b !== activeLocal && Math.abs(b - (n - 1)) > 1) {
      const l2: FxLink = { a: b, b: n - 1 };
      links.push(l2);
    }
  }
  const board: FxBoard = mkBoard(FX_XINXIANG, seeds, glyphs, prev, next, tc, prog);
  board.net = net;
  board.netLinks = links;
  if (prev.length > 0) board.labels.push(mkLabel(prev, 34, 12, FX_W - 68, 12.5, 1, '#3DF5F0E6', true));
  if (next.length > 0) board.labels.push(mkLabel(next, 34, 488, FX_W - 68, 12.5, 1, '#3DF5F0E6', true));
  return board;
}

function layoutFume(seeds: FxSeed[], tc: string, prev: string, next: string, prog: number): FxBoard {
  const n: number = seeds.length;
  const arr: number[] = [60, 56, 52, 48, 44, 40, 36];
  let idx: number = n - 1;
  if (idx < 0) idx = 0;
  if (idx > 6) idx = 6;
  const base: number = arr[idx];
  const sp: number = base * 1.045;
  const sx: number = (FX_W - n * sp) / 2 + sp * 0.02;
  const y: number = 236 - base * 0.52;
  const glyphs: FxGlyph[] = [];
  for (let i = 0; i < n; i++) {
    glyphs.push({
      ch: seeds[i].ch, x: sx + i * sp, y: y, size: base, rot: 0,
      phase: seeds[i].phase, p: seeds[i].p, tone: 0
    });
  }
  const board: FxBoard = mkBoard(FX_FUME, seeds, glyphs, prev, next, tc, prog);
  if (prev.length > 0) board.labels.push(mkLabel(prev, 28, 58, 310, 12, 0, '#73F5F0E6', true));
  if (next.length > 0) board.labels.push(mkLabel(next, 152, 418, 192, 12, 2, '#73F5F0E6', true));
  board.labels.push(mkLabel(tc, 250, 488, 94, 10, 2, '#80F2C777', false));
  return board;
}

function layoutLumi(seeds: FxSeed[], tc: string, prev: string, next: string, prog: number): FxBoard {
  const n: number = seeds.length;
  const arr: number[] = [48, 48, 45, 42, 40, 37, 33];
  let idx: number = n - 1;
  if (idx < 0) idx = 0;
  if (idx > 6) idx = 6;
  const base: number = arr[idx];
  const sp: number = base * 1.14;
  const sx: number = (FX_W - n * sp) / 2;
  const y: number = 248 - base * 0.52;
  const glyphs: FxGlyph[] = [];
  for (let i = 0; i < n; i++) {
    glyphs.push({
      ch: seeds[i].ch, x: sx + i * sp, y: y, size: base, rot: 0,
      phase: seeds[i].phase, p: seeds[i].p, tone: 0
    });
  }
  const board: FxBoard = mkBoard(FX_LUMI, seeds, glyphs, prev, next, tc, prog);
  if (prev.length > 0) board.labels.push(mkLabel(prev, 0, 84, 372, 12, 1, '#73F5F0E6', true));
  if (next.length > 0) board.labels.push(mkLabel(next, 0, 398, 372, 12, 1, '#73F5F0E6', true));
  board.labels.push(mkLabel(tc, 122, 462, 60, 9.5, 0, '#B3F2C777', false));
  board.labels.push(mkLabel('L U M I', 236, 462, 94, 9.5, 2, '#66F5F0E6', false));
  return board;
}

function layoutCappella(seeds: FxSeed[], tc: string, prev: string, next: string, prog: number): FxBoard {
  const n: number = seeds.length;
  const size: number = n <= 4 ? 24 : (n <= 6 ? 21 : 19);
  const padX: number = 20;
  const padY: number = 13;
  const textW: number = n * size * 1.04;
  let bw: number = textW + padX * 2 + 6;
  if (bw > 304) bw = 304;
  const bh: number = size + padY * 2 + 6;
  const bx: number = FX_W - 44 - bw;
  const by: number = 226;
  const sx: number = bx + (bw - textW) / 2;
  const gy: number = by + (bh - size) / 2 - 1;
  const glyphs: FxGlyph[] = [];
  for (let i = 0; i < n; i++) {
    glyphs.push({
      ch: seeds[i].ch, x: sx + i * size * 1.04, y: gy, size: size, rot: 0,
      phase: seeds[i].phase, p: seeds[i].p, tone: 0
    });
  }
  const board: FxBoard = mkBoard(FX_CAPPELLA, seeds, glyphs, prev, next, tc, prog);
  let pbw: number = prev.length * 13.5 + 34;
  if (pbw < 64) pbw = 64;
  if (pbw > 246) pbw = 246;
  let nbw: number = next.length * 13.5 + 34;
  if (nbw < 64) nbw = 64;
  if (nbw > 246) nbw = 246;
  if (prev.length > 0) {
    board.bubbles.push({ x: 62, y: 102, w: pbw, h: 44, phase: 0, side: 0, kind: 0 });
    board.labels.push(mkLabel(prev, 74, 116, pbw - 24, 11.5, 0, '#CCF5F0E6', false));
  }
  board.bubbles.push({ x: bx, y: by, w: bw, h: bh, phase: 1, side: 1, kind: 1 });
  if (next.length > 0) {
    board.bubbles.push({ x: 62, y: 356, w: nbw, h: 44, phase: 2, side: 0, kind: 2 });
    board.labels.push(mkLabel(next, 74, 370, nbw - 24, 11.5, 0, '#8CF5F0E6', false));
  }
  board.labels.push(mkLabel(tc, 0, 464, 372, 10, 1, '#80F2C777', false));
  return board;
}

function layoutTilt(seeds: FxSeed[], tc: string, prev: string, next: string, prog: number): FxBoard {
  const n: number = seeds.length;
  const base: number = n <= 2 ? 46 : (n <= 4 ? 42 : (n <= 5 ? 38 : 34));
  const gap: number = base * 1.28;
  const r0: number = Math.ceil(n / 2);
  const twoRows: boolean = r0 < n;
  const y0: number = twoRows ? 200 : 228;
  const glyphs: FxGlyph[] = [];
  const sp: number = base * 1.06;
  if (!twoRows) {
    const total: number = n * sp;
    const sx: number = (FX_W - total) / 2;
    for (let i = 0; i < n; i++) {
      glyphs.push({
        ch: seeds[i].ch, x: sx + i * sp, y: y0, size: base, rot: 0,
        phase: seeds[i].phase, p: seeds[i].p, tone: 0
      });
    }
  } else {
    for (let ri = 0; ri < 2; ri++) {
      const start: number = ri === 0 ? 0 : r0;
      const end: number = ri === 0 ? r0 : n;
      const cnt: number = end - start;
      const total: number = cnt * sp;
      const sx: number = (FX_W - total) / 2;
      const y: number = y0 + ri * gap;
      for (let i = start; i < end; i++) {
        glyphs.push({
          ch: seeds[i].ch, x: sx + (i - start) * sp, y: y, size: base, rot: 0,
          phase: seeds[i].phase, p: seeds[i].p, tone: ri
        });
      }
    }
  }
  const board: FxBoard = mkBoard(FX_TILT, seeds, glyphs, prev, next, tc, prog);
  if (prev.length > 0) board.labels.push(mkLabel(prev, 0, 92, 372, 12, 1, '#66F5F0E6', true));
  if (next.length > 0) board.labels.push(mkLabel(next, 0, 436, 372, 12, 1, '#66F5F0E6', true));
  board.labels.push(mkLabel(tc, 0, 480, 372, 9.5, 1, '#66F2C777', false));
  return board;
}

function layoutDiorama(seeds: FxSeed[], tc: string, prev: string, next: string, prog: number): FxBoard {
  const n: number = seeds.length;
  const base: number = n <= 4 ? 36 : (n <= 5 ? 32 : (n <= 6 ? 29 : 26));
  const sp: number = base * 1.08;
  const sx: number = (FX_W - n * sp) / 2;
  const y: number = 306 - base * 0.5;
  const glyphs: FxGlyph[] = [];
  for (let i = 0; i < n; i++) {
    glyphs.push({
      ch: seeds[i].ch, x: sx + i * sp, y: y, size: base, rot: 0,
      phase: seeds[i].phase, p: seeds[i].p, tone: 0
    });
  }
  const board: FxBoard = mkBoard(FX_DIORAMA, seeds, glyphs, prev, next, tc, prog);
  if (prev.length > 0) board.labels.push(mkLabel(prev, 24, 236, 150, 11, 0, '#73F5F0E6', true));
  if (next.length > 0) board.labels.push(mkLabel(next, 176, 366, 172, 11, 2, '#73F5F0E6', true));
  board.labels.push(mkLabel(tc, 0, 482, 372, 9.5, 1, '#80BEE1FF', false));
  return board;
}

function layoutPendolo(seeds: FxSeed[], tc: string, prev: string, next: string, prog: number): FxBoard {
  const n: number = seeds.length;
  const size: number = n <= 2 ? 34 : (n <= 4 ? 30 : 27);
  const glyphs: FxGlyph[] = [];
  if (n <= 4) {
    const sp: number = size * 1.06;
    const sx: number = (FX_W - n * sp) / 2 + 10;
    const y: number = 326;
    for (let i = 0; i < n; i++) {
      glyphs.push({
        ch: seeds[i].ch, x: sx + i * sp, y: y, size: size, rot: 0,
        phase: seeds[i].phase, p: seeds[i].p, tone: 0
      });
    }
  } else {
    const r0: number = Math.ceil(n / 2);
    const sp: number = size * 1.06;
    for (let ri = 0; ri < 2; ri++) {
      const start: number = ri === 0 ? 0 : r0;
      const end: number = ri === 0 ? r0 : n;
      const cnt: number = end - start;
      const sx: number = (FX_W - cnt * sp) / 2 + 10;
      const y: number = 314 + ri * (size * 1.3);
      for (let i = start; i < end; i++) {
        glyphs.push({
          ch: seeds[i].ch, x: sx + (i - start) * sp, y: y, size: size, rot: 0,
          phase: seeds[i].phase, p: seeds[i].p, tone: 0
        });
      }
    }
  }
  const board: FxBoard = mkBoard(FX_PENDOLO, seeds, glyphs, prev, next, tc, prog);
  if (prev.length > 0) board.labels.push(mkLabel(prev, 156, 64, 196, 11, 2, '#73F5F0E6', true));
  if (next.length > 0) board.labels.push(mkLabel(next, 0, 428, 372, 11, 1, '#73F5F0E6', true));
  board.labels.push(mkLabel(tc, 196, 244, 80, 10.5, 0, '#CCF2C777', false));
  return board;
}

/**
 * 按当前播放位置生成一帧排版。
 * 行级 LRC：按当前句起止时间与字数均分推算逐字进度；
 * 接逐字歌词后只需改这里的 lit 计算，排版层不动。
 */
export function fxBuildBoard(theme: number, lines: LyricLine[], posMs: number, offsetMs: number): FxBoard | null {
  const timed: LyricLine[] = [];
  for (let i = 0; i < lines.length; i++) {
    if (lines[i].timeMs >= 0 && lines[i].text.trim().length > 0) timed.push(lines[i]);
  }
  if (timed.length === 0) return null;

  const p: number = posMs - offsetMs;
  let a: number = -1;
  for (let i = 0; i < timed.length; i++) {
    if (timed[i].timeMs <= p) a = i;
    else break;
  }
  const pre: boolean = a < 0;
  const idx: number = pre ? 0 : a;
  const line: LyricLine = timed[idx];
  const start: number = line.timeMs;
  const end: number = idx + 1 < timed.length ? timed[idx + 1].timeMs : start + 6000;
  const span: number = Math.max(1, end - start);
  let t: number = 0;
  if (!pre) {
    t = (p - start) / span;
    if (t < 0) t = 0;
    if (t > 1) t = 1;
  }
  const cls: FxClause[] = fxClauses(line.text);
  if (cls.length === 0) return null;
  const total: number = cls[cls.length - 1].end;
  const lit: number = pre ? 0 : t * total;
  const ck: FxChunk = fxChunkOf(line.text, lit, pre);
  if (ck.text.length === 0) return null;

  const seeds: FxSeed[] = [];
  for (let k = 0; k < ck.text.length; k++) {
    const g: number = ck.start + k;
    const d: number = pre ? -1 : lit - g;
    let phase: number = 0;
    if (!pre && d >= 0) phase = d >= 1 ? 2 : 1;
    let pp: number = d;
    if (pp < 0) pp = 0;
    if (pp > 1) pp = 1;
    const sd: FxSeed = { ch: ck.text.substring(k, k + 1), phase: phase, p: pp };
    seeds.push(sd);
  }
  const prev: string = idx > 0 ? timed[idx - 1].text : '';
  const next: string = idx + 1 < timed.length ? timed[idx + 1].text : '';
  const tc: string = fxFmtTime(start);
  if (theme === FX_XINXIANG) return layoutXinxiang(seeds, tc, prev, next, t);
  if (theme === FX_FUME) return layoutFume(seeds, tc, prev, next, t);
  if (theme === FX_LUMI) return layoutLumi(seeds, tc, prev, next, t);
  if (theme === FX_CAPPELLA) return layoutCappella(seeds, tc, prev, next, t);
  if (theme === FX_TILT) return layoutTilt(seeds, tc, prev, next, t);
  if (theme === FX_DIORAMA) return layoutDiorama(seeds, tc, prev, next, t);
  if (theme === FX_PENDOLO) return layoutPendolo(seeds, tc, prev, next, t);
  return layoutYunjie(seeds, tc, prev, next, t);
}
