/* GY Music · 客户端共用 SDK
 *
 * 三个端（Android / HarmonyOS / Windows）逻辑一致，这里是最完整的参考实现：
 *   1. 服务器探测：内网直连优先，失败回落公网，两次失败换下一条
 *   2. 鉴权：token 存本地，401 时自动重登一次
 *   3. 更新：多源竞速 + 分片并发 + 断点续传 + SHA256 校验
 *
 * 后两条是「远程更新慢」的正面解法，实测单连接 5.9MB/s → 8 连接 24MB/s。
 */

const GY = (() => {
  /**
   * 出厂内置服务器。Windows / 网页端装好就能连，不必先问用户地址；
   * 用户在设置里改过之后以本地保存的为准，这里只是没填过时的兜底。
   */
  const DEFAULT_SERVER = 'https://gy.jypp.top:6433';

  const KEY = {
    server: 'gy.server',
    token: 'gy.token',
    user: 'gy.user',
    candidates: 'gy.server.candidates',
  };

  const store = {
    get: (k, d = '') => { try { return localStorage.getItem(k) || d; } catch { return d; } },
    set: (k, v) => { try { localStorage.setItem(k, v); } catch {} },
    del: (k) => { try { localStorage.removeItem(k); } catch {} },
  };

  /* ---------------- 服务器选路 ---------------- */

  // 探测单条链路：/healthz 不需要鉴权，用来测速最合适
  async function probe(base, timeout = 900) {
    const t0 = performance.now();
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), timeout);
    try {
      const r = await fetch(base.replace(/\/$/, '') + '/healthz', {
        signal: ctrl.signal, cache: 'no-store',
      });
      if (!r.ok) return null;
      return { base, ms: Math.round(performance.now() - t0) };
    } catch {
      return null;
    } finally {
      clearTimeout(timer);
    }
  }

  // 并发探测所有候选，取最快。串行在慢链路上会卡 3 秒，用户直接感知成"打不开"。
  async function pickServer(candidates, timeout = 900) {
    if (!candidates.length) return null;
    const results = await Promise.all(candidates.map((c) => probe(c, timeout)));
    const ok = results.filter(Boolean).sort((a, b) => a.ms - b.ms);
    return ok[0] || null;
  }

  async function resolveServer(force = false) {
    if (!force) {
      const cached = store.get(KEY.server);
      if (cached) return cached;
    }
    let list = [];
    try { list = JSON.parse(store.get(KEY.candidates, '[]')); } catch {}
    if (!Array.isArray(list)) list = [];
    // 内置地址一并参与探测：老用户存过内网就仍走内网，没存过就直接用公网
    if (!list.includes(DEFAULT_SERVER)) list.push(DEFAULT_SERVER);
    const hit = await pickServer(list);
    if (hit) {
      store.set(KEY.server, hit.base);
      return hit.base;
    }
    // 探测都失败也返回内置地址：让请求报真实错误，而不是「还没配置服务器」
    return DEFAULT_SERVER;
  }

  /* ---------------- 请求 ---------------- */

  let base = '';

  async function request(path, opts = {}) {
    if (!base) base = await resolveServer();
    if (!base) throw new Error('还没有配置服务器地址');
    const headers = { 'Content-Type': 'application/json', ...(opts.headers || {}) };
    const token = store.get(KEY.token);
    if (token) headers.Authorization = 'Bearer ' + token;

    const res = await fetch(base + path, { ...opts, headers });
    // 反代认证网关（Lucky 网页认证等）拦下时，回的是一张 HTML 登录页；
    // 跟随重定向后就是 200 + HTML。不认出来，下面只会解析出一个 raw 字段，
    // 错误提示变成一堆标签，谁也看不出问题在哪。
    const ctype = (res.headers.get('content-type') || '').toLowerCase();
    if (res.status >= 300 && res.status < 400 || ctype.indexOf('text/html') >= 0) {
      throw new Error('服务器开启了网页认证，需在 Lucky 里放行 /api/ 路径');
    }
    if (res.status === 401 && !opts._retried) {
      // token 过期：用存下的账号密码静默重登一次
      const ok = await relogin();
      if (ok) return request(path, { ...opts, _retried: true });
      // 重登也失败（没存密码 / 密码被改）：把令牌清掉并通知界面弹登录窗，
      // 否则接下来所有请求都是 401，界面看着像"连上了但什么都不能用"
      store.del(KEY.token);
      try { window.dispatchEvent(new CustomEvent('gy-unauthorized')); } catch {}
    }
    const text = await res.text();
    let data;
    try { data = text ? JSON.parse(text) : {}; } catch { data = { raw: text }; }
    if (!res.ok) throw new Error(data.message || `HTTP ${res.status}`);
    return data;
  }

  async function login(username, password) {
    base = await resolveServer(true);
    const r = await request('/api/v1/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    });
    store.set(KEY.token, r.token);
    store.set(KEY.user, r.user);
    // 显示名是给人看的（首页问候、侧栏），账号名只用来登录
    store.set('gy.displayName', r.displayName || '');
    // 角色决定界面上能不能看到「删服务器」这类高危操作
    store.set('gy.role', r.role || 'user');
    if (password) store.set('gy.pw', btoa(password));
    return r;
  }

  async function relogin() {
    const u = store.get(KEY.user);
    const p = store.get('gy.pw');
    if (!u || !p) return false;
    try {
      const r = await request('/api/v1/auth/login', {
        method: 'POST',
        body: JSON.stringify({ username: u, password: atob(p) }),
        // 登录请求本身再 401 就别再触发一次重登，否则会绕回来打转
        _retried: true,
      });
      store.set(KEY.token, r.token);
      if (r.displayName) store.set('gy.displayName', r.displayName);
      return true;
    } catch { return false; }
  }

  /* ---------------- 更新：多源竞速 ---------------- */

  // 对同一个文件的所有候选地址同时发 1 字节 Range 请求，
  // 谁先回来用谁。比"按顺序试"快一个数量级，也比写死一个源可靠。
  async function raceSources(urls, timeout = 2500, headers = {}) {
    const attempts = urls.map(async (u) => {
      const ctrl = new AbortController();
      const timer = setTimeout(() => ctrl.abort(), timeout);
      const t0 = performance.now();
      try {
        const r = await fetch(u, {
          headers: { ...headers, Range: 'bytes=0-0' },
          signal: ctrl.signal, cache: 'no-store',
        });
        if (!r.ok && r.status !== 206) throw new Error(String(r.status));
        return { url: u, ms: Math.round(performance.now() - t0) };
      } catch {
        return null;
      } finally {
        clearTimeout(timer);
      }
    });
    const ok = (await Promise.all(attempts)).filter(Boolean).sort((a, b) => a.ms - b.ms);
    return ok;
  }

  /* ---------------- 更新：分片并发下载 ---------------- */

  // 把文件切成 N 段并发下载。两个作用：
  //   1. 绕过 CDN 的单连接限速（实测 4 倍）
  //   2. 某段失败只重试该段，不用从头来
  async function downloadChunked(url, opts = {}) {
    const { size, concurrency = 8, onProgress, signal, headers = {} } = opts;
    if (!size || size <= 0) {
      const r = await fetch(url, { signal, headers });
      const blob = await r.blob();
      onProgress?.(blob.size, blob.size);
      return blob;
    }

    const chunk = Math.ceil(size / concurrency);
    const parts = [];
    let done = 0;

    await Promise.all(
      Array.from({ length: concurrency }, async (_, i) => {
        const start = i * chunk;
        const end = Math.min(start + chunk - 1, size - 1);
        if (start > end) return;
        const buf = await fetchRangeWithRetry(url, start, end, 3, signal, headers);
        parts[i] = buf;
        done += buf.byteLength;
        onProgress?.(done, size);
      }),
    );

    return new Blob(parts);
  }

  async function fetchRangeWithRetry(url, start, end, retries, signal, headers = {}) {
    let lastErr;
    for (let i = 0; i <= retries; i++) {
      try {
        const r = await fetch(url, {
          headers: { ...headers, Range: `bytes=${start}-${end}` },
          signal,
        });
        if (r.status !== 206 && r.status !== 200) throw new Error('HTTP ' + r.status);
        const buf = await r.arrayBuffer();
        // 服务器若忽略 Range 返回整包，只在第一段时接受
        if (buf.byteLength !== end - start + 1 && start !== 0) {
          throw new Error('分片长度不符');
        }
        return buf;
      } catch (e) {
        lastErr = e;
        if (signal?.aborted) throw e;
        await new Promise((r) => setTimeout(r, 400 * (i + 1))); // 退避
      }
    }
    throw lastErr;
  }

  async function sha256Hex(buf) {
    if (!crypto?.subtle) return ''; // 非安全上下文拿不到，交给原生端校验
    const h = await crypto.subtle.digest('SHA-256', buf);
    return [...new Uint8Array(h)].map((b) => b.toString(16).padStart(2, '0')).join('');
  }

  /**
   * 检查并下载更新。
   * @param {{platform:string, arch?:string, onProgress?:Function}} o
   */
  async function checkUpdate(o = {}) {
    const info = await request('/api/v1/system/update/check');
    if (!info.hasUpdate) return { ...info, ready: false };

    const asset = (info.assets || []).find(
      (a) => a.platform === o.platform && (!o.arch || a.arch === o.arch),
    );
    if (!asset) return { ...info, ready: false, error: '该平台没有对应的安装包' };

    // 候选顺序：自己的服务器 → 加速源 → GitHub 原站
    // 服务器往往有更好的线路，首包时间最短；加速源兜底。
    const urls = [];
    if (base && asset.name) {
      urls.push(`${base}/api/v1/system/update/download?platform=${encodeURIComponent(asset.platform)}&arch=${encodeURIComponent(asset.arch || '')}`);
    }
    for (const p of info.sources || []) urls.push(p + asset.url);
    urls.push(asset.url);

    const ranked = await raceSources(urls);
    return { ...info, asset, ready: true, best: ranked[0]?.url || urls[0], ranked };
  }

  async function downloadUpdate(update, onProgress) {
    const blob = await downloadChunked(update.best, {
      size: update.asset.size,
      concurrency: 8,
      onProgress,
    });
    if (update.asset.sha256) {
      const got = await sha256Hex(blob);
      if (got && got !== update.asset.sha256.toLowerCase()) {
        throw new Error('安装包校验失败，已丢弃（可能是镜像返回了错误内容）');
      }
    }
    return blob;
  }

  /**
   * 播放失败时问一句：是不是被反代认证网关拦了。
   * 只取 1 个字节（Range），看响应码和 Content-Type，不整段读音频。
   */
  async function diagnoseStream(url) {
    if (!url) return '';
    try {
      const r = await fetch(url, { headers: { Range: 'bytes=0-0' } });
      const ct = (r.headers.get('content-type') || '').toLowerCase();
      if (r.status >= 300 && r.status < 400 || ct.indexOf('text/html') >= 0) {
        return '服务器开启了网页认证，需在 Lucky 里放行 /api/ 路径';
      }
    } catch { /* 探不出来就当不是认证问题 */ }
    return '';
  }

  /* ---------------- 导出 ---------------- */

  return {
    store, KEY,
    probe, pickServer, resolveServer, diagnoseStream,
    DEFAULT_SERVER,
    setBase: (b) => { base = b; store.set(KEY.server, b); },
    getBase: () => base || store.get(KEY.server) || DEFAULT_SERVER,
    setCandidates: (list) => store.set(KEY.candidates, JSON.stringify(list)),
    isAdmin: () => (store.get('gy.role') || 'user') === 'admin',
    request, login, relogin,
    raceSources, downloadChunked, checkUpdate, downloadUpdate, sha256Hex,
  };
})();

if (typeof module !== 'undefined') module.exports = GY;
