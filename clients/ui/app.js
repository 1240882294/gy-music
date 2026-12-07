/* Lyra 客户端 UI 原型 —— 纯前端，无依赖 */

const $ = (s, r = document) => r.querySelector(s);
const $$ = (s, r = document) => [...r.querySelectorAll(s)];

/* ---------------- 数据 ---------------- */
const TRACKS = [
  { title: '我路过山山不说话', artist: '林羲燚', album: '山不说话', hue: 215, dur: '4:12' },
  { title: '时间怎么会等人', artist: '林羲燚', album: '时间怎么会等人', hue: 190, dur: '3:58' },
  { title: '淋雨一直走', artist: '张韶涵', album: '有形的翅膀', hue: 160, dur: '4:03' },
  { title: '卡路里', artist: '火箭少女 101', album: '卡路里', hue: 12, dur: '3:30' },
  { title: '一个人', artist: '海鸣威', album: '一个人', hue: 265, dur: '4:22' },
  { title: '敬赶路的人', artist: '瓦其依合', album: '敬赶路的人', hue: 38, dur: '4:44' },
  { title: '情人狙击', artist: 'Lover Only', album: '情人狙击', hue: 330, dur: '3:41' },
  { title: '夜航', artist: '测试歌手', album: '测试专辑', hue: 245, dur: '5:06' },
];

const LYRICS = [
  { t: '爱，不解释 (Live) - 张杰', cls: 'strong' },
  { t: '词：李焯雄', cls: '' },
  { t: '曲：萧煌奇', cls: '' },
  { t: '出品：行星文化 Planet Culture', cls: 'strong' },
  { t: '转啊转 还没到你身旁', cls: '' },
  { t: '在流浪 各自人海茫茫', cls: '' },
  { t: '当希望 像被淋湿的月光', cls: '' },
  { t: '亲爱的 我们注定要遇上', cls: '' },
  { t: '一万次悲伤 依然会有梦想', cls: '' },
  { t: '我一直在最后的地方等你', cls: '' },
  { t: '来不及 从头喜欢你', cls: '' },
  { t: '白云缠绕着蓝天', cls: '' },
  { t: '如果 不能够永远走在一起', cls: '' },
  { t: '也至少给我们怀念的勇气', cls: '' },
];

const PLUGINS = [
  { ico: 'puzzle', name: '音乐插件', desc: '2 个插件可用' },
  { ico: 'cloud', name: '搜索下载', desc: '1 个音源可用', to: '../admin/index.html' },
  { ico: 'list', name: '导入歌单', desc: '1 个插件可用' },
  { ico: 'broom', name: '查重去重', desc: '查找并清理曲库重复歌曲' },
];

const PROBES = [
  { url: 'http://192.168.1.20:8080', ms: 12, tag: '内网', ok: true },
  { url: 'http://lyra.lan:8080', ms: 21, tag: '内网', ok: true },
  { url: 'https://music.example.com', ms: 86, tag: '公网', ok: true },
  { url: 'http://lyra.local:8080', ms: null, tag: 'mDNS', ok: false },
];

/* ---------------- 图标 ---------------- */
const I = {
  puzzle: '<path d="M9 4a2 2 0 014 0v1h3a1 1 0 011 1v3h1a2 2 0 010 4h-1v3a1 1 0 01-1 1h-3v-1a2 2 0 00-4 0v1H6a1 1 0 01-1-1v-3H4a2 2 0 010-4h1V6a1 1 0 011-1h3z"/>',
  cloud: '<path d="M7 18a4 4 0 010-8 5.5 5.5 0 0110.5-1.5A3.5 3.5 0 0118 18z"/><path d="M12 11v7m0 0l3-3m-3 3l-3-3"/>',
  list: '<path d="M4 7h11M4 12h8M4 17h11"/><path d="M17 14l4 3-4 3"/>',
  broom: '<path d="M14 4l6 6M10 8l6 6M9 15l6-6 4 4-4 4a4 4 0 01-5.6 0z"/><path d="M9 15l-4 5"/>',
  library: '<path d="M4 5v14M8 5v14M12 6l4 12 4-12"/>',
  spark: '<path d="M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z"/>',
  chart: '<path d="M4 17l5-6 4 3 6-8"/>',
  grid: '<rect x="4" y="4" width="7" height="7" rx="2"/><rect x="13" y="4" width="7" height="7" rx="2"/><rect x="4" y="13" width="7" height="7" rx="2"/><rect x="13" y="13" width="7" height="7" rx="2"/>',
  user: '<circle cx="12" cy="8" r="3.4"/><path d="M5 20a7 7 0 0114 0"/>',
  play: '<path d="M8 5v14l11-7z" fill="currentColor" stroke="none"/>',
};

