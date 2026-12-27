/* Lyra 客户端 UI 原型 —— 纯前端，无依赖 */

// 歌词偏移必须早于 Player.init() 声明：初始化时会读一次并刷到界面上，
// 声明在文件末尾会触发 TDZ（Cannot access before initialization）。
let lyricOffset = 0;
try { lyricOffset = Number(localStorage.getItem('gy.lyrOffset') || 0) || 0; } catch (e) { /* 忽略 */ }
lyricOffset = Math.max(-5, Math.min(5, lyricOffset));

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
  heart: '<path d="M12 20s-7-4.4-7-9a4 4 0 017-2.6A4 4 0 0119 11c0 4.6-7 9-7 9z"/>',
  search: '<circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/>',
  pause: '<rect x="7" y="5" width="3.6" height="14" rx="1.4" fill="currentColor" stroke="none"/><rect x="13.4" y="5" width="3.6" height="14" rx="1.4" fill="currentColor" stroke="none"/>',
};

const svg = (d, cls = '') => `<svg viewBox="0 0 24 24" class="${cls}">${d}</svg>`;

/* Dock 合并后的播放模式键：列表循环 → 随机 → 单曲 → 列表，三态轮换 */
const PModeIcons = {
  list: '<path d="M17 3l3 3-3 3"/><path d="M20 6H8a4 4 0 00-4 4v1"/><path d="M7 21l-3-3 3-3"/><path d="M4 18h12a4 4 0 004-4v-1"/>',
  shuffle: '<path d="M4 7h3l9 10h4M4 17h3l2.2-2.4M14 7h6M17 4l3 3-3 3M17 14l3 3-3 3"/>',
  one: '<path d="M17 3l3 3-3 3"/><path d="M20 6H8a4 4 0 00-4 4v1"/><path d="M7 21l-3-3 3-3"/><path d="M4 18h12a4 4 0 004-4v-1"/><text x="12" y="15" font-size="9" fill="currentColor" stroke="none" text-anchor="middle">1</text>',
};
const PModeTitles = { list: '列表循环', shuffle: '随机播放', one: '单曲循环' };
const PModeOrder = ['list', 'shuffle', 'one'];

/* ---------------- 封面 ---------------- */
function gradientCss(hue, seed = 0) {
  const a = (hue + seed * 17) % 360;
  const b = (hue + 52 + seed * 11) % 360;
  return `linear-gradient(${132 + (seed % 4) * 14}deg, hsl(${a} 52% 34%), hsl(${b} 58% 20%) 92%)`;
}
function coverStyle(hue, seed = 0) {
  return `background:${gradientCss(hue, seed)}`;
}

/** 封面地址：<img> 带不了请求头，和播放一样用 query token。 */
function coverUrl(id) {
  const base = GY.getBase();
  const token = GY.store.get(GY.KEY.token);
  if (!base || !id) return '';
  return `${base}/api/v1/cover/${id}${token ? '?token=' + encodeURIComponent(token) : ''}`;
}

function coverImg(t) {
  if (!t) return '';
  // 在线结果的封面是外部 URL；本地歌才走 /cover/{id}
  const src = t.coverUrl ? t.coverUrl : (t.hasCover ? coverUrl(t.id) : '');
  if (!src) return '';
  return `<img src="${safeSrc(src)}" alt="" loading="lazy" decoding="async">`;
}

function cover(t, cls = '') {
  return `<div class="cover ${cls}" style="${coverStyle(t.hue, t.title.length)}">${coverImg(t)}<span class="glyph">${esc(t.title.slice(0, 1))}</span></div>`;
}

/* ---------------- 渲染 ---------------- */

/**
 * 「喜欢」列表按收藏时间倒序：新收藏的在前，不区分本地/在线。
 * 稳定排序：时间相同或缺失时保持原相对顺序。
 */
function sortFavoritesByTime(items) {
  return items
    .map((t, i) => ({ t, i, ts: Date.parse(t.favoritedAt || '') }))
    .sort((a, b) => {
      const at = isNaN(a.ts) ? -Infinity : a.ts;
      const bt = isNaN(b.ts) ? -Infinity : b.ts;
      if (at !== bt) return at > bt ? -1 : 1;
      return a.i - b.i;
    })
    .map((x) => x.t);
}

/* 收藏、历史、每日推荐：从服务端拿，换设备也在 */
const Library = {
  daily: [],
  favorites: [],
  history: [],
  favIds: new Set(),
  /** 在线收藏：键 = source + ':' + songId，与本地数字 id 的收藏分开记 */
  onlineFavKeys: new Set(),
  dailyDate: '',
  basedOn: { favorites: 0, history: 0 },
  /** 普通用户默认看不到本地曲库：登录后由 /system/library-access 决定 */
  locked: false,
};

let mineTab = 'fav';

function normTrack(t, i = 0) {
  return {
    ...t,
    id: t.id ?? t.ID,
    title: t.title || '未知曲目',
    artist: t.artist || '未知歌手',
    album: t.album || '',
    hasCover: Boolean(t.hasCover),
    durationMs: t.durationMs || 0,
    hue: (String(t.title || '').charCodeAt(0) * 37 + i * 29) % 360,
    dur: fmtDur(t.duration || t.durationSec || (t.durationMs || 0) / 1000),
  };
}

/** 是否已收藏：在线歌看 source:songId，本地歌看数字 id。 */
function isFav(t) {
  if (!t) return false;
  if (t.onlineId) return Library.onlineFavKeys.has(String(t.onlineSource || '') + ':' + String(t.onlineId));
  return Library.favIds.has(Number(t.id));
}

function favBtn(id, knownTrack) {
  const t = knownTrack || findTrack(id);
  const on = t ? isFav(t) : Library.favIds.has(Number(id));
  return `<button class="fav-btn ${on ? 'on' : ''}" data-fav="${id}" title="${on ? '取消喜欢' : '喜欢'}">
    <svg viewBox="0 0 24 24"><path d="M12 20s-7-4.4-7-9a4 4 0 017-2.6A4 4 0 0119 11c0 4.6-7 9-7 9z"/></svg>
  </button>`;
}

function trackCard(t) {
  return `
    <div class="card-album" data-play="${t.id || ''}">
      ${cover(t)}
      ${t.id ? favBtn(t.id, t) : ''}
      <b>${esc(t.title)}</b><span>${esc(t.artist)}</span>
    </div>`;
}

function dailyRow(t, i) {
  return `
    <div class="daily-item" data-play="${t.id}">
      <span class="idx">0${i + 1}</span>
      ${cover(t)}
      <div class="m"><b>${esc(t.title)}</b><span>${esc(t.artist)}</span></div>
      ${favBtn(t.id, t)}
    </div>`;
}

function renderHome() {
  const daily = Library.daily.length ? Library.daily : TRACKS.slice(0, 6);
  const recent = Library.history.length ? Library.history : TRACKS.slice(3, 8);
  const favs = Library.favorites;

  Guess.paint();
  HotRank.paint();
  $('#daily-count').textContent = daily.length;
  $('#daily-list').innerHTML = daily.slice(0, 4).map(dailyRow).join('');

  const known = Library.basedOn.favorites + Library.basedOn.history;
  $('#daily-sub').textContent = known
    ? `根据 ${Library.basedOn.favorites} 首收藏、${Library.basedOn.history} 次播放生成 · ${Library.dailyDate}`
    : '还没有足够的行为数据，先从曲库里挑一批';

  $('#recent-row').innerHTML = recent.slice(0, 8).map(trackCard).join('');
  $('#fav-row').innerHTML = favs.length
    ? favs.slice(0, 8).map(trackCard).join('')
    : '<p class="footnote dim">点卡片上的心形收藏，这里就会出现。</p>';
  $('#tab-fav-count').textContent = favs.length;
}

const MINE_TITLE = { fav: '我喜欢的音乐', history: '最近播放', daily: '每日推荐' };

function relTime(iso) {
  if (!iso) return '';
  const t = new Date(iso).getTime();
  if (!t) return '';
  const min = Math.floor((Date.now() - t) / 60000);
  if (min < 1) return '刚刚';
  if (min < 60) return `${min} 分钟前`;
  if (min < 1440) return `${Math.floor(min / 60)} 小时前`;
  const d = new Date(t);
  return `${d.getMonth() + 1}-${String(d.getDate()).padStart(2, '0')}`;
}

function renderMine() {
  const buckets = { fav: Library.favorites, history: Library.history, daily: Library.daily };
  const list = buckets[mineTab] || [];

  $('#mine-title').textContent = MINE_TITLE[mineTab];
  $$('.mine-tabs .tab').forEach((b) => b.classList.toggle('on', b.dataset.mine === mineTab));

  const empty = Library.locked
    ? {
      fav: '当前账号未开放本地曲库。\n在线搜歌、榜单、导入的歌单都能正常听，收藏也会记在你的账号下。',
      history: '当前账号未开放本地曲库。\n在线歌曲的播放记录仍然保留。',
      daily: '当前账号未开放本地曲库。\n每日推荐看不了，可以先去首页听榜单。',
    }[mineTab]
    : {
      fav: '还没有喜欢的歌。点歌曲旁边的心形，就会收进这里。',
      history: '还没有播放记录。随便放一首，这里就有内容了。',
      daily: '每日推荐需要先连上服务器。',
    }[mineTab];

  $('#mine-list').innerHTML = list.length
    ? list.map((t, i) => `
      <div class="rank-row" data-detail="${t.id}">
        <span class="n">${i + 1}</span>
        ${cover(t)}
        <div class="m"><b>${esc(t.title)}</b><span>${esc([t.artist, t.album].filter(Boolean).join(' · '))}</span></div>
        <span class="c">${mineTab === 'history' ? relTime(t.playedAt) : (t.dur || '')}</span>
        <button class="row-play" data-play="${t.id}" title="播放">▶</button>
        ${favBtn(t.id, t)}
        <button class="row-add" data-addtrack="${t.id}" title="加入歌单">＋</button>
      </div>`).join('')
    : `<div class="mine-empty">${empty}</div>`;

  $('#mine-note').textContent = mineTab === 'daily' && Library.dailyDate
    ? `${Library.dailyDate} · 同一天刷新顺序不变，第二天换一批`
    : '';
}


/* ---------------- 搜索 ---------------- */

const SEARCH_HIST_KEY = 'gy.searchHist';

const Search = {
  items: [],
  seq: 0,

  hist() {
    try {
      const raw = JSON.parse(localStorage.getItem(SEARCH_HIST_KEY) || '[]');
      return Array.isArray(raw) ? raw.filter((x) => typeof x === 'string' && x).slice(0, 8) : [];
    } catch (e) {
      return [];
    }
  },

  remember(q) {
    q = String(q || '').trim();
    if (!q) return;
    const list = this.hist().filter((x) => x.toLowerCase() !== q.toLowerCase());
    list.unshift(q);
    try { localStorage.setItem(SEARCH_HIST_KEY, JSON.stringify(list.slice(0, 8))); } catch (e) { /* 隐私模式忽略 */ }
    this.paintHistory();
  },

  paintHistory() {
    const box = $('#search-history');
    if (!box) return;
    const list = this.hist();
    if (!list.length) {
      box.innerHTML = '';
      box.classList.add('hidden');
      return;
    }
    box.classList.remove('hidden');
    box.innerHTML = `<div class="sh-head"><span class="dim small">最近搜索</span>
        <button class="sh-clear" id="sh-clear">清空</button></div>
      <div class="sh-chips">${list.map((q) =>
        `<button class="chip sh-chip" data-hist="${esc(q)}">${esc(q)}</button>`).join('')}</div>`;
  },

  async run(q, remember = false) {
    q = String(q || '').trim();
    const body = $('#search-body');
    this.paintHistory();
    if (!q) {
      this.items = [];
      body.innerHTML = '<p class="search-hint">输入关键词，标题、歌手、专辑、流派都能搜。</p>';
      return;
    }
    if (remember) this.remember(q);
    const seq = ++this.seq;
    body.innerHTML = '<p class="search-hint">搜索中…</p>';
    try {
      const r = await GY.request('/api/v1/library/search?limit=50&q=' + encodeURIComponent(q));
      if (seq !== this.seq) return;
      this.items = (r.items || []).map(normTrack);
      this.render(q, r);
      this.runOnline(q);
    } catch (e) {
      if (seq !== this.seq) return;
      body.innerHTML = `<p class="search-hint">搜索失败：${esc(e.message)}</p>`;
    }
  },

  /** 本地没有或不全时，顺手问一下在线音源；结果单独一块，不跟曲库混。 */
  async runOnline(q) {
    const sec = $('#online-sec');
    const box = $('#online-list');
    if (!sec || !box) return;
    sec.classList.add('hidden');
    box.innerHTML = '';
    try {
      const r = await GY.request('/api/v1/plugins/sqmusic/search?q=' + encodeURIComponent(q) + '&limit=20');
      const items = (r.items || []).filter((x) => !x.owned);
      if (!items.length) {
        if (r.note) {
          sec.classList.remove('hidden');
          $('#online-note').textContent = r.note;
          box.innerHTML = '<div class="mine-empty">没有找到可试听的在线版本。</div>';
        }
        return;
      }
      sec.classList.remove('hidden');
      $('#online-note').textContent = r.note || (GY.isAdmin()
        ? `${items.length} 首 · 点右侧「入库」会下载到服务器`
        : `${items.length} 首 · 点 ▶ 直接在线听`);
      box.innerHTML = items.map((x) => `
        <div class="rank-row">
          <span class="n">♪</span>
          ${cover(onlineTrackOf(x))}
          <div class="m"><b>${esc(x.title)}</b><span>${esc([x.artist, x.album].filter(Boolean).join(' · '))}</span></div>
          <span class="row-badge online">${esc(x.quality || '在线')}</span>
          <button class="row-play" data-online-play="${esc(x.source)}|${esc(x.id)}" title="试听">▶</button>
          ${GY.isAdmin() ? `<button class="row-play" data-online-add="${esc(x.source)}|${esc(x.id)}" title="入库到服务器">＋</button>` : ''}
        </div>`).join('');
      this.onlineItems = items;
    } catch (e) {
      // 在线音源没配或连不上时不打扰用户，曲库结果还在
      sec.classList.add('hidden');
    }
  },

  onlineItems: [],

  render(q, r) {
    const parts = [];
    const artists = r.artists || [];
    const albums = r.albums || [];

    if (artists.length) {
      parts.push(`<div class="search-sec">
        <div class="block-head"><h2>歌手</h2></div>
        ${artists.map((a, i) => `
          <div class="facet-row" data-artist="${esc(a.name)}">
            <div class="fcover round" style="${coverStyle((a.name.charCodeAt(0) * 37 + i * 19) % 360, 2)}">${esc(a.name.slice(0, 1))}</div>
            <div class="m"><b>${esc(a.name)}</b><span>${a.count} 首</span></div>
            <span class="c">查看 ›</span>
          </div>`).join('')}
      </div>`);
    }

    if (albums.length) {
      parts.push(`<div class="search-sec">
        <div class="block-head"><h2>专辑</h2></div>
        ${albums.map((a, i) => `
          <div class="facet-row" data-album="${esc(a.name)}" data-albumartist="${esc(a.artist || '')}">
            <div class="fcover" style="${coverStyle((a.name.charCodeAt(0) * 37 + i * 23) % 360, 1)}">${esc(a.name.slice(0, 1))}</div>
            <div class="m"><b>${esc(a.name)}</b><span>${esc(a.artist || '')}${a.year ? ' · ' + a.year : ''}</span></div>
            <span class="c">${a.count} 首 ›</span>
          </div>`).join('')}
      </div>`);
    }

    if (this.items.length) {
      parts.push(`<div class="search-sec">
        <div class="block-head"><h2>歌曲</h2><span class="dim small">共 ${r.total || this.items.length} 首</span></div>
        <div class="rank-list">${this.items.map(resultRow).join('')}</div>
      </div>`);
    }

    if (!parts.length) {
      parts.push(`<p class="search-hint">没有找到「${esc(q)}」。<br>换个关键词，或者先把音乐放进曲库。</p>`);
    }
    $('#search-body').innerHTML = parts.join('');
  },
};

function resultRow(t, i) {
  return `<div class="rank-row" data-detail="${t.id}">
    <span class="n">${i + 1}</span>
    ${cover(t)}
    <div class="m"><b>${esc(t.title)}</b><span>${esc([t.artist, t.album].filter(Boolean).join(' · '))}</span></div>
    <span class="c">${t.dur || ''}</span>
    <button class="row-play" data-play="${t.id}" title="播放">▶</button>
    ${favBtn(t.id, t)}
    <button class="row-add" data-addtrack="${t.id}" title="加入歌单">＋</button>
    ${GY.isAdmin() ? `<button class="row-del" data-deltrack="${t.id}" data-title="${esc(t.title)}" title="删除（含服务器文件）">✕</button>` : ''}
  </div>`;
}

/* ---------------- 专辑 / 歌手 详情 ---------------- */

