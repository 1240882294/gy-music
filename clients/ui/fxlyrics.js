/* ============================================================
   Folia · 8 套动态歌词（留白版）
   浮名 Fume / 流光 Lumi / 心象 Xinxiang / 云阶 Yunjie
   群唱 Cappella / 倾诉 Tilt / 镜台 Diorama / 时计 Pendolo
   设计画布 372×520，按可用区域等比缩放；数据仍为行级 LRC 逐字推算。
   ============================================================ */
(function () {
  'use strict';

  const W = 372;
  const H = 520;
  const INK = '#f5f0e6';
  const GOLD = '#f2c777';
  const SEPS = '，。！？；：、,.!?;:…—·～~"\'\u201c\u201d\u2018\u2019（）()《》<>【】[]-';

  const THEMES = [
    { key: 'fume', name: '浮名', en: 'Fume' },
    { key: 'lumi', name: '流光', en: 'Lumi' },
    { key: 'xinxiang', name: '心象', en: 'Xinxiang' },
    { key: 'yunjie', name: '云阶', en: 'Yunjie' },
    { key: 'cappella', name: '群唱', en: 'Cappella' },
    { key: 'tilt', name: '倾诉', en: 'Tilt' },
    { key: 'diorama', name: '镜台', en: 'Diorama' },
    { key: 'pendolo', name: '时计', en: 'Pendolo' },
  ];

  let open = false;
  let themeKey = 'yunjie';
  let raf = 0;
  let dragging = false;
  let dragMs = 0;
  let previewPos = null;
  let pickerOpen = false;
  try { themeKey = localStorage.getItem('gy.fxTheme') || 'yunjie'; } catch (e) { /* 忽略 */ }
  if (!THEMES.some((t) => t.key === themeKey)) themeKey = 'yunjie';
  let offset = 0;

  const themeOf = (k) => THEMES.find((t) => t.key === k) || THEMES[3];

  /* ---------------- 分词 / 逐字状态 ---------------- */
  function isSep(c) { return c.trim().length === 0 || SEPS.indexOf(c) >= 0; }

  function clauses(text) {
    const out = [];
    let cur = '';
    let start = 0;
    for (const c of String(text || '')) {
      if (isSep(c)) {
        if (cur) {
          out.push({ text: cur, start, end: start + cur.length });
          start += cur.length;
          cur = '';
        }
      } else cur += c;
    }
    if (cur) out.push({ text: cur, start, end: start + cur.length });
    return out;
  }

  function chunkOf(text, lit, pre) {
    const cls = clauses(text);
    if (!cls.length) return { text: '', start: 0 };
    const total = cls[cls.length - 1].end;
    const g = Math.max(0, Math.min(total - 1, pre ? 0 : Math.floor(lit)));
    let cl = cls[cls.length - 1];
    for (const c of cls) {
      if (g >= c.start && g < c.end) { cl = c; break; }
    }
    const rel = g - cl.start;
    const maxN = 7;
    if (cl.text.length <= maxN) return { text: cl.text, start: cl.start };
    const cs = Math.floor(rel / maxN) * maxN;
    const ce = Math.min(cl.text.length, cs + maxN);
    return { text: cl.text.slice(cs, ce), start: cl.start + cs };
  }

  function fmt(ms) {
    const s = Math.max(0, Math.floor(ms / 1000));
    return String(Math.floor(s / 60)).padStart(2, '0') + ':' + String(s % 60).padStart(2, '0');
  }

  function seedsAt(text, posMs) {
    const timed = [];
    for (const l of LYRICS || []) {
      const text = String(l.t || l.text || '').trim();
      if (l.timeMs >= 0 && text) timed.push({ text, timeMs: l.timeMs });
    }
    if (!timed.length) return null;
    const p = posMs;
    let a = -1;
    for (let i = 0; i < timed.length; i++) {
      if (timed[i].timeMs <= p) a = i; else break;
    }
    const pre = a < 0;
    const idx = pre ? 0 : a;
    const line = timed[idx];
    const start = line.timeMs;
    const end = idx + 1 < timed.length ? timed[idx + 1].timeMs : start + 6000;
    const span = Math.max(1, end - start);
    const t = pre ? 0 : Math.max(0, Math.min(1, (p - start) / span));
    const cls = clauses(line.text);
    if (!cls.length) return null;
    const total = cls[cls.length - 1].end;
    const lit = pre ? 0 : t * total;
    const ck = chunkOf(line.text, lit, pre);
    if (!ck.text.length) return null;
    const seeds = [];
    for (let k = 0; k < ck.text.length; k++) {
      const g = ck.start + k;
      const d = pre ? -1 : lit - g;
      const phase = pre || d < 0 ? 0 : (d >= 1 ? 2 : 1);
      seeds.push({ ch: ck.text[k], phase, p: Math.max(0, Math.min(1, d)) });
    }
    return {
      seeds,
      prev: idx > 0 ? timed[idx - 1].text : '',
      next: idx + 1 < timed.length ? timed[idx + 1].text : '',
      tc: fmt(start),
      prog: t,
      idx,
      lineStart: start,
      pre,
    };
  }

  function activeIdx(glyphs) {
    for (let i = 0; i < glyphs.length; i++) if (glyphs[i].phase === 1) return i;
    return -1;
  }

  /* ---------------- 排版：372×520 ---------------- */
  function baseBoard(theme, s, glyphs) {
    const g = glyphs.slice();
    let ai = activeIdx(g);
    let glow = null;
    if (ai >= 0) glow = { x: g[ai].x + g[ai].size * 0.5, y: g[ai].y + g[ai].size * 0.54 };
    return {
      theme, glyphs: g, glow,
      bubbles: [], net: [], netLinks: [], axis: null,
      prev: s.prev, next: s.next, tc: s.tc, prog: s.prog, idx: s.idx,
    };
  }

  function layoutFume(s) {
    const n = s.seeds.length;
    const base = [60, 56, 52, 48, 44, 40, 36][Math.min(6, n - 1)];
    const sp = base * 1.045;
    const total = n * sp;
    const sx = (W - total) / 2 + sp * 0.02;
    const y = 236 - base * 0.52;
    const glyphs = s.seeds.map((sd, i) => ({
      ch: sd.ch, x: sx + i * sp, y, size: base, rot: 0, phase: sd.phase, p: sd.p, tone: 0,
    }));
    return baseBoard('fume', s, glyphs);
  }

  function layoutLumi(s) {
    const n = s.seeds.length;
    const base = [48, 48, 45, 42, 40, 37, 33][Math.min(6, n - 1)];
    const sp = base * 1.14;
    const total = n * sp;
    const sx = (W - total) / 2;
    const y = 248 - base * 0.52;
    const glyphs = s.seeds.map((sd, i) => ({
      ch: sd.ch, x: sx + i * sp, y, size: base, rot: 0, phase: sd.phase, p: sd.p, tone: 0,
    }));
    return baseBoard('lumi', s, glyphs);
  }

  function layoutXinxiang(s) {
    const n = s.seeds.length;
    const base = [58, 52, 48, 46, 44, 42, 40][Math.min(6, n - 1)];
    const activeSize = n <= 4 ? 96 : 88;
    const rots = [-9, 7, -5, 11, 6, -4, 9, -7];
    let ai = -1;
    s.seeds.forEach((sd, i) => { if (sd.phase === 1) ai = i; });
    const topN = Math.ceil(n / 2);
    const bottomN = n - topN;
    const cx = [], cy = [], sz = [];
    if (n === 1) {
      cx.push(W / 2); cy.push(ai === 0 ? 236 : 222); sz.push(ai === 0 ? activeSize : base);
    } else {
      for (let i = 0; i < n; i++) {
        const top = i < topN;
        const k = top ? i : i - topN;
        const count = top ? topN : bottomN;
        let x, yy;
        if (top) {
          x = count === 1 ? W / 2 : 62 + (W - 68 - 62) * k / (count - 1);
          yy = 130 + (k % 2 === 0 ? -16 : 16);
        } else {
          x = count === 1 ? W / 2 + 8 : 88 + (W - 92 - 88) * k / (count - 1);
          yy = 338 + (k % 2 === 0 ? -22 : 22);
        }
        let size = base;
        let fy = yy;
        if (i === ai) {
          size = activeSize;
          x = Math.max(activeSize / 2 + 30, Math.min(W - activeSize / 2 - 30, x));
          fy = top ? 152 : 320;
        }
        cx.push(x); cy.push(fy); sz.push(size);
      }
    }
    const glyphs = s.seeds.map((sd, i) => ({
      ch: sd.ch, x: cx[i] - sz[i] / 2, y: cy[i] - sz[i] / 2,
      size: sz[i], rot: i === ai ? 3 : rots[i % rots.length], phase: sd.phase, p: sd.p, tone: 0,
    }));
    const board = baseBoard('xinxiang', s, glyphs);
    board.net = cx.map((x, i) => ({ x, y: cy[i] }));
    board.netLinks = [];
    if (n >= 4 && ai >= 0) {
      if (2 !== ai && Math.abs(2 - ai) > 1) board.netLinks.push({ a: 2, b: ai });
      const b = Math.max(0, Math.min(n - 1, topN - 1));
      if (b !== n - 1 && b !== ai && Math.abs(b - (n - 1)) > 1) board.netLinks.push({ a: b, b: n - 1 });
    }
    return board;
  }

  function layoutYunjie(s) {
    const n = s.seeds.length;
    const base = [58, 52, 50, 48, 46, 44, 40][Math.min(6, n - 1)];
    const activeSize = n <= 3 ? 104 : (n <= 5 ? 100 : 86);
    const preDx = n <= 4 ? 56 : (n === 5 ? 54 : (n === 6 ? 48 : 42));
    const preDy = n <= 5 ? 44 : 38;
    let ai = -1;
    s.seeds.forEach((sd, i) => { if (sd.phase === 1) ai = i; });
    const glyphs = [];
    let axis = null;
    if (ai < 0) {
      let x = 44, y = 96;
      for (let i = 0; i < n; i++) {
        glyphs.push({ ch: s.seeds[i].ch, x, y, size: base, rot: -1.5 + (i % 2) * 3, phase: s.seeds[i].phase, p: s.seeds[i].p, tone: 0 });
        x += preDx; y += preDy;
      }
    } else {
      let cx = 36, cy = 68;
      for (let i = 0; i < ai; i++) {
        glyphs.push({ ch: s.seeds[i].ch, x: cx, y: cy, size: base, rot: 0, phase: s.seeds[i].phase, p: s.seeds[i].p, tone: 0 });
        cx += preDx; cy += preDy;
      }
      const ax = Math.max(22, Math.min(W - activeSize - 98, cx - base * 1.15));
      const ay = Math.max(30, Math.min(382, cy + base * 0.45));
      glyphs.push({ ch: s.seeds[ai].ch, x: ax, y: ay, size: activeSize, rot: 0, phase: 1, p: s.seeds[ai].p, tone: 0 });
      const x0 = ax + activeSize + 14;
      const x1 = Math.min(W - 18, x0 + 86);
      const lineY = ay + activeSize * 0.52;
      axis = { x0, x1, y: lineY, labelX: Math.max(x0 + 2, x1 - 34), labelY: lineY - 22, label: s.tc };
      const fx = ax + activeSize * 0.74;
      const fy = ay + activeSize * 1.15;
      for (let j = ai + 1; j < n; j++) {
        const k = j - ai - 1;
        const x = Math.min(W - base - 12, fx + k * base * 0.76);
        const y = Math.min(H - 44 - base, fy + k * base * 0.96);
        glyphs.push({ ch: s.seeds[j].ch, x, y, size: base, rot: 0, phase: s.seeds[j].phase, p: s.seeds[j].p, tone: 0 });
      }
    }
    const board = baseBoard('yunjie', s, glyphs);
    board.axis = axis;
    return board;
  }

  function layoutCappella(s) {
    const n = s.seeds.length;
    const size = n <= 4 ? 24 : (n <= 6 ? 21 : 19);
    const padX = 20;
    const padY = 13;
    const textW = n * size * 1.04;
    const bw = Math.min(304, textW + padX * 2 + 6);
    const bh = size + padY * 2 + 6;
    const bx = W - 44 - bw;
    const by = 226;
    const sx = bx + (bw - textW) / 2;
    const gy = by + (bh - size) / 2 - 1;
    const glyphs = s.seeds.map((sd, i) => ({
      ch: sd.ch, x: sx + i * size * 1.04, y: gy, size, rot: 0, phase: sd.phase, p: sd.p, tone: 0,
    }));
    const board = baseBoard('cappella', s, glyphs);
    const pbw = Math.min(246, Math.max(64, (s.prev || '').length * 13.5 + 34));
    const nbw = Math.min(246, Math.max(64, (s.next || '').length * 13.5 + 34));
    if (s.prev) board.bubbles.push({ x: 62, y: 102, w: pbw, h: 44, phase: 0, side: 'left', kind: 'prev' });
    board.bubbles.push({ x: bx, y: by, w: bw, h: bh, phase: 1, side: 'right', kind: 'cur' });
    if (s.next) board.bubbles.push({ x: 62, y: 356, w: nbw, h: 44, phase: 2, side: 'left', kind: 'next' });
    return board;
  }

  function layoutTilt(s) {
    const n = s.seeds.length;
    const base = n <= 2 ? 46 : (n <= 4 ? 42 : (n <= 5 ? 38 : 34));
    const gap = base * 1.28;
    const r0 = Math.ceil(n / 2);
    const rows = r0 === n ? [s.seeds.slice(0, r0)] : [s.seeds.slice(0, r0), s.seeds.slice(r0)];
    const glyphs = [];
    const y0 = rows.length === 1 ? 228 : 200;
    rows.forEach((row, ri) => {
      const sp = base * 1.06;
      const total = row.length * sp;
      const sx = (W - total) / 2;
      const y = y0 + ri * gap;
      row.forEach((sd, i) => {
        glyphs.push({ ch: sd.ch, x: sx + i * sp, y, size: base, rot: 0, phase: sd.phase, p: sd.p, tone: ri });
      });
    });
    return baseBoard('tilt', s, glyphs);
  }

  function layoutDiorama(s) {
    const n = s.seeds.length;
    const base = n <= 4 ? 36 : (n <= 5 ? 32 : (n <= 6 ? 29 : 26));
    const sp = base * 1.08;
    const total = n * sp;
    const sx = (W - total) / 2;
    const y = 306 - base * 0.5;
    const glyphs = s.seeds.map((sd, i) => ({
      ch: sd.ch, x: sx + i * sp, y, size: base, rot: 0, phase: sd.phase, p: sd.p, tone: 0,
    }));
    return baseBoard('diorama', s, glyphs);
  }

  function layoutPendolo(s) {
    const n = s.seeds.length;
    const size = n <= 2 ? 34 : (n <= 4 ? 30 : 27);
    const glyphs = [];
    if (n <= 4) {
      const sp = size * 1.06;
      const total = n * sp;
      const sx = (W - total) / 2 + 10;
      const y = 326;
      s.seeds.forEach((sd, i) => glyphs.push({ ch: sd.ch, x: sx + i * sp, y, size, rot: 0, phase: sd.phase, p: sd.p, tone: 0 }));
    } else {
      const r0 = Math.ceil(n / 2);
      const rows = [s.seeds.slice(0, r0), s.seeds.slice(r0)];
      rows.forEach((row, ri) => {
        const sp = size * 1.06;
        const total = row.length * sp;
        const sx = (W - total) / 2 + 10;
        const y = 314 + ri * (size * 1.3);
        row.forEach((sd, i) => glyphs.push({ ch: sd.ch, x: sx + i * sp, y, size, rot: 0, phase: sd.phase, p: sd.p, tone: 0 }));
      });
    }
    return baseBoard('pendolo', s, glyphs);
  }

  const LAYOUTS = {
    fume: layoutFume, lumi: layoutLumi, xinxiang: layoutXinxiang, yunjie: layoutYunjie,
    cappella: layoutCappella, tilt: layoutTilt, diorama: layoutDiorama, pendolo: layoutPendolo,
  };

  function buildBoard(theme, posMs) {
    const s = seedsAt('', posMs);
    if (!s) return null;
    const fn = LAYOUTS[theme] || LAYOUTS.yunjie;
    return fn(s);
  }

  /* ---------------- 绘制工具 ---------------- */
  function roundRect(ctx, x, y, w, h, r) {
    const rr = Math.min(r, w / 2, h / 2);
    ctx.beginPath();
    ctx.moveTo(x + rr, y);
    ctx.arcTo(x + w, y, x + w, y + h, rr);
    ctx.arcTo(x + w, y + h, x, y + h, rr);
    ctx.arcTo(x, y + h, x, y, rr);
    ctx.arcTo(x, y, x + w, y, rr);
    ctx.closePath();
  }

  function radial(ctx, x, y, r, stops) {
    const g = ctx.createRadialGradient(x, y, 0, x, y, r);
    for (const [p, c] of stops) g.addColorStop(p, c);
    return g;
  }

  function goldText(ctx, size) {
    return {
      grad: ctx.createLinearGradient(0, -size * 0.5, 0, size * 0.5),
    };
  }

  function drawGlyph(ctx, g, theme) {
    const cx = g.x + g.size / 2;
    const cy = g.y + g.size / 2;
    ctx.save();
    ctx.translate(cx, cy);
    if (g.rot) ctx.rotate(g.rot * Math.PI / 180);
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';
    ctx.font = `700 ${g.size}px "Noto Serif CJK SC","Noto Serif SC","Songti SC","SimSun",serif`;

    if (theme === 'cappella') {
      ctx.fillStyle = g.phase === 1 ? '#ffffff' : (g.phase === 2 ? 'rgba(245,240,230,.82)' : 'rgba(245,240,230,.9)');
      ctx.shadowColor = 'rgba(120,210,255,.6)';
      ctx.shadowBlur = g.phase === 1 ? g.size * 0.3 : 0;
      ctx.fillText(g.ch, 0, g.size * 0.04);
      ctx.restore();
      return;
    }

    if (theme === 'diorama') {
      if (g.phase === 1) {
        ctx.fillStyle = '#f7fbff';
        ctx.shadowColor = 'rgba(190,225,255,.95)';
        ctx.shadowBlur = g.size * 0.55;
      } else {
        ctx.fillStyle = `rgba(240,246,255,${g.phase === 2 ? 0.68 : 0.28})`;
      }
      ctx.fillText(g.ch, 0, g.size * 0.04);
      ctx.restore();
      return;
    }

    if (theme === 'tilt' && g.tone === 1) {
      if (g.phase === 1) {
        const gr = ctx.createLinearGradient(0, -g.size * 0.5, 0, g.size * 0.5);
        gr.addColorStop(0, '#eaf8ff');
        gr.addColorStop(0.55, '#7fcaff');
        gr.addColorStop(1, '#3d9df5');
        ctx.fillStyle = gr;
        ctx.shadowColor = 'rgba(80,180,255,.85)';
        ctx.shadowBlur = g.size * 0.42;
      } else {
        ctx.fillStyle = `rgba(95,184,255,${g.phase === 2 ? 0.85 : 0.34})`;
      }
      ctx.fillText(g.ch, 0, g.size * 0.04);
      ctx.restore();
      return;
    }

    if (theme === 'pendolo') {
      if (g.phase === 1) {
        ctx.fillStyle = '#ffffff';
        ctx.shadowColor = 'rgba(210,235,255,.9)';
        ctx.shadowBlur = g.size * 0.45;
      } else {
        ctx.fillStyle = `rgba(245,240,230,${g.phase === 2 ? 0.85 : 0.34})`;
      }
      ctx.fillText(g.ch, 0, g.size * 0.04);
      ctx.restore();
      return;
    }

    if (theme === 'fume') {
      if (g.phase === 1) {
        const gr = ctx.createLinearGradient(0, -g.size * 0.5, 0, g.size * 0.5);
        gr.addColorStop(0, '#fff0c4');
        gr.addColorStop(0.55, '#eec267');
        gr.addColorStop(1, '#c48a2f');
        ctx.fillStyle = gr;
        ctx.shadowColor = 'rgba(240,190,96,.55)';
        ctx.shadowBlur = g.size * 0.3;
      } else {
        ctx.fillStyle = `rgba(245,240,230,${g.phase === 2 ? 0.8 : 0.28})`;
      }
      ctx.fillText(g.ch, 0, g.size * 0.04);
      ctx.restore();
      return;
    }

    if (theme === 'lumi') {
      if (g.phase === 1) {
        const gr = ctx.createLinearGradient(0, -g.size * 0.5, 0, g.size * 0.5);
        gr.addColorStop(0, '#fff2d2');
        gr.addColorStop(0.6, '#f7cc80');
        gr.addColorStop(1, '#e3a54a');
        ctx.fillStyle = gr;
        ctx.shadowColor = 'rgba(255,200,110,.95)';
        ctx.shadowBlur = g.size * 0.6;
      } else {
        ctx.fillStyle = `rgba(245,240,230,${g.phase === 2 ? 0.86 : 0.32})`;
      }
      ctx.fillText(g.ch, 0, g.size * 0.04);
      ctx.restore();
      return;
    }

    // 云阶 / 心象（原有视觉）
    if (g.phase === 1) {
      const gr = ctx.createLinearGradient(0, -g.size * 0.55, 0, g.size * 0.55);
      gr.addColorStop(0, '#fff4d8');
      gr.addColorStop(0.55, '#f9d183');
      gr.addColorStop(1, '#dfa048');
      ctx.fillStyle = gr;
      ctx.shadowColor = 'rgba(245,190,112,.9)';
      ctx.shadowBlur = g.size * 0.28;
    } else {
      ctx.fillStyle = `rgba(245,240,230,${g.phase === 2 ? 0.6 : 0.3})`;
    }
    ctx.fillText(g.ch, 0, g.size * 0.04);
    ctx.restore();
  }

  function drawAmpersandLayoutLabels(ctx, board, theme) {
    ctx.save();
    ctx.textBaseline = 'middle';
    const prev = board.prev || '';
    const next = board.next || '';
    if (theme === 'fume') {
      if (prev) {
        ctx.textAlign = 'left';
        ctx.font = '600 12px "Noto Serif CJK SC",serif';
        ctx.fillStyle = 'rgba(245,240,230,.34)';
        ctx.fillText(clipText(ctx, prev, 210), 28, 64);
      }
      if (next) {
        ctx.textAlign = 'right';
        ctx.font = '600 13px "Noto Serif CJK SC",serif';
        ctx.fillStyle = 'rgba(245,240,230,.38)';
        ctx.fillText(clipText(ctx, next, 250), W - 30, 428);
      }
    } else if (theme === 'lumi') {
      ctx.textAlign = 'center';
      ctx.font = '500 11.5px "Noto Serif CJK SC",serif';
      ctx.fillStyle = 'rgba(245,240,230,.3)';
      if (prev) ctx.fillText(clipText(ctx, prev, 260), W / 2, 96);
      if (next) ctx.fillText(clipText(ctx, next, 260), W / 2, 408);
    } else if (theme === 'tilt') {
      ctx.textAlign = 'center';
      ctx.font = '500 11.5px "Noto Serif CJK SC",serif';
      ctx.fillStyle = 'rgba(245,240,230,.3)';
      if (prev) ctx.fillText(clipText(ctx, prev, 250), W / 2, 104);
      ctx.fillStyle = 'rgba(245,240,230,.46)';
      ctx.font = '500 12px "Noto Sans CJK SC",sans-serif';
      if (next) ctx.fillText(clipText(ctx, next, 260), W / 2, 446);
    } else if (theme === 'diorama') {
      ctx.textAlign = 'center';
      if (prev) {
        ctx.font = '500 11px "Noto Serif CJK SC",serif';
        ctx.fillStyle = 'rgba(245,240,230,.26)';
        ctx.fillText(clipText(ctx, prev, 260), W / 2, 246);
      }
      if (next) {
        ctx.font = '500 12px "Noto Sans CJK SC",sans-serif';
        ctx.fillStyle = 'rgba(180,205,232,.56)';
        ctx.fillText(clipText(ctx, next, 260), W / 2, 376);
      }
    } else if (theme === 'pendolo') {
      if (prev) {
        ctx.textAlign = 'right';
        ctx.font = '500 11px "Noto Serif CJK SC",serif';
        ctx.fillStyle = 'rgba(245,240,230,.32)';
        ctx.fillText(clipText(ctx, prev, 190), W - 18, 78);
      }
      if (next) {
        ctx.textAlign = 'center';
        ctx.font = '500 11.5px "Noto Serif CJK SC",serif';
        ctx.fillStyle = 'rgba(245,240,230,.32)';
        ctx.fillText(clipText(ctx, next, 250), W / 2, 438);
      }
    } else if (theme === 'yunjie' || theme === 'xinxiang') {
      ctx.textAlign = 'left';
      ctx.font = '500 12.5px "Noto Serif CJK SC",serif';
      ctx.fillStyle = 'rgba(245,240,230,.24)';
      if (prev) ctx.fillText(clipText(ctx, prev, 300), 34, 24);
      if (next) ctx.fillText(clipText(ctx, next, 300), 34, 498);
    } else if (theme === 'cappella') {
      for (const b of board.bubbles) {
        const txt = b.kind === 'prev' ? prev : (b.kind === 'next' ? next : '');
        if (b.kind !== 'cur') {
          ctx.font = `500 14px "Noto Sans CJK SC",sans-serif`;
          ctx.textAlign = 'left';
          ctx.fillStyle = b.kind === 'prev' ? 'rgba(245,240,230,.72)' : 'rgba(245,240,230,.6)';
          ctx.fillText(clipText(ctx, txt, b.w - 28), b.x + 16, b.y + b.h / 2 + 1);
        }
        // 时间戳
        ctx.font = '500 9.5px "Noto Sans CJK SC",sans-serif';
        ctx.fillStyle = 'rgba(245,240,230,.34)';
        ctx.textAlign = b.side === 'left' ? 'left' : 'right';
        const tl = b.kind === 'cur' ? board.tc : '';
        if (tl) ctx.fillText(tl, b.x + b.w - 2, b.y + b.h + 14);
      }
    }
    ctx.restore();
  }

  function clipText(ctx, text, maxW) {
    if (ctx.measureText(text).width <= maxW) return text;
    let s = text;
    while (s.length > 1 && ctx.measureText(s + '…').width > maxW) s = s.slice(0, -1);
    return s + '…';
  }

  /* ---------------- 各主题背景装饰 ---------------- */
  function drawFumeBack(ctx, board, time) {
    // 巨大的淡色衬线字母
    ctx.save();
    ctx.font = '700 420px "Noto Serif CJK SC","Noto Serif SC",Georgia,serif';
    ctx.fillStyle = 'rgba(245,240,230,.032)';
    ctx.textAlign = 'left';
    ctx.textBaseline = 'alphabetic';
    ctx.fillText('G', -26, 500);
    ctx.restore();
    // 右上角描边五角星
    const cx = 304, cy = 92, R = 30, r = 12;
    ctx.save();
    ctx.beginPath();
    for (let i = 0; i < 10; i++) {
      const a = -Math.PI / 2 + i * Math.PI / 5 + Math.sin(time / 2800) * 0.05;
      const rr = i % 2 === 0 ? R : r;
      const x = cx + Math.cos(a) * rr, y = cy + Math.sin(a) * rr;
      if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
    }
    ctx.closePath();
    ctx.strokeStyle = 'rgba(242,199,119,.36)';
    ctx.lineWidth = 1.2;
    ctx.stroke();
    ctx.restore();
    // 当前字的金色方块
    const g = board.glyphs.find((x) => x.phase === 1);
    if (g) {
      ctx.save();
      ctx.fillStyle = 'rgba(232,180,85,.16)';
      roundRect(ctx, g.x - 3, g.y + g.size * 0.06, g.size * 1.02, g.size * 0.9, 3);
      ctx.fill();
      ctx.strokeStyle = 'rgba(242,199,119,.45)';
      ctx.lineWidth = 1;
      ctx.stroke();
      ctx.restore();
    }
    // 细边框上下线 + 底部进度方块
    ctx.strokeStyle = 'rgba(245,240,230,.09)';
    ctx.lineWidth = 1;
    ctx.beginPath(); ctx.moveTo(26, 44); ctx.lineTo(W - 26, 44); ctx.stroke();
    ctx.beginPath(); ctx.moveTo(26, H - 38); ctx.lineTo(W - 26, H - 38); ctx.stroke();
    const bars = 8;
    for (let i = 0; i < bars; i++) {
      const on = i / bars < board.prog;
      ctx.fillStyle = on ? 'rgba(242,199,119,.7)' : 'rgba(245,240,230,.14)';
      ctx.fillRect(28 + i * 10, H - 30, 6, 3);
    }
    ctx.save();
    ctx.font = '500 9px "Noto Sans CJK SC",sans-serif';
    ctx.fillStyle = 'rgba(245,240,230,.32)';
    ctx.textAlign = 'right';
    ctx.fillText(board.tc, W - 28, H - 26);
    ctx.restore();
  }

  function drawLumiBack(ctx, board, time) {
    // 光球与碎片
    ctx.fillStyle = radial(ctx, 88, 74, 132, [[0, 'rgba(94,164,205,.32)'], [0.5, 'rgba(70,120,160,.14)'], [1, 'rgba(70,120,160,0)']]);
    ctx.fillRect(0, 0, W, H);
    ctx.fillStyle = radial(ctx, 310, 210, 160, [[0, 'rgba(242,180,104,.14)'], [1, 'rgba(242,180,104,0)']]);
    ctx.fillRect(0, 0, W, H);
    ctx.save();
    ctx.globalAlpha = 0.5;
    ctx.beginPath();
    ctx.moveTo(118, 196); ctx.lineTo(176, 140); ctx.lineTo(196, 214); ctx.closePath();
    ctx.fillStyle = 'rgba(90,150,190,.12)';
    ctx.fill();
    ctx.restore();
    // 底部小胶囊
    const cx = W / 2;
    roundRect(ctx, cx - 88, 452, 176, 34, 17);
    ctx.fillStyle = 'rgba(242,199,119,.12)';
    ctx.fill();
    ctx.strokeStyle = 'rgba(242,199,119,.34)';
    ctx.lineWidth = 1;
    ctx.stroke();
    ctx.save();
    ctx.beginPath();
    ctx.arc(cx - 70, 469, 6, 0, Math.PI * 2);
    ctx.fillStyle = 'rgba(245,240,230,.9)';
    ctx.fill();
    ctx.beginPath();
    ctx.moveTo(cx - 69, 466); ctx.lineTo(cx - 63, 466); ctx.lineTo(cx - 66, 472); ctx.closePath();
    ctx.fillStyle = '#0a0d14'; ctx.fill();
    ctx.font = '500 9px "Noto Sans CJK SC",sans-serif';
    ctx.fillStyle = 'rgba(242,199,119,.72)';
    ctx.textAlign = 'left'; ctx.textBaseline = 'middle';
    ctx.fillText(board.tc, cx - 56, 470);
    ctx.fillStyle = 'rgba(245,240,230,.14)';
    roundRect(ctx, cx - 30, 468, 88, 3, 2); ctx.fill();
    ctx.fillStyle = 'rgba(242,199,119,.85)';
    roundRect(ctx, cx - 30, 468, Math.max(3, 88 * board.prog), 3, 2); ctx.fill();
    ctx.restore();
  }

  function drawPlus(ctx, x, y, size, rot, color, thick) {
    ctx.save();
    ctx.translate(x, y);
    ctx.rotate(rot * Math.PI / 180);
    ctx.strokeStyle = color;
    ctx.lineWidth = thick;
    ctx.lineCap = 'square';
    ctx.beginPath();
    ctx.moveTo(-size / 2, 0); ctx.lineTo(size / 2, 0);
    ctx.moveTo(0, -size / 2); ctx.lineTo(0, size / 2);
    ctx.stroke();
    ctx.restore();
  }

  function drawXinxiangBack(ctx, board, time) {
    drawPlus(ctx, 300, 62, 42, 0, 'rgba(245,240,230,.1)', 1.2);
    drawPlus(ctx, 44, 420, 22, 45, 'rgba(245,240,230,.1)', 1.2);
    ctx.save();
    ctx.setLineDash([2, 6]);
    ctx.strokeStyle = 'rgba(245,240,230,.08)';
    ctx.lineWidth = 1;
    ctx.beginPath(); ctx.arc(-36, 330, 128, 0, Math.PI * 2); ctx.stroke();
    ctx.restore();
    if (board.net.length > 1) {
      ctx.save();
      ctx.beginPath();
      board.net.forEach((p, i) => (i ? ctx.lineTo(p.x, p.y) : ctx.moveTo(p.x, p.y)));
      ctx.strokeStyle = 'rgba(242,199,119,.22)';
      ctx.lineWidth = 1;
      ctx.stroke();
      ctx.setLineDash([2, 5]);
      for (const l of board.netLinks) {
        const a = board.net[l.a], b = board.net[l.b];
        if (!a || !b) continue;
        ctx.beginPath(); ctx.moveTo(a.x, a.y); ctx.lineTo(b.x, b.y);
        ctx.strokeStyle = 'rgba(242,199,119,.26)'; ctx.stroke();
      }
      ctx.setLineDash([]);
      for (const p of board.net) {
        ctx.beginPath(); ctx.arc(p.x, p.y, 2.2, 0, Math.PI * 2);
        ctx.fillStyle = 'rgba(242,199,119,.55)'; ctx.fill();
      }
      ctx.restore();
    }
  }

  function drawYunjieBack(ctx, board) {
    drawPlus(ctx, 300, 62, 42, 0, 'rgba(245,240,230,.1)', 1.2);
    drawPlus(ctx, 44, 420, 22, 45, 'rgba(245,240,230,.09)', 1.2);
    ctx.save();
    ctx.setLineDash([2, 6]);
    ctx.strokeStyle = 'rgba(245,240,230,.07)';
    ctx.lineWidth = 1;
    ctx.beginPath(); ctx.arc(-36, 330, 128, 0, Math.PI * 2); ctx.stroke();
    ctx.restore();
    const ax = board.axis;
    if (ax) {
      ctx.save();
      const g = ctx.createLinearGradient(ax.x0, 0, ax.x1, 0);
      g.addColorStop(0, 'rgba(242,199,119,.9)');
      g.addColorStop(0.6, 'rgba(242,199,119,.42)');
      g.addColorStop(1, 'rgba(242,199,119,0)');
      ctx.strokeStyle = g;
      ctx.lineWidth = 1;
      ctx.beginPath(); ctx.moveTo(ax.x0, ax.y); ctx.lineTo(ax.x1, ax.y); ctx.stroke();
      const vg = ctx.createLinearGradient(0, ax.y - 11, 0, ax.y + 11);
      vg.addColorStop(0, 'rgba(242,199,119,0)');
      vg.addColorStop(0.5, 'rgba(242,199,119,.85)');
      vg.addColorStop(1, 'rgba(242,199,119,0)');
      ctx.strokeStyle = vg;
      ctx.beginPath(); ctx.moveTo(ax.x0, ax.y - 11); ctx.lineTo(ax.x0, ax.y + 11); ctx.stroke();
      ctx.beginPath(); ctx.arc(ax.x0, ax.y, 3, 0, Math.PI * 2);
      ctx.fillStyle = '#ffe4ad'; ctx.fill();
      ctx.font = '500 9px ui-monospace,monospace';
      ctx.fillStyle = 'rgba(242,199,119,.62)';
      ctx.textAlign = 'left'; ctx.textBaseline = 'middle';
      ctx.fillText(ax.label, ax.labelX, ax.labelY);
      ctx.restore();
    }
  }

  function drawCappellaBack(ctx, board, time) {
    // 大幅淡色符号
    drawPlus(ctx, 58, 120, 96, 18, 'rgba(245,240,230,.035)', 20);
    drawPlus(ctx, 306, 164, 82, 42, 'rgba(245,240,230,.045)', 18);
    drawPlus(ctx, 292, 380, 104, 28, 'rgba(245,240,230,.05)', 22);
    ctx.save();
    ctx.beginPath();
    ctx.moveTo(30, 300); ctx.lineTo(120, 240); ctx.lineTo(78, 344); ctx.closePath();
    ctx.fillStyle = 'rgba(245,240,230,.03)';
    ctx.fill();
    ctx.restore();

    for (const b of board.bubbles) {
      ctx.save();
      if (b.phase === 1) {
        const g = ctx.createLinearGradient(b.x, b.y, b.x + b.w, b.y + b.h);
        g.addColorStop(0, '#8fd8ff');
        g.addColorStop(1, '#49b6f2');
        ctx.shadowColor = 'rgba(95,190,255,.55)';
        ctx.shadowBlur = 22;
        roundRect(ctx, b.x, b.y, b.w, b.h, 18);
        ctx.fillStyle = g;
        ctx.fill();
        ctx.shadowBlur = 0;
        // 气泡小尾巴
        ctx.beginPath();
        ctx.moveTo(b.x + b.w - 12, b.y + b.h - 2);
        ctx.lineTo(b.x + b.w + 2, b.y + b.h + 6);
        ctx.lineTo(b.x + b.w - 24, b.y + b.h - 1);
        ctx.closePath();
        ctx.fillStyle = '#49b6f2';
        ctx.fill();
      } else {
        roundRect(ctx, b.x, b.y, b.w, b.h, 18);
        ctx.fillStyle = b.phase === 0 ? 'rgba(245,240,230,.15)' : 'rgba(245,240,230,.1)';
        ctx.fill();
        ctx.strokeStyle = 'rgba(245,240,230,.08)';
        ctx.lineWidth = 1;
        ctx.stroke();
      }
      ctx.restore();
    }

    // 头像
    for (const b of board.bubbles) {
      const r = 16;
      const ax = b.side === 'left' ? b.x - 26 : b.x + b.w + 26;
      const ay = b.y + b.h / 2;
      ctx.save();
      const g = ctx.createRadialGradient(ax - 5, ay - 6, 1, ax, ay, r);
      if (b.phase === 1) {
        g.addColorStop(0, '#f0c48a'); g.addColorStop(1, '#8a5a34');
      } else {
        g.addColorStop(0, '#c9b79a'); g.addColorStop(1, '#6b5a45');
      }
      ctx.beginPath(); ctx.arc(ax, ay, r, 0, Math.PI * 2); ctx.fillStyle = g; ctx.fill();
      ctx.strokeStyle = 'rgba(255,255,255,.2)'; ctx.lineWidth = 1; ctx.stroke();
      ctx.font = '600 12px "Noto Sans CJK SC",sans-serif';
      ctx.fillStyle = 'rgba(255,255,255,.85)';
      ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
      ctx.fillText(b.phase === 1 ? '♪' : '♫', ax, ay + 1);
      ctx.restore();
    }
  }

  function drawTiltBack(ctx, board, time) {
    // 顶部蒸汽线
    ctx.save();
    ctx.strokeStyle = 'rgba(245,240,230,.16)';
    ctx.lineWidth = 1.2;
    ctx.lineCap = 'round';
    for (let k = 0; k < 3; k++) {
      const bx = 138 + k * 46;
      ctx.beginPath();
      for (let y = 0; y <= 34; y += 2) {
        const x = bx + Math.sin(y * 0.28 + time / 900 + k) * 4;
        if (y === 0) ctx.moveTo(x, 272 + y - 56); else ctx.lineTo(x, 272 + y - 56);
      }
      ctx.stroke();
    }
    ctx.restore();
    // 线稿涂鸦
    ctx.save();
    ctx.strokeStyle = 'rgba(245,240,230,.13)';
    ctx.lineWidth = 1.1;
    // 左下气泡框
    roundRect(ctx, 28, 402, 62, 46, 16);
    ctx.stroke();
    ctx.beginPath(); ctx.moveTo(42, 446); ctx.lineTo(36, 458); ctx.lineTo(54, 447); ctx.stroke();
    ctx.beginPath(); ctx.moveTo(40, 420); ctx.lineTo(56, 420); ctx.moveTo(40, 430); ctx.lineTo(50, 430); ctx.stroke();
    // 右上叉
    drawPlus(ctx, 324, 96, 32, 45, 'rgba(245,240,230,.14)', 7);
    // 右下星
    ctx.beginPath();
    for (let i = 0; i < 10; i++) {
      const a = -Math.PI / 2 + i * Math.PI / 5;
      const rr = i % 2 === 0 ? 14 : 6;
      const x = 332 + Math.cos(a) * rr, y = 428 + Math.sin(a) * rr;
      if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
    }
    ctx.closePath(); ctx.stroke();
    // 底部三角
    ctx.beginPath(); ctx.moveTo(246, 472); ctx.lineTo(318, 472); ctx.lineTo(296, 418); ctx.closePath();
    ctx.fillStyle = 'rgba(245,240,230,.035)'; ctx.fill();
    ctx.restore();
  }

  function drawDioramaBack(ctx, board, time) {
    const objs = [
      { x: 54, y: 112, w: 46, h: 78, rot: -7, orb: 0.82 },
      { x: 244, y: 120, w: 54, h: 88, rot: 8, orb: 0.72 },
      { x: 288, y: 312, w: 58, h: 96, rot: 7, orb: 0.7 },
      { x: 120, y: 388, w: 32, h: 54, rot: -5, orb: 0.6 },
      { x: 28, y: 292, w: 36, h: 62, rot: 4, orb: 0.72 },
      { x: 356, y: 212, w: 30, h: 48, rot: -10, orb: 0.5 },
    ];
    ctx.save();
    for (let oi = 0; oi < objs.length; oi++) {
      const o = objs[oi];
      const drift = Math.sin(time / 2600 + oi * 1.7) * 4;
      ctx.save();
      ctx.translate(o.x, o.y + drift);
      ctx.rotate(o.rot * Math.PI / 180);
      // 点阵网格
      const cols = Math.max(6, Math.floor(o.w / 3.4));
      const rows = Math.max(8, Math.floor(o.h / 3.4));
      for (let r = 0; r < rows; r++) {
        for (let c = 0; c < cols; c++) {
          const px = c * 3.4 - o.w / 2;
          const py = r * 3.4 - o.h / 2;
          const edge = Math.min(c, cols - 1 - c) / (cols * 0.5);
          const a = 0.1 + 0.36 * edge + 0.12 * (1 - r / rows);
          ctx.beginPath();
          ctx.arc(px, py, 0.9, 0, Math.PI * 2);
          ctx.fillStyle = `rgba(205,225,250,${a})`;
          ctx.fill();
        }
      }
      // 发光体
      const og = ctx.createRadialGradient(o.w * 0.18, o.h * 0.34, 1, o.w * 0.18, o.h * 0.34, o.w * 0.62);
      og.addColorStop(0, 'rgba(255,255,255,.95)');
      og.addColorStop(0.35, 'rgba(210,232,255,.6)');
      og.addColorStop(1, 'rgba(160,200,255,0)');
      ctx.beginPath();
      ctx.arc(o.w * 0.18, o.h * 0.34, o.w * 0.58, 0, Math.PI * 2);
      ctx.fillStyle = og;
      ctx.fill();
      ctx.restore();
    }
    // 漂浮的小钥匙
    ctx.save();
    ctx.translate(196, 214 + Math.sin(time / 2200) * 3);
    ctx.strokeStyle = 'rgba(240,248,255,.85)';
    ctx.lineWidth = 2;
    ctx.beginPath(); ctx.arc(0, 0, 4.5, 0, Math.PI * 2); ctx.stroke();
    ctx.beginPath(); ctx.moveTo(5, 0); ctx.lineTo(24, 0); ctx.stroke();
    ctx.beginPath(); ctx.moveTo(20, 0); ctx.lineTo(20, 5); ctx.moveTo(15, 0); ctx.lineTo(15, 4); ctx.stroke();
    ctx.shadowColor = 'rgba(190,225,255,.8)';
    ctx.shadowBlur = 10;
    ctx.stroke();
    ctx.restore();
    // 零星星点
    for (let i = 0; i < 22; i++) {
      const x = (i * 97 + 31) % W;
      const y = (i * 53 + 17) % H;
      const tw = 0.25 + 0.45 * (0.5 + 0.5 * Math.sin(time / 1400 + i));
      ctx.beginPath(); ctx.arc(x, y, 0.8 + (i % 3) * 0.3, 0, Math.PI * 2);
      ctx.fillStyle = `rgba(215,232,255,${tw * 0.5})`; ctx.fill();
    }
    ctx.restore();
  }

  function gearPath(ctx, cx, cy, r, teeth, rot) {
    const steps = teeth * 2;
    ctx.beginPath();
    for (let i = 0; i < steps; i++) {
      const a = rot + i * Math.PI * 2 / steps;
      const rr = i % 2 === 0 ? r : r * 0.86;
      const x = cx + Math.cos(a) * rr, y = cy + Math.sin(a) * rr;
      if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
    }
    ctx.closePath();
  }

  function drawPendoloBack(ctx, board, time) {
    // 星空
    ctx.save();
    for (let i = 0; i < 44; i++) {
      const x = (i * 83 + 11) % W;
      const y = (i * 47 + 29) % H;
      const tw = 0.2 + 0.5 * (0.5 + 0.5 * Math.sin(time / 1700 + i * 1.3));
      ctx.beginPath(); ctx.arc(x, y, 0.6 + (i % 4) * 0.25, 0, Math.PI * 2);
      ctx.fillStyle = `rgba(210,225,245,${tw})`; ctx.fill();
    }
    ctx.restore();

    const cx = 96, cy = 180, R = 126;
    ctx.save();
    // 外圈刻度环
    ctx.strokeStyle = 'rgba(180,205,230,.12)';
    ctx.lineWidth = 1;
    ctx.beginPath(); ctx.arc(cx, cy, R + 14, 0, Math.PI * 2); ctx.stroke();
    for (let i = 0; i < 60; i++) {
      const a = i * Math.PI * 2 / 60;
      const r0 = R + 10, r1 = R + (i % 5 === 0 ? 20 : 15);
      ctx.beginPath();
      ctx.moveTo(cx + Math.cos(a) * r0, cy + Math.sin(a) * r0);
      ctx.lineTo(cx + Math.cos(a) * r1, cy + Math.sin(a) * r1);
      ctx.stroke();
    }
    // 外齿
    ctx.save();
    ctx.translate(cx, cy);
    ctx.rotate(time / 24000);
    gearPath(ctx, 0, 0, R + 4, 40, 0);
    ctx.fillStyle = 'rgba(150,180,210,.1)';
    ctx.fill();
    ctx.strokeStyle = 'rgba(190,215,240,.34)';
    ctx.lineWidth = 1.4;
    ctx.stroke();
    ctx.restore();

    // 盘面
    ctx.save();
    ctx.beginPath(); ctx.arc(cx, cy, R, 0, Math.PI * 2); ctx.clip();
    const g = ctx.createRadialGradient(cx - 30, cy - 40, 10, cx, cy, R);
    g.addColorStop(0, '#7089a4');
    g.addColorStop(0.45, '#3d5672');
    g.addColorStop(0.8, '#17283c');
    g.addColorStop(1, '#0a1320');
    ctx.fillStyle = g;
    ctx.fillRect(cx - R, cy - R, R * 2, R * 2);
    // 盘面云层/海面纹理
    ctx.globalAlpha = 0.22;
    for (let k = 0; k < 3; k++) {
      ctx.beginPath();
      for (let x = cx - R; x <= cx + R; x += 6) {
        const yy = cy + 38 + k * 22 + Math.sin((x + time / 30) * 0.045 + k) * 5;
        if (x === cx - R) ctx.moveTo(x, yy); else ctx.lineTo(x, yy);
      }
      ctx.strokeStyle = k === 1 ? '#cfe4e0' : '#a8c7cf';
      ctx.lineWidth = 1;
      ctx.stroke();
    }
    ctx.globalAlpha = 1;
    // 内部经纬线
    ctx.strokeStyle = 'rgba(210,230,250,.12)';
    ctx.lineWidth = 1;
    for (let i = 0; i < 8; i++) {
      const a = i * Math.PI / 8;
      ctx.beginPath();
      ctx.moveTo(cx + Math.cos(a) * R, cy + Math.sin(a) * R);
      ctx.lineTo(cx - Math.cos(a) * R, cy - Math.sin(a) * R);
      ctx.stroke();
    }
    ctx.restore();

    // 大齿轮（随进度转）
    ctx.save();
    ctx.translate(cx + 18, cy - 18);
    ctx.rotate(time / 9000);
    gearPath(ctx, 0, 0, 62, 18, 0);
    ctx.fillStyle = 'rgba(20,38,58,.72)';
    ctx.fill();
    ctx.strokeStyle = 'rgba(200,222,246,.55)';
    ctx.lineWidth = 1.6;
    ctx.stroke();
    ctx.beginPath(); ctx.arc(0, 0, 40, 0, Math.PI * 2);
    ctx.strokeStyle = 'rgba(200,222,246,.4)'; ctx.stroke();
    ctx.beginPath(); ctx.arc(0, 0, 12, 0, Math.PI * 2);
    ctx.fillStyle = 'rgba(180,210,240,.85)'; ctx.fill();
    for (let i = 0; i < 6; i++) {
      const a = i * Math.PI / 3;
      ctx.beginPath();
      ctx.moveTo(Math.cos(a) * 14, Math.sin(a) * 14);
      ctx.lineTo(Math.cos(a) * 38, Math.sin(a) * 38);
      ctx.strokeStyle = 'rgba(200,222,246,.34)'; ctx.lineWidth = 2; ctx.stroke();
    }
    ctx.restore();

    // 小齿轮反向转
    ctx.save();
    ctx.translate(cx + 68, cy + 42);
    ctx.rotate(-time / 6000);
    gearPath(ctx, 0, 0, 28, 12, 0);
    ctx.fillStyle = 'rgba(16,32,50,.8)';
    ctx.fill();
    ctx.strokeStyle = 'rgba(190,216,245,.5)';
    ctx.lineWidth = 1.2;
    ctx.stroke();
    ctx.beginPath(); ctx.arc(0, 0, 6, 0, Math.PI * 2);
    ctx.fillStyle = 'rgba(190,216,245,.8)'; ctx.fill();
    ctx.restore();

    // 进度弧
    ctx.beginPath();
    ctx.arc(cx, cy, R + 8, -Math.PI / 2, -Math.PI / 2 + Math.PI * 2 * board.prog);
    ctx.strokeStyle = 'rgba(242,199,119,.7)';
    ctx.lineWidth = 2;
    ctx.lineCap = 'round';
    ctx.stroke();

    // 中心轴点
    ctx.beginPath(); ctx.arc(cx, cy, 5, 0, Math.PI * 2);
    ctx.fillStyle = 'rgba(230,240,255,.9)'; ctx.fill();

    // 时间码
    ctx.font = '600 11px ui-monospace,monospace';
    ctx.fillStyle = 'rgba(242,199,119,.75)';
    ctx.textAlign = 'left'; ctx.textBaseline = 'middle';
    ctx.fillText(board.tc, 196, 252);
    ctx.restore();
  }

  /* ---------------- 主绘制 ---------------- */
  function draw(canvas, board, theme, time, dpr) {
    const ctx = canvas.getContext('2d');
    const cw = canvas.width, ch = canvas.height;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    const cssW = cw / dpr, cssH = ch / dpr;
    // 背景
    const bg = ctx.createLinearGradient(0, 0, 0, cssH);
    if (theme === 'diorama') {
      bg.addColorStop(0, '#0a1120'); bg.addColorStop(1, '#050a13');
    } else if (theme === 'tilt') {
      bg.addColorStop(0, '#0d1224'); bg.addColorStop(1, '#070b16');
    } else if (theme === 'cappella') {
      bg.addColorStop(0, '#0b0e14'); bg.addColorStop(1, '#07090d');
    } else if (theme === 'pendolo') {
      bg.addColorStop(0, '#060a11'); bg.addColorStop(1, '#04070c');
    } else {
      bg.addColorStop(0, '#0b1119'); bg.addColorStop(0.55, '#080b12'); bg.addColorStop(1, '#05070b');
    }
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, cssW, cssH);

    if (!board) return;
    const scale = Math.min(cssW / W, cssH / H);
    const ox = (cssW - W * scale) / 2;
    const oy = (cssH - H * scale) / 2;
    ctx.save();
    ctx.translate(ox, oy);
    ctx.scale(scale, scale);

    // 背景装饰
    if (theme === 'fume') drawFumeBack(ctx, board, time);
    else if (theme === 'lumi') drawLumiBack(ctx, board, time);
    else if (theme === 'xinxiang') drawXinxiangBack(ctx, board, time);
    else if (theme === 'yunjie') drawYunjieBack(ctx, board);
    else if (theme === 'cappella') drawCappellaBack(ctx, board, time);
    else if (theme === 'tilt') drawTiltBack(ctx, board, time);
    else if (theme === 'diorama') drawDioramaBack(ctx, board, time);
    else if (theme === 'pendolo') drawPendoloBack(ctx, board, time);

    // 柔光
    if (board.glow) {
      const g = board.glow;
      let col = '242,199,119';
      if (theme === 'tilt') col = '95,184,255';
      else if (theme === 'diorama' || theme === 'pendolo') col = '190,225,255';
      else if (theme === 'cappella') col = '95,190,255';
      ctx.save();
      ctx.fillStyle = radial(ctx, g.x, g.y, 128, [
        [0, `rgba(${col},.32)`], [0.45, `rgba(${col},.14)`], [1, `rgba(${col},0)`],
      ]);
      ctx.fillRect(g.x - 130, g.y - 130, 260, 260);
      ctx.restore();
    }

    // 逐字
    for (const g of board.glyphs) drawGlyph(ctx, g, theme);
    // 文字标签
    drawAmpersandLayoutLabels(ctx, board, theme);

    ctx.restore();
  }

  /* ---------------- UI 交互 ---------------- */
  function currentTheme() { return themeOf(themeKey); }

  function fillPicker() {
    const box = document.getElementById('fx-themes');
    if (!box) return;
    box.innerHTML = THEMES.map((t) => `
      <button class="fx-theme-opt ${t.key === themeKey ? 'on' : ''}" data-fxtheme="${t.key}">
        <b>${t.name}</b><span>${t.en}</span>
      </button>`).join('');
    box.querySelectorAll('[data-fxtheme]').forEach((b) => {
      b.addEventListener('click', (e) => {
        e.stopPropagation();
        setTheme(b.dataset.fxtheme);
        togglePicker(false);
      });
    });
  }

  function paintThemeBtn() {
    const t = currentTheme();
    const el = document.getElementById('fx-theme-label');
    if (el) el.textContent = t.name;
  }

  function setTheme(key) {
    if (!THEMES.some((t) => t.key === key)) return;
    themeKey = key;
    try { localStorage.setItem('gy.fxTheme', key); } catch (e) { /* 忽略 */ }
    fillPicker();
    paintThemeBtn();
    paintFrame(performance.now());
  }

  function togglePicker(force) {
    pickerOpen = force === undefined ? !pickerOpen : !!force;
    const el = document.getElementById('fx-picker');
    if (el) el.classList.toggle('open', pickerOpen);
  }

  function paintMeta() {
    const t = Player.track || Player.current;
    const title = document.getElementById('fx-title');
    const sub = document.getElementById('fx-sub');
    if (title) title.textContent = t ? (t.title || '未知曲目') : '还没有播放';
    if (sub) sub.textContent = t ? [t.artist, t.album].filter(Boolean).join(' · ') : '从曲库挑一首开始';
    paintThemeBtn();
  }

  function paintFrame(time) {
    if (!open) return;
    const canvas = document.getElementById('fx-canvas');
    if (!canvas) return;
    const dpr = Math.min(2.5, window.devicePixelRatio || 1);
    const rect = canvas.getBoundingClientRect();
    const w = Math.max(1, Math.round(rect.width * dpr));
    const h = Math.max(1, Math.round(rect.height * dpr));
    if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }

    const audio = Player.audio;
    let posMs = audio && isFinite(audio.currentTime) ? audio.currentTime * 1000 : 0;
    if (dragging) posMs = dragMs;
    if (previewPos !== null) posMs = previewPos;
    posMs -= (lyricOffset || 0) * 1000;
    const board = buildBoard(themeKey, posMs);
    const empty = document.getElementById('fx-empty');
    if (empty) {
      const hasTimed = (LYRICS || []).some((l) => l.timeMs >= 0 && String(l.t || '').trim());
      empty.style.display = hasTimed ? 'none' : 'flex';
    }
    draw(canvas, board, themeKey, time, dpr);

    // 进度与时间
    const dur = audio && isFinite(audio.duration) && audio.duration > 0 ? audio.duration * 1000 : 0;
    const cur = dragging ? dragMs : (audio ? audio.currentTime * 1000 : 0);
    const seek = document.getElementById('fx-seek');
    if (seek && dur > 0) {
      const frac = Math.max(0, Math.min(1, cur / dur));
      seek.style.background = `linear-gradient(90deg, #f2c777 ${frac * 100}%, rgba(245,240,230,.16) ${frac * 100}%)`;
      if (document.activeElement !== seek) seek.value = String(Math.round(frac * 1000));
    }
    const tc = document.getElementById('fx-time-cur');
    const td = document.getElementById('fx-time-dur');
    if (tc) tc.textContent = fmt(cur);
    if (td) td.textContent = fmt(dur);
  }

  function loop(ts) {
    if (!open) return;
    paintFrame(ts);
    raf = requestAnimationFrame(loop);
  }

  function paintPlayIcon() {
    const audio = Player.audio;
    const playing = audio && !audio.paused && !audio.ended;
    const btn = document.getElementById('fx-play');
    if (!btn) return;
    btn.innerHTML = playing
      ? '<svg viewBox="0 0 24 24"><rect x="7" y="5" width="3.4" height="14" rx="1.2" fill="currentColor" stroke="none"/><rect x="13.6" y="5" width="3.4" height="14" rx="1.2" fill="currentColor" stroke="none"/></svg>'
      : '<svg viewBox="0 0 24 24"><path d="M8 5v14l11-7z" fill="currentColor" stroke="none"/></svg>';
    const fav = document.getElementById('fx-fav');
    if (fav) {
      const t = Player.track || Player.current;
      fav.classList.toggle('on', !!(t && isFav(t.id)));
    }
  }

  function syncFav() {
    const t = Player.track || Player.current;
    const fav = document.getElementById('fx-fav');
    if (fav) fav.classList.toggle('on', !!(t && isFav(t.id)));
  }

  function bind() {
    const back = document.getElementById('fx-back');
    if (back) back.addEventListener('click', () => close());
    const themeBtn = document.getElementById('fx-theme-btn');
    if (themeBtn) themeBtn.addEventListener('click', (e) => { e.stopPropagation(); togglePicker(); });
    const picker = document.getElementById('fx-picker');
    if (picker) picker.addEventListener('click', (e) => e.stopPropagation());
    const stage = document.getElementById('fx-stage-wrap');
    if (stage) stage.addEventListener('click', () => { if (pickerOpen) togglePicker(false); });
    const emptyBtn = document.getElementById('fx-empty-back');
    if (emptyBtn) emptyBtn.addEventListener('click', () => close());

    const play = document.getElementById('fx-play');
    if (play) play.addEventListener('click', () => { Player.togglePlay(); paintPlayIcon(); });
    const prev = document.getElementById('fx-prev');
    if (prev) prev.addEventListener('click', () => { Player.prev(); paintMeta(); paintPlayIcon(); });
    const next = document.getElementById('fx-next');
    if (next) next.addEventListener('click', () => { Player.next(false); paintMeta(); paintPlayIcon(); });
    const fav = document.getElementById('fx-fav');
    if (fav) fav.addEventListener('click', () => {
      const t = Player.track || Player.current;
      if (t) toggleFav(t.id);
      setTimeout(syncFav, 60);
    });
    const seek = document.getElementById('fx-seek');
    if (seek) {
      seek.addEventListener('input', () => {
        const audio = Player.audio;
        const dur = audio && isFinite(audio.duration) ? audio.duration : 0;
        if (!dur) return;
        dragging = true;
        dragMs = dur * 1000 * (Number(seek.value) / 1000);
        paintFrame(performance.now());
      });
      seek.addEventListener('change', () => {
        const audio = Player.audio;
        const dur = audio && isFinite(audio.duration) ? audio.duration : 0;
        if (!dur) return;
        const target = dur * (Number(seek.value) / 1000);
        audio.currentTime = target;
        dragging = false;
        paintFrame(performance.now());
      });
    }
    document.addEventListener('keydown', (e) => {
      if (!open) return;
      if (e.key === 'Escape') {
        if (pickerOpen) togglePicker(false); else close();
      }
    });
  }

  function openFx() {
    const sec = document.getElementById('s-fx');
    const app = document.getElementById('app');
    if (!sec) return;
    open = true;
    pickerOpen = false;
    const picker = document.getElementById('fx-picker');
    if (picker) picker.classList.remove('open');
    sec.classList.add('active');
    if (app) app.classList.add('in-fx');
    paintMeta();
    paintPlayIcon();
    syncFav();
    cancelAnimationFrame(raf);
    raf = requestAnimationFrame(loop);
  }

  function close() {
    open = false;
    pickerOpen = false;
    cancelAnimationFrame(raf);
    const sec = document.getElementById('s-fx');
    const app = document.getElementById('app');
    if (sec) sec.classList.remove('active');
    if (app) app.classList.remove('in-fx');
  }

  function init() {
    bind();
    fillPicker();
    paintThemeBtn();
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();

  window.FxLyrics = {
    open: openFx,
    close,
    setTheme,
    themes: THEMES,
    get theme() { return themeKey; },
    debugBoard(pos) { return buildBoard(themeKey, pos); },
    /* 暴露给调试 / 截图：直接渲染某一主题 */
    preview(key, posMs) {
      const sec = document.getElementById('s-fx');
      const app = document.getElementById('app');
      if (!sec) return;
      open = true;
      themeKey = THEMES.some((t) => t.key === key) ? key : 'yunjie';
      previewPos = typeof posMs === 'number' ? posMs : null;
      sec.classList.add('active');
      if (app) app.classList.add('in-fx');
      paintMeta();
      cancelAnimationFrame(raf);
      raf = requestAnimationFrame(loop);
    },
  };
})();