const svg = (d, cls = '') => `<svg viewBox="0 0 24 24" class="${cls}">${d}</svg>`;

/* ---------------- 封面 ---------------- */
function coverStyle(hue, seed = 0) {
  const a = (hue + seed * 17) % 360;
  const b = (hue + 52 + seed * 11) % 360;
  return `background:linear-gradient(${132 + (seed % 4) * 14}deg, hsl(${a} 52% 34%), hsl(${b} 58% 20%) 92%)`;
}
function cover(t, cls = '') {
  return `<div class="cover ${cls}" style="${coverStyle(t.hue, t.title.length)}"><span class="glyph">${t.title.slice(0, 1)}</span></div>`;
}

/* ---------------- 渲染 ---------------- */
function renderHome() {
  const card = (t) => `
    <div class="card-album" data-play="${t.id || ''}" data-nav="lyrics">
      ${cover(t)}
      <b>${t.title}</b><span>${t.artist}</span>
    </div>`;

  $('#guess-row').innerHTML = TRACKS.slice(0, 5).map(card).join('');
  $('#recent-row').innerHTML = TRACKS.slice(3, 8).map(card).join('');

  $('#daily-list').innerHTML = TRACKS.slice(3, 5).map((t, i) => `
    <div class="daily-item">
      <span class="idx">0${i + 1}</span>
      ${cover(t)}
      <div class="m"><b>${t.title}</b><span>${t.artist}</span></div>
    </div>`).join('');
}

function renderLyrics() {
  const box = $('#lyric-scroll');
  const side = $('#side-lyric');
  box.innerHTML = LYRICS.map((l, i) =>
    `<div class="lyric-line ${l.cls}" data-i="${i}">${l.t}</div>`).join('');
  const start = LYRICS.findIndex((l) => l.timeMs >= 0);
  const from = start > 0 ? Math.max(0, start - 2) : 0;
  side.innerHTML = LYRICS.slice(from, from + 8).map((l, i) =>
    `<div class="${i === 0 ? 'cur' : ''}">${l.t}</div>`).join('');
  setActiveLyric(start >= 0 ? start : 0);
}

let lyricIdx = 3;
function setActiveLyric(i) {
  lyricIdx = i;
  $$('#lyric-scroll .lyric-line').forEach((el, j) => el.classList.toggle('cur', j === i));
  const cur = $(`#lyric-scroll .lyric-line[data-i="${i}"]`);
  if (cur) cur.scrollIntoView({ block: 'center', behavior: 'smooth' });
}

function renderStats() {
  // 热力图：26 周 × 7 天（按周分列，保证格子方正）
  const alpha = [0.05, 0.16, 0.32, 0.52, 0.78];
  const weeks = [];
  for (let w = 0; w < 26; w++) {
    const cells = [];
    for (let d = 0; d < 7; d++) {
      const r = Math.random();
      const lvl = r > 0.86 ? 4 : r > 0.7 ? 3 : r > 0.5 ? 2 : r > 0.28 ? 1 : 0;
      cells.push(`<i style="background:rgba(167,139,250,${alpha[lvl]})"></i>`);
    }
    weeks.push(`<div class="week">${cells.join('')}</div>`);
  }
  $('#heatmap').innerHTML = weeks.join('');

  $('#rank-list').innerHTML = TRACKS.slice(0, 5).map((t, i) => `
    <div class="rank-row">
      <span class="n">${i + 1}</span>
      ${cover(t)}
      <div class="m"><b>${t.title}</b><span>${t.artist}</span></div>
      <span class="c">${[37, 20, 18, 15, 12][i]} 次播放</span>
    </div>`).join('');
}