const Collection = {
  kind: '专辑',
  title: '',
  sub: '',
  items: [],
  from: 'search',

  async openAlbum(name, artist, from = 'search') {
    this.from = from;
    this.kind = '专辑';
    this.title = name;
    this.sub = artist || '';
    this.items = [];
    this.paint('加载中…');
    go('collection');
    try {
      const q = `album=${encodeURIComponent(name)}${artist ? '&artist=' + encodeURIComponent(artist) : ''}`;
      const r = await GY.request('/api/v1/library/albums/tracks?' + q);
      this.items = (r.items || []).map(normTrack);
      this.paint();
    } catch (e) {
      this.paint('加载失败：' + e.message);
    }
  },

  async openArtist(name, from = 'search') {
    this.from = from;
    this.kind = '歌手';
    this.title = name;
    this.sub = '';
    this.items = [];
    this.paint('加载中…');
    go('collection');
    try {
      const r = await GY.request('/api/v1/library/artists/tracks?artist=' + encodeURIComponent(name));
      this.items = (r.items || []).map(normTrack);
      this.paint();
    } catch (e) {
      this.paint('加载失败：' + e.message);
    }
  },

  paint(placeholder) {
    $('#col-kind').textContent = this.kind;
    $('#col-title').textContent = this.title || '—';
    $('#col-sub').textContent = this.sub || '';
    const box = $('#col-list');
    if (placeholder) {
      box.innerHTML = `<div class="mine-empty">${esc(placeholder)}</div>`;
      return;
    }
    box.innerHTML = this.items.length
      ? this.items.map(resultRow).join('')
      : '<div class="mine-empty">这里还没有曲目。</div>';
  },

  playAll() {
    if (this.items[0]) {
      Player.queue = this.items;
      Player.play(this.items[0]);
    }
  },

  back() {
    if (this.from === 'home') go('home');
    else if (this.from === 'playlists') go('playlists');
    else go('search');
  },
};

/* ---------------- 歌单 ---------------- */

// 刚加进某歌单的曲目顺序（最新在前），按账号隔离。
// 服务端 position 已置顶，但详情是本地段+在线段拼的，在线新歌会掉到本地后面；
// 这里记一份顺序，打开歌单时把刚加的顶到最前，和鸿蒙端一致。
const PlOrder = {
  key(id) { return 'gy.plorder.' + (GY.store.get(GY.KEY.user) || 'anon') + '.' + id; },
  get(id) {
    try { return JSON.parse(GY.store.get(this.key(id), '[]')) || []; } catch (e) { return []; }
  },
  note(id, key) {
    const next = [key, ...this.get(id).filter((k) => k !== key)].slice(0, 300);
    GY.store.set(this.key(id), JSON.stringify(next));
  },
  remove(id, key) {
    GY.store.set(this.key(id), JSON.stringify(this.get(id).filter((k) => k !== key)));
  },
  drop(id) { GY.store.del(this.key(id)); },
};
function trackKeyOf(t) {
  return t.onlineId ? 'on:' + String(t.onlineSource || '') + ':' + String(t.onlineId)
    : 'lo:' + String(t.id);
}
function orderPlTracks(id, merged) {
  const ord = PlOrder.get(id);
  if (!ord.length) return merged;
  const out = [];
  for (const k of ord) {
    const hit = merged.find((t) => trackKeyOf(t) === k);
    if (hit && !out.includes(hit)) out.push(hit);
  }
  for (const t of merged) if (!out.includes(t)) out.push(t);
  return out;
}

const Playlists = {
  list: [],
  cur: null,
  curItems: [],
  pickTrack: null,
  editorMode: 'create',
  editorId: null,
  pendingTrack: null,

  async load() {
    const r = await GY.request('/api/v1/playlists');
    this.list = r.items || [];
    return this.list;
  },

  async renderIndex() {
    const box = $('#playlist-list');
    box.innerHTML = '<div class="pl-empty">加载中…</div>';
    try {
      await this.load();
    } catch (e) {
      box.innerHTML = `<div class="pl-empty">加载失败：${esc(e.message)}</div>`;
      return;
    }
    box.innerHTML = this.list.length
      ? this.list.map((p) => {
        const hue = (String(p.name).charCodeAt(0) * 37) % 360;
        return `<div class="pl-card" data-plopen="${p.id}">
          <div class="cover" style="${coverStyle(hue, String(p.name).length)}"><span class="glyph">${esc(p.name.slice(0, 1))}</span></div>
          <b>${esc(p.name)}</b>
          <span>${p.trackCount} 首${p.durationMs ? ' · ' + fmtDur(p.durationMs / 1000) : ''}</span>
        </div>`;
      }).join('')
      : `<div class="pl-empty">还没有歌单。<br>点右上角「新建歌单」，把常听的歌收在一起。</div>`;
    // 详情已打开时不要被列表刷新抢回首页（新建/加歌后会走这条路径）
    if ($('#pl-detail').classList.contains('hidden')) this.showIndex();
  },

  showIndex() {
    $('#pl-index').classList.remove('hidden');
    $('#pl-detail').classList.add('hidden');
  },

  async open(id) {
    $('#pl-index').classList.add('hidden');
    $('#pl-detail').classList.remove('hidden');
    $('#pl-title').textContent = '加载中…';
    $('#pl-sub').textContent = '歌单';
    $('#pl-meta').textContent = '';
    $('#pl-tracks').innerHTML = '';
    try {
      const r = await GY.request('/api/v1/playlists/' + id);
      this.cur = r.playlist;
      const locals = (r.items || []).map(normTrack);
      // 在线曲目也折成同样的结构：播放器只认 onlineSource/onlineId，
      // 和榜单、搜索走的是同一条流代理，不需要另一套播放逻辑。
      const onlines = (r.onlineItems || []).map((o, i) => normTrack({
        id: 'on_' + (o.source || '') + '_' + (o.songId || ''),
        title: o.title,
        artist: o.artist,
        album: o.album,
        durationMs: o.durationMs || 0,
        hasCover: Boolean(o.cover),
        onlineSource: o.source,
        onlineId: o.songId,
        onlineQuality: o.quality || '',
        coverUrl: o.cover || '',
      }, i));
      this.curItems = orderPlTracks(Number(id), locals.concat(onlines));
      this.renderDetail();
    } catch (e) {
      $('#pl-title').textContent = '加载失败';
      $('#pl-tracks').innerHTML = `<div class="mine-empty">${esc(e.message)}</div>`;
    }
  },

  renderDetail() {
    const p = this.cur;
    if (!p) return;
    $('#pl-title').textContent = p.name;
    $('#pl-sub').textContent = p.description || '歌单';
    $('#pl-meta').textContent = `${p.trackCount} 首 · ${fmtDur((p.durationMs || 0) / 1000)}`;
    $('#pl-tracks').innerHTML = this.curItems.length
      ? this.curItems.map((t, i) => `
        <div class="rank-row pl-row" data-play="${t.id}">
          <span class="n">${i + 1}</span>
          ${cover(t)}
          <div class="m"><b>${esc(t.title)}</b><span>${esc([t.artist, t.album].filter(Boolean).join(' · '))}</span></div>
          <span class="c">${t.dur || ''}</span>
          ${t.onlineId ? '<span class="dim small">在线</span>' : favBtn(t.id)}
          ${t.onlineId ? '' : `<button class="pl-x" data-plremove="${t.id}" title="从歌单移除">×</button>`}
        </div>`).join('')
      : '<div class="mine-empty">歌单里还没有歌。<br>点「添加歌曲」从曲库里挑。</div>';
  },

  back() {
    this.showIndex();
    this.renderIndex();
  },

  playAll() {
    if (this.curItems[0]) {
      Player.queue = this.curItems;
      Player.play(this.curItems[0]);
    }
  },

  /* 外部歌单导入：粘贴链接 → 服务端解析 → 直接建单 */
  openImport() {
    $('#imp-url').value = '';
    $('#imp-msg').textContent = '';
    $('#imp-modal').classList.remove('hidden');
    setTimeout(() => $('#imp-url').focus(), 60);
  },

  closeImport() {
    $('#imp-modal').classList.add('hidden');
  },

  async submitImport() {
    const url = $('#imp-url').value.trim();
    const msg = $('#imp-msg');
    const btn = $('#imp-go');
    if (!url) {
      msg.textContent = '先粘贴歌单分享链接';
      return;
    }
    btn.disabled = true;
    msg.textContent = '正在解析…';
    try {
      const pv = await GY.request('/api/v1/import/preview', {
        method: 'POST',
        body: JSON.stringify({ url }),
      });
      msg.textContent = `已解析「${pv.name}」${pv.count} 首，正在创建歌单…`;
      const r = await GY.request('/api/v1/import/playlist', {
        method: 'POST',
        body: JSON.stringify({ url }),
      });
      this.closeImport();
      updateConnLabel(`已导入「${r.playlist.name}」${r.imported} 首`);
      await this.renderIndex();
      await this.open(r.playlist.id);
    } catch (e) {
      msg.textContent = e.message;
    } finally {
      btn.disabled = false;
    }
  },

  openCreate(pendingTrackId) {
    this.editorMode = 'create';
    this.editorId = null;
    this.pendingTrack = pendingTrackId || null;
    $('#pl-modal-title').textContent = '新建歌单';
    $('#pl-modal-note').textContent = this.pendingTrack
      ? '建好后这首歌会直接放进去。'
      : '给歌单起个一眼能认出来的名字。';
    $('#pl-name').value = '';
    $('#pl-desc').value = '';
    $('#pl-msg').textContent = '';
    $('#pl-modal').classList.remove('hidden');
    setTimeout(() => $('#pl-name').focus(), 60);
  },

  openRename() {
    if (!this.cur) return;
    this.editorMode = 'rename';
    this.editorId = this.cur.id;
    this.pendingTrack = null;
    $('#pl-modal-title').textContent = '重命名歌单';
    $('#pl-modal-note').textContent = '改个名字，里面的歌不会动。';
    $('#pl-name').value = this.cur.name;
    $('#pl-desc').value = this.cur.description || '';
    $('#pl-msg').textContent = '';
    $('#pl-modal').classList.remove('hidden');
    setTimeout(() => $('#pl-name').focus(), 60);
  },

  closeEditor() {
    $('#pl-modal').classList.add('hidden');
  },

  async submitEditor() {
    const name = $('#pl-name').value.trim();
    const desc = $('#pl-desc').value.trim();
    if (!name) { $('#pl-msg').textContent = '名字不能为空'; return; }
    const msg = $('#pl-msg');
    msg.textContent = '保存中…';
    try {
      if (this.editorMode === 'create') {
        const p = await GY.request('/api/v1/playlists', {
          method: 'POST',
          body: JSON.stringify({ name, description: desc }),
        });
        this.closeEditor();
        if (this.pendingTrack) await this.add(p.id, this.pendingTrack);
        updateConnLabel(`已新建歌单「${p.name}」`);
        this.pendingTrack = null;
        await this.renderIndex();
        await this.open(p.id);
      } else {
        const p = await GY.request('/api/v1/playlists/' + this.editorId, {
          method: 'PATCH',
          body: JSON.stringify({ name, description: desc }),
        });
        this.cur = { ...this.cur, ...p };
        this.renderDetail();
        this.closeEditor();
        updateConnLabel('歌单已改名');
        await this.load();
      }
    } catch (e) {
      msg.textContent = e.message;
    }
  },

  async remove() {
    if (!this.cur) return;
    if (!confirm(`删除歌单「${this.cur.name}」？歌单里的歌不会被删掉。`)) return;
    try {
      await GY.request('/api/v1/playlists/' + this.cur.id, { method: 'DELETE' });
    } catch (e) {
      updateConnLabel('删除失败：' + e.message);
      return;
    }
    PlOrder.drop(Number(this.cur.id));
    this.cur = null;
    this.curItems = [];
    updateConnLabel('歌单已删除');
    this.showIndex();
    await this.renderIndex();
  },

  /* 歌单详情里的「添加歌曲」：列出曲库，点一下加入当前歌单。
     之前的 openPicker() 是"选歌单"，在歌单里点它只会再让你选歌单，等于死路。 */
  openTrackPicker() {
    if (!this.cur) return;
    $('#tp-modal').classList.remove('hidden');
    $('#tp-sub').textContent = `加入「${this.cur.name}」，已加入的会置灰。`;
    $('#tp-search').value = '';
    this.renderTrackPicker('');
    setTimeout(() => $('#tp-search').focus(), 60);
  },

  closeTrackPicker() {
    $('#tp-modal').classList.add('hidden');
  },

  renderTrackPicker(q) {
    q = String(q || '').trim().toLowerCase();
    const added = new Set(this.curItems.map((t) => Number(t.id)));
    const list = TRACKS.filter((t) => {
      if (!q) return true;
      return [t.title, t.artist, t.album].some((v) => String(v || '').toLowerCase().includes(q));
    }).slice(0, 100);

    $('#tp-list').innerHTML = list.length
      ? list.map((t) => {
        const on = added.has(Number(t.id));
        return `<button class="pick-item" data-tpadd="${t.id}" ${on ? 'disabled style="opacity:.45"' : ''}>
          ${cover(t)}<b>${esc(t.title)}</b><span>${on ? '已加入' : esc(t.artist)}</span>
        </button>`;
      }).join('')
      : '<p class="dim small" style="padding:10px 4px">曲库里没有匹配的歌。</p>';
  },

  async addFromTrackPicker(id) {
    if (!this.cur) return;
    try {
      await this.add(this.cur.id, id);
    } catch (e) {
      updateConnLabel('加入失败：' + e.message);
      return;
    }
    // 重新拉详情：曲目顺序、时长、已在歌单状态都以服务端为准
    await this.open(this.cur.id);
    this.renderTrackPicker($('#tp-search').value);
    this.load();
  },

  async openPicker(trackId) {
    this.pickTrack = trackId ? Number(trackId) : null;
    $('#pick-sub').textContent = this.pickTrack
      ? '选一个歌单，把这首歌放进去。'
      : '先选一个歌单，再往里加歌。';
    $('#pick-modal').classList.remove('hidden');
    $('#pick-list').innerHTML = '<p class="dim small">加载中…</p>';
    try {
      await this.load();
    } catch (e) {
      $('#pick-list').innerHTML = `<p class="dim small">加载失败：${esc(e.message)}</p>`;
      return;
    }
    $('#pick-list').innerHTML = this.list.length
      ? this.list.map((p) => `
        <button class="pick-item" data-addpl="${p.id}">
          <b>${esc(p.name)}</b><span>${p.trackCount} 首</span>
        </button>`).join('')
      : '<p class="dim small" style="padding:10px 4px">还没有歌单，点下面「新建并加入」。</p>';
  },

  closePicker() {
    $('#pick-modal').classList.add('hidden');
  },

  createFromPicker() {
    const tid = this.pickTrack;
    this.closePicker();
    this.openCreate(tid);
  },

  async add(playlistId, trackId) {
    return GY.write(`plitem:${playlistId}:${trackId}`, `/api/v1/playlists/${playlistId}/items`, {
      method: 'POST',
      body: JSON.stringify({ trackId: Number(trackId) }),
    });
  },

  async pick(playlistId) {
    if (!this.pickTrack) return;
    const t = this.pickTrack;
    try {
      await this.add(playlistId, t);
    } catch (e) {
      updateConnLabel('加入失败：' + e.message);
      return;
    }
    PlOrder.note(Number(playlistId), trackKeyOf(t));
    const name = (this.list.find((p) => p.id === Number(playlistId)) || {}).name || '歌单';
    updateConnLabel(`已加入「${name}」`);
    this.closePicker();
    await this.load();
    if (this.cur && this.cur.id === Number(playlistId)) await this.open(playlistId);
  },

  async removeTrack(trackId) {
    if (!this.cur) return;
    // 入队落本地，联网后补传；移除立即在界面生效
    await GY.write(`plitem:${this.cur.id}:${trackId}`,
      `/api/v1/playlists/${this.cur.id}/items/${trackId}`, { method: 'DELETE' });
    await this.open(this.cur.id);
    this.load();
  },
};

function renderLyrics() {
  const box = $('#lyric-scroll');
  if (!box) return;
  box.innerHTML = LYRICS.map((l, i) =>
    `<div class="lyric-line ${l.cls}" data-i="${i}">${esc(l.t)}</div>`).join('');
  box.classList.toggle('single', LYRICS.length === 1);
  lyricIdx = -1;
  const start = LYRICS.findIndex((l) => l.timeMs >= 0);
  setActiveLyric(start >= 0 ? start : 0, true);
}

let lyricIdx = -1;
function setActiveLyric(i, instant) {
  if (!LYRICS.length) return;
  i = Math.max(0, Math.min(LYRICS.length - 1, i));
  if (i === lyricIdx) return;
  lyricIdx = i;
  $$('#lyric-scroll .lyric-line').forEach((el, j) => el.classList.toggle('cur', j === i));
  const cur = $(`#lyric-scroll .lyric-line[data-i="${i}"]`);
  const box = $('#lyric-scroll');
  if (cur && box) {
    // 只滚歌词容器，不用 scrollIntoView —— 那会把整页（封面区域）一起带走
    const top = cur.getBoundingClientRect().top - box.getBoundingClientRect().top + box.scrollTop;
    box.scrollTo({ top: top - box.clientHeight / 2 + cur.clientHeight / 2, behavior: instant ? 'auto' : 'smooth' });
  }
  // 迷你播放条右侧：只显示当前这一行歌词，彩色渐变由 .mini-lyric.has 负责
  const miniLyric = $('#mini-lyric');
  if (miniLyric) {
    const line = LYRICS[i];
    const text = line && line.timeMs >= 0 ? line.t : '';
    miniLyric.textContent = text;
    miniLyric.classList.toggle('has', text.length > 0);
  }
}

/* 聆听报告：真实数据来自 /api/v1/stats/listening。
 * 没有播放记录时显示空态，不再用随机热力图充数。 */