function renderPlugins() {
  $('#plugin-list').innerHTML = PLUGINS.map((p) => `
    <div class="plugin-row">
      <div class="pico">${svg(I[p.ico])}</div>
      <div class="ptxt"><b>${p.name}</b><span>${p.desc}</span></div>
      <span class="chev">›</span>
    </div>`).join('');
}

function renderProbes() {
  $('#probe-list').innerHTML = PROBES.map((p) => `
    <div class="probe">
      <span class="tag">${p.tag}</span>
      <span class="u">${p.url}</span>
      <span class="t ${p.ok ? 'ok' : 'bad'}">${p.ok ? p.ms + ' ms' : '超时'}</span>
    </div>`).join('');
}

/* ---------------- 导航 ---------------- */
const NAV_DEF = [
  { id: 'home', label: '曲库', ico: 'library' },
  { id: 'home', label: '发现', ico: 'spark', center: true },
  { id: 'stats', label: '报告', ico: 'chart' },
  { id: 'plugins', label: '插件', ico: 'grid' },
  { id: 'account', label: '我的', ico: 'user' },
];

const RAIL_DEF = [
  { id: 'home', label: '首页', ico: 'library' },
  { id: 'lyrics', label: '正在播放', ico: 'play' },
  { id: 'stats', label: '聆听报告', ico: 'chart' },
  { id: 'plugins', label: '插件', ico: 'grid' },
  { id: 'account', label: '账号与连接', ico: 'user' },
];

function renderNav() {
  $('#dock').innerHTML = NAV_DEF.map((n, i) => `
    <button class="dock-item ${i === 0 ? 'on' : ''} ${n.center ? 'center' : ''}" data-nav="${n.id}" data-idx="${i}">
      ${n.center ? `<span class="orb">${svg(I[n.ico])}</span>` : `${svg(I[n.ico])}<span>${n.label}</span>`}
    </button>`).join('');

  $('#rail-nav').innerHTML = RAIL_DEF.map((n, i) => `
    <button class="rail-item ${i === 0 ? 'on' : ''}" data-nav="${n.id}" data-idx="${i}">
      ${svg(I[n.ico])}<span>${n.label}</span>
    </button>`).join('');
}

function go(id) {
  $$('.screen').forEach((s) => s.classList.toggle('active', s.id === 's-' + id));
  $$('#dock .dock-item').forEach((b) => b.classList.toggle('on', b.dataset.nav === id));
  $$('#rail-nav .rail-item').forEach((b) => b.classList.toggle('on', b.dataset.nav === id));
}

/* ---------------- 设备切换 ---------------- */
function setDevice(kind) {
  const app = $('#app');
  app.className = 'device ' + kind;
  $$('.seg button').forEach((b) => b.classList.toggle('on', b.dataset.device === kind));
  if (kind === 'desktop') go('home');
}

/* ---------------- 事件 ---------------- */
document.addEventListener('click', (e) => {
  const play = e.target.closest('[data-play]');
  if (play) {
    const id = play.dataset.play;
    if (id) Player.toggle(id);
  }
  const nav = e.target.closest('[data-nav]');
  if (nav) {
    go(nav.dataset.nav);
    return;
  }
  const dev = e.target.closest('[data-device]');
  if (dev) setDevice(dev.dataset.device);
});

// 没有时间轴的歌词（纯文本）才自动轮播；有时间轴就跟播放进度走
setInterval(() => {
  if (!$('#s-lyrics').classList.contains('active')) return;
  if (LYRICS.length < 2) return;
  if (LYRICS.some((l) => l.timeMs >= 0)) return;
  setActiveLyric((lyricIdx + 1) % LYRICS.length);
}, 4200);

/* ---------------- 启动 ---------------- */
renderHome();
renderLyrics();
renderStats();
renderPlugins();
renderProbes();
renderNav();

$('#side-cover').className = 'side-cover cover';
$('#side-cover').setAttribute('style', coverStyle(268, 3));
$('#side-cover').innerHTML = '<span class="glyph" style="font-size:34px">爱</span>';
$('#mini-cover').style.cssText = coverStyle(268, 3);
$('#mini-cover').innerHTML = '<span class="glyph" style="font-size:15px">爱</span>';


/* ================= 真实数据接入 ================= */
/* 上面是演示数据，下面是拿到服务器后覆盖。没配服务器时界面依然可看。 */

function esc(s) {
  return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
  }[c]));
}

function setTracks(list) {
  if (!list || !list.length) return;
  TRACKS.length = 0;
  list.forEach((t, i) => TRACKS.push({
    id: t.id,
    title: t.title || '未知曲目',
    artist: t.artist || '未知歌手',
    album: t.album || '',
    hue: (String(t.title || '').charCodeAt(0) * 37 + i * 29) % 360,
    dur: fmtDur(t.duration || t.durationSec || 0),
  }));
  renderHome();
  renderStats();
}

function fmtDur(sec) {
  if (!sec) return '';
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60);
  return `${m}:${String(s).padStart(2, '0')}`;
}

/* ---------------- 播放器 ---------------- */

const Player = {
  audio: null,
  current: null,

  init() {
    this.audio = document.getElementById('audio');
    this.audio.addEventListener('timeupdate', () => this.sync());
    this.audio.addEventListener('ended', () => this.next());
  },

  async toggle(id) {
    const t = TRACKS.find((x) => String(x.id) === String(id));
    if (!t) return;
    if (this.current === t.id) {
      this.audio.paused ? this.audio.play() : this.audio.pause();
      return;
    }
    await this.play(t);
  },

  async play(t) {
    const base = GY.getBase();
    const token = GY.store.get(GY.KEY.token);
    if (!base || !token) {
      GYConnect.open();
      return;
    }
    this.current = t.id;
    this.audio.src = `${base}/api/v1/stream/${t.id}?token=${encodeURIComponent(token)}`;
    try { await this.audio.play(); } catch (e) { console.warn('播放失败', e); }

    const title = document.querySelector('.mini-title');
    const artist = document.querySelector('.mini-artist');
    if (title) title.textContent = t.title;
    if (artist) artist.textContent = t.artist;
    document.querySelectorAll('.lyric-title b').forEach((el) => { el.textContent = t.title; });
    document.querySelectorAll('.lyric-title span').forEach((el) => { el.textContent = t.artist; });
    loadLyrics(t.id);
    go('lyrics');
  },

  sync() {
    const el = document.querySelector('.progress-fill') || document.querySelector('.prog i');
    if (el && this.audio.duration) {
      el.style.width = (this.audio.currentTime / this.audio.duration) * 100 + '%';
    }
    syncLyric(this.audio.currentTime || 0);
  },

  next() {
    const i = TRACKS.findIndex((t) => t.id === this.current);
    if (i >= 0 && i + 1 < TRACKS.length) this.play(TRACKS[i + 1]);
  },
};

/* ---------------- 连接 ---------------- */

const GYConnect = {
  open() {
    document.getElementById('conn-modal').classList.remove('hidden');
    const saved = GY.store.get('gy.lastBase', '');
    if (saved) document.getElementById('c-base').value = saved;
    document.getElementById('c-user').value = GY.store.get(GY.KEY.user, 'admin');
  },
  close() {
    document.getElementById('conn-modal').classList.add('hidden');
  },
  async submit() {
    const base = document.getElementById('c-base').value.trim().replace(/\/$/, '');
    const user = document.getElementById('c-user').value.trim();
    const pass = document.getElementById('c-pass').value;
    const msg = document.getElementById('c-msg');
    msg.textContent = '连接中…';
    if (!/^https?:\/\//.test(base)) { msg.textContent = '地址要以 http:// 或 https:// 开头'; return; }

    GY.setCandidates([base]);
    const hit = await GY.pickServer([base], 3000);
    if (!hit) { msg.textContent = '连不上，检查地址和端口'; return; }

    GY.setBase(base);
    GY.store.set('gy.lastBase', base);
    try {
      await GY.login(user, pass);
      msg.textContent = `已连接 · ${hit.ms}ms`;
      this.close();
      updateConnLabel(`已连接 · ${hit.ms}ms`);
      await bootstrap();
    } catch (e) {
      msg.textContent = e.message;
    }
  },
};

function updateConnLabel(text) {
  const el = document.getElementById('conn-label');
  if (el) el.textContent = text;
  const rail = document.getElementById('rail-net');
  if (rail) rail.innerHTML = `<span class="pulse"></span><span>${esc(text)}</span>`;
}

/* ---------------- 启动 ---------------- */

async function bootstrap() {
  const base = GY.getBase();
  if (!base) { updateConnLabel('未连接'); return; }
  if (!GY.store.get(GY.KEY.token)) { updateConnLabel('未登录'); return; }

  try {
    const r = await GY.request('/api/v1/library/tracks?limit=60');
    const items = (r.items || []).map((t) => ({ ...t, id: t.id ?? t.ID }));
    setTracks(items);
    updateConnLabel(`已连接 · ${items.length} 首`);
  } catch (e) {
    updateConnLabel('连接失败');
    console.warn(e);
  }
}

Player.init();
document.getElementById('c-pass').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') GYConnect.submit();
});
bootstrap();