const Stats = {
  data: null,
  loading: false,
  tracks: [],

  async load() {
    if (this.loading) return;
    const base = GY.getBase();
    const token = GY.store.get(GY.KEY.token);
    if (!base || !token) { this.render(); return; }
    this.loading = true;
    try {
      this.data = await GY.request('/api/v1/stats/listening');
    } catch (e) {
      console.warn('统计加载失败', e);
    }
    this.loading = false;
    this.render();
  },

  render() {
    const d = this.data || {};
    const total = d.totalMs || 0;

    const h = Math.floor(total / 3600000);
    const m = Math.floor((total % 3600000) / 60000);
    const sec = Math.floor((total % 60000) / 1000);
    const el = $('#st-total');
    if (el) el.textContent = total ? `${h}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}` : '0:00:00';

    const set = (id, v) => { const n = $(id); if (n) n.textContent = v; };
    set('#st-plays', d.plays || 0);
    set('#st-days', d.days || 0);
    set('#st-tracks', d.tracks || 0);
    set('#st-albums', d.albums || 0);

    const note = $('#stats-note');
    if (note) {
      note.textContent = d.plays
        ? `按曲目完整时长估算 · 收藏 ${d.favorites || 0} 首 · 数据来自服务端播放历史`
        : '还没有播放记录。用任意一端放一首歌，这里就会开始统计。';
    }

    $('#heatmap').innerHTML = this.heatmap(d.heatmap || []);

    const top = d.topTracks || [];
    // 榜单里的歌可能不在当前曲库前 200 首里，单独留一份，点击才能正常播放
    this.tracks = top.map((t) => ({
      id: t.trackId,
      title: t.name,
      artist: t.sub || '',
      album: '',
      hue: (String(t.name).charCodeAt(0) * 37) % 360,
      dur: '',
    }));
    $('#rank-list').innerHTML = top.length
      ? top.map((t, i) => `
        <div class="rank-row" data-play="${t.trackId}">
          <span class="n">${i + 1}</span>
          ${cover(this.tracks[i])}
          <div class="m"><b>${esc(t.name)}</b><span>${esc(t.sub || '')}</span></div>
          <span class="c">${t.count} 次</span>
        </div>`).join('')
      : `<div class="mine-empty">${d.plays ? '再听几首，榜单就出来了。' : '播放记录还是空的。'}</div>`;
  },

  /** 26 周 × 7 天，按日期对齐；只画到本周为止。 */
  heatmap(days) {
    const map = {};
    days.forEach((d) => { map[d.date] = d.count; });
    const max = Math.max(1, ...days.map((d) => d.count));
    const alpha = [0.05, 0.18, 0.34, 0.56, 0.82];

    const today = new Date();
    today.setHours(0, 0, 0, 0);
    const start = new Date(today);
    start.setDate(start.getDate() - 181);
    // 周一作为一列的第一天
    const lead = (start.getDay() + 6) % 7;
    const gridStart = new Date(start);
    gridStart.setDate(gridStart.getDate() - lead);

    const weeks = [];
    for (let w = 0; w < 27; w++) {
      const cells = [];
      for (let d = 0; d < 7; d++) {
        const cur = new Date(gridStart);
        cur.setDate(gridStart.getDate() + w * 7 + d);
        if (cur > today) { cells.push('<i style="background:transparent"></i>'); continue; }
        const key = `${cur.getFullYear()}-${String(cur.getMonth() + 1).padStart(2, '0')}-${String(cur.getDate()).padStart(2, '0')}`;
        const n = map[key] || 0;
        const lvl = n === 0 ? 0 : Math.min(4, 1 + Math.floor((n / max) * 3.999));
        cells.push(`<i title="${key} · ${n} 次" style="background:rgba(167,139,250,${alpha[lvl]})"></i>`);
      }
      weeks.push(`<div class="week">${cells.join('')}</div>`);
    }
    return weeks.join('');
  },
};

function renderStats() { Stats.render(); }

/**
 * 连接信息：只显示当前真正在用的那台服务器。
 *
 * 以前这里铺四条写死的候选（192.168.1.20 / lyra.lan / example.com / lyra.local），
 * 全是模板占位，跟用户实际连的地址毫无关系，看着像"有四个服务器"。
 */
function renderConn(ms) {
  const base = GY.getBase() || '';
  const url = $('#conn-url');
  if (url) url.textContent = base.replace(/^https?:\/\//, '') || '未连接';

  // undefined = 还没探过，null = 探了但连不上，数字 = 延迟
  const lat = $('#conn-lat');
  if (lat) {
    if (ms === undefined) {
      lat.textContent = '—';
      lat.className = 't';
    } else if (ms === null) {
      lat.textContent = '超时';
      lat.className = 't bad';
    } else {
      lat.textContent = ms === 0 ? '<1 ms' : ms + ' ms';
      lat.className = 't ok';
    }
  }
  const dot = $('#conn-dot');
  if (dot) dot.className = 'net-dot ' + (ms === null ? 'bad' : ms === undefined ? '' : 'ok');
  const title = $('#conn-title');
  if (title) title.textContent = ms === null ? '当前：连不上' : '当前连接';
}

/* ---------------- 导航 ---------------- */
const NAV_DEF = [
  { id: 'home', label: '曲库', ico: 'library' },
  { id: 'search', label: '搜索', ico: 'search' },
  { id: 'mine', label: '每日', ico: 'spark', center: true, tab: 'daily' },
  { id: 'playlists', label: '歌单', ico: 'list' },
  { id: 'mine', label: '我的', ico: 'heart', tab: 'fav' },
];

const RAIL_DEF = [
  { id: 'home', label: '首页', ico: 'library' },
  { id: 'search', label: '搜索', ico: 'search' },
  { id: 'mine', label: '我的音乐', ico: 'heart' },
  { id: 'playlists', label: '歌单', ico: 'list' },
  { id: 'lyrics', label: '正在播放', ico: 'play' },
  { id: 'stats', label: '聆听报告', ico: 'chart' },
  { id: 'account', label: '账号与连接', ico: 'user' },
];

function renderNav() {
  $('#dock').innerHTML = NAV_DEF.map((n, i) => `
    <button class="dock-item ${i === 0 ? 'on' : ''} ${n.center ? 'center' : ''}" data-nav="${n.id}" data-tab="${n.tab || ''}" data-idx="${i}">
      ${n.center ? `<span class="orb">${svg(I[n.ico])}</span>` : `${svg(I[n.ico])}<span>${n.label}</span>`}
    </button>`).join('');

  $('#rail-nav').innerHTML = RAIL_DEF.map((n, i) => `
    <button class="rail-item ${i === 0 ? 'on' : ''}" data-nav="${n.id}" data-idx="${i}">
      ${svg(I[n.ico])}<span>${n.label}</span>
    </button>`).join('');
}

function go(id, tab) {
  if (tab) mineTab = tab;
  $$('.screen').forEach((s) => s.classList.toggle('active', s.id === 's-' + id));
  $$('#dock .dock-item').forEach((b) => b.classList.toggle('on', b.dataset.nav === id));
  $$('#rail-nav .rail-item').forEach((b) => b.classList.toggle('on', b.dataset.nav === id));
  const app = $('#app');
  if (app) app.classList.toggle('in-now', id === 'lyrics');
  if (id === 'mine') renderMine();
  if (id === 'playlists') Playlists.renderIndex();
  if (id === 'collection' && !Collection.title) {
    // 直接从外部跳进来（没有专辑/歌手上下文）时给一句引导，别留白屏
    Collection.paint('从「搜索」里点开专辑或歌手，这里会列出全部曲目。');
    $('#col-kind').textContent = '曲库';
    $('#col-title').textContent = '专辑与歌手';
  }
  if (id === 'stats') Stats.load();
  if (id === 'search') {
    setTimeout(() => {
      const el = $('#search-input');
      if (el) el.focus();
    }, 80);
  }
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
  // 卡片里的按钮必须先于播放处理，否则点收藏 / 加歌单会顺带开始播放
  const fav = e.target.closest('[data-fav]');
  if (fav) {
    toggleFav(fav.dataset.fav);
    return;
  }
  const hist = e.target.closest('[data-hist]');
  if (hist) {
    const q = hist.dataset.hist;
    const input = $('#search-input');
    if (input) input.value = q;
    Search.run(q, true);
    return;
  }
  if (e.target.closest('#sh-clear')) {
    try { localStorage.removeItem(SEARCH_HIST_KEY); } catch (err) { /* 忽略 */ }
    Search.paintHistory();
    return;
  }
  const qplay = e.target.closest('[data-qplay]');
  if (qplay) {
    Player.playAt(Number(qplay.dataset.qplay));
    return;
  }
  const add = e.target.closest('[data-addtrack]');
  if (add) {
    Playlists.openPicker(add.dataset.addtrack);
    return;
  }
  const plRemove = e.target.closest('[data-plremove]');
  if (plRemove) {
    Playlists.removeTrack(plRemove.dataset.plremove);
    return;
  }
  const plOpen = e.target.closest('[data-plopen]');
  if (plOpen) {
    Playlists.open(plOpen.dataset.plopen);
    return;
  }
  const addPl = e.target.closest('[data-addpl]');
  if (addPl) {
    Playlists.pick(addPl.dataset.addpl);
    return;
  }
  const tpAdd = e.target.closest('[data-tpadd]');
  if (tpAdd) {
    Playlists.addFromTrackPicker(Number(tpAdd.dataset.tpadd));
    return;
  }
  const artist = e.target.closest('[data-artist]');
  if (artist) {
    Collection.openArtist(artist.dataset.artist, 'search');
    return;
  }
  const album = e.target.closest('[data-album]');
  if (album) {
    Collection.openAlbum(album.dataset.album, album.dataset.albumartist || '', 'search');
    return;
  }
  const tab = e.target.closest('[data-mine]');
  if (tab) {
    mineTab = tab.dataset.mine;
    renderMine();
    return;
  }
  // 删除必须先判断：按钮在 .rank-row 里面，先走 data-play 就直接开始播放了
  const del = e.target.closest('[data-deltrack]');
  if (del) {
    e.stopPropagation();
    const id = del.dataset.deltrack;
    const title = del.dataset.title || '这首歌';
    if (!confirm(`删除《${title}》？\n\n服务器上的音频文件会一起删除，所有设备都听不到了。`)) return;
    GY.request(`/api/v1/library/tracks/${id}?file=1`, { method: 'DELETE' })
      .then(() => {
        setTracks(TRACKS.filter((t) => String(t.id) !== String(id)));
        Search.items = (Search.items || []).filter((t) => String(t.id) !== String(id));
        const q = ($('#search-input') || {}).value || '';
        if (q.trim()) Search.run(q);
        updateConnLabel(`已连接 · ${TRACKS.length} 首`);
      })
      .catch((err) => alert('删除失败：' + err.message));
    return;
  }
  const play = e.target.closest('[data-play]');
  if (play) {
    const id = play.dataset.play;
    if (id) Player.toggle(id, queueFor(play));
    return;
  }
  const guessEl = e.target.closest('[data-guess]');
  if (guessEl) { Guess.play(Number(guessEl.dataset.guess)); return; }
  const rankEl = e.target.closest('[data-rank]');
  if (rankEl) { HotRank.play(Number(rankEl.dataset.rank)); return; }
  const bangEl = e.target.closest('[data-rankbang]');
  if (bangEl) { HotRank.switch(bangEl.dataset.rankbang); return; }
  if (e.target.closest('#hotrank-more')) { HotRank.expand = !HotRank.expand; HotRank.paint(); return; }
  if (e.target.closest('#guess-refresh')) { Guess.load(true); return; }
  if (e.target.closest('#hotrank-refresh')) { HotRank.load(true); return; }
  // 点行身 = 直接播：桌面端只在底部小窗里响，不弹全屏、也不开右侧详情
  const rowEl = e.target.closest('[data-detail]');
  if (rowEl) {
    const t = findTrack(rowEl.dataset.detail);
    if (t) Player.play(t, { queue: queueFor(rowEl) });
    return;
  }
  const onlinePlay = e.target.closest('[data-online-play]');
  if (onlinePlay) {
    const [src, id] = onlinePlay.dataset.onlinePlay.split('|');
    const s = (Search.onlineItems || []).find((x) => String(x.source) === src && String(x.id) === id);
    if (s) Player.play(onlineTrackOf(s), { queue: (Search.onlineItems || []).map(onlineTrackOf), source: '在线搜索' });
    return;
  }
  const onlineAdd = e.target.closest('[data-online-add]');
  if (onlineAdd) {
    const [src, id] = onlineAdd.dataset.onlineAdd.split('|');
    const s = (Search.onlineItems || []).find((x) => String(x.source) === src && String(x.id) === id);
    if (s) downloadOnline(s, onlineAdd);
    return;
  }
  const nav = e.target.closest('[data-nav]');
  if (nav) {
    go(nav.dataset.nav, nav.dataset.tab || '');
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

/* ---------------- 启动（真正的初始化在文件末尾） ---------------- */


/* ================= 真实数据接入 ================= */
/* 上面是演示数据，下面是拿到服务器后覆盖。没配服务器时界面依然可看。 */

/**
 * 封面地址消毒：只放行 http(s) 与站内相对路径。
 *
 * 在线歌的 coverUrl 是上游音源返回的，属于不可信输入。
 * 以前它被直接拼进 <img src="${src}">：一个带引号的地址就能闭合属性、
 * 注入 onerror，等于在 WebView 里执行脚本——而 token 就在 localStorage 里。
 * CSS 的 background-image: url(...) 同理会把外链当资源加载。
 */
function safeSrc(u) {
  const s = String(u == null ? '' : u).trim();
  if (!s) return '';
  if (!/^https?:\/\//i.test(s) && !s.startsWith('/')) return '';
  return s.replace(/["'()\\\s<>]/g, (c) => encodeURIComponent(c));
}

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
    hasCover: Boolean(t.hasCover),
    durationMs: t.durationMs || 0,
    hue: (String(t.title || '').charCodeAt(0) * 37 + i * 29) % 360,
    dur: fmtDur(t.duration || t.durationSec || (t.durationMs || 0) / 1000),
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

/* ---------------- 在线歌与离线快照 ---------------- */

/** 本地歌走 /stream/{id}，在线歌走插件代理（直链有防盗链，客户端直连会 403）。 */
function streamUrlOf(t, base, token) {
  if (t && t.onlineId) {
    const q = new URLSearchParams({
      source: t.onlineSource || '',
      id: String(t.onlineId),
      quality: t.onlineQuality || '',
      title: t.title || '',
      artist: t.artist || '',
      token,
    });
    const pref = GY.store.get('gy.onlineQuality', '');
    if (pref) q.set('pref', pref);
    return `${base}/api/v1/plugins/sqmusic/stream?${q.toString()}`;
  }
  return `${base}/api/v1/stream/${t.id}?token=${encodeURIComponent(token)}`;
}

/** 在线歌的负 id，算法与手机端一致，队列去重才不会错。 */
function onlineTrackId(source, id) {
  const s = String(source || '') + ':' + String(id || '');
  let h = 2166136261;
  for (let i = 0; i < s.length; i++) {
    h ^= s.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return -(Math.abs(h >>> 0) % 1000000000) - 1;
}

function onlineTrackOf(s) {
  const source = s.source || '';
  const sid = s.songId ?? s.id ?? '';
  return normTrack({
    id: onlineTrackId(source, sid),
    title: s.title || '未知曲目',
    artist: s.artist || '未知歌手',
    album: s.album || '',
    format: '在线',
    durationMs: s.durationMs || 0,
    hasCover: Boolean(s.cover),
    onlineSource: source,
    onlineId: String(sid),
    onlineQuality: s.quality || '',
    coverUrl: s.cover || '',
    // 在线收藏时间，「喜欢」列表据此与本地收藏统一按时间排序
    favoritedAt: s.createdAt || s.favoritedAt || '',
  });
}

/** 猜你想听的一条：localId > 0 是曲库里的歌，否则走在线通道。 */
function guessTrackOf(g) {
  if (g.localId && Number(g.localId) > 0) {
    return normTrack({
      id: Number(g.localId),
      title: g.title || '未知曲目',
      artist: g.artist || '未知歌手',
      album: g.album || '',
      format: g.format || '本地',
      durationMs: g.durationMs || 0,
      hasCover: Boolean(g.hasCover),
    });
  }
  return onlineTrackOf({ ...g, id: g.songId, cover: g.cover });
}

/**
 * 界面快照。断网时列表、榜单、猜你想听仍然可见——
 * 与音频缓存分开：这里只有 JSON，清理也不会影响已下载的歌。
 */
const Snap = {
  // 快照按账号隔离：换账号登录后，不能拿上一个账号的收藏/歌单快照冒充当前账号。
  // 用 getter 动态取当前账号，所有 get/put/clear 自动落到各自的命名空间。
  get PREFIX() {
    let u = '';
    try { u = GY.store.get(GY.KEY.user) || ''; } catch (e) { /* 忽略 */ }
    return 'gy.snap.' + (u || 'anon') + '.';
  },
  offline: false,

  put(key, obj) {
    try { localStorage.setItem(this.PREFIX + key, JSON.stringify({ at: Date.now(), data: obj })); } catch (e) { /* 配额满就算了 */ }
  },
  get(key) {
    try {
      const raw = localStorage.getItem(this.PREFIX + key);
      if (!raw) return null;
      const o = JSON.parse(raw);
      return o && o.data ? o.data : null;
    } catch (e) { return null; }
  },
  bytes() {
    let n = 0;
    try {
      for (let i = 0; i < localStorage.length; i++) {
        const k = localStorage.key(i);
        if (k && k.startsWith(this.PREFIX)) n += (localStorage.getItem(k) || '').length * 2;
      }
    } catch (e) { /* 忽略 */ }
    return n;
  },
  count() {
    let n = 0;
    try {
      for (let i = 0; i < localStorage.length; i++) {
        const k = localStorage.key(i);
        if (k && k.startsWith(this.PREFIX)) n++;
      }
    } catch (e) { /* 忽略 */ }
    return n;
  },
  clear() {
    const keys = [];
    try {
      for (let i = 0; i < localStorage.length; i++) {
        const k = localStorage.key(i);
        if (k && k.startsWith(this.PREFIX)) keys.push(k);
      }
      keys.forEach((k) => localStorage.removeItem(k));
    } catch (e) { /* 忽略 */ }
  },
  confirmClear() {
    if (!confirm('清理界面快照？\n\n只删列表/榜单的离线副本，不动歌曲、收藏和播放记录。下次联网会自动重建。')) return;
    this.clear();
    this.paintStats();
    setOffline(false);
    updateConnLabel('界面快照已清理');
  },
  paintStats() {
    const el = $('#snap-size');
    if (el) el.textContent = `${this.count()} 份 · ${fmtBytes(this.bytes())}`;
    const q = $('#queue-size');
    if (q) {
      let n = 0;
      try {
        const st = JSON.parse(localStorage.getItem('gy.queueState') || 'null');
        n = st && Array.isArray(st.queue) ? st.queue.length : 0;
      } catch (e) { n = 0; }
      q.textContent = n ? `${n} 首（重启后恢复）` : '空';
    }
  },
};

function fmtBytes(n) {
  if (!n) return '0 KB';
  if (n < 1024 * 1024) return Math.max(1, Math.round(n / 1024)) + ' KB';
  return (n / 1024 / 1024).toFixed(1) + ' MB';
}

/** 先请求，成功写快照；网络失败读快照。HTTP 业务错误不兜底，免得把 401 当离线。 */
async function cachedGet(path, key) {
  try {
    const r = await GY.request(path);
    Snap.put(key, r);
    if (Snap.offline) {
      Snap.offline = false;
      setOffline(false);
    }
    return r;
  } catch (e) {
    const hit = Snap.get(key);
    if (hit) {
      Snap.offline = true;
      setOffline(true);
      return hit;
    }
    throw e;
  }
}

function setOffline(on) {
  Snap.offline = on;
  const rail = $('#rail-net');
  if (rail) {
    rail.style.background = on ? 'rgba(240,163,94,.1)' : '';
    rail.innerHTML = `<span class="pulse"></span><span>${on ? '离线 · 使用快照' : '已连接'}</span>`;
  }
  // 恢复在线时不覆盖「已连接 · N 首」这种更具体的信息
  if (on) {
    const label = $('#conn-label');
    if (label) label.textContent = '离线 · 使用快照';
  }
}

/* ---------------- 猜你想听 ---------------- */

const Guess = {
  data: null,
  loading: false,
  refreshing: false,

  async load(refresh) {
    if (refresh) {
      if (this.refreshing) return;
      this.refreshing = true;
    } else {
      if (this.loading) return;
      this.loading = true;
    }
    this.paint();
    try {
      const r = await cachedGet(
        `/api/v1/recommend/guess?limit=40${refresh ? '&refresh=1' : ''}`,
        'guess',
      );
      this.data = r || null;
    } catch (e) {
      if (!this.data) this.data = { items: [], note: '还没连上服务器，连上后会按你的口味挑歌。' };
      if (!Snap.offline) updateConnLabel('猜你想听：' + e.message);
    } finally {
      this.loading = false;
      this.refreshing = false;
      this.paint();
    }
  },

  seeds() {
    const list = (this.data && this.data.artists) || [];
    return list.slice(0, 3).map((a) => a.name).join('、');
  },

  paint() {
    const row = $('#guess-row');
    if (!row) return;
    const items = (this.data && this.data.items) || [];
    const sub = $('#guess-sub');
    if (sub) {
      sub.textContent = this.seeds()
        ? `常听 ${this.seeds()}`
        : '本地曲库和在线收听一起算';
    }
    const btn = $('#guess-refresh');
    if (btn) {
      btn.textContent = this.refreshing ? '正在重算' : '换一批';
      btn.style.opacity = this.refreshing ? '.55' : '';
    }

    if (!items.length) {
      row.innerHTML = `<p class="footnote dim">${esc(
        (this.data && this.data.note) || (this.loading ? '正在按你的口味挑歌…' : '多听几首，这里就会按你的口味推荐。'),
      )}</p>`;
    } else {
      row.innerHTML = items.map((g, i) => guessCard(g, i)).join('');
    }

    const note = $('#guess-note');
    if (note) {
      const w = (this.data && this.data.warning) || '';
      note.textContent = w;
      note.classList.toggle('hidden', !w);
    }
  },

  play(i) {
    const items = (this.data && this.data.items) || [];
    const g = items[i];
    if (!g) return;
    const queue = items.map(guessTrackOf);
    Player.play(guessTrackOf(g), { queue, source: '猜你想听' });
  },
};

function guessCard(g, i) {
  const t = guessTrackOf(g);
  const online = !g.localId || Number(g.localId) <= 0;
  return `
    <div class="guess-card" data-guess="${i}">
      ${cover(t)}
      ${online ? '<span class="gtag">在线</span>' : ''}
      <b>${esc(g.title)}</b>
      <span class="ga">${esc(g.artist || '未知歌手')}</span>
      ${g.reason ? `<span class="gr">${esc(g.reason)}</span>` : ''}
    </div>`;
}

/* ---------------- 热曲榜 ---------------- */

const HotRank = {
  bang: 'kw:16',
  data: null,
  loading: false,
  refreshing: false,
  expand: false,

  fallbackBangs: [
    { id: 'kw:16', name: '酷我 热歌' },
    { id: 'kw:17', name: '酷我 新歌' },
    { id: 'kw:93', name: '酷我 飙升' },
    { id: 'kw:26', name: '酷我 经典' },
  ],

  async load(refresh, silent) {
    const myBang = this.bang;
    if (refresh) {
      if (this.refreshing) return;
      this.refreshing = true;
    } else {
      if (this.loading) return;
      this.loading = true;
    }
    // 只有「手上没数据」时才画 loading 空态；切换榜单已有旧数据/快照时
    // 保持现有列表不动，避免闪一下空白。
    if (!silent && !this.data) this.paint();
    try {
      const r = await cachedGet(
        `/api/v1/plugins/sqmusic/rank?bang=${encodeURIComponent(this.bang)}&limit=30${refresh ? '&refresh=1' : ''}`,
        'rank_' + this.bang,
      );
      // 请求期间用户又切了页签：别把旧榜单的数据贴到新榜单上
      if (myBang !== this.bang) return;
      this.data = r || null;
    } catch (e) {
      // 离线时已经有快照，别再拿红字盖住「离线」状态
      if (!Snap.offline && !this.data) updateConnLabel('榜单：' + e.message);
    } finally {
      this.loading = false;
      this.refreshing = false;
      // 只有请求仍属于当前页签时才重绘；被新页签抢占后别用旧数据盖掉新列表
      if (myBang === this.bang) this.paint();
    }
  },

  bangs() {
    return this.data && this.data.bangs && this.data.bangs.length ? this.data.bangs : this.fallbackBangs;
  },

  switch(id) {
    if (id === this.bang) return;
    this.bang = id;
    this.expand = false;
    // 切页签不清空列表：新榜单有快照就先铺上，没有就暂时留着上一份，
    // 等新数据回来直接替换。避免先闪一下「正在取榜单…」空态再填回去。
    const hit = Snap.get('rank_' + id);
    if (hit) this.data = hit;
    // 快速连切时允许新页签抢占上一次尚未回来的请求
    this.loading = false;
    this.refreshing = false;
    this.paint();
    // 已有快照时静默后台刷新，别把标题/列表打回 loading 态
    this.load(false, !!hit);
  },

  paint() {
    const chips = $('#hotrank-chips');
    const list = $('#hotrank-list');
    if (!chips || !list) return;

    chips.innerHTML = this.bangs().map((b) => {
      const dot = b.id.startsWith('qq') ? '#31c27c' : b.id.startsWith('kg') ? '#2a8bf2' : '#f2657a';
      return `<button class="rank-chip ${b.id === this.bang ? 'on' : ''}" data-rankbang="${esc(b.id)}">
        <i style="background:${dot}"></i>${esc(b.name)}</button>`;
    }).join('');

    const title = $('#hotrank-title');
    if (title) title.textContent = (this.data && this.data.name) || '热曲榜';
    const sub = $('#hotrank-sub');
    if (sub) {
      sub.textContent = this.data && this.data.pub
        ? `榜单 ${this.data.pub} · 每周自动更新`
        : (this.loading ? '正在从服务端取榜单…' : '每周自动更新');
    }
    const btn = $('#hotrank-refresh');
    if (btn) {
      btn.textContent = this.refreshing ? '刷新中' : '立即刷新';
      btn.style.opacity = this.refreshing ? '.55' : '';
    }

    const items = (this.data && this.data.items) || [];
    if (!items.length) {
      list.innerHTML = `<div class="mine-empty">${this.loading
        ? '正在取榜单…'
        : '还没拿到榜单数据。服务端连不上音源时这里会是空的，稍后再试。'}</div>`;
      return;
    }
    const shown = this.expand ? items : items.slice(0, 8);
    list.innerHTML = shown.map((s, i) => rankSongRow(s, i)).join('')
      + (items.length > 8
        ? `<button class="more" style="display:block;margin:8px auto 0" id="hotrank-more">${this.expand ? '收起' : `查看全部 ${items.length} 首`}</button>`
        : '');
  },

  play(i) {
    const items = (this.data && this.data.items) || [];
    const s = items[i];
    if (!s) return;
    Player.play(onlineTrackOf(s), { queue: items.map(onlineTrackOf), source: '热曲榜' });
  },
};

function rankSongRow(s, i) {
  return `<div class="rank-row" data-rank="${i}">
    <span class="n">${i + 1}</span>
    ${cover(onlineTrackOf(s))}
    <div class="m"><b>${esc(s.title)}</b><span>${esc([s.artist, s.album].filter(Boolean).join(' · '))}</span></div>
    ${s.owned ? '<span class="row-badge owned">已入库</span>' : '<span class="row-badge online">在线</span>'}
    <span class="c">${s.durationMs ? fmtDur(s.durationMs / 1000) : ''}</span>
  </div>`;
}

/* ---------------- 播放器 ---------------- */

const Player = {
  audio: null,
  current: null,
  track: null,
  queue: [],
  queueName: '',
  shuffle: false,
  repeat: 'list',      // list | one | off
  radio: true,         // 队列放完自动续播相似歌曲
  speedIdx: 0,
  speeds: [1, 1.25, 1.5, 2, 0.75],
  seeking: false,
  dragTime: 0,
  extending: false,
  lastSaveAt: 0,

  init() {
    this.audio = document.getElementById('audio');
    const a = this.audio;

    a.addEventListener('timeupdate', () => this.sync());
    a.addEventListener('durationchange', () => this.sync());
    a.addEventListener('loadedmetadata', () => this.sync());
    a.addEventListener('play', () => { this.paintPlayState(); this.sync(); });
    a.addEventListener('pause', () => this.paintPlayState());
    a.addEventListener('ended', () => this.onEnded());
    a.addEventListener('error', () => {
      const code = a.error ? a.error.code : '?';
      updateConnLabel(`播放失败（错误码 ${code}）`);
      console.warn('播放错误', a.error);
    });

    const seek = $('#seek');
    if (seek) {
      seek.addEventListener('input', () => {
        const dur = this.duration();
        this.seeking = true;
        this.dragTime = (Number(seek.value) / 1000) * dur;
        seek.style.setProperty('--p', (Number(seek.value) / 10) + '%');
        $('#t-cur').textContent = fmtTime(this.dragTime);
      });
      seek.addEventListener('change', () => {
        const dur = this.duration();
        this.audio.currentTime = Math.min(dur || 0, (Number(seek.value) / 1000) * dur);
        this.seeking = false;
        this.sync();
      });
    }

    $('#btn-play').addEventListener('click', () => this.togglePlay());
    $('#btn-prev').addEventListener('click', () => this.prev());
    $('#btn-next').addEventListener('click', () => this.next(false));
    $('#btn-shuffle').addEventListener('click', () => this.toggleShuffle());
    $('#btn-repeat').addEventListener('click', () => this.cycleRepeat());
    $('#btn-radio').addEventListener('click', () => this.toggleRadio());
    $('#btn-speed').addEventListener('click', () => this.cycleSpeed());
    $('#btn-vol').addEventListener('click', () => this.toggleMute());
    $('#btn-add-now').addEventListener('click', () => {
      if (this.current) Playlists.openPicker(this.current);
    });
    $('#now-fav').addEventListener('click', () => {
      if (this.current) toggleFav(this.current);
    });
    // Dock 功能键（都在 .mini-ctrls 内，点它们不要触发打开歌词页）
    const bindMini = (id, fn) => {
      const el = $(id);
      if (el) el.addEventListener('click', (e) => { e.stopPropagation(); fn(); });
    };
    bindMini('#mini-toggle', () => this.togglePlay());
    bindMini('#mini-prev', () => this.prev());
    bindMini('#mini-next', () => this.next(false));
    bindMini('#mini-fav', () => { toggleFav(this.track || this.current); });
    bindMini('#mini-add', () => { if (this.current) Playlists.openPicker(this.current); });
    // 播放模式合成一个键：列表循环 → 随机 → 单曲 → 关闭 → 循环
    bindMini('#mini-mode', () => this.cycleMode());
    $('#now-queue-btn').addEventListener('click', () => this.showTab('queue', true));

    $$('.now-tabs button').forEach((b) => {
      b.addEventListener('click', () => this.showTab(b.dataset.nowtab));
    });

    document.addEventListener('keydown', (e) => {
      const tag = (e.target.tagName || '').toLowerCase();
      if (tag === 'input' || tag === 'textarea' || e.target.isContentEditable) return;
      if (e.code === 'Space') { e.preventDefault(); this.togglePlay(); }
      if (e.code === 'ArrowRight') { e.preventDefault(); this.seekBy(5); }
      if (e.code === 'ArrowLeft') { e.preventDefault(); this.seekBy(-5); }
      if (e.key === 'm' || e.key === 'M') this.toggleMute();
    });

    this.paintMode();
  },

  duration() {
    const d = this.audio ? this.audio.duration : 0;
    if (isFinite(d) && d > 0) return d;
    if (this.track) {
      if (this.track.durationMs) return this.track.durationMs / 1000;
      return parseDur(this.track.dur);
    }
    return 0;
  },

  async toggle(id, queue) {
    const t = findTrack(id);
    if (!t) return;
    if (this.current === t.id) {
      // 同一首再点一次：接着放，留在当前页，不把人拽到全屏去
      if (this.audio.paused) this.audio.play().catch(() => {});
      this.updateNow();
      return;
    }
    await this.play(t, { queue });
  },

  async play(t, opts = {}) {
    const base = GY.getBase();
    const token = GY.store.get(GY.KEY.token);
    if (!base || !token) {
      GYConnect.open();
      return;
    }

    this.track = t;
    this.current = t.id;
    const src = opts.queue && opts.queue.length ? opts.queue : poolOf(t);
    this.queue = src;
    this.queueName = opts.source || queueLabel(src);
    this.audio.src = streamUrlOf(t, base, token);
    this.audio.playbackRate = this.speeds[this.speedIdx];

    try {
      await this.audio.play();
    } catch (e) {
      console.warn('播放失败', e);
      // 分不清是浏览器手势限制还是网关把流拦成了登录页：探一下再给结论
      const hint = await GY.diagnoseStream(this.audio.src);
      updateConnLabel(hint || '播放被浏览器拦截，点一下播放键');
    }

    this.updateNow();
    this.renderQueue();
    this.sync();
    this.ensureCover(t);
    loadLyrics(t);
    // 起播只更新底部小窗：全屏由用户点小窗自己决定

    // 历史在起播时就记，不等播完——大部分人不会听完每一首。
    // 走离线队列：断网也能记，联网自动补传。
    if (t.onlineId) {
      GY.write(`ohist:${t.onlineSource || ''}:${String(t.onlineId)}`, '/api/v1/history/online', {
        method: 'POST',
        body: JSON.stringify({
          source: t.onlineSource || '', songId: String(t.onlineId), title: t.title,
          artist: t.artist, album: t.album || '', cover: t.coverUrl || '',
          durationMs: t.durationMs || 0, quality: t.onlineQuality || '',
        }),
      });
    } else {
      GY.write(`hist:${t.id}`, `/api/v1/history/${t.id}`, {
        method: 'POST',
        body: JSON.stringify({ positionMs: 0 }),
      });
    }
    Library.history = [t, ...Library.history.filter((x) => String(x.id) !== String(t.id))].slice(0, 60);
    this.savePos(true);
  },

  playAt(i) {
    const t = this.queue[i];
    if (t) this.play(t, { queue: this.queue });
  },

  playDaily() {
    const list = Library.daily.length ? Library.daily : TRACKS;
    if (list[0]) this.play(list[0], { queue: list, source: '每日推荐' });
  },

  playMine() {
    const buckets = { fav: Library.favorites, history: Library.history, daily: Library.daily };
    const list = buckets[mineTab] || [];
    if (list[0]) this.play(list[0], { queue: list, source: MINE_TITLE[mineTab] });
  },

  togglePlay() {
    if (!this.audio || !this.track) return;
    if (this.audio.paused) this.audio.play().catch(() => {});
    else this.audio.pause();
  },

  seekBy(sec) {
    if (!this.track) return;
    const dur = this.duration();
    this.audio.currentTime = Math.max(0, Math.min(dur || 0, (this.audio.currentTime || 0) + sec));
    this.sync();
  },

  prev() {
    if (!this.track) return;
    // 以前这里「播过 3 秒先回到本曲开头」，导致点上一曲常常只是把当前歌
    // 从 0 重播、要连点几次才真正切歌。现在点一下就是切上一曲。
    const q = this.queue;
    if (!q.length) return;
    if (this.shuffle) {
      this.playAt(this.randomIndex());
      return;
    }
    const i = q.findIndex((x) => String(x.id) === String(this.current));
    this.playAt(i > 0 ? i - 1 : q.length - 1);
  },

  next(auto) {
    if (!this.track) return;
    if (auto && this.repeat === 'one') {
      this.audio.currentTime = 0;
      this.audio.play().catch(() => {});
      return;
    }
    const q = this.queue;
    if (!q.length) return;
    if (this.shuffle) {
      this.playAt(this.randomIndex());
      return;
    }
    const i = q.findIndex((x) => String(x.id) === String(this.current));
    if (i >= 0 && i + 1 < q.length) {
      this.playAt(i + 1);
      return;
    }
    // 到底了：先试着续播，其次是列表循环，最后停住
    if (auto && this.radio) {
      this.extendRadio();
      return;
    }
    if (this.repeat === 'list' || !auto) this.playAt(0);
  },

  onEnded() {
    // 「播完当前这首」的睡眠定时：停在曲末，不自动接下一首
    if (SleepTimer.mode === 'track') {
      SleepTimer.finish('播完当前曲目，已暂停');
      return;
    }
    if (this.repeat === 'one') {
      this.audio.currentTime = 0;
      this.audio.play().catch(() => {});
      return;
    }
    this.next(true);
  },

  /** 播放页底部那句「接下来」，让人知道后面还有没有歌。 */
  paintUpNext() {
    const el = $('#now-upnext');
    if (!el) return;
    if (!this.current) {
      el.textContent = '';
      return;
    }
    const q = this.queue || [];
    if (q.length < 2) {
      el.textContent = this.radio ? '播完这首歌会接着推荐相似歌曲' : '';
      return;
    }
    let idx = q.findIndex((x) => String(x.id) === String(this.current));
    let next = null;
    if (this.shuffle) {
      next = q[Math.floor(Math.random() * q.length)];
    } else if (idx >= 0 && idx + 1 < q.length) {
      next = q[idx + 1];
    }
    if (!next) {
      el.textContent = this.radio ? '队列已到末尾，将自动续播相似歌曲' : '队列已到末尾';
      return;
    }
    el.innerHTML = `<span class="un-k">接下来</span> ${esc(next.title)} <span class="un-a">${esc(next.artist || '')}</span>`;
  },

  randomIndex() {
    if (this.queue.length < 2) return 0;
    const cur = this.queue.findIndex((x) => String(x.id) === String(this.current));
    let i = cur;
    while (i === cur) i = Math.floor(Math.random() * this.queue.length);
    return i;
  },

  async extendRadio() {
    if (this.extending || !this.radio || !this.current) return;
    this.extending = true;
    updateConnLabel('队列播完，正在补充相似歌曲…');
    try {
      const r = await GY.request(`/api/v1/recommend/similar?id=${this.current}&limit=20`);
      const known = new Set(this.queue.map((x) => String(x.id)));
      const add = (r.items || []).map(normTrack).filter((x) => !known.has(String(x.id)));
      if (!add.length) {
        // 曲库太小、相似歌都放完了：退化成列表循环，而不是让用户对着"播完了"发呆
        if (this.repeat === 'list') {
          updateConnLabel('已循环回列表开头');
          this.playAt(0);
        } else {
          updateConnLabel('没有更多相似歌曲了');
        }
        return;
      }
      this.queue = [...this.queue, ...add].slice(0, 300);
      this.queueName = '电台续播';
      this.renderQueue();
      this.playAt(this.queue.length - add.length);
    } catch (e) {
      updateConnLabel('续播失败：' + e.message);
    } finally {
      this.extending = false;
    }
  },

  sync() {
    if (!this.audio) return;
    const dur = this.duration();
    const cur = this.seeking ? this.dragTime : (this.audio.currentTime || 0);
    const pct = dur > 0 ? Math.max(0, Math.min(100, (cur / dur) * 100)) : 0;

    const seek = $('#seek');
    if (seek) {
      if (!this.seeking) seek.value = String(Math.round(pct * 10));
      seek.style.setProperty('--p', pct + '%');
    }
    const tc = $('#t-cur');
    const td = $('#t-dur');
    if (tc) tc.textContent = fmtTime(cur);
    if (td) td.textContent = fmtTime(dur);

    const fill = $('#mini-fill');
    if (fill) fill.style.width = pct + '%';

    const dot = $('#seek-dot');
    if (dot) {
      dot.style.left = pct + '%';
      $('.now-progress').classList.toggle('ready', dur > 0);
    }

    if (!this.seeking) syncLyric(cur);
    if (!this.audio.paused) this.savePos(false);
  },

  /**
   * 没有海报就向服务端要一张。
   *
   * 上游搜索结果经常只给 songId 不给专辑图（酷我尤甚），服务端会按
   * 「歌曲详情 → 同名重搜 → 换源」去捞。拿到后写回队列并重绘，
   * 只换图不动播放——为了贴张封面重开流是最容易挨骂的做法。
   */
  ensureCover(t) {
    if (!t || !t.onlineId || t.coverUrl) return;
    this.coverAsked = this.coverAsked || new Set();
    const k = `${t.onlineSource || ''}:${t.onlineId}`;
    if (this.coverAsked.has(k)) return;
    this.coverAsked.add(k);
    const q = new URLSearchParams({
      source: t.onlineSource || '',
      id: String(t.onlineId),
      title: t.title || '',
      artist: t.artist || '',
    });
    GY.request('/api/v1/plugins/sqmusic/cover?' + q.toString()).then((r) => {
      const url = (r && r.cover) || '';
      if (!url) return;
      t.coverUrl = url;
      t.hasCover = true;
      for (const x of this.queue || []) {
        if (String(x.id) === String(t.id)) { x.coverUrl = url; x.hasCover = true; }
      }
      if (this.track && String(this.track.id) === String(t.id)) this.updateNow();
      if (this.renderQueue) this.renderQueue();
    }).catch(() => {});
  },

  updateNow() {
    const t = this.track;
    if (!t) return;

    const vinyl = $('#now-vinyl');
    if (vinyl) {
      // 在线歌只有 coverUrl（可能后补），本地歌走 /cover/{id}。
      // 在线 id 是负的，拿它去请求本地封面接口只会 404。
      const art = t.coverUrl || (t.online ? '' : (t.hasCover ? coverUrl(t.id) : ''));
      vinyl.classList.toggle('noart', !art);
      const label = $('#now-label');
      if (label) {
        label.innerHTML = art
          ? `<img src="${safeSrc(art)}" alt="">`
          : `<span class="glyph">${esc(t.title.slice(0, 1))}</span>`;
      }
    }

    const bg = $('#now-bg');
    if (bg) {
      // 在线歌的图在 coverUrl 上，本地歌才走 /cover/{id}：两条都要试，
      // 否则在线歌背景永远只剩一层纯色渐变。
      const bgSrc = t.coverUrl || (t.hasCover ? coverUrl(t.id) : '');
      const bgSafe = safeSrc(bgSrc);
      bg.style.backgroundImage = bgSafe
        ? `url("${bgSafe}")`
        : gradientCss(t.hue, t.title.length);
    }

    $('#now-title').textContent = t.title;
    $('#now-artist').textContent = [t.artist, t.album].filter(Boolean).join(' · ');
    $('#now-source').textContent = this.queueName || sourceLabel(t);
    $('#now-fav').classList.toggle('on', isFav(t));

    // 迷你条
    const mini = $('#minibar');
    if (mini) mini.classList.remove('hidden');
    const mc = $('#mini-cover');
    if (mc) {
      mc.style.cssText = coverStyle(t.hue, t.title.length);
      mc.innerHTML = coverImg(t) + `<span class="glyph" style="font-size:15px">${esc(t.title.slice(0, 1))}</span>`;
    }
    $('#mini-title').textContent = t.title;
    $('#mini-artist').textContent = [t.artist, t.album].filter(Boolean).join(' · ');

    document.querySelectorAll('.lyric-title b').forEach((el) => { el.textContent = t.title; });
    document.querySelectorAll('.lyric-title span').forEach((el) => { el.textContent = t.artist; });

    this.paintPlayState();
    this.paintMode();
    this.paintUpNext();
  },

  paintPlayState() {
    if (!this.audio) return;
    const paused = this.audio.paused;
    // 唱片跟着转 / 停，唱臂一起抬起落下
    const vinyl = $('#now-vinyl');
    if (vinyl) vinyl.classList.toggle('playing', !paused);
    const html = paused ? I.play : I.pause;
    const btn = $('#btn-play');
    if (btn) btn.innerHTML = svg(html);
    const mini = $('#mini-toggle');
    if (mini) mini.innerHTML = svg(html, paused ? 'ic-play' : '');
    // Dock 红心跟着当前歌的收藏状态走
    const mf = $('#mini-fav');
    if (mf) mf.classList.toggle('on', isFav(this.track));
  },

  paintMode() {
    const sh = $('#btn-shuffle');
    if (sh) sh.classList.toggle('active', this.shuffle);

    const rp = $('#btn-repeat');
    if (rp) {
      rp.classList.toggle('active', this.repeat !== 'off');
      rp.classList.toggle('one', this.repeat === 'one');
      rp.title = this.repeat === 'list' ? '循环：列表' : this.repeat === 'one' ? '循环：单曲' : '循环：关闭';
    }
    // Dock 上的合并模式键：按当前模式换图标 + 标题 + 高亮
    const mm = $('#mini-mode');
    if (mm) {
      const mode = this.modeOf();
      mm.innerHTML = svg(PModeIcons[mode] || PModeIcons.list);
      mm.title = PModeTitles[mode] || PModeTitles.list;
      mm.classList.toggle('active', mode === 'shuffle' || mode === 'one');
    }
    const radio = $('#btn-radio');
    if (radio) radio.classList.toggle('on', this.radio);
    const sp = $('#btn-speed');
    if (sp) sp.textContent = this.speeds[this.speedIdx].toFixed(2).replace(/0$/, '') + '×';
  },

  toggleShuffle() {
    this.shuffle = !this.shuffle;
    this.paintMode();
    updateConnLabel(this.shuffle ? '随机播放已开启' : '随机播放已关闭');
  },

  cycleRepeat() {
    this.repeat = this.repeat === 'list' ? 'one' : this.repeat === 'one' ? 'off' : 'list';
    this.paintMode();
    updateConnLabel(
      this.repeat === 'list' ? '循环：列表' : this.repeat === 'one' ? '循环：单曲' : '循环：关闭',
    );
  },

  /** 当前播放模式：随机优先，再看单曲/列表/关闭。 */
  modeOf() {
    if (this.shuffle) return 'shuffle';
    if (this.repeat === 'one') return 'one';
    if (this.repeat === 'list') return 'list';
    return 'off';
  },

  /** Dock 合并键：列表循环 → 随机 → 单曲 → 列表。不再提供「顺序播放」。 */
  cycleMode() {
    const cur = this.modeOf();
    const at = PModeOrder.indexOf(cur);
    // 主播放页可能把循环关掉（off），此时点 Dock 键直接进入列表循环
    const next = at < 0 ? 'list' : PModeOrder[(at + 1) % PModeOrder.length];
    this.shuffle = next === 'shuffle';
    this.repeat = next === 'one' ? 'one' : 'list';
    this.paintMode();
    updateConnLabel(PModeTitles[next]);
  },

  toggleRadio() {
    this.radio = !this.radio;
    this.paintMode();
    updateConnLabel(this.radio ? '队列播完会自动补充相似歌曲' : '电台续播已关闭');
  },

  cycleSpeed() {
    this.speedIdx = (this.speedIdx + 1) % this.speeds.length;
    this.audio.playbackRate = this.speeds[this.speedIdx];
    this.paintMode();
  },

  toggleMute() {
    this.audio.muted = !this.audio.muted;
    const b = $('#btn-vol');
    if (b) b.classList.toggle('on', this.audio.muted);
    updateConnLabel(this.audio.muted ? '已静音' : '已取消静音');
  },

  showTab(name, scroll) {
    $$('.now-tabs button').forEach((b) => b.classList.toggle('on', b.dataset.nowtab === name));
    $('#now-panel-lyric').classList.toggle('hidden', name !== 'lyric');
    $('#now-panel-queue').classList.toggle('hidden', name !== 'queue');
    if (scroll) $('#now-panel-queue').scrollIntoView({ block: 'nearest', behavior: 'smooth' });
  },

  renderQueue() {
    const n = this.queue.length;
    const c = $('#queue-count');
    if (c) c.textContent = n;
    const box = $('#queue-list');
    if (!box) return;
    box.innerHTML = n
      ? this.queue.map((t, i) => {
        const on = String(t.id) === String(this.current);
        return `<div class="queue-row ${on ? 'on' : ''}" data-qplay="${i}">
          <span class="qi">${on ? '<span class="bars"><i></i><i></i><i></i></span>' : i + 1}</span>
          <div class="qm"><b>${esc(t.title)}</b><span>${esc(t.artist)}</span></div>
          <span class="qplay">${on ? '播放中' : (t.dur || '')}</span>
        </div>`;
      }).join('')
      : '<div class="mine-empty">队列是空的。</div>';
  },

  refreshFav() {
    if (!this.track) return;
    const on = isFav(this.track);
    // 播放页大红心
    const nf = $('#now-fav');
    if (nf) nf.classList.toggle('on', on);
    // Dock 小红心：以前只刷新了播放页那颗，底部这颗点了没反应
    const mf = $('#mini-fav');
    if (mf) {
      mf.classList.toggle('on', on);
      mf.title = on ? '取消喜欢' : '喜欢';
    }
  },

  savePos(force) {
    if (!this.current) return;
    const now = Date.now();
    if (!force && now - this.lastSaveAt < 5000) return;
    this.lastSaveAt = now;
    const pos = Math.floor(this.audio.currentTime || 0);
    try {
      localStorage.setItem('gy.last', JSON.stringify({ id: this.current, pos, at: now }));
      // 整条队列一起存：只存当前曲的话，重启后就只剩一首，
      // 上一首/下一首全丢，断点续播等于没做。
      localStorage.setItem('gy.queueState', JSON.stringify({
        queue: this.queue.slice(0, 300),
        current: this.current,
        pos,
        name: this.queueName,
        at: now,
      }));
    } catch (e) { /* 隐私模式写不进去，忽略 */ }
  },

  /** 刷新页面后把上次那首放回播放条，进度也对上——但不自动播放。 */
  restore() {
    if (this.current) return false;
    let saved = null;
    let state = null;
    try { saved = JSON.parse(localStorage.getItem('gy.last') || 'null'); } catch (e) { saved = null; }
    try { state = JSON.parse(localStorage.getItem('gy.queueState') || 'null'); } catch (e) { state = null; }
    const base = GY.getBase();
    const token = GY.store.get(GY.KEY.token);
    if (!base || !token) return false;

    let t = null;
    if (state && Array.isArray(state.queue) && state.queue.length) {
      const hit = state.queue.find((x) => String(x.id) === String(state.current));
      t = hit || state.queue[0];
      this.queue = state.queue;
      this.queueName = state.name || queueLabel(this.queue);
      saved = { id: t.id, pos: state.pos || 0 };
    } else {
      if (!saved || !saved.id) return false;
      t = findTrack(saved.id);
      if (!t) return false;
      this.queue = poolOf(t);
      this.queueName = queueLabel(this.queue);
    }

    this.track = t;
    this.current = t.id;
    this.audio.src = streamUrlOf(t, base, token);
    this.audio.addEventListener('loadedmetadata', () => {
      const d = this.audio.duration || 0;
      if (saved.pos > 3 && (!d || saved.pos < d - 5)) this.audio.currentTime = saved.pos;
      this.sync();
    }, { once: true });
    this.updateNow();
    this.renderQueue();
    this.sync();
    this.ensureCover(t);
    updateConnLabel(`上次听到 · ${t.title}`);
    return true;
  },
};

/* ---------------- 睡眠定时 ---------------- */

/**
 * 到点自动暂停。两种模式：
 *   minutes —— 固定分钟数，适合"听着睡着"；
 *   track   —— 播完当前这首就停，适合"听完这首就睡"。
 * 只影响播放，不影响收藏与播放记录，也不清空队列。
 */
const SleepTimer = {
  mode: null,
  endAt: 0,
  timer: null,

  init() {
    const btn = $('#btn-sleep');
    if (btn) btn.addEventListener('click', () => this.open());
    const grid = $('#sleep-grid');
    if (grid) {
      grid.addEventListener('click', (e) => {
        const b = e.target.closest('[data-sleep]');
        if (b) this.pick(b.dataset.sleep);
      });
    }
    const modal = $('#sleep-modal');
    if (modal) modal.addEventListener('click', (e) => { if (e.target === modal) this.close(); });
    if (this.mode === 'minutes') this.armTick();
    this.paint();
  },

  open() {
    const modal = $('#sleep-modal');
    if (modal) modal.classList.remove('hidden');
    this.paintNote();
  },

  close() {
    const modal = $('#sleep-modal');
    if (modal) modal.classList.add('hidden');
  },

  pick(v) {
    if (v === 'off') {
      this.clear();
      updateConnLabel('睡眠定时已关闭');
      this.close();
      return;
    }
    if (v === 'track') {
      this.clear();
      this.mode = 'track';
      this.paint();
      updateConnLabel('睡眠定时：播完当前这首暂停');
      this.close();
      return;
    }
    const mins = Number(v) || 0;
    if (mins <= 0) return;
    this.clear();
    this.mode = 'minutes';
    this.endAt = Date.now() + mins * 60000;
    this.armTick();
    this.paint();
    updateConnLabel(`睡眠定时：${mins} 分钟后暂停`);
    this.close();
  },

  armTick() {
    this.timer = setInterval(() => this.tick(), 1000);
  },

  tick() {
    if (this.mode !== 'minutes') return;
    if (this.endAt - Date.now() <= 0) {
      this.finish('睡眠定时到点，已暂停');
      return;
    }
    this.paint();
  },

  finish(msg) {
    if (Player.audio) Player.audio.pause();
    this.clear();
    updateConnLabel(msg);
  },

  clear() {
    this.mode = null;
    this.endAt = 0;
    if (this.timer) clearInterval(this.timer);
    this.timer = null;
    this.paint();
  },

  paint() {
    const btn = $('#btn-sleep');
    const lbl = $('#sleep-label');
    if (!btn || !lbl) return;
    if (this.mode === 'minutes') {
      const s = Math.max(0, Math.ceil((this.endAt - Date.now()) / 1000));
      lbl.textContent = s >= 60 ? `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}` : `${s}s`;
      btn.classList.add('on');
    } else if (this.mode === 'track') {
      lbl.textContent = '本曲';
      btn.classList.add('on');
    } else {
      lbl.textContent = '定时';
      btn.classList.remove('on');
    }
  },

  paintNote() {
    const note = $('#sleep-note');
    if (!note) return;
    if (this.mode === 'minutes') {
      note.textContent = `还有约 ${Math.ceil(Math.max(0, this.endAt - Date.now()) / 60000)} 分钟暂停。再选一次可以改时长。`;
    } else if (this.mode === 'track') {
      note.textContent = '当前这首播完就会暂停，不会再自动接歌。';
    } else {
      note.textContent = '到点自动暂停，不清空队列，也不丢播放位置。';
    }
  },
};

/* ---------------- 每日推荐：换一批 ---------------- */

let dailyRefreshSeq = 0;

async function refreshDaily() {
  const btn = $('#daily-refresh');
  if (!btn || btn.classList.contains('busy')) return;
  btn.classList.add('busy');
  btn.textContent = '换…';
  try {
    const r = await GY.request(`/api/v1/recommend/daily?limit=30&refresh=${++dailyRefreshSeq}`);
    Library.daily = (r.items || []).map(normTrack);
    Library.dailyDate = r.date || Library.dailyDate;
    Library.basedOn = r.basedOn || Library.basedOn;
    renderHome();
    updateConnLabel(`已换一批：${Library.daily.length} 首`);
  } catch (e) {
    updateConnLabel('换一批失败：' + e.message);
  } finally {
    btn.classList.remove('busy');
    btn.textContent = '换一批';
  }
}

/** 在曲库、推荐、历史、收藏、搜索、歌单、队列里找这首歌——列表来源不止一处。 */
function findTrack(id) {
  const all = [
    ...TRACKS, ...Library.daily, ...Library.favorites, ...Library.history,
    ...Search.items, ...Collection.items, ...Playlists.curItems, ...Stats.tracks,
    ...Player.queue,
  ];
  return all.find((t) => String(t.id) === String(id));
}

/** 当前这首歌属于哪个列表：下一首要按用户眼前的顺序走，而不是全库顺序。 */
function poolOf(t) {
  const pools = [Playlists.curItems, Collection.items, Search.items, Stats.tracks,
    Library.daily, Library.favorites, Library.history, TRACKS];
  for (const p of pools) {
    if (p && p.some((x) => String(x.id) === String(t.id))) return p;
  }
  return TRACKS;
}

/** 点击发生时所在的列表：决定队列顺序与播放页顶部那行来源。 */
function queueFor(el) {
  const screen = el.closest('.screen');
  if (!screen) return null;
  switch (screen.id) {
    case 's-mine':
      return { fav: Library.favorites, history: Library.history, daily: Library.daily }[mineTab] || [];
    case 's-search': return Search.items;
    case 's-collection': return Collection.items;
    case 's-playlists': return Playlists.curItems;
    case 's-stats': return Stats.tracks;
    case 's-home': return TRACKS;
    default: return null;
  }
}

/** 队列对应的来源名称；用引用比较，能把"同一批歌"和"同样的歌"分开。 */
function queueLabel(q) {
  if (q === Playlists.curItems) return '歌单 · ' + (Playlists.cur?.name || '');
  if (q === Collection.items) return Collection.kind + ' · ' + Collection.title;
  if (q === Search.items) return '搜索结果';
  if (q === Stats.tracks) return '热门榜单';
  if (q === Library.daily) return '每日推荐';
  if (q === Library.favorites) return '我喜欢的音乐';
  if (q === Library.history) return '最近播放';
  return '曲库';
}

function fmtTime(sec) {
  sec = Number(sec) || 0;
  sec = Math.max(0, Math.floor(sec));
  const h = Math.floor(sec / 3600);
  const m = Math.floor((sec % 3600) / 60);
  const s = sec % 60;
  return h > 0
    ? `${h}:${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`
    : `${m}:${String(s).padStart(2, '0')}`;
}

function parseDur(label) {
  if (!label) return 0;
  const p = String(label).split(':').map(Number);
  if (p.some((n) => Number.isNaN(n))) return 0;
  return p.reduce((acc, n) => acc * 60 + n, 0);
}

/* ---------------- 连接 ---------------- */

let loginRequired = false;

const GYConnect = {
  /**
   * 打开登录窗。
   *
   * required=true 表示还没登录：这时候不给「取消」——关掉就是一个没有数据的空壳界面，
   * 用户会以为应用坏了。登录成功后才允许关闭。
   */
  open(required = false) {
    loginRequired = required;
    document.getElementById('conn-modal').classList.remove('hidden');
    document.getElementById('c-user').value = GY.store.get(GY.KEY.user, '');
    const title = document.querySelector('#conn-modal h3');
    if (title) title.textContent = required ? '登录 GY Music' : '连接服务器';
    const cancel = document.getElementById('c-cancel');
    if (cancel) cancel.style.display = required ? 'none' : '';
    const ok = document.getElementById('c-ok');
    if (ok) ok.textContent = required ? '登录' : '连接';
    const msg = document.getElementById('c-msg');
    if (msg) msg.textContent = required ? '请输入账号密码' : '';
    setTimeout(() => document.getElementById('c-user').focus(), 60);
  },
  close() {
    if (loginRequired) return;
    document.getElementById('conn-modal').classList.add('hidden');
  },
  async submit() {
    // 地址内置且不展示，连接弹窗只问账号密码
    const base = GY.getBase() || GY.DEFAULT_SERVER;
    const user = document.getElementById('c-user').value.trim();
    const pass = document.getElementById('c-pass').value;
    const msg = document.getElementById('c-msg');
    msg.textContent = '连接中…';

    GY.setCandidates([base]);
    const hit = await GY.pickServer([base], 3000);
    if (!hit) { msg.textContent = '连不上，检查地址和端口'; return; }

    GY.setBase(base);
    GY.store.set('gy.lastBase', base);
    try {
      await GY.login(user, pass);
      loginRequired = false;
      msg.textContent = `已连接 · ${hit.ms}ms`;
      this.close();
      updateConnLabel(`已连接 · ${hit.ms}ms`);
      // 每次登录都清掉本账号的旧界面快照，强制从服务端全量拉取，
      // 避免把手机端刚收藏/建歌单之前的那份本地旧数据显示出来。
      // 快照现在按账号隔离（Snap.PREFIX 动态），清的只是当前账号，不误伤别的账号。
      Snap.clear();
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

/** 冷启动没连上：本地快照先顶上，每分钟静默探一次，连上就停。 */
let reconnectTimer = null;
function scheduleReconnect() {
  if (reconnectTimer) return;
  reconnectTimer = setInterval(async () => {
    const base = GY.getBase() || GY.DEFAULT_SERVER;
    const hit = await GY.probe(base, 3000);
    if (hit) {
      clearInterval(reconnectTimer);
      reconnectTimer = null;
      setOffline(false);
      await bootstrap();
    }
  }, 60000);
}

async function bootstrap() {
  const base = GY.getBase();
  if (!base) { updateConnLabel('未连接'); return; }
  if (!GY.store.get(GY.KEY.token)) { updateConnLabel('未登录'); return; }

  // 普通用户默认只能在线听歌。先问一次权限，避免曲库接口一串 403 把页面刷成红色，
  // 也避免把上次（可能是管理员）留下的曲库快照显示出来。
  const access = await GY.request('/api/v1/system/library-access').catch(() => null);
  Library.locked = access ? !access.canReadLibrary : false;
  if (Library.locked) {
    // 联网成功：先把断网期间攒下的写操作补传
    await GY.flushPending();
    setTracks([]);
    Snap.put('tracks', { items: [] });
    // 在线模式也要拉收藏/最近播放/推荐：在线收藏和在线播放记录不依赖本地曲库，
    // 以前这里直接 return 跳过 loadLibrary，导致普通用户永远看不到别的端同步来的喜欢。
    await loadLibrary();
    Player.restore();
    Guess.load(false);
    HotRank.load(false);
    updateConnLabel('已连接 · 在线模式');
    GYUpdate.afterConnect();
    return;
  }

  // 先把上次的曲库快照铺上：断网时至少列表不是空的
  const snapTracks = Snap.get('tracks');
  if (snapTracks && Array.isArray(snapTracks.items) && snapTracks.items.length) {
    setTracks(snapTracks.items);
  }

  try {
    // 联网成功：先补传断网期间攒下的写操作，再拉最新数据，
    // 这样 loadLibrary 拿到的就是补传后的收藏/历史状态。
    await GY.flushPending();
    // 服务端单页最多 500 条，默认 100。老代码只请求一次 200 条，
    // 曲库超过 200 首时后面的永远看不到，这里翻页拉全。
    const items = [];
    let offset = 0;
    for (;;) {
      const r = await GY.request(`/api/v1/library/tracks?limit=300&offset=${offset}`);
      const batch = (r.items || []).map((t) => ({ ...t, id: t.id ?? t.ID }));
      items.push(...batch);
      const total = r.total ?? items.length;
      offset += batch.length;
      if (!batch.length || batch.length < 300 || items.length >= total) break;
    }
    setTracks(items);
    Snap.put('tracks', { items });
    await loadLibrary();
    Stats.load();
    Guess.load(false);
    HotRank.load(false);
    Snap.paintStats();
    Player.restore();
    updateConnLabel(`已连接 · ${items.length} 首`);
    GYUpdate.afterConnect();
  } catch (e) {
    // 断网不是"打不开"：曲库、榜单、猜你想听都有快照，界面照常
    setOffline(true);
    updateConnLabel('离线 · 使用快照');
    Player.restore();
    Guess.load(false);
    HotRank.load(false);
    Snap.paintStats();
    scheduleReconnect();
    console.warn(e);
  }
}

/* ---------------- 收藏 / 历史 / 推荐 ---------------- */

async function loadLibrary() {
  const [daily, favs, ids, hist, onlineFavs] = await Promise.allSettled([
    cachedGet('/api/v1/recommend/daily?limit=30', 'daily'),
    cachedGet('/api/v1/favorites?limit=500', 'favorites'),
    cachedGet('/api/v1/favorites/ids', 'favids'),
    cachedGet('/api/v1/history?limit=60', 'history'),
    // 在线收藏独立于本地曲库：普通用户（libraryLocked）本地收藏为空，
    // 但手机/鸿蒙端收藏的在线歌都在这里。以前电脑端没拉它，才导致「喜欢」
    // 和别的端对不上。这里和鸿蒙/安卓一样，把两份合起来显示。
    cachedGet('/api/v1/favorites/online?limit=500', 'onlinefavs'),
  ]);

  if (daily.status === 'fulfilled') {
    Library.daily = (daily.value.items || []).map(normTrack);
    Library.dailyDate = daily.value.date || '';
    Library.basedOn = daily.value.basedOn || { favorites: 0, history: 0 };
  }
  if (favs.status === 'fulfilled') {
    Library.favorites = (favs.value.items || []).map(normTrack);
  }
  if (ids.status === 'fulfilled') {
    Library.favIds = new Set((ids.value.ids || []).map(Number));
  }
  if (hist.status === 'fulfilled') {
    Library.history = (hist.value.items || []).map(normTrack);
  }

  // 合并在线收藏 + 本地收藏，按收藏时间统一倒序排（与鸿蒙/安卓一致）：
  // 以前是「在线整段 + 本地整段」拼接，刚收藏的本地歌掉到本地段、不在全局最前。
  // 服务端两套接口都回了时间（在线 createdAt / 本地 favoritedAt），这里统一按它排序，
  // 无论在线还是本地，最新收藏的就是第 1 首。用 track id 去重。
  const mergedFavs = Library.favorites.slice();
  if (onlineFavs.status === 'fulfilled') {
    Library.onlineFavKeys = new Set(
      (onlineFavs.value.items || []).map((s) => String(s.source || '') + ':' + String(s.songId ?? s.id ?? '')),
    );
    for (const s of (onlineFavs.value.items || [])) {
      const t = onlineTrackOf(s);
      if (!mergedFavs.some((x) => String(x.id) === String(t.id))) mergedFavs.push(t);
    }
  }
  Library.favorites = sortFavoritesByTime(mergedFavs);

  renderHome();
  renderMine();
  if (Player.track) Player.refreshFav();
}

/** 在线歌入库：提交给服务器下载，成功后它就成了真正的曲库成员。 */
async function downloadOnline(s, btn) {
  if (btn) { btn.disabled = true; btn.textContent = '…'; }
  try {
    await GY.request('/api/v1/plugins/sqmusic/download', {
      method: 'POST',
      body: JSON.stringify({
        source: s.source, id: String(s.id), title: s.title, artist: s.artist,
        album: s.album || '', quality: s.quality || '', qualities: [], pref: '',
      }),
    });
    updateConnLabel(`已提交入库：${s.title}`);
    if (btn) { btn.textContent = '✓'; }
  } catch (e) {
    updateConnLabel('入库失败：' + e.message);
    if (btn) { btn.disabled = false; btn.textContent = '＋'; }
  }
}

/** 收藏：本地立即生效、入离线队列，联网后自动补传（断网也能收藏）。
 *  接受数字 id 或整首 track（播放页红心传的是 track）。
 *  在线歌走 /favorites/online，本地歌走 /favorites/{id}，与鸿蒙/安卓一致。 */
async function toggleFav(arg) {
  // 播放页直接把当前 track 传进来；列表里传的是 data-fav 的数字 id
  const direct = arg && typeof arg === 'object' ? arg : null;
  const id = direct ? Number(direct.id) : Number(arg);
  const target = direct || findTrack(id);
  if (!target) return;

  // —— 在线歌：用 source + songId 收藏，和手机/鸿蒙端写同一张表 ——
  if (target.onlineId) {
    const source = String(target.onlineSource || '');
    const sid = String(target.onlineId);
    const key = source + ':' + sid;
    const on = !Library.onlineFavKeys.has(key);
    const body = JSON.stringify({
      source, songId: sid,
      title: target.title || '未知曲目', artist: target.artist || '',
      album: target.album || '', cover: target.coverUrl || '',
      durationMs: target.durationMs || 0, quality: target.onlineQuality || '',
    });
    // 先入队落本地再改界面；移除是独立接口，用 POST
    await GY.write(`favon:${key}`, on ? '/api/v1/favorites/online' : '/api/v1/favorites/online/remove', {
      method: 'POST', body,
    });
    if (on) {
      Library.onlineFavKeys.add(key);
      if (!Library.favorites.some((x) => String(x.id) === String(id))) {
        Library.favorites.unshift({ ...target, favoritedAt: new Date().toISOString() });
      }
    } else {
      Library.onlineFavKeys.delete(key);
      Library.favorites = Library.favorites.filter((x) => String(x.id) !== String(id));
    }
    renderHome();
    renderMine();
    Player.refreshFav();
    updateConnLabel(on ? '已加入喜欢' : '已取消喜欢');
    return;
  }

  // —— 本地曲库歌 ——
  const on = !Library.favIds.has(id);
  await GY.write(`fav:${id}`, `/api/v1/favorites/${id}`, { method: on ? 'PUT' : 'DELETE' });

  if (on) {
    Library.favIds.add(id);
    const t = findTrack(id);
    if (t && !Library.favorites.some((x) => x.id === id)) {
      Library.favorites.unshift({ ...t, favoritedAt: new Date().toISOString() });
    }
  } else {
    Library.favIds.delete(id);
    Library.favorites = Library.favorites.filter((x) => x.id !== id);
  }

  renderHome();
  renderMine();
  Player.refreshFav();
  updateConnLabel(on ? '已加入喜欢' : '已取消喜欢');
}

/* ---------------- 桌面应用：宽屏布局，隐藏原型工具条 ---------------- */
// Windows 端产品形态就是桌面宽屏，默认直接进桌面布局。
// 以前靠 __TAURI_INTERNALS__ / tauri.localhost 判断，一旦注入时机或地址变化就会落空，
// 掉回原型页里的手机预览（居中手机框 + 手机/桌面切换条），看起来像换成了安卓海报 UI。
// 需要看手机原型时加 ?preview=1 手动切回预览模式。
const IS_PREVIEW = /[?&]preview=1\b/.test(location.search);
if (IS_PREVIEW) {
  document.body.classList.remove('app-window');
  setDevice('phone');
} else {
  document.body.classList.add('app-window');
  setDevice('desktop');
  go('home');
}

Player.init();
SleepTimer.init();
setLyricOffset(lyricOffset);
Snap.paintStats();
{
  const r = $('#daily-refresh');
  if (r) r.addEventListener('click', refreshDaily);
  const minus = $('#lyr-minus');
  const plus = $('#lyr-plus');
  if (minus) minus.addEventListener('click', () => setLyricOffset(lyricOffset - 0.5));
  if (plus) plus.addEventListener('click', () => setLyricOffset(lyricOffset + 0.5));
  Search.paintHistory();
}
document.getElementById('c-pass').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') GYConnect.submit();
});

/* 搜索：输入即搜，300ms 防抖；回车立即搜。 */
const searchInput = document.getElementById('search-input');
if (searchInput) {
  let timer = null;
  const kick = (immediate) => {
    const q = searchInput.value;
    document.getElementById('search-clear').classList.toggle('hidden', !q);
    clearTimeout(timer);
    if (!q.trim()) { Search.run(''); return; }
    timer = setTimeout(() => Search.run(q, immediate), immediate ? 0 : 300);
  };
  searchInput.addEventListener('input', () => kick(false));
  searchInput.addEventListener('keydown', (e) => { if (e.key === 'Enter') kick(true); });
  document.getElementById('search-clear').addEventListener('click', () => {
    searchInput.value = '';
    kick(true);
    searchInput.focus();
  });
}
document.getElementById('col-back').addEventListener('click', () => Collection.back());
const tpSearch = document.getElementById('tp-search');
if (tpSearch) {
  tpSearch.addEventListener('input', () => Playlists.renderTrackPicker(tpSearch.value));
}

/**
 * 地址栏带 ?base=&user=&pass= 时自动连接。
 * 换设备/开无痕窗口时不用再手填一遍；不带参数就还是手动连接。
 */
async function maybeAutoConnect() {
  const p = new URLSearchParams(location.search);
  const base = p.get('base');
  if (!base) return false;
  GY.setCandidates([base]);
  GY.setBase(base);
  try {
    await GY.login(p.get('user') || 'admin', p.get('pass') || '');
    return true;
  } catch (e) {
    console.warn('自动连接失败', e);
    return false;
  }
}

/**
 * 退出登录：清掉令牌、账号、显示名与本地记住的密码，然后整页重载。
 *
 * 不在这里逐块清界面状态——曲库快照、队列、收藏高亮都是跟着上个账号的，
 * 一个个还原容易漏；重载之后没有令牌，登录窗会自己弹出来。
 */
const GYLogout = {
  run() {
    let ok = true;
    try {
      ok = window.confirm('退出登录后需要重新输入账号密码，确定退出？');
    } catch { ok = true; }
    if (!ok) return;
    ['gy.token', 'gy.user', 'gy.displayName', 'gy.role', 'gy.pw'].forEach((k) => GY.store.del(k));
    location.reload();
  },
};

(async () => {
  await maybeAutoConnect();
  // 版本号先落地：设置页、更新检查都要用，晚一步就会先显示旧常量
  GY_VERSION = await resolveVersion();
  GYUpdate.renderBasics();
  GYUpdate.loadServerVersion();

  // 没有令牌 = 还没登录：直接把登录窗摆上，别让人对着一个空壳界面
  if (!GY.store.get(GY.KEY.token)) {
    GYConnect.open(true);
    updateConnLabel('未登录');
    return;
  }
  await bootstrap();
  const params = new URLSearchParams(location.search);
  const nav = params.get('nav');
  if (nav) go(nav, params.get('tab') || '');
  // 支持 ?nav=search&q=关键词：分享一条搜索结果，也方便排障
  if (nav === 'search' && params.get('q')) {
    const el = document.getElementById('search-input');
    if (el) { el.value = params.get('q'); Search.run(params.get('q')); }
  }
  if (nav === 'playlists' && params.get('pl')) Playlists.open(params.get('pl'));
})();


/* ---------------- 歌词 ---------------- */

/**
 * 把 LRC 文本切成播放器要的 { t, cls, timeMs }。
 * 带时间轴的行按时间升序；没有时间轴的纯文本行 timeMs=-1 排在最前，
 * 免得 syncLyric 的线性扫描被它们截断高亮。
 */
function parseLrcText(text) {
  const out = [];
  const re = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]/g;
  for (const raw of String(text || '').split(/\r?\n/)) {
    re.lastIndex = 0;
    const stamps = [];
    let m;
    while ((m = re.exec(raw)) !== null) {
      const frac = m[3] ? Number((m[3] + '00').slice(0, 3)) : 0;
      stamps.push(Number(m[1]) * 60000 + Number(m[2]) * 1000 + frac);
    }
    const body = raw.replace(/\[[^\]]*\]/g, '').trim();
    if (!body) continue;
    if (!stamps.length) {
      out.push({ t: body, cls: '', timeMs: -1 });
      continue;
    }
    for (const ms of stamps) out.push({ t: body, cls: '', timeMs: ms });
  }
  out.sort((a, b) => (a.timeMs < 0 ? -1 : a.timeMs) - (b.timeMs < 0 ? -1 : b.timeMs));
  return out;
}

/**
 * 公共歌词库兜底（lrclib.net：免费、无需 key、CORS 开放）。
 *
 * 服务端 /api/v1/lyrics/{id} 在本地无词时会拿音源补一次，但音源没配好、
 * 或那首歌音源确实没词时仍然是空的。这里按「歌名 + 歌手」直接问公共库：
 * 先打精确接口，查不到再用搜索接口，多条时挑时长最接近的，避开现场版/翻唱。
 */
async function fetchWebLyrics(t) {
  const title = (t.title || '').trim();
  const artist = (t.artist || '').trim();
  if (!title) return null;

  const dur = Math.round((t.durationMs || 0) / 1000);
  const exact = new URLSearchParams({ track_name: title, artist_name: artist });
  if (t.album) exact.set('album_name', t.album);
  if (dur > 0) exact.set('duration', String(dur));

  const urls = [`https://lrclib.net/api/get?${exact.toString()}`];
  if (artist) {
    urls.push(`https://lrclib.net/api/search?${new URLSearchParams({ q: title + ' ' + artist }).toString()}`);
  }

  const found = [];
  for (const url of urls) {
    const ctl = new AbortController();
    const timer = setTimeout(() => ctl.abort(), 7000);
    try {
      const r = await fetch(url, { signal: ctl.signal });
      if (!r.ok) continue;
      const d = await r.json();
      for (const it of (Array.isArray(d) ? d : [d])) {
        if (!it || it.instrumental) continue;
        const synced = it.syncedLyrics || '';
        const plain = it.plainLyrics || '';
        const lines = synced
          ? parseLrcText(synced)
          : plain
            ? plain.split(/\r?\n/).map((s) => s.trim()).filter(Boolean)
              .map((s) => ({ t: s, cls: '', timeMs: -1 }))
            : [];
        if (lines.length) found.push({ lines, dur: Number(it.duration) || 0 });
      }
    } catch (e) {
      // 超时 / 域名不通：同一个站的搜索入口也大概率不通，直接收手别让用户干等
      break;
    } finally {
      clearTimeout(timer);
    }
    // 精确接口已经命中，不必再搜
    if (found.length) break;
  }

  if (!found.length) return null;
  if (dur > 0) {
    found.sort((a, b) => Math.abs(a.dur - dur) - Math.abs(b.dur - dur));
    // 时长差 5 秒内才认，否则可能张冠李戴
    if (Math.abs(found[0].dur - dur) <= 5) return found[0].lines;
  }
  return found[0].lines;
}

/** 歌词请求序号：快速切歌时丢掉迟到的旧结果，免得歌词串台。 */
let lyricReqSeq = 0;

/**
 * 歌词来源按顺序尝试：
 * 1) 服务端 /api/v1/lyrics/{id}：同目录 .lrc → 内嵌 → 服务端拿音源补；
 * 2) 本地曲库歌服务端也没词（或没连服务器）→ 公共歌词库 lrclib.net。
 * 全都拿不到才写一句提示，而不是留着上一首的歌词误导人。
 */
async function loadLyrics(track) {
  const seq = ++lyricReqSeq;
  const base = GY.getBase();
  const token = GY.store.get(GY.KEY.token);
  LYRICS.length = 0;

  // 兼容老的 loadLyrics(id) 调用
  const t = track && typeof track === 'object' ? track : { id: track };
  let hint = '';

  if (base && token) {
    const ctl = new AbortController();
    // 服务端在线补词最长 12 秒，等太久没必要：超时就让公共库接手，
    // 服务端那边用 WithoutCancel 继续查，查到会进缓存，下次秒回。
    const timer = setTimeout(() => ctl.abort(), 7000);
    try {
      // 在线歌没有本地 track id：/api/v1/lyrics/{id} 只认曲库数字 id，
      // 拿 "online-xxx" 去请求只会 400，最后就变成一句「没有歌词」。
      // 在线歌改走插件歌词接口，让服务端去上游取词（有缓存）。
      let url;
      if (t.onlineId) {
        const q = new URLSearchParams({
          source: t.onlineSource || '',
          id: String(t.onlineId),
          title: t.title || '',
          artist: t.artist || '',
        });
        url = `${base}/api/v1/plugins/sqmusic/lyric?${q.toString()}`;
      } else {
        url = `${base}/api/v1/lyrics/${t.id}`;
      }
      const res = await fetch(url, {
        headers: { Authorization: 'Bearer ' + token },
        signal: ctl.signal,
      });
      if (seq !== lyricReqSeq) return;
      if (res.ok) {
        const d = await res.json();
        (d.lines || []).forEach((l) => LYRICS.push({ t: l.text, cls: '', timeMs: l.timeMs }));
        // 服务端说清了卡在哪一步（音源没词 / 接口报错），留着做最后兜底提示
        if (!LYRICS.length) hint = d.hint || '';
      }
    } catch (e) {
      if (e && e.name !== 'AbortError') console.warn('歌词加载失败', e);
    } finally {
      clearTimeout(timer);
    }
  }

  // 本地曲库歌：服务端没词就上网找（在线歌已由音源插件负责）
  if (!LYRICS.length && !t.onlineId && (t.title || '').trim()) {
    const web = await fetchWebLyrics(t);
    if (seq !== lyricReqSeq) return;
    if (web) web.forEach((l) => LYRICS.push(l));
  }

  if (seq !== lyricReqSeq) return;
  if (!LYRICS.length) {
    LYRICS.push({ t: hint || '这首歌还没有歌词', cls: 'dim', timeMs: -1 });
  }
  renderLyrics();
}

/**
 * 歌词偏移：有些 .lrc 整体早/晚半秒，按碟调不了就用这个手动对一下。
 * 正值 = 歌词延后出现（拿播放时间减去偏移再比对）。
 */
function setLyricOffset(v) {
  lyricOffset = Math.max(-5, Math.min(5, Math.round(v * 10) / 10));
  try { localStorage.setItem('gy.lyrOffset', String(lyricOffset)); } catch (e) { /* 忽略 */ }
  const lbl = $('#lyr-offset');
  if (lbl) {
    lbl.textContent = `偏移 ${lyricOffset > 0 ? '+' : ''}${lyricOffset.toFixed(1)}s`;
    lbl.classList.toggle('on', lyricOffset !== 0);
  }
  if (Player.audio) syncLyric(Player.audio.currentTime || 0, true);
}

function syncLyric(sec, force = false) {
  if (!LYRICS.some((l) => l.timeMs >= 0)) return;
  const ms = (sec - lyricOffset) * 1000;
  let idx = 0;
  for (let i = 0; i < LYRICS.length; i++) {
    if (LYRICS[i].timeMs <= ms) idx = i;
    else break;
  }
  if (force || idx !== lyricIdx) setActiveLyric(idx);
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


/* ---------------- 版本与更新 ---------------- */

/**
 * 客户端版本号。
 *
 * 这里只是兜底常量：桌面端从 Tauri 的 CARGO_PKG_VERSION 取（跟安装包是同一份），
 * 网页端问服务器的 /api/v1/system/info。
 * 以前只有这一行写死的常量，改了 tauri.conf.json 它也不会跟着变，
 * 于是装了 0.10.5x 的包，设置页还写着 0.10.29。
 */
let GY_VERSION = '0.10.89';

/**
 * 是否运行在 Tauri 桌面壳里。
 *
 * 不能只看 window.__TAURI__：它受 withGlobalTauri 控制，而且 WebView2 里
 * 有时只有 __TAURI_INTERNALS__。认错了就会把桌面端当网页端——
 * 不拉 Release 清单、只信服务端，服务端镜像是旧版时永远回答「已是最新」。
 * 再看一眼主机名兜底：Tauri 的本地资源固定在 tauri.localhost。
 */
function isTauri() {
  if (window.__TAURI_INTERNALS__) return true;
  if (window.__TAURI__ && (window.__TAURI__.core || typeof window.__TAURI__.invoke === 'function')) return true;
  try {
    return location.hostname === 'tauri.localhost' || location.hostname === 'localhost.tauri';
  } catch { return false; }
}

/** 调 Tauri 命令，兼容 __TAURI__.core 与 __TAURI_INTERNALS__ 两种注入方式。 */
function tauriApi() {
  const t = (window.__TAURI__ && (window.__TAURI__.core || window.__TAURI__))
    || window.__TAURI_INTERNALS__;
  return (t && typeof t.invoke === 'function') ? t : null;
}
function tauriInvoke(cmd, args) {
  const t = tauriApi();
  return t ? t.invoke(cmd, args) : null;
}

/** 拿真实版本号：桌面端 → Tauri 内嵌版本；网页端 → 服务器系统信息；最后兜底常量。 */
async function resolveVersion() {
  if (isTauri()) {
    try {
      const p = tauriInvoke('app_version');
      if (p) {
        const v = await p;
        if (v) return normVer(v);
      }
    } catch {}
    // 桌面端拿不到 Tauri 版本时绝不能退回服务器版本：
    // 服务器还停在 0.10.80 时会把本机装的 0.10.x 显示成 0.10.80，误导排查。
    return GY_VERSION;
  }
  try {
    const base = (GY.getBase() || '').replace(/\/$/, '');
    if (base) {
      // 服务器慢的时候不能让登录窗跟着等，2.5 秒拿不到就先用常量顶上
      const ctrl = new AbortController();
      const timer = setTimeout(() => ctrl.abort(), 2500);
      try {
        const r = await fetch(base + '/api/v1/system/info', { cache: 'no-store', signal: ctrl.signal });
        if (r.ok) {
          const d = await r.json();
          if (d && d.version) return normVer(d.version);
        }
      } finally {
        clearTimeout(timer);
      }
    }
  } catch {}
  return GY_VERSION;
}

/**
 * 版本与更新。
 *
 * 网页端没有安装包可换，但用户同样需要知道"服务端出了新版没有"，
 * 以及自己这一版改了什么。桌面端（Tauri）复用这份 UI，所以这里做一次就够。
 */
/**
 * 首页问候与侧栏用户：显示 displayName，没有才退回账号名。
 * 账号名（admin 之类）是登录用的，摆在首屏像没做完。
 */
function renderUser() {
  const name = GY.store.get('gy.displayName', '') || GY.store.get(GY.KEY.user, '') || '—';
  const rail = $('#rail-user');
  if (rail) rail.textContent = name;
  const h = new Date().getHours();
  const helloWord = h < 6 ? '夜深了' : h < 12 ? '早上好' : h < 14 ? '中午好' : h < 18 ? '下午好' : '晚上好';
  // 留白版：问候语做衬线大标题，用户名退到眉题
  const greet = $('#greet-name');
  if (greet) greet.textContent = helloWord;
  const hello = $('#greet-hello');
  if (hello) hello.textContent = (name && name !== '—' ? name + ' · ' : '') + 'GY MUSIC · 曲库已就绪';
  const acc = $('#acc-user');
  if (acc) acc.textContent = name;
}

/** 版本号规整与比较：去掉前缀 v，按 主.次.修订 数字比。 */
function normVer(v) {
  return String(v || '').trim().replace(/^v/i, '');
}
function cmpVer(a, b) {
  const pa = normVer(a).split(/[.\-+]/).map((x) => parseInt(x, 10) || 0);
  const pb = normVer(b).split(/[.\-+]/).map((x) => parseInt(x, 10) || 0);
  for (let i = 0; i < 3; i++) {
    const d = (pa[i] || 0) - (pb[i] || 0);
    if (d) return d > 0 ? 1 : -1;
  }
  return 0;
}
function assetVersionOf(a) {
  const m = /(\d+\.\d+\.\d+)/.exec(String((a && (a.name || a.url)) || ''));
  return m ? m[1] : '';
}

/**
 * 直接读 GitHub Release 的 latest.json。
 *
 * 为什么客户端要绕过自己的服务器再查一遍：自建服务器的各端版本表
 * （platformLatest）写死在镜像里，服务器镜像没跟着升级时，它会一直回答
 * 「已是最新」，用户永远等不到新版本。桌面端从 Release 清单兜底，
 * 就算服务端还是旧版也能发现并下载新包。
 * 加速源带 CORS 且国内可达；GitHub 原站放最后兜底。
 */
const RELEASE_MANIFEST = 'https://github.com/1240882294/gy-music/releases/latest/download/latest.json';
const RELEASE_MIRRORS = ['https://gh-proxy.com/', 'https://ghfast.top/'];
// 加速源全挂时的直连兜底：jsDelivr 读仓库根目录的 latest.json（发版时同步），
// raw.githubusercontent 是 GitHub 原生 raw。两条都带 CORS。
const RELEASE_CDN = [
  'https://cdn.jsdelivr.net/gh/1240882294/gy-music@main/latest.json',
  'https://raw.githubusercontent.com/1240882294/gy-music/main/latest.json',
];

async function fetchReleaseManifest() {
  const urls = RELEASE_MIRRORS.map((m) => m + RELEASE_MANIFEST).concat(RELEASE_CDN, [RELEASE_MANIFEST]);
  return await new Promise((resolve) => {
    let left = urls.length;
    let settled = false;
    const done = (v) => {
      if (settled) return;
      settled = true;
      resolve(v);
    };
    urls.forEach(async (u) => {
      const ctrl = new AbortController();
      // 4 秒对国内链路偏紧，放宽到 6 秒；反正其它源先回来就立刻用
      const timer = setTimeout(() => ctrl.abort(), 6000);
      try {
        const r = await fetch(u, { cache: 'no-store', signal: ctrl.signal });
        if (r.ok) {
          const d = await r.json();
          if (d && d.version && Array.isArray(d.assets)) return done(d);
        }
      } catch {} finally {
        clearTimeout(timer);
        left -= 1;
        if (left <= 0) done(null);
      }
    });
  });
}

const GYUpdate = {
  info: null,
  history: [],
  showAll: false,
  open: false,
  latency: null,
  downloading: false,

  platform() {
    const ua = navigator.userAgent || '';
    if (/Android/i.test(ua)) return { platform: 'android', arch: 'universal' };
    if (/Macintosh|Mac OS X/i.test(ua)) return { platform: 'windows', arch: 'x64' };
    return { platform: 'windows', arch: 'x64' };
  },

  /** 改服务器地址：内置了默认值，但换自建服务器时得能改，不能让地址写死。 */
  editServer() {
    const cur = GY.getBase() || GY.DEFAULT_SERVER;
    const v = window.prompt('服务器地址（http:// 或 https:// 开头）', cur);
    if (v === null) return;
    const next = v.trim().replace(/\/+$/, '');
    if (!/^https?:\/\//i.test(next)) {
      alert('地址要以 http:// 或 https:// 开头');
      return;
    }
    GY.setBase(next);
    this.renderBasics();
    if (typeof updateConnLabel === 'function') updateConnLabel('已切换 · 重新连接中');
    // 换服务器等于换账号体系，旧 token 不再可信，回登录页重来
    GY.store.del(GY.KEY.token);
    setTimeout(() => location.reload(), 300);
  },

  renderBasics() {
    const v = document.getElementById('about-version');
    if (v) v.textContent = GY_VERSION;
    renderUser();
    renderConn(this.latency);
  },

  /** 重新探一次当前服务器：只测这一条，不再搞一屏候选地址。 */
  async reprobe() {
    const base = GY.getBase();
    const hint = document.getElementById('conn-lat');
    if (hint) hint.textContent = '探测中…';
    const r = await GY.probe(base);
    this.latency = r ? r.ms : null;
    renderConn(this.latency);
    if (r && typeof this.latency === 'number') updateConnLabel('已连接 · ' + this.latency + ' ms');
  },

  afterConnect() {
    this.renderBasics();
    this.loadServerVersion();
    this.loadChangelog();
    this.check(false);
    this.reprobe();
  },

  /** 单独展示服务端版本：方便区分「客户端旧」和「服务器旧」。 */
  async loadServerVersion() {
    const el = document.getElementById('about-server-version');
    if (!el) return;
    try {
      const base = (GY.getBase() || '').replace(/\/$/, '');
      if (!base) return;
      const r = await fetch(base + '/api/v1/system/info', { cache: 'no-store' });
      if (!r.ok) return;
      const d = await r.json();
      if (d && d.version) el.textContent = normVer(d.version);
    } catch {}
  },

  async loadChangelog() {
    const box = document.getElementById('changelog');
    if (!box) return;
    const toggle = document.getElementById('cg-sec-toggle');

    // 整块默认收起：设置页本来就长，58 条日志铺开要把「账号」「播放」全挤到看不见
    box.classList.toggle('hidden', !this.open);
    if (toggle) toggle.textContent = this.open ? '收起' : '展开';

    if (!this.open) {
      // 收起时也把条数拿到，标题上显示「58 条」，用户知道里面有多少
      if (this.history.length) {
        const n = document.getElementById('changelog-count');
        if (n) n.textContent = `${this.history.length} 条`;
        return;
      }
    }

    try {
      const d = await GY.request('/api/v1/system/changelog');
      this.history = d.history || [];
      const n = document.getElementById('changelog-count');
      if (n) n.textContent = this.history.length ? `${this.history.length} 条` : '';
      if (!this.open) return;
      if (!this.history.length) {
        box.innerHTML = '<p class="dim small" style="padding:8px 2px">暂无更新记录</p>';
        return;
      }
      // 展开后每条也只露标题，点一下才看这一版改了什么
      const list = this.showAll ? this.history : this.history.slice(0, 5);
      box.innerHTML = list.map((h, i) => `
        <div class="cg-item" data-cg="${i}">
          <div class="cg-head">
            <span class="cg-ver">v${esc(h.version)}</span>
            <span class="cg-title">${esc(h.title || '')}</span>
            <span class="cg-toggle dim">展开</span>
          </div>
          <ul class="cg-notes hidden">
            ${(h.notes || []).map((x) => `<li>${esc(x)}</li>`).join('')}
          </ul>
        </div>`).join('') + (this.history.length > list.length
          ? `<button class="ghost-btn" id="cg-more" style="width:100%;margin-top:8px">查看全部 ${this.history.length} 个版本</button>`
          : (this.showAll && this.history.length > 5
            ? '<button class="ghost-btn" id="cg-more" style="width:100%;margin-top:8px">收起</button>'
            : ''));
      const more = document.getElementById('cg-more');
      if (more) {
        more.onclick = () => {
          this.showAll = !this.showAll;
          this.loadChangelog();
        };
      }
      box.classList.remove('hidden');
    } catch (e) {
      box.innerHTML = '<p class="dim small" style="padding:8px 2px">更新记录加载失败</p>';
    }
  },

  toggle(index) {
    const item = document.querySelector(`.cg-item[data-cg="${index}"]`);
    if (!item) return;
    const ul = item.querySelector('.cg-notes');
    const t = item.querySelector('.cg-toggle');
    if (!ul) return;
    ul.classList.toggle('hidden');
    if (t) t.textContent = ul.classList.contains('hidden') ? '展开' : '收起';
  },

  async check(manual = false) {
    const hint = document.getElementById('update-hint');
    if (manual && hint) hint.textContent = '检查中…';
    try {
      const p = this.platform();
      const cur = normVer(GY_VERSION);
      // 两路同时查：自己的服务器 + GitHub Release 清单。
      // 服务器可能还是旧镜像（版本表写死在镜像里），两边都没发现新版才算最新。
      let serverErr = null;
      const desktop = isTauri();
      const [srv, manifest] = await Promise.all([
        GY.request(`/api/v1/system/update/check?current=${encodeURIComponent(cur)}&platform=${p.platform}`)
          .catch((e) => { serverErr = e; return null; }),
        // 只有桌面安装版才直连 Release 清单兜底；网页端仍以服务端判断为准，
        // 免得把别端刚打的包（清单里带着全局版本号）误报给浏览器用户。
        desktop ? fetchReleaseManifest() : Promise.resolve(null),
      ]);
      console.info('[update]', { cur, platform: p.platform, desktop, srv, manifest: manifest && manifest.version, serverErr: serverErr && serverErr.message });

      let directInfo = null;
      if (manifest) {
        const a = (manifest.assets || []).find((x) => x.platform === p.platform);
        if (a && a.url) {
          const dv = assetVersionOf(a) || normVer(manifest.version);
          if (dv && cmpVer(dv, cur) > 0) {
            directInfo = {
              hasUpdate: true,
              latest: dv,
              current: cur,
              notes: manifest.notes || '',
              releasedAt: manifest.releasedAt || '',
              assets: (manifest.assets || []).filter((x) => x.platform === p.platform),
              sources: RELEASE_MIRRORS.slice(),
              direct: true,
            };
          }
        }
      }

      if (!srv && !manifest) throw serverErr || new Error('网络错误');
      let d = srv || { current: cur, hasUpdate: false };
      if (directInfo && (!d.hasUpdate || cmpVer(directInfo.latest, d.latest) > 0)) {
        d = directInfo;
      }
      this.info = d;
      const card = document.getElementById('update-card');
      const badge = document.getElementById('btn-settings');
      if (d.hasUpdate) {
        if (card) card.classList.remove('hidden');
        const a = (d.assets || []).find((x) => x.platform === p.platform) || (d.assets || [])[0];
        const title = document.getElementById('update-title');
        if (title) title.textContent = `发现新版本 ${d.latest}`;
        const size = document.getElementById('update-size');
        if (size) size.textContent = a && a.size ? `${(a.size / 1048576).toFixed(1)} MB` : '';
        const notes = document.getElementById('update-notes');
        if (notes) notes.textContent = d.notes || '点下方按钮下载安装包，数据不受影响。';
        if (badge) badge.classList.add('has-dot');
        if (hint) hint.textContent = `有新版本 ${d.latest}`;
      } else {
        if (card) card.classList.add('hidden');
        if (badge) badge.classList.remove('has-dot');
        // 把当前版本写进提示里：用户一眼能看出「已是最新」是拿哪一版比出来的，
        // 不会再出现「装完新版却以为还在旧版」的困惑。
        if (hint) hint.textContent = d.error ? '检查失败'
          : (serverErr ? `已是最新（${cur}，服务器较旧）` : `已是最新（${cur}）`);
      }
    } catch (e) {
      // 失败原因写出来：没登录、服务端连不上、清单拉不到，处理方式完全不同
      const why = (e && e.message) ? e.message : '网络错误';
      if (hint) hint.textContent = manual ? '检查失败：' + why : '›';
    }
  },

  async download() {
    if (this.downloading) return;
    const p = this.platform();
    const a = (this.info && this.info.assets || []).find((x) => x.platform === p.platform)
      || (this.info && this.info.assets || [])[0];
    if (!a) return;

    const hint = document.getElementById('update-hint');
    const btn = document.getElementById('btn-update-download');
    this.downloading = true;
    if (btn) { btn.disabled = true; btn.textContent = '下载中 0%'; }
    if (hint) hint.textContent = '下载中…';

    const paint = (got, total) => {
      const pct = total ? Math.min(100, Math.round((got / total) * 100)) : 0;
      if (btn) btn.textContent = `下载中 ${pct}%`;
      if (hint) hint.textContent = `下载中 ${pct}%`;
    };

    try {
      const base = GY.getBase();
      const token = GY.store.get(GY.KEY.token);
      const q = `platform=${encodeURIComponent(a.platform)}&arch=${encodeURIComponent(a.arch || '')}`;

      // 三条路：自己的服务器代理 → 加速源 → GitHub 原站。
      // 服务端 dist 里通常只有 APK，Windows 包要靠服务端实时去 GitHub 拉，
      // 国内网络常常拉不动；而 GitHub 原站本身也连不上。所以把服务端下发的
      // 加速源（ghfast.top / gh-proxy.com）一并纳入竞速，国内至少有一条能下。
      // 先各测一个字节，挑先回来的那条分片并发下；探测必须带超时，否则
      // Promise.all 会被一个卡死的源拖到永远不返回，界面停在"下载中"。
      const cands = [];
      // 走直连清单发现的新版时不能再问服务器代理：旧服务器的下载接口按它自己的
      // 版本表发的是旧包，下下来校验对不上。直接用加速源 / GitHub 地址。
      if (base && !(this.info && this.info.direct)) {
        cands.push({ url: `${base}/api/v1/system/update/download?${q}`,
          headers: token ? { Authorization: 'Bearer ' + token } : {} });
      }
      const mirrors = (this.info && this.info.sources) || [];
      for (const p of mirrors) {
        if (a.url) {
          cands.push({ url: String(p).replace(/\/+$/, '') + '/' + String(a.url).replace(/^https?:\/\//i, ''), headers: {} });
        }
      }
      if (a.url) cands.push({ url: a.url, headers: {} });

      const tested = await Promise.all(cands.map(async (c) => {
        const ctrl = new AbortController();
        const timer = setTimeout(() => ctrl.abort(), 3000);
        try {
          const t0 = performance.now();
          const r = await fetch(c.url, {
            headers: { ...c.headers, Range: 'bytes=0-0' }, cache: 'no-store',
            signal: ctrl.signal,
          });
          if (!r.ok && r.status !== 206) return null;
          return { ...c, ms: performance.now() - t0 };
        } catch { return null; }
        finally { clearTimeout(timer); }
      }));
      const ok = tested.filter(Boolean).sort((x, y) => x.ms - y.ms);
      const order = ok.length ? ok : cands;

      let blob = null;
      let lastErr = null;
      for (const c of order) {
        try {
          const b = await GY.downloadChunked(c.url, {
            size: a.size, concurrency: 8, headers: c.headers,
            onProgress: (got, total) => paint(got, total || a.size),
          });
          // 校验放在每个候选源里面：某个源发回旧包/错包时丢掉它换下一个源，
          // 而不是整个更新直接失败。
          if (a.sha256) {
            const got = await GY.sha256Hex(b);
            // 非安全上下文拿不到 subtle，拿不到就跳过校验，别把能装的包拦下来
            if (got && got.toLowerCase() !== String(a.sha256).toLowerCase()) {
              throw new Error('安装包校验失败，已丢弃（可能是该下载源返回了旧版）');
            }
          }
          blob = b;
          break;
        } catch (e) {
          lastErr = e;
        }
      }
      if (!blob) throw lastErr || new Error('没有可用的下载地址');

      const tauri = tauriApi();
      if (tauri) {
        if (hint) hint.textContent = '下载完成，正在启动安装…';
        if (btn) btn.textContent = '正在启动安装…';
        try {
          // 安装包约 2MB。以前用 Array.from(new Uint8Array(buf)) 展开成
          // 两百多万个元素的普通数组再走 IPC，序列化又慢又容易失败，
          // 失败后落到外层 catch 被笼统显示成"网络错误"——其实包早就下完了。
          // Tauri v2 的 Rust 端 Vec<u8> 可直接接收 Uint8Array，无需展开。
          await tauri.invoke('install_update', {
            data: new Uint8Array(await blob.arrayBuffer()),
            name: a.name || 'gy-music-setup.exe',
          });
        } catch (ie) {
          // 安装阶段的错误单独说清楚，别再伪装成下载失败
          const why = ie && (ie.message || ie) ? (ie.message || String(ie)) : '未知错误';
          if (hint) hint.textContent = '安装启动失败：' + why;
          if (btn) { btn.disabled = false; btn.textContent = '重试安装'; }
          this.failUrl = a.url || '';
          return;
        }
        if (hint) hint.textContent = '已启动安装程序';
        if (btn) btn.textContent = '已启动安装，按提示下一步';
        return;
      }

      const url = URL.createObjectURL(blob);
      const el = document.createElement('a');
      el.href = url;
      el.download = a.name || 'gy-music-setup.exe';
      document.body.appendChild(el);
      el.click();
      el.remove();
      setTimeout(() => URL.revokeObjectURL(url), 60000);
      if (hint) hint.textContent = '已开始下载';
      if (btn) btn.textContent = '重新下载';
    } catch (e) {
      console.warn('更新下载失败', e);
      const msg = e && e.message ? e.message : '网络错误';
      if (hint) hint.textContent = '下载失败：' + msg;
      if (btn) {
        btn.textContent = '重试下载';
        btn.disabled = false;
      }
      // 不再自动弹浏览器：桌面端浏览器打不开也别乱跳，给个手动下载入口
      this.failUrl = a.url || '';
      // 下载确实失败时再提示可手动去 Release 页取包，方便网络差的用户
      if (hint) hint.title = this.failUrl ? '也可到 GitHub Release 手动下载：' + this.failUrl : '';
    } finally {
      this.downloading = false;
      if (btn && btn.textContent.indexOf('已启动') < 0) btn.disabled = false;
    }
  },
};

GYUpdate.renderBasics();

// 令牌过期且自动重登失败：把登录窗摆出来，别让人对着一排 401 干等
window.addEventListener('gy-unauthorized', () => {
  if (!GY.store.get(GY.KEY.token)) GYConnect.open(true);
});

// 登录窗：回车就当点「登录」，第一次装完不用先找鼠标
{
  const u = document.getElementById('c-user');
  const p = document.getElementById('c-pass');
  if (u) u.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') { e.preventDefault(); (p || u).focus(); }
  });
  if (p) p.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') { e.preventDefault(); GYConnect.submit(); }
  });
}

{
  const sec = document.getElementById('cg-sec-title');
  if (sec) {
    sec.onclick = () => {
      GYUpdate.open = !GYUpdate.open;
      GYUpdate.loadChangelog();
    };
  }
}

document.addEventListener('click', (e) => {
  const head = e.target.closest('.cg-head');
  if (head) {
    const item = head.closest('.cg-item');
    if (item) GYUpdate.toggle(item.dataset.cg);
  }
});

/* ---------------- 在线音质 ---------------- */

const QUALITY_STEPS = [
  ['', '原始'], ['128k', '省流'], ['320k', '标准'], ['flac', '高品'], ['flac24bit', '无损'],
];

function paintQuality() {
  const cur = GY.store.get('gy.onlineQuality', '');
  const hit = QUALITY_STEPS.find((x) => x[0] === cur) || QUALITY_STEPS[0];
  const el = $('#quality-label');
  if (el) el.textContent = hit[1];
}

function cycleQuality() {
  const cur = GY.store.get('gy.onlineQuality', '');
  const i = Math.max(0, QUALITY_STEPS.findIndex((x) => x[0] === cur));
  const next = QUALITY_STEPS[(i + 1) % QUALITY_STEPS.length];
  GY.store.set('gy.onlineQuality', next[0]);
  paintQuality();
  updateConnLabel('在线音质：' + next[1]);
}

/* ---------------- 首次渲染（放在所有模块定义之后） ---------------- */
renderNav();
paintQuality();
renderHome();
renderStats();
renderConn(undefined);
renderUser();