/* ---------------- 歌词 ---------------- */

/**
 * 歌词来自服务端 /api/v1/lyrics/{id}：优先同目录 .lrc，其次内嵌歌词。
 * 拿不到就明确写一句，而不是留着上一首的歌词误导人。
 */
async function loadLyrics(id) {
  const base = GY.getBase();
  const token = GY.store.get(GY.KEY.token);
  LYRICS.length = 0;

  if (base && token) {
    try {
      const res = await fetch(`${base}/api/v1/lyrics/${id}`, {
        headers: { Authorization: 'Bearer ' + token },
      });
      if (res.ok) {
        const d = await res.json();
        (d.lines || []).forEach((l) => LYRICS.push({ t: l.text, cls: '', timeMs: l.timeMs }));
      }
    } catch (e) {
      console.warn('歌词加载失败', e);
    }
  }

  if (!LYRICS.length) {
    LYRICS.push({ t: '这首歌还没有歌词', cls: 'dim', timeMs: -1 });
  }
  renderLyrics();
}

function syncLyric(sec) {
  if (!LYRICS.some((l) => l.timeMs >= 0)) return;
  const ms = sec * 1000;
  let idx = 0;
  for (let i = 0; i < LYRICS.length; i++) {
    if (LYRICS[i].timeMs <= ms) idx = i;
    else break;
  }
  if (idx !== lyricIdx) setActiveLyric(idx);
}

/* ---------------- 运行日志 ---------------- */

const GYLogs = {
  items: [],

  async open() {
    document.getElementById('log-modal').classList.remove('hidden');
    await this.load();
  },

  close() {
    document.getElementById('log-modal').classList.add('hidden');
  },

  async load() {
    const box = document.getElementById('log-box');
    box.textContent = '加载中…';
    const base = GY.getBase();
    const token = GY.store.get(GY.KEY.token);
    if (!base || !token) {
      box.textContent = '还没有连接服务器';
      return;
    }
    try {
      const res = await fetch(`${base}/api/v1/system/logs?limit=400`, {
        headers: { Authorization: 'Bearer ' + token },
      });
      if (!res.ok) throw new Error('HTTP ' + res.status);
      const d = await res.json();
      this.items = d.items || [];
      box.innerHTML = this.items.length
        ? this.items.slice().reverse().map((e) => {
          const color = e.level === 'error' ? '#f2657a' : e.level === 'warn' ? '#f0a35e' : '#8b93a7';
          return `<div style="display:flex;gap:8px;border-bottom:1px solid rgba(255,255,255,.05);padding:3px 0">
            <span style="color:#6d7488;flex:none">${esc((e.time || '').slice(11))}</span>
            <span style="color:${color};flex:none;width:38px">${esc(e.level)}</span>
            <span style="color:#e8eaf0;word-break:break-all">${esc(e.msg)}</span>
          </div>`;
        }).join('')
        : '<div style="color:#8b93a7;padding:20px;text-align:center">暂时没有日志</div>';
    } catch (err) {
      box.textContent = '加载失败：' + err.message;
    }
  },

  copy() {
    const text = this.items.map((e) => `${e.time} [${e.level}] ${e.msg}`).join('\n');
    navigator.clipboard.writeText(text)
      .then(() => updateConnLabel('已复制 ' + this.items.length + ' 条日志'))
      .catch(() => updateConnLabel('复制失败'));
  },
};
